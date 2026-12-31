package com.sol.player

import android.content.Context
import android.os.Build
import android.provider.MediaStore
import java.io.File

data class DownloadResult(
    val videoId: String,
    val title: String,
    val fileName: String,
    val savedTo: String,
    val isAudio: Boolean,
    /** Canal dono (nome de exibição usado na pasta/metadados). */
    val channelName: String = "",
    /** Caminho relativo real: Music/<canal> ou Movies/<canal>. */
    val relativePath: String = "",
    /** 1.11.0 (47/59): tamanho real do arquivo salvo. */
    val sizeBytes: Long = 0,
    /** 1.11.0 (47/59): ex. "MP3 320 kbps", "Original M4A", "MP4 1080p". */
    val formatLabel: String = "",
    /** 2.11.0: titulo cru do video (artista real costuma estar nele). */
    val rawTitle: String = "",
    /** 2.11.0: duracao real do video (casamento da letra). */
    val durationSec: Int = 0,
    /** 2.11.0: legendas do video (letra sincronizada de reserva). */
    val captions: List<CaptionTrack> = emptyList()
)

/** 1.11.0 (46): stream de áudio para prévia, sem baixar o arquivo. */
data class PreviewStream(
    val url: String,
    val userAgent: String,
    val title: String
)

/**
 * Orquestra: extracao (valida canal adicionado) -> probe anti-403 ->
 * download em chunks -> converter/muxar -> salvar na pasta do canal.
 * Primario (1.3.3): NewPipeExtractor v0.27.1 com PO token. Fallback:
 * rotacao de clientes Innertube proprios com sessao TTL 6h (VISIONOS
 * primeiro), parando apos 2 bot checks seguidos, com backoff curto +
 * jitter entre clientes e re-bootstrap no maximo 1x por download.
 * Erro de conversao/salvamento e retryable=false (nao rebaixa tudo).
 * Se tudo falhar, o erro final agrega o resultado de cada tentativa.
 *
 * 1.11.0: qualidade escolhida (47: MP3 320/192/128, original sem
 * converter, vídeo 360/720/1080) e parciais persistentes em
 * filesDir/download_parts/<videoId>_<a|v>_<qualidade>/ (50): sucesso
 * e cancelamento do usuário apagam; falha mantém para retomar.
 */
class Downloader(
    private val context: Context,
    private val channels: List<ChannelInfo>
) {
    private val allowedChannelIds: Set<String> = channels.map { it.id }.toSet()

    private fun channelOf(player: PlayerData): ChannelInfo {
        val known = channels.firstOrNull { it.id == player.channelId }
        // Playlist/link: dono efêmero pode vir sem nome ("Canal");
        // o autor real da extração manda na pasta/metadados.
        if (known != null && known.customName.isBlank() &&
            (known.name.isBlank() || known.name == "Canal" ||
                YouTubeClient.isGenericChannelName(known.name)) &&
            player.author.isNotBlank() &&
            !YouTubeClient.isGenericChannelName(player.author)
        ) {
            return known.copy(name = player.author)
        }
        return known ?: ChannelInfo(
            player.channelId,
            player.author.takeIf {
                !YouTubeClient.isGenericChannelName(it)
            } ?: "Canal"
        )
    }

    @Volatile
    var cancelled = false
    // 2.14.0: pausar a fila interrompe sem apagar os parciais
    // (retoma de onde parou); cancelar continua limpando.
    @Volatile var keepPartialsOnCancel = false

    /**
     * [audioQuality]/[videoQuality] vazios/0 = padrão atual do app
     * (SolSettings); quem enfileira passa a qualidade do pendente.
     */
    fun download(
        videoId: String,
        isAudio: Boolean,
        audioQuality: String = "",
        videoQuality: Int = 0,
        onProgress: (stage: String, percent: Int) -> Unit
    ): DownloadResult {
        val qualityAudio = DownloadQuality.normalizedAudio(
            audioQuality.ifBlank { SolSettings.audioQuality(context) }
        )
        val qualityVideo = DownloadQuality.normalizedVideoHeight(
            if (videoQuality > 0) videoQuality
            else SolSettings.videoQuality(context)
        )
        return try {
            downloadInternal(
                videoId, isAudio, qualityAudio, qualityVideo, onProgress
            )
        } catch (e: CancelledException) {
            // Cancelar limpa os parciais (50); pausar mantém para
            // retomar de onde parou, como a ajuda promete.
            if (!keepPartialsOnCancel) {
                clearParts(
                    context, videoId, isAudio,
                    qualityAudio, qualityVideo
                )
            }
            throw e
        }
    }

    private fun downloadInternal(
        videoId: String,
        isAudio: Boolean,
        audioQuality: String,
        videoQuality: Int,
        onProgress: (stage: String, percent: Int) -> Unit
    ): DownloadResult {
        YouTubeClient.initContext(context)
        YouTubeClient.resetRebootstrapBudget()
        DownloadLog.begin(
            "Download ${if (isAudio) "áudio ($audioQuality)" else "MP4 ${videoQuality}p"}" +
                " do vídeo $videoId"
        )
        val failures = ArrayList<AttemptFailure>()
        var consecutiveBotChecks = 0

        fun recordFailure(source: String, e: Throwable) {
            val httpCode = (e as? DownloadException)?.httpCode ?: 0
            val reason = shortFailureReason(e.message, httpCode)
            failures.add(AttemptFailure(source, reason))
            DownloadLog.log("$source: $reason [${e.javaClass.simpleName}]")
            consecutiveBotChecks =
                if (reason == "bot check") consecutiveBotChecks + 1 else 0
        }

        // 1) Primário: NewPipeExtractor (com PO token).
        if (cancelled) throw CancelledException()
        try {
            onProgress("Buscando o vídeo no canal…", 0)
            val player = NewPipeSupport.fetchPlayer(videoId, allowedChannelIds, context)
            DownloadLog.log(
                "Extrator OK: ${player.formats.size} formatos; " +
                    "PO token: ${NewPipeSupport.poTokenStatus()}"
            )
            return attemptWithPlayer(player, isAudio, audioQuality, videoQuality, onProgress)
        } catch (e: CancelledException) {
            throw e
        } catch (e: ChannelNotAddedException) {
            throw e
        } catch (e: DownloadException) {
            if (!e.retryable) throw e
            recordFailure("Extrator", e)
        } catch (t: Throwable) {
            // Error/linkage/etc.: registra com a classe e cai pro fallback.
            if (t is InterruptedException) Thread.currentThread().interrupt()
            recordFailure("Extrator", t)
        }

        // 2) Fallback: clientes Innertube próprios com sessão, em rotação.
        for (clientIndex in YouTubeClient.CLIENTS.indices) {
            if (cancelled) throw CancelledException()
            if (consecutiveBotChecks >= 2) {
                DownloadLog.log(
                    "Parando a rotação após 2 bot checks seguidos " +
                        "(insistir só piora o bloqueio)."
                )
                break
            }
            val clientName = YouTubeClient.CLIENTS[clientIndex].name
            // Backoff curto com jitter entre clientes.
            try {
                Thread.sleep(400L + (Math.random() * 600).toLong())
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                if (cancelled) throw CancelledException()
            }
            if (cancelled) throw CancelledException()
            try {
                onProgress("Buscando o vídeo no canal…", 0)
                val player = YouTubeClient.fetchPlayer(
                    videoId, clientIndex, allowedChannelIds
                )
                return attemptWithPlayer(player, isAudio, audioQuality, videoQuality, onProgress)
            } catch (e: CancelledException) {
                throw e
            } catch (e: ChannelNotAddedException) {
                throw e
            } catch (e: DownloadException) {
                if (!e.retryable) throw e
                recordFailure(clientName, e)
            } catch (t: Throwable) {
                if (t is InterruptedException) Thread.currentThread().interrupt()
                recordFailure(clientName, t)
            }
        }
        val message = summarizeAttemptFailures(failures) +
            " (PO token: ${NewPipeSupport.poTokenStatus()})"
        DownloadLog.log("Download falhou: $message")
        throw DownloadException(message)
    }

    private fun attemptWithPlayer(
        player: PlayerData,
        isAudio: Boolean,
        audioQuality: String,
        videoQuality: Int,
        onProgress: (stage: String, percent: Int) -> Unit
    ): DownloadResult {
        // A extracao ja recusou se nao for de um canal adicionado.
        probeMainFormat(player, isAudio, audioQuality, videoQuality)
        val title = player.title.ifBlank { channelOf(player).displayName }
        // 1.11.0 (50): parciais persistentes (filesDir, não cacheDir
        // apagado no finally). Sucesso apaga aqui; cancelamento apaga
        // no download(); falha mantém para retomar do ponto onde parou.
        val workDir = partsDir(context, player.videoId, isAudio, audioQuality, videoQuality)
            .apply { mkdirs() }
        val result = if (isAudio) {
            downloadAudio(player, title, workDir, audioQuality, onProgress)
        } else {
            downloadVideo(player, title, workDir, videoQuality, onProgress)
        }
        try {
            workDir.deleteRecursively()
        } catch (ignored: Exception) {
        }
        return result
    }


    /**
     * Probe anti-403 no formato principal: 1 byte alem de 1 MiB. Se o
     * servidor recusar, descarta este cliente sem baixar nada e o
     * download() rotaciona para o proximo.
     */
    private fun probeMainFormat(
        player: PlayerData,
        isAudio: Boolean,
        audioQuality: String,
        videoQuality: Int
    ) {
        if (cancelled) throw CancelledException()
        val workDir = partsDir(
            context, player.videoId, isAudio, audioQuality, videoQuality
        )
        // Formato cuja parte já está completa (50) não precisa de
        // probe: não vai baixar nada, só converter/muxar.
        fun needsProbe(prefix: String, format: FormatInfo): Boolean {
            val part = File(workDir, partFileName(prefix, format))
            return !(format.contentLength > 0 && part.exists() &&
                part.length() == format.contentLength)
        }
        val formatsToProbe = ArrayList<FormatInfo>()
        if (isAudio) {
            pickAudioFormat(player, audioQuality)?.let {
                if (needsProbe("audio", it)) formatsToProbe.add(it)
            }
        } else {
            // MP4: probe no vídeo E no áudio (um pode passar e o outro não).
            // Áudio do MP4 prefere m4a/AAC (mux sem recodificar).
            pickVideoFormat(player, videoQuality)?.let {
                if (needsProbe("video", it)) formatsToProbe.add(it)
            }
            pickAudioFormat(player, DownloadQuality.AUDIO_ORIGINAL)?.let {
                if (needsProbe("vaudio", it)) formatsToProbe.add(it)
            }
            if (formatsToProbe.isEmpty() &&
                pickVideoFormat(player, videoQuality) == null
            ) {
                pickMuxedFormat(player, videoQuality)?.let {
                    if (needsProbe("muxed", it)) formatsToProbe.add(it)
                }
            }
        }
        for (format in formatsToProbe) {
            if (cancelled) throw CancelledException()
            val code = YouTubeClient.probeUrl(
                format.url, format.userAgent.ifBlank { player.userAgent },
                format.contentLength
            )
            if (code == -1) {
                // Offline/sem conexão: distinto de 403 (não é recusa).
                throw DownloadException(
                    "Sem conexão para testar o download. Confira sua internet e tente de novo."
                )
            }
            if (!YouTubeClient.probePassed(code, format.contentLength)) {
                throw DownloadException(
                    "O servidor recusou o download (erro $code).",
                    httpCode = code
                )
            }
        }
    }

    private fun downloadAudio(
        player: PlayerData,
        title: String,
        workDir: File,
        audioQuality: String,
        onProgress: (String, Int) -> Unit
    ): DownloadResult {
        val format = pickAudioFormat(player, audioQuality)
            ?: throw DownloadException(
                if (audioQuality == DownloadQuality.AUDIO_ORIGINAL) {
                    "Esse vídeo não tem áudio original separado para baixar sem converter."
                } else {
                    "Nenhum formato de áudio disponível para esse vídeo."
                }
            )
        val channel = channelOf(player)
        val tempAudio = File(workDir, partFileName("audio", format))
        downloadWithProgress(player, format, tempAudio, "Baixando o áudio…", 0, 55, onProgress)

        onProgress("Baixando a capa…", 57)
        val cover = fetchCover(player.videoId)

        // 47: original sem converter — salva o arquivo como veio
        // (.m4a audio/mp4 ou .opus audio/ogg), com título/artista/
        // álbum no MediaStore e capa como capa personalizada
        // (custom_covers/<id>.jpg, mesmo mecanismo do SongEditor),
        // já que M4A/Opus não ganham APIC aqui.
        if (audioQuality == DownloadQuality.AUDIO_ORIGINAL) {
            val (ext, mimeType, formatLabel) = originalAudioKind(format)
            val fileName = safeFileName(title, ext)
            val sizeBytes = tempAudio.length()
            onProgress("Salvando em Música/${channel.displayName}…", 96)
            val savedTo = Converter.saveToLibrary(
                context, tempAudio, fileName, isAudio = true,
                title = title, channelName = channel.displayName,
                durationMs = player.lengthSeconds * 1000,
                mimeType = mimeType
            )
            if (cover != null) {
                saveCustomCoverForSavedAudio(fileName, channel.displayName, cover)
            }
            onProgress("Pronto!", 100)
            return DownloadResult(
                player.videoId, cleanTitle(title, channel.displayName), fileName,
                savedTo, isAudio = true, channelName = channel.displayName,
                relativePath = "Music/" + channelFolderName(channel.displayName),
                sizeBytes = sizeBytes, formatLabel = formatLabel,
                rawTitle = player.title,
                durationSec = player.lengthSeconds.toInt(),
                captions = player.captions
            )
        }

        val bitrateKbps = DownloadQuality.mp3BitrateKbps(audioQuality)
            .takeIf { it > 0 } ?: 320
        val tempMp3 = File(workDir, "musica.mp3")
        Converter.convertToMp3(
            inputAudio = tempAudio,
            outputMp3 = tempMp3,
            title = title,
            channelName = channel.displayName,
            year = player.year,
            coverJpeg = cover,
            isCancelled = { cancelled },
            bitrateKbps = bitrateKbps,
            onProgress = { pct -> onProgress("Convertendo para MP3…", 58 + pct * 36 / 100) }
        )

        onProgress("Salvando em Música/${channel.displayName}…", 96)
        val fileName = safeFileName(title, "mp3")
        val sizeBytes = tempMp3.length()
        val savedTo = Converter.saveToLibrary(
            context, tempMp3, fileName, isAudio = true,
            title = title, channelName = channel.displayName,
            durationMs = player.lengthSeconds * 1000
        )
        onProgress("Pronto!", 100)
        return DownloadResult(
            player.videoId, cleanTitle(title, channel.displayName), fileName,
            savedTo, isAudio = true, channelName = channel.displayName,
            relativePath = "Music/" + channelFolderName(channel.displayName),
            sizeBytes = sizeBytes, formatLabel = "MP3 $bitrateKbps kbps",
            rawTitle = player.title,
            durationSec = player.lengthSeconds.toInt(),
            captions = player.captions
        )
    }

    /** Extensão/mime/rótulo reais do áudio original (47). */
    private fun originalAudioKind(format: FormatInfo): Triple<String, String, String> =
        when {
            format.mimeType.contains("mp4") ->
                Triple("m4a", "audio/mp4", "Original M4A")
            format.mimeType.contains("opus", ignoreCase = true) ||
                format.itag == 251 || format.itag == 250 || format.itag == 249 ->
                Triple("opus", "audio/ogg", "Original Opus")
            else -> Triple("webm", "audio/webm", "Original WebM")
        }

    /**
     * Capa do original: localiza o id recém-salvo no MediaStore por
     * nome + caminho (Music/<canal>) e grava a capa quadrada em
     * filesDir/custom_covers/<id>.jpg (SongEditor.customCoverFile).
     * Falhar aqui não derruba o download — só fica sem capa.
     */
    private fun saveCustomCoverForSavedAudio(
        fileName: String,
        channelName: String,
        coverJpeg: ByteArray
    ) {
        try {
            val folder = channelFolderName(channelName)
            val baseName = fileName.substringBeforeLast('.')
            val ext = fileName.substringAfterLast('.', "")
            val projection = if (Build.VERSION.SDK_INT >= 29) {
                arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    MediaStore.Audio.Media.DATE_ADDED
                )
            } else {
                arrayOf(
                    MediaStore.Audio.Media._ID,
                    MediaStore.MediaColumns.DISPLAY_NAME,
                    MediaStore.Audio.Media.DATA,
                    MediaStore.Audio.Media.DATE_ADDED
                )
            }
            var bestId = -1L
            var bestAdded = -1L
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?",
                arrayOf("$baseName%.$ext"),
                "${MediaStore.Audio.Media.DATE_ADDED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(
                    MediaStore.MediaColumns.DISPLAY_NAME
                )
                val pathCol = cursor.getColumnIndexOrThrow(
                    if (Build.VERSION.SDK_INT >= 29) {
                        MediaStore.MediaColumns.RELATIVE_PATH
                    } else {
                        MediaStore.Audio.Media.DATA
                    }
                )
                val addedCol = cursor.getColumnIndexOrThrow(
                    MediaStore.Audio.Media.DATE_ADDED
                )
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameCol) ?: continue
                    // Nome exato ou renomeado pelo MediaStore ("nome (1).m4a").
                    if (name != fileName &&
                        !name.startsWith("$baseName (")
                    ) continue
                    val path = (cursor.getString(pathCol) ?: "")
                        .replace('\\', '/').trim('/')
                    val inFolder = if (Build.VERSION.SDK_INT >= 29) {
                        path.equals("Music/$folder", ignoreCase = true)
                    } else {
                        path.contains("/Music/$folder/", ignoreCase = true)
                    }
                    if (!inFolder) continue
                    val added = cursor.getLong(addedCol)
                    if (added >= bestAdded) {
                        bestAdded = added
                        bestId = cursor.getLong(idCol)
                    }
                }
            }
            if (bestId <= 0) {
                DownloadLog.log("Capa do original: não achei o arquivo no MediaStore.")
                return
            }
            val coverFile = SongEditor.customCoverFile(context, bestId)
            coverFile.parentFile?.mkdirs()
            coverFile.writeBytes(coverJpeg)
            DownloadLog.log("Capa do original gravada (custom_covers/$bestId.jpg).")
        } catch (t: Throwable) {
            DownloadLog.log(
                "Capa do original falhou [${t.javaClass.simpleName}]; download segue sem capa."
            )
        }
    }

    private fun downloadVideo(
        player: PlayerData,
        title: String,
        workDir: File,
        videoQuality: Int,
        onProgress: (String, Int) -> Unit
    ): DownloadResult {
        val channel = channelOf(player)
        val videoFormat = pickVideoFormat(player, videoQuality)
        // Áudio do MP4 prefere m4a/AAC (mux sem recodificar).
        val audioFormat = pickAudioFormat(player, DownloadQuality.AUDIO_ORIGINAL)
        val fileName = safeFileName(title, "mp4")

        if (videoFormat != null && audioFormat != null) {
            val totalBytes = videoFormat.contentLength + audioFormat.contentLength
            val tempVideo = File(workDir, partFileName("video", videoFormat))
            val tempAudio = File(workDir, partFileName("vaudio", audioFormat))
            val heightLabel = if (videoFormat.height > 0) {
                " (${videoFormat.height}p)"
            } else {
                ""
            }
            // Progresso proporcional ao tamanho de cada parte (0-88%).
            downloadWithProgress(
                player, videoFormat, tempVideo, "Baixando o vídeo$heightLabel…",
                0, if (totalBytes > 0) (videoFormat.contentLength * 88 / totalBytes).toInt() else 70,
                onProgress
            )
            downloadWithProgress(
                player, audioFormat, tempAudio, "Baixando o áudio do vídeo…",
                if (totalBytes > 0) (videoFormat.contentLength * 88 / totalBytes).toInt() else 70,
                88, onProgress
            )
            val tempMp4 = File(workDir, "video_final.mp4")
            var actualHeight = videoFormat.height
            try {
                Converter.muxMp4(
                    tempVideo, tempAudio, tempMp4,
                    isCancelled = { cancelled },
                    onProgress = { pct -> onProgress("Juntando vídeo e áudio…", 88 + pct * 8 / 100) }
                )
            } catch (e: CancelledException) {
                throw e
            } catch (e: DownloadException) {
                // Fallback: formato ja muxado (itag 18/22), se existir,
                // respeitando a altura pedida quando der.
                val muxed = pickMuxedFormat(player, videoQuality) ?: throw e
                actualHeight = muxed.height
                onProgress("Baixando o vídeo (formato alternativo)…", 88)
                downloadWithProgress(
                    player, muxed, File(workDir, partFileName("muxed", muxed)),
                    "Baixando o vídeo…", 88, 96, onProgress
                )
                File(workDir, partFileName("muxed", muxed))
                    .copyTo(tempMp4, overwrite = true)
            }
            onProgress("Salvando em Filmes/${channel.displayName}…", 97)
            val sizeBytes = tempMp4.length()
            val savedTo = Converter.saveToLibrary(
                context, tempMp4, fileName, isAudio = false,
                title = title, channelName = channel.displayName,
                durationMs = player.lengthSeconds * 1000
            )
            onProgress("Pronto!", 100)
            return DownloadResult(
                player.videoId, cleanTitle(title, channel.displayName), fileName,
                savedTo, isAudio = false, channelName = channel.displayName,
                relativePath = "Movies/" + channelFolderName(channel.displayName),
                sizeBytes = sizeBytes,
                formatLabel = if (actualHeight > 0) "MP4 ${actualHeight}p" else "MP4",
                rawTitle = player.title,
                durationSec = player.lengthSeconds.toInt(),
                captions = player.captions
            )
        }

        // Sem formatos separados: tenta o muxado direto.
        val muxed = pickMuxedFormat(player, videoQuality)
            ?: throw DownloadException("Nenhum formato de vídeo MP4 disponível para esse vídeo.")
        val tempMp4 = File(workDir, partFileName("muxed", muxed))
        val muxedHeightLabel = if (muxed.height > 0) " (${muxed.height}p)" else ""
        downloadWithProgress(
            player, muxed, tempMp4, "Baixando o vídeo$muxedHeightLabel…", 0, 95, onProgress
        )
        onProgress("Salvando em Filmes/${channel.displayName}…", 97)
        val sizeBytes = tempMp4.length()
        val savedTo = Converter.saveToLibrary(
            context, tempMp4, fileName, isAudio = false,
            title = title, channelName = channel.displayName,
            durationMs = player.lengthSeconds * 1000
        )
        onProgress("Pronto!", 100)
        return DownloadResult(
            player.videoId, cleanTitle(title, channel.displayName), fileName,
            savedTo, isAudio = false, channelName = channel.displayName,
            relativePath = "Movies/" + channelFolderName(channel.displayName),
            sizeBytes = sizeBytes,
            formatLabel = if (muxed.height > 0) "MP4 ${muxed.height}p" else "MP4",
            rawTitle = player.title,
            durationSec = player.lengthSeconds.toInt(),
            captions = player.captions
        )
    }

    private fun downloadWithProgress(
        player: PlayerData,
        format: FormatInfo,
        dest: File,
        stage: String,
        fromPercent: Int,
        toPercent: Int,
        onProgress: (String, Int) -> Unit
    ) {
        if (cancelled) throw CancelledException()
        // 50: parte completa de uma tentativa anterior pula o download
        // (só conversão/mux refazem); parcial válido retoma do ponto.
        val existing = if (dest.exists()) dest.length() else 0L
        if (format.contentLength > 0 && existing == format.contentLength) {
            DownloadLog.log(
                "Parte itag ${format.itag} já completa ($existing bytes); pulando download."
            )
            onProgress(stage, toPercent)
            return
        }
        val startPos = if (existing > 0 && format.contentLength > 0 &&
            existing < format.contentLength
        ) {
            existing
        } else {
            0L
        }
        var last = -1
        // Se a URL for recusada no meio, busca o mesmo itag em outra fonte
        // (extrator de novo, depois clientes da rotacao) e retoma do ponto
        // onde parou, mesmo se o contentLength vier diferente. O UA vai
        // junto: URL do googlevideo e ligada ao cliente que a gerou.
        val rotation = ArrayDeque(YouTubeClient.rotationOrder(player.clientIndex))
        var extractorTried = player.source == "EXTRATOR"
        fun refreshedFrom(fresh: PlayerData): YouTubeClient.RefreshedUrl? {
            val same = fresh.formats.firstOrNull {
                it.itag == format.itag &&
                    (format.contentLength == 0L ||
                        it.contentLength == format.contentLength)
            } ?: fresh.formats.firstOrNull {
                it.itag == format.itag &&
                    it.mimeType.substringBefore(';') ==
                        format.mimeType.substringBefore(';')
            }
            return same?.let {
                YouTubeClient.RefreshedUrl(
                    it.url, it.userAgent.ifBlank { fresh.userAgent },
                    it.contentLength
                )
            }
        }
        // 1 extração por chamada do refresher (não esgota a rotação de uma
        // vez nem martela o YouTube): extrator 1x, depois 1 cliente por vez.
        val refresher: () -> YouTubeClient.RefreshedUrl? = {
            if (cancelled) throw CancelledException()
            var result: YouTubeClient.RefreshedUrl? = null
            if (!extractorTried) {
                extractorTried = true
                try {
                    result = refreshedFrom(
                        NewPipeSupport.fetchPlayer(
                            player.videoId, allowedChannelIds, context
                        )
                    )
                } catch (e: CancelledException) {
                    throw e
                } catch (t: Throwable) {
                    DownloadLog.log(
                        "Refresher extrator falhou [${t.javaClass.simpleName}]"
                    )
                }
            } else if (rotation.isNotEmpty()) {
                val nextClient = rotation.removeFirst()
                try {
                    result = refreshedFrom(
                        YouTubeClient.fetchPlayer(
                            player.videoId, nextClient, allowedChannelIds
                        )
                    )
                } catch (e: CancelledException) {
                    throw e
                } catch (t: Throwable) {
                    DownloadLog.log(
                        "Refresher ${YouTubeClient.CLIENTS[nextClient].name} " +
                            "falhou [${t.javaClass.simpleName}]"
                    )
                }
            }
            result
        }
        YouTubeClient.downloadInChunks(
            url = format.url,
            userAgent = format.userAgent.ifBlank { player.userAgent },
            dest = dest,
            totalBytes = format.contentLength,
            isCancelled = { cancelled },
            urlRefresher = refresher,
            startPos = startPos
        ) { downloaded, total ->
            if (total > 0) {
                val pct = fromPercent + (downloaded * (toPercent - fromPercent) / total).toInt()
                if (pct != last) {
                    last = pct
                    onProgress(stage, pct.coerceIn(fromPercent, toPercent))
                }
            }
        }
    }

    /**
     * Capa DESTE vídeo (chave = videoId na URL, sem cache nem arquivo
     * temporário compartilhado entre itens do lote — 1.4.4). O log
     * registra tamanho+hash para conferir que cada item do lote gravou
     * a sua capa no APIC.
     */
    private fun fetchCover(videoId: String): ByteArray? {
        val urls = listOf(
            "https://i.ytimg.com/vi/$videoId/maxresdefault.jpg",
            "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        )
        for (url in urls) {
            val bytes = YouTubeClient.downloadBytes(url) ?: continue
            // maxres inexistente volta um placeholder pequeno; hqdefault resolve.
            if (url.contains("maxres") && bytes.size < 20_000) continue
            Converter.makeCover(bytes)?.let { cover ->
                val hash = try {
                    java.security.MessageDigest.getInstance("SHA-256")
                        .digest(cover).joinToString("") { "%02x".format(it) }
                        .take(12)
                } catch (ignored: Exception) {
                    "?"
                }
                DownloadLog.log(
                    "Capa do vídeo $videoId: ${cover.size} bytes (sha256 $hash…)"
                )
                return cover
            }
        }
        DownloadLog.log("Capa do vídeo $videoId: não consegui baixar")
        return null
    }

    private fun pickAudioFormat(player: PlayerData, audioQuality: String): FormatInfo? =
        Companion.pickAudioFormat(player, audioQuality)

    private fun pickVideoFormat(player: PlayerData, maxHeight: Int): FormatInfo? =
        Companion.pickVideoFormat(player, maxHeight)

    private fun pickMuxedFormat(player: PlayerData, maxHeight: Int): FormatInfo? =
        Companion.pickMuxedFormat(player, maxHeight)

    companion object {
        // -------------------------------------------------- 50 parciais

        private fun safeVideoId(videoId: String): String =
            videoId.replace(Regex("[^A-Za-z0-9_-]"), "_")

        /**
         * Pasta dos parciais persistentes deste item+qualidade:
         * filesDir/download_parts/<videoId>_<a|v>_<qualityKey>/.
         */
        fun partsDir(
            context: Context,
            videoId: String,
            isAudio: Boolean,
            audioQuality: String,
            videoQuality: Int
        ): File {
            val qualityKey = if (isAudio) {
                DownloadQuality.normalizedAudio(audioQuality)
            } else {
                DownloadQuality.normalizedVideoHeight(videoQuality).toString()
            }
            return File(
                File(context.applicationContext.filesDir, "download_parts"),
                "${safeVideoId(videoId)}_${if (isAudio) "a" else "v"}_$qualityKey"
            )
        }

        /** Apaga os parciais de uma qualidade (sucesso/cancelamento). */
        fun clearParts(
            context: Context,
            videoId: String,
            isAudio: Boolean,
            audioQuality: String,
            videoQuality: Int
        ) {
            try {
                partsDir(context, videoId, isAudio, audioQuality, videoQuality)
                    .deleteRecursively()
            } catch (ignored: Exception) {
            }
        }

        /**
         * Apaga os parciais do item em qualquer qualidade (cancelar
         * item da fila sem saber a qualidade guardada).
         */
        fun clearPartsForVideo(context: Context, videoId: String, isAudio: Boolean) {
            try {
                val prefix = "${safeVideoId(videoId)}_${if (isAudio) "a" else "v"}_"
                File(context.applicationContext.filesDir, "download_parts")
                    .listFiles()
                    ?.filter { it.isDirectory && it.name.startsWith(prefix) }
                    ?.forEach { it.deleteRecursively() }
            } catch (ignored: Exception) {
            }
        }

        /** Nome da parte por papel+itag: retoma só o mesmo formato. */
        internal fun partFileName(prefix: String, format: FormatInfo): String =
            "${prefix}_${format.itag}.${extOf(format)}"

        private fun extOf(format: FormatInfo): String = when {
            format.mimeType.contains("webm") -> "webm"
            format.mimeType.contains("mp4") && format.isAudio -> "m4a"
            else -> "mp4"
        }

        // -------------------------------------------------- 47 qualidade

        /** Desempate quando o bitrate não vem: itags conhecidos por qualidade. */
        private fun audioItagRank(itag: Int): Int = when (itag) {
            251, 141 -> 3
            140, 250 -> 2
            139, 249 -> 1
            else -> 0
        }

        /**
         * Escolha do áudio por qualidade (47), sempre evitando faixa
         * dublada/descritiva/secundária quando há alternativa:
         * - MP3 alta: maior bitrate (opus 251 quando houver);
         * - MP3 média/leve e original: itag 140 (AAC m4a), depois
         *   maior audio/mp4, depois maior bitrate (opus/webm);
         * - original nunca cai para muxado (não é áudio puro);
         *   nos modos MP3 o muxado é último recurso (o conversor
         *   extrai a faixa de áudio dele).
         */
        internal fun pickAudioFormat(
            player: PlayerData,
            audioQuality: String = DownloadQuality.AUDIO_MP3_HIGH
        ): FormatInfo? {
            val mode = DownloadQuality.normalizedAudio(audioQuality)
            val audios = player.formats.filter { it.isAudio && !it.muxed }
            val preferred = audios.filter {
                !isUndesiredAudioTrack(it.audioTrackType, it.audioLocale)
            }.ifEmpty { audios }
            if (preferred.isNotEmpty()) {
                if (mode == DownloadQuality.AUDIO_MP3_HIGH) {
                    return preferred.maxWithOrNull(
                        compareBy({ it.bitrate }, { audioItagRank(it.itag) })
                    )
                }
                preferred.firstOrNull { it.itag == 140 }?.let { return it }
                preferred.filter { it.mimeType.contains("mp4") }
                    .maxWithOrNull(
                        compareBy({ it.bitrate }, { audioItagRank(it.itag) })
                    )?.let { return it }
                return preferred.maxWithOrNull(
                    compareBy({ it.bitrate }, { audioItagRank(it.itag) })
                )
            }
            if (mode == DownloadQuality.AUDIO_ORIGINAL) return null
            // Último recurso: muxado (vídeo+áudio); o MP3 sai da faixa de áudio.
            return player.formats
                .filter { it.muxed && it.isVideo && it.mimeType.contains("mp4") }
                .sortedByDescending { it.height }
                .firstOrNull()
        }

        /**
         * avc1/mp4 de maior altura <= [maxHeight]; sem nenhum abaixo
         * do teto, o menor acima dele (1080p só quando houver avc1 —
         * acima de 720 o YouTube costuma servir VP9/AV1, que o mux
         * MP4 sem recodificar não aceita).
         */
        internal fun pickVideoFormat(
            player: PlayerData,
            maxHeight: Int = 720
        ): FormatInfo? {
            val cap = if (maxHeight > 0) maxHeight else 720
            val videos = player.formats.filter {
                it.isVideo && !it.muxed && it.mimeType.contains("mp4") &&
                    it.mimeType.contains("avc1")
            }
            if (videos.isEmpty()) return null
            videos.filter { it.height in 1..cap }
                .maxWithOrNull(compareBy({ it.height }, { it.bitrate }))
                ?.let { return it }
            videos.filter { it.height > cap }
                .sortedWith(compareBy({ it.height }, { -it.bitrate }))
                .firstOrNull()?.let { return it }
            // Altura desconhecida em todos: maior bitrate.
            return videos.maxByOrNull { it.bitrate }
        }

        /** Muxado mp4 (itag 18/22) respeitando o teto quando der. */
        internal fun pickMuxedFormat(
            player: PlayerData,
            maxHeight: Int = 720
        ): FormatInfo? {
            val cap = if (maxHeight > 0) maxHeight else 720
            val muxed = player.formats.filter {
                it.muxed && it.isVideo && it.mimeType.contains("mp4")
            }
            if (muxed.isEmpty()) return null
            muxed.filter { it.height in 1..cap }
                .maxWithOrNull(compareBy({ it.height }, { it.bitrate }))
                ?.let { return it }
            muxed.filter { it.height > cap }
                .sortedWith(compareBy({ it.height }, { -it.bitrate }))
                .firstOrNull()?.let { return it }
            return muxed.maxByOrNull { it.bitrate }
        }
    }
}

/**
 * 1.11.0 (46): prévia de áudio sem baixar. Reaproveita a mesma
 * rotação anti-bot do download (extrator -> clientes, para após 2
 * bot checks seguidos), o probe anti-403 e a escolha preferindo
 * m4a/AAC (compatível com qualquer player). Bloqueante: chamar
 * fora da UI thread. Lança [DownloadException] com mensagem simples
 * ou [CancelledException] se a thread for interrompida.
 */
object StreamPreviewResolver {

    fun resolve(
        context: Context,
        channels: List<ChannelInfo>,
        videoId: String
    ): PreviewStream {
        val appContext = context.applicationContext
        YouTubeClient.initContext(appContext)
        YouTubeClient.resetRebootstrapBudget()
        val allowedChannelIds = channels.map { it.id }.toSet()
        val failures = ArrayList<AttemptFailure>()
        var consecutiveBotChecks = 0

        fun recordFailure(source: String, e: Throwable) {
            val httpCode = (e as? DownloadException)?.httpCode ?: 0
            val reason = shortFailureReason(e.message, httpCode)
            failures.add(AttemptFailure(source, reason))
            consecutiveBotChecks =
                if (reason == "bot check") consecutiveBotChecks + 1 else 0
        }

        fun previewFrom(player: PlayerData): PreviewStream {
            if (Thread.currentThread().isInterrupted) throw CancelledException()
            val format = Downloader.pickAudioFormat(
                player, DownloadQuality.AUDIO_ORIGINAL
            ) ?: Downloader.pickMuxedFormat(player, 360)
                ?: throw DownloadException(
                    "Nenhum formato de áudio disponível para esse vídeo."
                )
            val userAgent = format.userAgent.ifBlank { player.userAgent }
            val code = YouTubeClient.probeUrl(
                format.url, userAgent, format.contentLength
            )
            if (code == -1) {
                throw DownloadException(
                    "Sem conexão para ouvir a prévia. Confira sua internet e tente de novo.",
                    retryable = false
                )
            }
            if (!YouTubeClient.probePassed(code, format.contentLength)) {
                throw DownloadException(
                    "O servidor recusou a prévia (erro $code).",
                    httpCode = code
                )
            }
            val channelName = channels.firstOrNull { it.id == player.channelId }
                ?.displayName ?: player.author
            return PreviewStream(
                url = format.url,
                userAgent = userAgent,
                title = cleanTitle(
                    player.title.ifBlank { channelName }, channelName
                )
            )
        }

        // 1) Primário: NewPipeExtractor.
        if (Thread.currentThread().isInterrupted) throw CancelledException()
        try {
            val player = NewPipeSupport.fetchPlayer(
                videoId, allowedChannelIds, appContext
            )
            return previewFrom(player)
        } catch (e: CancelledException) {
            throw e
        } catch (e: ChannelNotAddedException) {
            throw DownloadException(e.message ?: "Canal não adicionado.", retryable = false)
        } catch (e: DownloadException) {
            if (!e.retryable) throw e
            recordFailure("Extrator", e)
        } catch (t: Throwable) {
            if (t is InterruptedException) {
                Thread.currentThread().interrupt()
                throw CancelledException()
            }
            recordFailure("Extrator", t)
        }

        // 2) Fallback: clientes Innertube em rotação.
        for (clientIndex in YouTubeClient.CLIENTS.indices) {
            if (Thread.currentThread().isInterrupted) throw CancelledException()
            if (consecutiveBotChecks >= 2) break
            val clientName = YouTubeClient.CLIENTS[clientIndex].name
            try {
                Thread.sleep(400L + (Math.random() * 600).toLong())
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw CancelledException()
            }
            try {
                val player = YouTubeClient.fetchPlayer(
                    videoId, clientIndex, allowedChannelIds
                )
                return previewFrom(player)
            } catch (e: CancelledException) {
                throw e
            } catch (e: ChannelNotAddedException) {
                throw DownloadException(
                    e.message ?: "Canal não adicionado.", retryable = false
                )
            } catch (e: DownloadException) {
                if (!e.retryable) throw e
                recordFailure(clientName, e)
            } catch (t: Throwable) {
                if (t is InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw CancelledException()
                }
                recordFailure(clientName, t)
            }
        }
        val detail = failures.joinToString(" • ") { "${it.source}: ${it.reason}" }
        throw DownloadException(
            if (detail.isBlank()) {
                "Não consegui carregar a prévia. Tente de novo."
            } else {
                "Não consegui carregar a prévia. $detail. " +
                    "Tente de novo em alguns minutos ou troque de rede (Wi-Fi/dados)."
            }
        )
    }
}

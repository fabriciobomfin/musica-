package com.sol.player

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.MediaStore
import com.naman14.androidlame.LameBuilder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.BufferedOutputStream
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

object Converter {

    /**
     * 2.16.2: falta de espaço (ENOSPC) tem mensagem própria e
     * não vira "falha de conexão"/conversão genérica nem retry.
     * Detecta pela mensagem (ou causa) ou StatFs sem bytes livres.
     */
    private fun isNoSpaceFailure(t: Throwable, file: File?): Boolean {
        var current: Throwable? = t
        while (current != null) {
            val msg = (current.message ?: "").lowercase()
            if (msg.contains("no space") || msg.contains("enospc") ||
                msg.contains("sem espaço")
            ) {
                return true
            }
            current = current.cause
        }
        if (t !is IOException || file == null) return false
        return try {
            val path = file.parentFile?.absolutePath ?: file.absolutePath
            StatFs(path).availableBytes <= 0L
        } catch (ignored: Throwable) {
            false
        }
    }

    private fun noSpaceException(action: String): DownloadException =
        DownloadException(
            "Sem espaço no celular para $action. " +
                "Libere espaço e tente de novo.",
            retryable = false
        )

    // ------------------------------------------------------------------ capa

    /**
     * Capa do download preservando a arte inteira (2.5.2).
     *
     * Até a 2.5.1 a thumbnail era cortada quadrada do centro já
     * na gravação. Isso perdia as laterais da arte e, no cartão
     * largo da grade com preenchimento Inteira, a capa quadrada
     * aparecia no meio com faixas dos lados — o Fabricio via a
     * imagem "cortada no meio". Agora o arquivo guarda a melhor
     * arte disponível na proporção original (limitada a
     * 1280px no maior lado, sem esticar); cada tela recorta ou
     * mostra inteira proporcionalmente na exibição.
     */
    fun makeCover(thumbnailBytes: ByteArray): ByteArray? {
        return try {
            val src = BitmapFactory.decodeByteArray(
                thumbnailBytes, 0, thumbnailBytes.size
            ) ?: return null
            val maxSide = 1280
            val scale = minOf(
                1f,
                maxSide.toFloat() / maxOf(src.width, src.height)
            )
            val out = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    src,
                    (src.width * scale).toInt().coerceAtLeast(1),
                    (src.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else {
                src
            }
            val baos = ByteArrayOutputStream()
            out.compress(Bitmap.CompressFormat.JPEG, 88, baos)
            baos.toByteArray()
        } catch (e: Exception) {
            null
        }
    }

    /** Compatibilidade com chamadas/testes antigos. */
    fun makeSquareCover(thumbnailBytes: ByteArray): ByteArray? =
        makeCover(thumbnailBytes)

    // ------------------------------------------------------------------ MP3

    /**
     * Decodifica o audio (AAC/opus) com MediaCodec para PCM16 e codifica
     * MP3 com LAME nativo no [bitrateKbps] escolhido (47: 320/192/128),
     * ja com a tag ID3 (capa incluida) no inicio.
     */
    fun convertToMp3(
        inputAudio: File,
        outputMp3: File,
        title: String,
        channelName: String,
        year: String,
        coverJpeg: ByteArray?,
        isCancelled: () -> Boolean,
        bitrateKbps: Int = 320,
        onProgress: (percent: Int) -> Unit
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var lame: com.naman14.androidlame.AndroidLame? = null
        try {
            extractor.setDataSource(inputAudio.absolutePath)
            var trackIndex = -1
            var trackFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    trackIndex = i; trackFormat = f; break
                }
            }
            if (trackIndex < 0 || trackFormat == null) {
                throw DownloadException("Não achei a faixa de áudio nesse arquivo.", retryable = false)
            }
            extractor.selectTrack(trackIndex)
            val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: "audio/mp4a-latm"
            val sampleRate = trackFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val channels = trackFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            val durationUs = if (trackFormat.containsKey(MediaFormat.KEY_DURATION))
                trackFormat.getLong(MediaFormat.KEY_DURATION) else 0L
            val outChannels = if (channels >= 2) 2 else 1

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(trackFormat, null, null, 0)
            codec.start()

            lame = LameBuilder()
                .setInSampleRate(sampleRate)
                .setOutSampleRate(sampleRate)
                .setOutChannels(outChannels)
                .setOutBitrate(bitrateKbps.coerceIn(64, 320))
                .setQuality(2)
                .build()

            BufferedOutputStream(FileOutputStream(outputMp3), 128 * 1024).use { fileOut ->
                Id3.writeTag(
                    fileOut,
                    title = cleanTitle(title, channelName),
                    artist = channelName,
                    album = channelName,
                    genre = if (channelName.equals("UNIONZ GEEK", ignoreCase = true))
                        "Rap Geek" else "",
                    year = year,
                    coverJpeg = coverJpeg
                )
                val mp3Buffer = ByteArray(256 * 1024)
                val info = MediaCodec.BufferInfo()
                var inputDone = false
                var outputDone = false
                var lastPercent = -1
                while (!outputDone) {
                    if (isCancelled()) throw CancelledException()
                    if (!inputDone) {
                        val inIndex = codec.dequeueInputBuffer(10_000)
                        if (inIndex >= 0) {
                            val inBuffer = codec.getInputBuffer(inIndex)
                            val sampleSize = if (inBuffer != null)
                                extractor.readSampleData(inBuffer, 0) else -1
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(
                                    inIndex, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                codec.queueInputBuffer(
                                    inIndex, 0, sampleSize,
                                    extractor.sampleTime, 0
                                )
                                extractor.advance()
                            }
                        }
                    }
                    val outIndex = codec.dequeueOutputBuffer(info, 10_000)
                    when {
                        outIndex >= 0 -> {
                            val outBuffer = codec.getOutputBuffer(outIndex)
                            if (outBuffer != null && info.size > 0) {
                                val pcm = pcmToShorts(
                                    outBuffer, info, codec.outputFormat, channels, outChannels
                                )
                                if (pcm.isNotEmpty()) {
                                    val samplesPerChannel = pcm.size / outChannels
                                    val encoded = lame.encodeBufferInterLeaved(
                                        pcm, samplesPerChannel, mp3Buffer
                                    )
                                    if (encoded > 0) fileOut.write(mp3Buffer, 0, encoded)
                                }
                            }
                            if (durationUs > 0) {
                                val pct = (info.presentationTimeUs * 100 / durationUs)
                                    .toInt().coerceIn(0, 100)
                                if (pct != lastPercent) {
                                    lastPercent = pct
                                    onProgress(pct)
                                }
                            }
                            codec.releaseOutputBuffer(outIndex, false)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                outputDone = true
                            }
                        }
                        outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            // formato de saida definido; segue o fluxo
                        }
                    }
                }
                val flushed = lame.flush(mp3Buffer)
                if (flushed > 0) fileOut.write(mp3Buffer, 0, flushed)
                fileOut.flush()
            }
            if (outputMp3.length() < 10_000) {
                throw DownloadException("A conversão para MP3 falhou. Tente de novo.", retryable = false)
            }
        } catch (e: CancelledException) {
            throw e
        } catch (e: DownloadException) {
            throw e
        } catch (t: Throwable) {
            if (t is InterruptedException) Thread.currentThread().interrupt()
            if (isNoSpaceFailure(t, outputMp3)) {
                throw noSpaceException("converter o áudio")
            }
            throw DownloadException(
                "Não consegui converter o áudio para MP3 neste aparelho (${t.javaClass.simpleName}).",
                retryable = false
            )
        } finally {
            try { lame?.close() } catch (e: Exception) { }
            try { codec?.stop() } catch (e: Exception) { }
            try { codec?.release() } catch (e: Exception) { }
            extractor.release()
        }
    }

    /** Converte o buffer PCM do decoder (16-bit ou float) para ShortArray intercalado. */
    private fun pcmToShorts(
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo,
        outputFormat: MediaFormat,
        inChannels: Int,
        outChannels: Int
    ): ShortArray {
        val isFloat = outputFormat.containsKey(MediaFormat.KEY_PCM_ENCODING) &&
            outputFormat.getInteger(MediaFormat.KEY_PCM_ENCODING) ==
            android.media.AudioFormat.ENCODING_PCM_FLOAT
        // 2.6.0: lê direto do buffer do decoder (duplicate com
        // ordem little-endian), sem copiar para um ByteArray novo
        // a cada bloco de PCM.
        val bb = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        bb.position(info.offset)
        bb.limit(info.offset + info.size)
        val frames: Int
        val interleaved: ShortArray
        if (isFloat) {
            frames = info.size / 4 / inChannels
            interleaved = ShortArray(frames * inChannels)
            for (i in interleaved.indices) {
                val f = bb.getFloat(info.offset + i * 4).coerceIn(-1f, 1f)
                interleaved[i] = (f * 32767f).toInt().toShort()
            }
        } else {
            frames = info.size / 2 / inChannels
            interleaved = ShortArray(frames * inChannels)
            bb.asShortBuffer().get(interleaved)
        }
        if (inChannels == outChannels) return interleaved
        // Downmix simples para estereo/mono
        val result = ShortArray(frames * outChannels)
        for (frame in 0 until frames) {
            if (outChannels == 1) {
                var sum = 0
                for (ch in 0 until inChannels) sum += interleaved[frame * inChannels + ch]
                result[frame] = (sum / inChannels).toShort()
            } else {
                result[frame * 2] = interleaved[frame * inChannels]
                result[frame * 2 + 1] =
                    if (inChannels > 1) interleaved[frame * inChannels + 1]
                    else interleaved[frame * inChannels]
            }
        }
        return result
    }

    // ------------------------------------------------------------------ MP4 mux

    /** Junta video (avc1) + audio (AAC) num MP4 so, sem recodificar. */
    fun muxMp4(
        videoFile: File,
        audioFile: File,
        outputMp4: File,
        isCancelled: () -> Boolean,
        onProgress: (percent: Int) -> Unit
    ) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)
            val videoTrack = selectTrack(videoExtractor, "video/")
            val audioTrack = selectTrack(audioExtractor, "audio/")
            if (videoTrack < 0 || audioTrack < 0) {
                throw DownloadException("Não consegui juntar vídeo e áudio.", retryable = false)
            }
            val videoFormat = videoExtractor.getTrackFormat(videoTrack)
            val audioFormat = audioExtractor.getTrackFormat(audioTrack)
            val durationUs = if (videoFormat.containsKey(MediaFormat.KEY_DURATION))
                videoFormat.getLong(MediaFormat.KEY_DURATION) else 0L

            muxer = MediaMuxer(
                outputMp4.absolutePath,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            )
            val muxVideoTrack = muxer.addTrack(videoFormat)
            val muxAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val buffer = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var videoDone = false
            var audioDone = false
            var lastPercent = -1
            while (!videoDone || !audioDone) {
                if (isCancelled()) throw CancelledException()
                val videoTime = if (videoDone) Long.MAX_VALUE else videoExtractor.sampleTime
                val audioTime = if (audioDone) Long.MAX_VALUE else audioExtractor.sampleTime
                if (videoTime <= audioTime && !videoDone) {
                    if (!copySample(videoExtractor, muxer, muxVideoTrack, buffer, info)) {
                        videoDone = true
                    } else if (durationUs > 0) {
                        val pct = (info.presentationTimeUs * 100 / durationUs)
                            .toInt().coerceIn(0, 100)
                        if (pct != lastPercent) { lastPercent = pct; onProgress(pct) }
                    }
                } else if (!audioDone) {
                    if (!copySample(audioExtractor, muxer, muxAudioTrack, buffer, info)) {
                        audioDone = true
                    }
                }
            }
            muxer.stop()
            if (outputMp4.length() < 10_000) {
                throw DownloadException("A junção do vídeo falhou. Tente de novo.", retryable = false)
            }
        } catch (e: CancelledException) {
            throw e
        } catch (e: DownloadException) {
            throw e
        } catch (e: Exception) {
            if (isNoSpaceFailure(e, outputMp4)) {
                throw noSpaceException("montar o MP4")
            }
            throw DownloadException("Não consegui montar o MP4 neste aparelho. Tente de novo.", retryable = false)
        } finally {
            try { muxer?.release() } catch (e: Exception) { }
            videoExtractor.release()
            audioExtractor.release()
        }
    }

    private fun selectTrack(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
            if (mime.startsWith(mimePrefix)) {
                extractor.selectTrack(i)
                return i
            }
        }
        return -1
    }

    private fun copySample(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        muxTrack: Int,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo
    ): Boolean {
        buffer.clear()
        val size = extractor.readSampleData(buffer, 0)
        if (size < 0) return false
        info.offset = 0
        info.size = size
        info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0)
        info.flags = if (extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0)
            MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
        muxer.writeSampleData(muxTrack, buffer, info)
        extractor.advance()
        return true
    }

    // ------------------------------------------------------------------ salvar

    /**
     * Salva o arquivo temporario na biblioteca publica:
     * audio -> Musica/<Canal>, video -> Filmes/<Canal>.
     * [mimeType] nulo/vazio = padrão de sempre (audio/mpeg ou
     * video/mp4); o áudio original (47) passa o mime real
     * (audio/mp4 do .m4a, audio/ogg do .opus). Título/artista/álbum
     * vão no MediaStore para o original aparecer certo na biblioteca
     * mesmo sem tag embutida.
     * Retorna uma descricao amigavel do destino.
     */
    fun saveToLibrary(
        context: Context,
        tempFile: File,
        displayName: String,
        isAudio: Boolean,
        title: String,
        channelName: String,
        durationMs: Long,
        mimeType: String? = null
    ): String {
        val folderName = safeFolderName(channelName)
        val effectiveMime = mimeType?.takeIf { it.isNotBlank() }
            ?: if (isAudio) "audio/mpeg" else "video/mp4"
        return if (Build.VERSION.SDK_INT >= 29) {
            saveViaMediaStore(
                context, tempFile, displayName, isAudio, title, channelName,
                folderName, durationMs, effectiveMime
            )
        } else {
            saveLegacy(context, tempFile, displayName, isAudio, folderName, effectiveMime)
        }
    }

    /** Nome de pasta seguro a partir do nome do canal. */
    fun safeFolderName(channelName: String): String =
        channelFolderName(channelName)

    private fun saveViaMediaStore(
        context: Context,
        tempFile: File,
        displayName: String,
        isAudio: Boolean,
        title: String,
        channelName: String,
        folderName: String,
        durationMs: Long,
        mimeType: String
    ): String {
        val folder = if (isAudio) "Music/$folderName" else "Movies/$folderName"
        val collection: Uri = if (isAudio) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
            put(MediaStore.MediaColumns.TITLE, cleanTitle(title, channelName))
            if (isAudio) {
                put(MediaStore.Audio.Media.ARTIST, channelName)
                put(MediaStore.Audio.Media.ALBUM, channelName)
                // .opus/.m4a original também é música da biblioteca
                // (a listagem filtra IS_MUSIC != 0).
                put(MediaStore.Audio.Media.IS_MUSIC, 1)
                if (durationMs > 0) put(MediaStore.Audio.Media.DURATION, durationMs)
            } else if (durationMs > 0) {
                put(MediaStore.Video.Media.DURATION, durationMs)
            }
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(collection, values)
            ?: throw DownloadException("Não consegui salvar na biblioteca do celular.", retryable = false)
        try {
            resolver.openOutputStream(uri)?.use { out ->
                tempFile.inputStream().use { input -> input.copyTo(out, 128 * 1024) }
            } ?: throw DownloadException("Não consegui salvar na biblioteca do celular.", retryable = false)
            values.clear()
            values.put(MediaStore.MediaColumns.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } catch (e: Exception) {
            try { resolver.delete(uri, null, null) } catch (ignored: Exception) { }
            if (e is DownloadException) throw e
            if (isNoSpaceFailure(e, tempFile)) {
                throw noSpaceException("salvar na biblioteca")
            }
            throw DownloadException("Não consegui salvar na biblioteca do celular.", retryable = false)
        }
        return if (isAudio) "Música/$folderName" else "Filmes/$folderName"
    }

    private fun saveLegacy(
        context: Context,
        tempFile: File,
        displayName: String,
        isAudio: Boolean,
        folderName: String,
        mimeType: String
    ): String {
        val base = Environment.getExternalStoragePublicDirectory(
            if (isAudio) Environment.DIRECTORY_MUSIC else Environment.DIRECTORY_MOVIES
        )
        val dir = File(base, folderName)
        if (!dir.exists()) dir.mkdirs()
        var dest = File(dir, displayName)
        var counter = 1
        while (dest.exists()) {
            val dot = displayName.lastIndexOf('.')
            val name = if (dot > 0) displayName.substring(0, dot) else displayName
            val ext = if (dot > 0) displayName.substring(dot) else ""
            dest = File(dir, "$name ($counter)$ext")
            counter++
        }
        try {
            tempFile.inputStream().use { input ->
                FileOutputStream(dest).use { out ->
                    input.copyTo(out, 128 * 1024)
                }
            }
        } catch (e: IOException) {
            if (isNoSpaceFailure(e, dest)) {
                throw noSpaceException("salvar na biblioteca")
            }
            throw DownloadException(
                "Não consegui salvar na biblioteca do celular.",
                retryable = false
            )
        }
        MediaScannerConnection.scanFile(
            context, arrayOf(dest.absolutePath),
            arrayOf(mimeType), null
        )
        return if (isAudio) "Música/$folderName" else "Filmes/$folderName"
    }
}

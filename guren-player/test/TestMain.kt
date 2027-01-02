package com.sol.player

import java.io.File
import org.json.JSONObject
import com.sol.player.potoken.parseChallengeData
import com.sol.player.potoken.parseIntegrityTokenData
import com.sol.player.potoken.stringToU8
import com.sol.player.potoken.u8ToBase64
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.DateWrapper
import org.schabi.newpipe.extractor.services.youtube.ItagItem
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.VideoStream

private var falhas = 0

fun check(name: String, actual: Any?, expected: Any?) {
    if (actual != expected) {
        println("FAIL $name: esperado=<$expected> obtido=<$actual>")
        falhas++
        return
    }
    println("OK   $name -> $actual")
}


fun tests294() {
    // ---- 2.9.4 instalação realmente automática ----
    fun decision(
        api: Int = 34, target: Int = 34, perm: Boolean = true,
        playing: Boolean = false, downloading: Boolean = false,
        installed: Int = 56, pending: Int = 57,
        postponed: Int = 0, manual: Boolean = false
    ) = AutoUpdatePolicy.installDecision(
        deviceApi = api, targetSdk = target,
        canRequestInstalls = perm, playing = playing,
        mediaDownloading = downloading, installedCode = installed,
        pendingCode = pending, postponedCode = postponed,
        manual = manual
    )
    check("2.9.4 android12+ ocioso instala silencioso",
        decision(), AutoUpdatePolicy.InstallDecision.SILENT)
    check("2.9.4 android15 target34 silencioso",
        decision(api = 35), AutoUpdatePolicy.InstallDecision.SILENT)
    check("2.9.4 android16 target34 silencioso",
        decision(api = 36), AutoUpdatePolicy.InstallDecision.SILENT)
    check("2.9.4 android17 target34 pede confirmacao",
        decision(api = 37), AutoUpdatePolicy.InstallDecision.CONFIRM)
    check("2.9.4 android17 target35 silencioso",
        decision(api = 37, target = 35),
        AutoUpdatePolicy.InstallDecision.SILENT)
    check("2.9.4 android11 pede confirmacao",
        decision(api = 30), AutoUpdatePolicy.InstallDecision.CONFIRM)
    check("2.9.4 sem permissao nao instala",
        decision(perm = false),
        AutoUpdatePolicy.InstallDecision.NEED_PERMISSION)
    check("2.9.4 tocando adia automatico",
        decision(playing = true),
        AutoUpdatePolicy.InstallDecision.DEFER_PLAYING)
    check("2.9.4 baixando adia automatico",
        decision(downloading = true),
        AutoUpdatePolicy.InstallDecision.DEFER_DOWNLOADING)
    check("2.9.4 adiada nao instala sozinha",
        decision(postponed = 57),
        AutoUpdatePolicy.InstallDecision.POSTPONED)
    check("2.9.4 mais nova que adiada instala",
        decision(pending = 58, postponed = 57),
        AutoUpdatePolicy.InstallDecision.SILENT)
    check("2.9.4 manual tocando nao adia",
        decision(playing = true, manual = true),
        AutoUpdatePolicy.InstallDecision.SILENT)
    check("2.9.4 manual ignora adiada",
        decision(postponed = 57, manual = true),
        AutoUpdatePolicy.InstallDecision.SILENT)
    check("2.9.4 manual sem permissao pede permissao",
        decision(perm = false, manual = true),
        AutoUpdatePolicy.InstallDecision.NEED_PERMISSION)
    check("2.9.4 ja instalado nao reinstala",
        decision(pending = 56),
        AutoUpdatePolicy.InstallDecision.UP_TO_DATE)
    check("2.9.4 piso target por android",
        listOf(30, 31, 35, 36, 37).map {
            AutoUpdatePolicy.minTargetSdkForSilent(it)
        },
        listOf(Int.MAX_VALUE, 31, 33, 34, 35))
    check("2.16 texto auto honesto sobre instalar sozinho",
        UpdateTexts.AUTO_HELP.contains("tenta instalar") &&
            UpdateTexts.AUTO_HELP.contains("Instalar assim mesmo") &&
            UpdateTexts.AUTO_HELP.contains("antes do 12") &&
            UpdateTexts.AUTO_HELP.contains("não interrompe"),
        true)
    check("2.9.4 texto atualizado",
        UpdateTexts.installedBody("2.9.4").contains("se atualizou sozinho"),
        true)
    run {
        val upd = File(
            "app/src/main/java/com/sol/player/UpdateChecker.kt"
        ).readText()
        val manifest = File(
            "app/src/main/AndroidManifest.xml"
        ).readText()
        check("2.9.4 sessao sem acao do usuario",
            upd.contains("USER_ACTION_NOT_REQUIRED") &&
                upd.contains("PackageInstaller.SessionParams") &&
                upd.contains("setAppPackageName"),
            true)
        check("2.9.4 permissao silenciosa no manifesto",
            manifest.contains(
                "UPDATE_PACKAGES_WITHOUT_USER_ACTION"
            ) && manifest.contains("UpdateInstallReceiver") &&
                manifest.contains("android:exported=\"false\""),
            true)
        check("2.9.4 confirmacao pendente tratada",
            upd.contains("STATUS_PENDING_USER_ACTION") &&
                upd.contains("Intent.EXTRA_INTENT"),
            true)
        check("2.9.4 falha cai para instalador manual",
            upd.contains("onInstallFailure") &&
                upd.contains("updateInstallFailed") &&
                upd.contains("openInstaller(activity, file)"),
            true)
        check("2.9.4 aviso depois de atualizar",
            upd.contains("announceInstalledIfNeeded") &&
                upd.contains("updateInstalled"),
            true)
        check("2.9.4 ocioso retoma ao pausar e fila vazia",
            upd.contains("ensurePlayerListener") &&
                upd.contains("ensureQueueListener"),
            true)
    }
}

fun tests293() {
    // ---- 2.9.3 imersivo sem capa esticada + mais animações ----
    val pal = CoverPaletteOps.fromPixels(
        IntArray(100) { if (it < 70) 0xFFC62828.toInt() else 0xFF1565C0.toInt() }
    )!!
    val grad = CoverPaletteOps.gradientColors(pal)
    check("2.9.3 degradê da paleta tem 3 paradas", grad.size, 3)
    check("2.9.3 degradê escurece para baixo (legível)",
        ColorMath.luminance(grad[0]) >= ColorMath.luminance(grad[1]) &&
            ColorMath.luminance(grad[1]) >= ColorMath.luminance(grad[2]) &&
            ColorMath.luminance(grad[0]) < 0.25f, true)
    check("2.9.3 degradê mantém tom da capa",
        grad[1] == pal.dark, true)
    check("2.9.3 rótulo imersivo cores da capa",
        Appearance.PLAYER_LABELS[0], "Imersivo (cores da capa)")
    run {
        val player = File(
            "app/src/main/java/com/sol/player/PlayerActivity.kt"
        ).readText()
        val preview = File(
            "app/src/main/java/com/sol/player/AppearanceUi.kt"
        ).readText()
        val anim = File(
            "app/src/main/java/com/sol/player/Anim.kt"
        ).readText()
        check("2.9.3 sem capa esticada no fundo do player",
            !player.contains("Gravity.FILL") &&
                player.contains("gradientColors"), true)
        check("2.9.3 prévia sem capa esticada",
            !preview.contains("Gravity.FILL") &&
                preview.contains("gradientColors"), true)
        check("2.9.3 animações novas existem",
            anim.contains("fun coverSwap") &&
                anim.contains("fun playScale") &&
                anim.contains("fun pulse") &&
                anim.contains("fun staggerChildren"), true)
        check("2.9.3 animações respeitam interruptor",
            anim.contains("shouldAnimate"), true)
    }
    // ---- 2.9.3 Cor musical ----
    check("2.9.3 musical ligada usa cor da capa",
        AppColors.effectiveAccent(
            Appearance.COLOR_MUSICAL, 0xFFFF0000.toInt(),
            0xFF00FF00.toInt()
        ), 0xFF00FF00.toInt())
    check("2.9.3 musical sem musica/capa volta a cor dele",
        AppColors.effectiveAccent(
            Appearance.COLOR_MUSICAL, 0xFFFF0000.toInt(), null
        ), 0xFFFF0000.toInt())
    check("2.9.3 cor fixa ignora paleta",
        AppColors.effectiveAccent(
            Appearance.COLOR_RED, 0xFFFF0000.toInt(),
            0xFF00FF00.toInt()
        ), 0xFFFF0000.toInt())
    check("2.9.3 musical e opcao de cor valida",
        Appearance(colorMode = Appearance.COLOR_MUSICAL)
            .normalized().colorMode,
        Appearance.COLOR_MUSICAL)
    check("2.9.3 musical na lista de cores",
        AppColors.OPTIONS.any {
            it.id == Appearance.COLOR_MUSICAL &&
                it.label.contains("Cor musical")
        }, true)
    check("2.9.3 padrao continua vermelho sem musical",
        Appearance().colorMode, Appearance.COLOR_RED)
    run {
        val dl = fonteDeDownloadActivity()
        check("2.9.3 fonte cartoes com icone",
            dl.contains("R.drawable.ic_youtube") &&
                dl.contains("R.drawable.ic_playlist") &&
                dl.contains("dp(54)"), true)
        check("2.9.3 titulo painel por modo",
            dl.contains("Filtros · YouTube") &&
                dl.contains("Filtros · Meus canais"), true)
        check("2.9.3 chips quebram de linha",
            dl.contains("FlowLayout(this)"), true)
        check("2.9.3 shorts e historico separados",
            dl.contains("ytSectionLabel(\"Shorts\")") &&
                dl.contains("ytSectionLabel(\"Buscas recentes\")") &&
                !dl.contains("Buscas recentes e Shorts"), true)
        check("2.9.3 limpar historico visivel",
            dl.contains("Limpar histórico"), true)
    }
}

fun tests292() {
    // ---- 2.9.2 aviso de atualização fora do Wi-Fi ----
    // Amigo na 2.7.1 (51), publicada 55: registra aviso.
    check("2.9.2 amigo 2.7.1 recebe aviso da nova",
        AutoUpdatePolicy.shouldRecordNotice(
            installedCode = 51, publishedCode = 55,
            postponedCode = 0, alreadyNotifiedCode = 0
        ), true)
    check("2.9.2 aviso uma vez por versao",
        AutoUpdatePolicy.shouldRecordNotice(
            installedCode = 51, publishedCode = 55,
            postponedCode = 0, alreadyNotifiedCode = 55
        ), false)
    check("2.9.2 versao mais nova que adiada avisa",
        AutoUpdatePolicy.shouldRecordNotice(
            installedCode = 51, publishedCode = 55,
            postponedCode = 52, alreadyNotifiedCode = 52
        ), true)
    check("2.9.2 adiada nao insiste",
        AutoUpdatePolicy.shouldRecordNotice(
            installedCode = 51, publishedCode = 52,
            postponedCode = 52, alreadyNotifiedCode = 0
        ), false)
    check("2.9.2 ja instalado nao avisa",
        AutoUpdatePolicy.shouldRecordNotice(
            installedCode = 55, publishedCode = 55,
            postponedCode = 0, alreadyNotifiedCode = 0
        ), false)
    // Upgrade 1.11.3 -> 2.7.1: prefs antigas sem as chaves novas
    // valem 0 (postponed/notified), entao o aviso registra.
    check("2.9.2 upgrade sem prefs novas avisa",
        AutoUpdatePolicy.shouldRecordNotice(
            installedCode = 51, publishedCode = 54,
            postponedCode = 0, alreadyNotifiedCode = 0
        ), true)
    check("2.9.2 falha nao queima intervalo",
        AutoUpdatePolicy.failureRetryDue(1_000L, 2_000L, false) to
            AutoUpdatePolicy.failureRetryDue(
                1_000L,
                1_000L + AutoUpdatePolicy.FAILURE_RETRY_MS,
                false
            ) to
            AutoUpdatePolicy.failureRetryDue(1_000L, 2_000L, true),
        (false to true) to true)
    run {
        val upd = File(
            "app/src/main/java/com/sol/player/UpdateChecker.kt"
        ).readText()
        val notif = File(
            "app/src/main/java/com/sol/player/Notifications.kt"
        ).readText()
        check("2.9.2 sem wifi consulta e avisa",
            upd.contains("noticeAvailable(app, info)") &&
                upd.contains("fetchLatest(app, wifiOnly = false)"),
            true)
        check("2.9.2 job em qualquer rede",
            upd.contains("NETWORK_TYPE_ANY") &&
                !upd.contains("NETWORK_TYPE_UNMETERED"), true)
        check("2.9.2 central guarda aviso disponivel",
            notif.contains("UPDATE_AVAILABLE") &&
                notif.contains("fun updateAvailable"), true)
        check("2.9.2 falha nao marca checado",
            upd.contains("KEY_LAST_FAILED"), true)
    }
}

fun tests291() {
    // ---- 2.9.1 paleta da capa ----
    run {
        // Capa vermelha com detalhe azul: dominante avermelhada,
        // fundo escuro legivel, destaque visivel.
        val pixels = IntArray(100) { i ->
            if (i < 80) 0xFFC81E1E.toInt() else 0xFF1E5AC8.toInt()
        }
        val pal = CoverPaletteOps.fromPixels(pixels)
        check("2.9.1 paleta existe", pal != null, true)
        check("2.9.1 dominante avermelhada",
            ((pal!!.dominant shr 16) and 0xFF) >
                ((pal.dominant) and 0xFF), true)
        check("2.9.1 fundo escuro legivel",
            ColorMath.luminance(pal.dark) <= 0.11f, true)
        check("2.9.1 superficie escura legivel",
            ColorMath.luminance(pal.surface) <= 0.17f, true)
        check("2.9.1 destaque visivel no escuro",
            ColorMath.luminance(pal.accent) >= 0.30f, true)
        check("2.9.1 destaque nao estoura",
            ColorMath.luminance(pal.accent) <= 0.80f, true)
    }
    run {
        // Capa quase preta: fundo continua escuro, destaque sobe.
        val pal = CoverPaletteOps.fromPixels(
            IntArray(64) { 0xFF101418.toInt() })!!
        check("2.9.1 capa escura fundo escuro",
            ColorMath.luminance(pal.dark) <= 0.11f, true)
        check("2.9.1 capa escura destaque visivel",
            ColorMath.luminance(pal.accent) >= 0.30f, true)
    }
    run {
        // Capa branca/clara: fundo escurece, texto claro legivel.
        val pal = CoverPaletteOps.fromPixels(
            IntArray(64) { 0xFFF2E8D8.toInt() })!!
        check("2.9.1 capa clara fundo escurecido",
            ColorMath.luminance(pal.dark) <= 0.11f, true)
    }
    check("2.9.1 sem pixel opaco sem paleta",
        CoverPaletteOps.fromPixels(IntArray(16) { 0 }), null)
    run {
        val a = CoverPaletteOps.paletteFrom(
            0xFFC81E1E.toInt(), 0xFFFF5040.toInt())
        val b = CoverPaletteOps.paletteFrom(
            0xFF1E5AC8.toInt(), 0xFF40A0FF.toInt())
        val mid = CoverPaletteOps.blend(a, b, 0.5f)
        check("2.9.1 transicao mistura paletas",
            mid.dominant != a.dominant && mid.dominant != b.dominant,
            true)
        check("2.9.1 blend extremos",
            CoverPaletteOps.blend(a, b, 0f).dominant, a.dominant)
    }
    check("2.9.1 saturacao cor viva",
        CoverPaletteOps.saturation(0xFFFF0000.toInt()) > 0.9f, true)
    check("2.9.1 saturacao cinza",
        CoverPaletteOps.saturation(0xFF808080.toInt()) < 0.05f, true)

    // ---- 2.9.1 regra/colecao compactos ----
    run {
        val main = fonteDeMainActivity()
        check("2.9.1 sem botoes O que e regra/colecao grandes",
            !main.contains("labeledButton"), true)
        check("2.10.0 ajuda regra/colecao num ? so",
            main.contains("HelpUi.button(this, \"playlists_inteligentes\")"), true)
        check("2.9.1 playlists dele primeiro",
            main.contains("manualGroups + cleanAuto"), true)
        val adapter = File(
            "app/src/main/java/com/sol/player/GroupAdapter.kt"
        ).readText()
        check("2.9.1 cartao regra/colecao compacto",
            adapter.contains("if (compact) 52 else 72") &&
                adapter.contains("if (compact) 72 else 96"), true)
    }

    // ---- 2.9.1 capas ----
    run {
        val adapter = File(
            "app/src/main/java/com/sol/player/SongAdapter.kt"
        ).readText()
        check("2.9.1 capa da grade em resolucao maior",
            adapter.contains("if (gridMode) 480 else 200"), true)
        val stream = File(
            "app/src/main/java/com/sol/player/StreamPlayer.kt"
        ).readText()
        check("2.9.1 nota do streaming nao estica",
            stream.contains("ScaleType.CENTER") &&
                stream.contains("setPadding(pad, pad, pad, pad)"), true)
        val loader = File(
            "app/src/main/java/com/sol/player/AlbumArtLoader.kt"
        ).readText()
        check("2.9.1 cache de capa por musica",
            loader.contains("coverCacheKey") &&
                loader.contains("putIfAbsent"), true)
        val player = File(
            "app/src/main/java/com/sol/player/PlayerActivity.kt"
        ).readText()
        check("2.9.1 imersivo usa paleta da capa",
            player.contains("CoverPaletteLoader.extractAsync") &&
                player.contains("gradientColors"), true)
        check("2.9.1 mini player usa paleta da capa",
            main291ContainsPalette(), true)
    }
}

fun main291ContainsPalette(): Boolean {
    val main = fonteDeMainActivity()
    return main.contains("applyMiniPaletteColors") &&
        main.contains("miniDisplayedPalette")
}

fun tests290() {
// ---- 2.9.0 contornos como opcao ----
check("2.9.0 contornos desligados por padrao",
    Appearance().outlines, false)
check("2.9.0 contornos sobrevivem a normalizacao",
    Appearance(outlines = true).normalized().outlines, true)
run {
    val snap = ThemeSnapshot(
        appearance = Appearance(outlines = true))
    val round = AppThemes.snapshotFromJson(
        AppThemes.snapshotToJson(snap))
    check("2.9.0 tema guarda contornos",
        round?.appearance?.outlines, true)
    val old = AppThemes.snapshotFromJson(
        org.json.JSONObject(
            AppThemes.snapshotToJson(snap).toString())
            .apply { remove("outlines") })
    check("2.9.0 tema antigo sem campo = sem contornos",
        old?.appearance?.outlines, false)
    val backup = Backup.parseJson(Backup.buildJson(
        Backup.Data(emptyList(), emptyMap(), emptySet(),
            Backup.Settings(outlines = true))))
    check("2.9.0 backup guarda contornos",
        backup?.settings?.outlines, true)
    val oldBackup = Backup.parseJson(
        "{\"settings\":{\"theme_id\":\"ambar\"}}")
    check("2.9.0 backup antigo nao reseta contornos",
        oldBackup?.settings?.outlines, null)
}

// ---- 2.9.0 ordem das secoes + olho da previa ----
check("2.9.0 Baixar por ultimo antes do Pronto",
    AppearanceUi.SECTION_ORDER.takeLast(2),
    listOf("Área Baixar", "Pronto"))
run {
    val ui = File(
        "app/src/main/java/com/sol/player/AppearanceUi.kt"
    ).readText()
    check("2.9.0 secao Baixar depois de Restaurar no codigo",
        ui.indexOf("section(\"Restaurar\")") in
            0 until ui.indexOf("section(\"Área Baixar\")") &&
            ui.indexOf("section(\"Área Baixar\")") <
            ui.indexOf("primaryButton(activity, \"Pronto\")"),
        true)
    check("2.9.0 olho mostra e esconde previa",
        ui.contains("R.drawable.ic_eye") &&
            ui.contains("R.drawable.ic_eye_off") &&
            ui.contains("setPreviewVisible") &&
            ui.contains("previewVisible"), true)
    check("2.9.0 interruptor contornos na personalizacao",
        ui.contains("\"Contornos coloridos\"") &&
            ui.contains("copy(outlines = checked)"), true)
}

// ---- 2.9.0 animacoes respeitam interruptor e sistema ----
check("2.9.0 animacao ligada com escala normal",
    Anim.shouldAnimate(true, 1f), true)
check("2.9.0 animacao desligada no app",
    Anim.shouldAnimate(false, 1f), false)
check("2.9.0 animacao desligada no sistema",
    Anim.shouldAnimate(true, 0f), false)

// ---- 2.9.0 sem duplicacao ----
run {
    fun s(id: Long, title: String, artist: String,
          album: String = "A", albumId: Long = 1,
          dur: Long = 200_000, path: String = "/m/$id.mp3") =
        Song(id, title, artist, album, albumId, dur,
            "u$id", path, "/m")
    check("2.9.0 dedupe por id",
        LibraryOps.dedupeSongs(listOf(
            s(1, "X", "BLXCK"), s(1, "X", "BLXCK"),
            s(2, "Y", "BLXCK"))).map { it.id },
        listOf(1L, 2L))
    check("2.14 dedupe caminho sensivel a caixa mantem os dois",
        LibraryOps.dedupeSongs(listOf(
            s(1, "X", "BLXCK", path = "/m/a.mp3"),
            s(2, "X", "BLXCK", path = "/M/A.MP3"))).size, 2)
    check("2.14 dedupe caminho identico remove copia",
        LibraryOps.dedupeSongs(listOf(
            s(1, "X", "BLXCK", path = "/m/a.mp3"),
            s(2, "X", "BLXCK", path = "/m/a.mp3"))).size, 1)
    val artists = LibraryOps.groupByName(listOf(
        s(1, "X", "BLXCK"), s(2, "Y", " blxck "),
        s(3, "Z", "<unknown>"), s(4, "W", "Artista desconhecido"),
        s(5, "V", "Enygma")
    ), "Artista desconhecido") { it.artist }
    check("2.9.0 artista normalizado um grupo",
        artists.size, 3)
    check("2.9.0 artista desconhecido junto",
        artists.firstOrNull {
            it.name == "Artista desconhecido"
        }?.count, 2)
    check("2.9.0 ids playlist sem repetir",
        LibraryOps.dedupeIds(listOf(1L, 2L, 1L, 3L, 2L)),
        listOf(1L, 2L, 3L))
    val mosaic = LibraryOps.mosaicSongs(listOf(
        s(1, "X", "BLXCK", albumId = 9),
        s(2, "X", "BLXCK", albumId = 9),
        s(3, "Y", "BLXCK", albumId = 9),
        s(4, "Z", "BLXCK", albumId = 10),
        s(5, "W", "BLXCK", albumId = 11),
        s(6, "V", "BLXCK", albumId = 12)
    ))
    check("2.9.0 mosaico capas distintas ate 4",
        mosaic.map { it.id }, listOf(1L, 3L, 4L, 5L))
    check("2.9.0 duplicadas titulo artista duracao 3s",
        DuplicateFinder.findGroups(listOf(
            s(1, "Agente do Caos", "BLXCK", dur = 288_000),
            s(2, "Agente do Caos (1)", "blxck", dur = 290_500),
            s(3, "Agente do Caos", "Outro", dur = 288_500)
        )).map { g -> g.map { it.id } },
        listOf(listOf(1L, 2L)))
}

}

fun main() {
    // extractVideoId
    check("youtu.be", extractVideoId("https://youtu.be/566t18zsoC8?is=abc"), "566t18zsoC8")
    check("watch", extractVideoId("https://www.youtube.com/watch?v=566t18zsoC8&t=10"), "566t18zsoC8")
    check("shorts", extractVideoId("https://youtube.com/shorts/Cu14hkMkE1Y?feature=share"), "Cu14hkMkE1Y")
    check("live", extractVideoId("https://www.youtube.com/live/566t18zsoC8"), "566t18zsoC8")
    check("embed", extractVideoId("https://www.youtube.com/embed/566t18zsoC8"), "566t18zsoC8")
    check("id puro", extractVideoId("566t18zsoC8"), "566t18zsoC8")
    check("lixo", extractVideoId("https://example.com/foo"), null)
    check("vazio", extractVideoId("  "), null)

    // cleanTitle com titulos reais do canal
    check("geek", cleanTitle("Geek Aleatório(Animes) UNIONZ GEEK MUSIC | Rap geek Angolano"),
        "Geek Aleatório (Animes)")
    check("ayanokoji", cleanTitle("Ayanokoji | Sala White (Classroom of the Elite) UNIONZ GEEK MUSIC"),
        "Ayanokoji")
    check("bachira", cleanTitle("🎶Bachira e Lavinho(Blue Lock)| Unionz Geek Rap geek angolano"),
        "Bachira e Lavinho (Blue Lock)")
    check("loki", cleanTitle("LOKI, HUGO & CHARLES — GERAÇÃO DIVINA (Blue Lock) | RAP GEEK | UNIONZ GEEK"),
        "LOKI, HUGO & CHARLES — GERAÇÃO DIVINA (Blue Lock)")
    check("short hashtag", cleanTitle("teve até referência a overflow 😯 #anime"),
        "teve até referência a overflow 😯")
    check("akatsuki", cleanTitle("Rap da Akatsuki |somos a Akatsuki (Naruto)Unionz Geek prod Justin music"),
        "Rap da Akatsuki")

    // safeFileName
    check("arquivo", safeFileName("Geek Aleatório(Animes) UNIONZ GEEK MUSIC | Rap", "mp3"),
        "Geek Aleatório (Animes).mp3")
    check("arquivo invalido", safeFileName("a/b:c*d?e", "mp4"), "a-b-c-d-e.mp4")

    // formatadores
    check("duracao", formatDuration(270), "4:30")
    check("duracao h", formatDuration(3725), "1:02:05")
    check("views", formatViews(73), "73 visualizações")
    check("views mil", formatViews(1200), "1,2 mil visualizações")

    // ID3v2.4: estrutura, synchsafe, frames e APIC
    val fakeJpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
    val tag = Id3.buildTag("Geek Aleatório (Animes)", "UNIONZ GEEK",
        "Geek Aleatório (Animes)", "Rap Geek", "2026", fakeJpeg)
    check("id3 header", String(tag.copyOfRange(0, 3), Charsets.ISO_8859_1), "ID3")
    check("id3 versao", tag[3].toInt(), 4)
    val declaredSize = ((tag[6].toInt() and 0x7F) shl 21) or ((tag[7].toInt() and 0x7F) shl 14) or
        ((tag[8].toInt() and 0x7F) shl 7) or (tag[9].toInt() and 0x7F)
    check("id3 tamanho synchsafe", declaredSize, tag.size - 10)
    val tagText = String(tag, Charsets.ISO_8859_1)
    for (frame in listOf("TIT2", "TPE1", "TALB", "TCON", "TDRC", "TYER", "APIC")) {
        check("frame $frame", tagText.contains(frame), true)
    }
    check("titulo utf8 presente",
        String(tag, Charsets.UTF_8).contains("Geek Aleatório (Animes)"), true)
    check("mime apic", tagText.contains("image/jpeg"), true)
    // grava amostra para inspecao externa (ffprobe)
    File("/tmp/id3-test.mp3").writeBytes(tag + ByteArray(4096))
    // parseChannelInput: @, URL de canal, ID, link de video, texto solto
    check("handle solto", parseChannelInput("@unionzgeekmusic"),
        ChannelInput.ByHandle("@unionzgeekmusic"))
    check("handle sem @", parseChannelInput("unionzgeekmusic"),
        ChannelInput.ByHandle("@unionzgeekmusic"))
    check("url handle", parseChannelInput("https://www.youtube.com/@meucanal.dark"),
        ChannelInput.ByHandle("@meucanal.dark"))
    check("url canal id", parseChannelInput(
        "https://www.youtube.com/channel/UCxAi52V_kJCub3wGJr0FgYQ"),
        ChannelInput.ByChannelId("UCxAi52V_kJCub3wGJr0FgYQ"))
    check("id puro canal", parseChannelInput("UCxAi52V_kJCub3wGJr0FgYQ"),
        ChannelInput.ByChannelId("UCxAi52V_kJCub3wGJr0FgYQ"))
    check("link video vira canal", parseChannelInput("https://youtu.be/566t18zsoC8"),
        ChannelInput.ByVideo("566t18zsoC8"))
    check("url /c/", parseChannelInput("https://www.youtube.com/c/MeuCanal"),
        ChannelInput.ByUrl("https://www.youtube.com/c/MeuCanal"))
    check("lixo canal", parseChannelInput("  "), null)

    // parseChannelPage com HTML mock (sem rede)
    val mockHtml = """
        <html><head><meta property="og:title" content="UNIONZ GEEK"></head>
        <script>var ytInitialData = {"channelMetadataRenderer":{
        "title":"UNIONZ GEEK","description":"Aqui só a muito diversão",
        "rssUrl":"https://www.youtube.com/feeds/videos.xml?channel_id=UCxAi52V_kJCub3wGJr0FgYQ",
        "externalId":"UCxAi52V_kJCub3wGJr0FgYQ",
        "vanityChannelUrl":"http://www.youtube.com/@unionzgeekmusic",
        "avatar":{"thumbnails":[{"url":"https://yt3.googleusercontent.com/abc=s900"}]}
        }};</script></html>
    """.trimIndent()
    val parsed = YouTubeClient.parseChannelPage(mockHtml)
    check("pagina canal id", parsed?.id, "UCxAi52V_kJCub3wGJr0FgYQ")
    check("pagina canal nome", parsed?.name, "UNIONZ GEEK")
    check("pagina canal handle", parsed?.handle, "@unionzgeekmusic")
    check("pagina canal avatar", parsed?.avatarUrl,
        "https://yt3.googleusercontent.com/abc=s900")

    // cleanTitle com nome de canal generico
    check("titulo canal generico",
        cleanTitle("Historia Dark Ep 1 | Meu Canal Dark", "Meu Canal Dark"),
        "Historia Dark Ep 1")
    check("titulo sufixo canal",
        cleanTitle("Historia Dark - Meu Canal Dark", "Meu Canal Dark"),
        "Historia Dark")


    // --- 1.3.1: rotacao de clientes anti-403 (sem rede, so constantes/logica)
    check("clientes ordem", YouTubeClient.CLIENTS.map { it.name },
        listOf("VISIONOS", "TVHTML5", "ANDROID_MUSIC", "ANDROID_VR", "IOS", "ANDROID"))
    check("clientes ids", YouTubeClient.CLIENTS.map { it.clientId },
        listOf(101, 7, 21, 28, 5, 3))
    check("clientes versoes", YouTubeClient.CLIENTS.map { it.version },
        listOf("1.04", "5.20260707", "8.39.42", "1.65.10", "21.26.4", "21.26.364"))
    check("visionos ua nativo", YouTubeClient.CLIENTS[0].userAgent,
        "com.google.visionos.youtube/1.04(RealityDevice17,1; U; " +
            "CPU visionOS 26_6_0 like Mac OS X; BR)")
    check("visionos osVersion", YouTubeClient.CLIENTS[0].extras["osVersion"],
        "26.6.0.23O770")
    val vision = YouTubeClient.CLIENTS[0]
    check("visionos sem key", vision.apiKey, null)
    check("visionos url sem key", YouTubeClient.playerUrl(vision).contains("key="), false)
    check("android_music com key",
        YouTubeClient.playerUrl(YouTubeClient.CLIENTS[2]).contains("key=AIza"), true)
    val vctx = YouTubeClient.clientContextMap(vision)
    check("visionos ctx nome", vctx["clientName"], "VISIONOS")
    check("visionos ctx modelo", vctx["deviceModel"], "RealityDevice17,1")
    check("visionos ctx os", vctx["osName"], "visionOS")
    check("visionos ctx ua", vctx["userAgent"], vision.userAgent)
    check("visionos ctx hl/gl", listOf(vctx["hl"], vctx["gl"]), listOf("pt-BR", "BR"))
    val tvctx = YouTubeClient.clientContextMap(YouTubeClient.CLIENTS[1])
    check("tv ctx ua", tvctx["userAgent"], YouTubeClient.CLIENTS[1].userAgent)
    check("tv ctx modelo", tvctx["deviceModel"], "UKS9800")
    check("vr versao teto", YouTubeClient.CLIENTS[3].version, "1.65.10")
    check("headers visionos", YouTubeClient.playerHeaders(vision)["X-YouTube-Client-Name"], "101")
    check("headers origin", YouTubeClient.playerHeaders(vision)["Origin"],
        "https://www.youtube.com")
    check("rotacao de 0", YouTubeClient.rotationOrder(0), listOf(1, 2, 3, 4, 5))
    check("rotacao de 4", YouTubeClient.rotationOrder(4), listOf(5, 0, 1, 2, 3))
    check("probe offset grande", YouTubeClient.probeOffset(5_000_000L), 1024L * 1024L)
    check("probe offset pequeno", YouTubeClient.probeOffset(500_000L), 499_999L)
    check("probe offset desconhecido", YouTubeClient.probeOffset(0L), 1024L * 1024L)
    check("probe 206 passa", YouTubeClient.probePassed(206, 5_000_000L), true)
    check("probe 403 barra", YouTubeClient.probePassed(403, 5_000_000L), false)
    check("probe 416 total desconhecido", YouTubeClient.probePassed(416, 0L), true)
    check("probe 416 total conhecido", YouTubeClient.probePassed(416, 5_000_000L), false)
    check("probe sem conexao barra", YouTubeClient.probePassed(-1, 5_000_000L), false)


    // --- 1.3.2: diagnostico agregado (puro)
    check("motivo bot", shortFailureReason(
        "O YouTube não liberou esse vídeo agora (Faça login para confirmar que você não é um bot)."),
        "bot check")
    check("motivo 403", shortFailureReason("O servidor recusou o download (erro 403).", 403), "403")
    check("motivo sem formatos", shortFailureReason(
        "Nenhum formato de download disponível para esse vídeo agora."), "sem formatos")
    check("motivo sem conexao", shortFailureReason(
        "Sem conexão com o YouTube. Confira sua internet e tente de novo."), "sem conexão")
    check("resumo tentativas", summarizeAttemptFailures(listOf(
        AttemptFailure("Extrator", "bot check"),
        AttemptFailure("VISIONOS", "bot check"),
        AttemptFailure("ANDROID_MUSIC", "403"),
        AttemptFailure("TVHTML5", "sem formatos")
    )), "Não consegui baixar. Extrator: bot check • VISIONOS: bot check • " +
        "ANDROID_MUSIC: 403 • TVHTML5: sem formatos. " +
        "Tente de novo em alguns minutos ou troque de rede (Wi-Fi/dados).")
    check("resumo vazio", summarizeAttemptFailures(emptyList()),
        "Não consegui baixar. Tente de novo.")

    // --- 1.3.2: sessao visitorData/cookies (puro, fixtures)
    check("visitorData regex", YouTubeClient.parseVisitorData(
        """{"responseContext":{"visitorData":"CgtVISITOR1234567890%3D%3D","serviceTrackingParams":[]}}"""),
        "CgtVISITOR1234567890%3D%3D")
    val swFixture = ")]}'\n" +
        """[["yt.lemmings.startup","x",[[[null,null,null,null,null,null,null,null,null,null,null,null,null,"CgtSWJSDATA123456%3D%3D"]]]]]"""
    check("visitorData sw.js_data", YouTubeClient.parseVisitorData(swFixture),
        "CgtSWJSDATA123456%3D%3D")
    check("visitorData token solto ignorado", YouTubeClient.parseVisitorData(
        """["abc","CgtTOKEN123456789012%3D%3D"]"""), null)
    check("visitorData lixo", YouTubeClient.parseVisitorData("<html>oi</html>"), null)
    val cookies = YouTubeClient.parseSetCookies(listOf(
        "VISITOR_INFO1_LIVE=abc123; Path=/; Domain=.youtube.com; Secure",
        "YSC=xyz789; Path=/; HttpOnly",
        "CONSENT=PENDING+123; Path=/",
        "quebrado"
    ))
    check("cookies parse", cookies["VISITOR_INFO1_LIVE"], "abc123")
    check("cookies ysc", cookies["YSC"], "xyz789")
    check("cookie header sem consent", YouTubeClient.buildCookieHeader(cookies),
        "VISITOR_INFO1_LIVE=abc123; YSC=xyz789")
    val ctxSessao = YouTubeClient.clientContextMap(YouTubeClient.CLIENTS[0], "CgtVD123")
    check("ctx visitorData", ctxSessao["visitorData"], "CgtVD123")
    check("ctx sem visitorData",
        YouTubeClient.clientContextMap(YouTubeClient.CLIENTS[0]).containsKey("visitorData"),
        false)
    val headersSessao = YouTubeClient.playerHeaders(
        YouTubeClient.CLIENTS[0], "CgtVD123", "")
    check("header visitor id", headersSessao["X-Goog-Visitor-Id"], "CgtVD123")
    check("header sem cookie web no visionos", headersSessao.containsKey("Cookie"), false)
    check("rotacao extrator (-1)", YouTubeClient.rotationOrder(-1),
        listOf(0, 1, 2, 3, 4, 5))

    // --- 1.3.2: UA por parametro c= da URL do googlevideo (puro)
    fun gvUrl(c: String) =
        "https://rr1---sn.googlevideo.com/videoplayback?expire=1&c=$c&itag=140"
    check("ua c=VISIONOS", NewPipeSupport.userAgentForStreamUrl(gvUrl("VISIONOS")),
        YouTubeClient.CLIENTS[0].userAgent)
    check("ua c=ANDROID", NewPipeSupport.userAgentForStreamUrl(gvUrl("ANDROID")),
        YouTubeClient.CLIENTS.first { it.name == "ANDROID" }.userAgent)
    check("ua c=IOS", NewPipeSupport.userAgentForStreamUrl(gvUrl("IOS")),
        YouTubeClient.CLIENTS.first { it.name == "IOS" }.userAgent)
    check("ua c=TVHTML5", NewPipeSupport.userAgentForStreamUrl(gvUrl("TVHTML5")),
        YouTubeClient.CLIENTS.first { it.name == "TVHTML5" }.userAgent)
    check("ua c=WEB", NewPipeSupport.userAgentForStreamUrl(gvUrl("WEB")),
        NewPipeSupport.FIREFOX_DESKTOP_UA)
    check("firefox 153", NewPipeSupport.FIREFOX_DESKTOP_UA.contains("Firefox/153.0"), true)
    check("ua c=VISIONOS nativo", NewPipeSupport.userAgentForStreamUrl(gvUrl("VISIONOS")),
        YouTubeClient.VISIONOS_UA)
    check("ua sem c", NewPipeSupport.userAgentForStreamUrl(
        "https://rr1---sn.googlevideo.com/videoplayback?itag=140"),
        YouTubeClient.CLIENTS[0].userAgent)
    check("channelId uploaderUrl", NewPipeSupport.channelIdFromUploaderUrl(
        "https://www.youtube.com/channel/UCxAi52V_kJCub3wGJr0FgYQ"),
        "UCxAi52V_kJCub3wGJr0FgYQ")
    check("channelId handle vira null", NewPipeSupport.channelIdFromUploaderUrl(
        "https://www.youtube.com/@unionzgeekmusic"), null)
    check("mime audio mp4a", NewPipeSupport.audioMimeType("mp4a.40.2"),
        "audio/mp4; codecs=\"mp4a.40.2\"")
    check("mime audio opus", NewPipeSupport.audioMimeType("opus"),
        "audio/webm; codecs=\"opus\"")
    check("mime video avc1", NewPipeSupport.videoMimeType("avc1.640028"),
        "video/mp4; codecs=\"avc1.640028\"")

    // --- 1.3.2: smoke do extractor (carrega classes, sem rede)
    NewPipeSupport.ensureInit()
    check("extractor servico youtube",
        org.schabi.newpipe.extractor.ServiceList.YouTube != null, true)
    check("potoken status plano b",
        NewPipeSupport.poTokenStatus().contains("0.27.1"), true)
    check("extractor downloader nosso",
        NewPipe.getDownloader() is SolNewPipeDownloader, true)

    // --- 1.3.2: mapeamento StreamInfo -> PlayerData (objetos reais, sem rede)
    val itag140 = ItagItem(140, ItagItem.ItagType.AUDIO, MediaFormat.M4A, "mp4a.40.2")
    itag140.contentLength = 4_500_000L
    val audio = AudioStream.Builder()
        .setId("140")
        .setContent(gvUrl("VISIONOS"), true)
        .setMediaFormat(MediaFormat.M4A)
        .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
        .setAverageBitrate(128)
        .setItagItem(itag140)
        .build()
    val itag136 = ItagItem(136, ItagItem.ItagType.VIDEO_ONLY, MediaFormat.MPEG_4, "avc1.640028")
    itag136.contentLength = 20_000_000L
    itag136.width = 1280
    itag136.height = 720
    val videoOnly = VideoStream.Builder()
        .setId("136")
        .setContent(gvUrl("VISIONOS"), true)
        .setMediaFormat(MediaFormat.MPEG_4)
        .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
        .setIsVideoOnly(true)
        .setResolution("720p")
        .setItagItem(itag136)
        .build()
    val itag18 = ItagItem(18, ItagItem.ItagType.VIDEO, MediaFormat.MPEG_4, "avc1.42001E")
    itag18.width = 640
    itag18.height = 360
    val muxed = VideoStream.Builder()
        .setId("18")
        .setContent(gvUrl("ANDROID"), true)
        .setMediaFormat(MediaFormat.MPEG_4)
        .setDeliveryMethod(DeliveryMethod.PROGRESSIVE_HTTP)
        .setIsVideoOnly(false)
        .setResolution("360p")
        .setItagItem(itag18)
        .build()
    val info = StreamInfo(
        0, "https://www.youtube.com/watch?v=566t18zsoC8",
        "https://www.youtube.com/watch?v=566t18zsoC8",
        StreamType.VIDEO_STREAM, "566t18zsoC8", "Geek Aleatório", 0
    )
    info.uploaderName = "UNIONZ GEEK"
    info.uploaderUrl = "https://www.youtube.com/channel/UCxAi52V_kJCub3wGJr0FgYQ"
    info.duration = 270
    info.viewCount = 12345
    info.uploadDate = DateWrapper.fromOffsetDateTime("2026-12-01T10:00:00Z")
    info.audioStreams = listOf(audio)
    info.videoOnlyStreams = listOf(videoOnly)
    info.videoStreams = listOf(muxed)
    info.hlsUrl = "https://manifest.googlevideo.com/api/manifest/hls_variant/x.m3u8"
    val mapped = NewPipeSupport.mapStreamInfo(info, "566t18zsoC8") { "NAO_DEVIA_CHAMAR" }
    check("map titulo", mapped.title, "Geek Aleatório")
    check("map canal", mapped.channelId, "UCxAi52V_kJCub3wGJr0FgYQ")
    check("map autor", mapped.author, "UNIONZ GEEK")
    check("map duracao", mapped.lengthSeconds, 270L)
    check("map ano", mapped.year, "2026")
    check("map fonte", mapped.source, "EXTRATOR")
    check("map clientIndex", mapped.clientIndex, -1)
    check("map formatos", mapped.formats.map { it.itag }, listOf(140, 136, 18))
    val mappedAudio = mapped.formats[0]
    check("map audio mime", mappedAudio.isAudio, true)
    check("map audio tamanho", mappedAudio.contentLength, 4_500_000L)
    check("map audio bitrate bps", mappedAudio.bitrate, 128_000L)
    check("map audio ua", mappedAudio.userAgent, YouTubeClient.CLIENTS[0].userAgent)
    val mappedVideo = mapped.formats[1]
    check("map video altura", mappedVideo.height, 720)
    check("map video nao muxado", mappedVideo.muxed, false)
    check("map muxado", mapped.formats[2].muxed, true)
    check("map muxado ua android", mapped.formats[2].userAgent,
        YouTubeClient.CLIENTS.first { it.name == "ANDROID" }.userAgent)
    check("map hls", mapped.hlsManifestUrl.contains(".m3u8"), true)
    // uploaderUrl com @handle: resolve pelo callback (fake, sem rede)
    info.uploaderUrl = "https://www.youtube.com/@unionzgeekmusic"
    val mappedHandle = NewPipeSupport.mapStreamInfo(info, "566t18zsoC8") {
        "UCxAi52V_kJCub3wGJr0FgYQ"
    }
    check("map canal via handle", mappedHandle.channelId, "UCxAi52V_kJCub3wGJr0FgYQ")


    // --- 1.3.3: resolve_url / oEmbed / consentimento (fixtures, sem rede)
    val resolveFixture = JSONObject(
        """{"endpoint":{"browseEndpoint":{"browseId":"UCxAi52V_kJCub3wGJr0FgYQ","canonicalBaseUrl":"/@unionzgeekmusic"}}}"""
    )
    check("resolve_url browseId", YouTubeClient.parseResolveUrlResponse(resolveFixture),
        "UCxAi52V_kJCub3wGJr0FgYQ")
    check("resolve_url vazio",
        YouTubeClient.parseResolveUrlResponse(JSONObject("{}")), null)
    val oembed = YouTubeClient.parseOEmbed(
        """{"author_name":"UNIONZ GEEK","author_url":"https://www.youtube.com/@unionzgeekmusic","title":"Geek"}"""
    )
    check("oembed nome", oembed?.name, "UNIONZ GEEK")
    check("oembed handle", oembed?.handle, "@unionzgeekmusic")
    check("oembed sem id", oembed?.id, "")
    val oembedId = YouTubeClient.parseOEmbed(
        """{"author_name":"Canal X","author_url":"https://www.youtube.com/channel/UCxAi52V_kJCub3wGJr0FgYQ"}"""
    )
    check("oembed com id", oembedId?.id, "UCxAi52V_kJCub3wGJr0FgYQ")
    check("oembed lixo", YouTubeClient.parseOEmbed("nao-json"), null)
    val consentHtml = "<html><title>Before you continue to YouTube</title>" +
        "<a href=\"https://consent.youtube.com/x\">consent</a></html>"
    check("pagina consentimento detectada", YouTubeClient.isConsentOrBotPage(consentHtml), true)
    check("pagina consentimento vira null", YouTubeClient.parseChannelPage(consentHtml), null)
    check("pagina normal nao e consentimento",
        YouTubeClient.isConsentOrBotPage(mockHtml), false)
    // nome ausente volta vazio (sem placeholder) para completar depois
    val semNome = YouTubeClient.parseChannelPage(
        """<script>var ytInitialData={"channelMetadataRenderer":{"externalId":"UCxAi52V_kJCub3wGJr0FgYQ"}};</script>"""
    )
    check("pagina sem nome vazio", semNome?.name, "")

    // --- 1.3.3: host validation / sanitizacao / TTL / agregacao (puros)
    check("host youtube", isYouTubeHost("www.youtube.com"), true)
    check("host m.youtube", isYouTubeHost("m.youtube.com"), true)
    check("host youtu.be", isYouTubeHost("youtu.be"), true)
    check("host falso", isYouTubeHost("youtube.com.evil.com"), false)
    check("host googlevideo nao e youtube",
        isYouTubeHost("rr1---sn.googlevideo.com"), false)
    check("hostOfUrl", hostOfUrl("https://www.youtube.com/@x?y=1"), "www.youtube.com")
    check("hostOfUrl lixo", hostOfUrl("nao e url"), null)
    val dirtyLog = "GET https://rr1---sn.googlevideo.com/videoplayback?expire=1&pot=SEGREDO123 " +
        "Cookie: VISITOR_INFO1_LIVE=abc; visitorData=CgtSEGREDO%3D%3D " +
        "token CgtTOKEN123456789012%3D%3D fim"
    val cleanLog = sanitizeForLog(dirtyLog)
    check("log sem query googlevideo", cleanLog.contains("SEGREDO123"), false)
    check("log sem cookie", cleanLog.contains("VISITOR_INFO1_LIVE=abc"), false)
    check("log sem visitorData", cleanLog.contains("CgtSEGREDO"), false)
    check("log mantem host", cleanLog.contains("googlevideo.com/videoplayback"), true)
    val now = 1_000_000_000_000L
    check("ttl sessao valida", sessionStillValid(now - 60_000, now), true)
    check("ttl sessao expirada 6h",
        sessionStillValid(now - 6L * 60 * 60 * 1000 - 1, now), false)
    check("ttl sessao sem data", sessionStillValid(0, now), false)
    val (aggMsg, aggRetry) = aggregateChannelFailure("o canal @x", listOf(
        ChannelAttemptFailure("resolve_url", "HTTP 403", true),
        ChannelAttemptFailure("página www", "bot check", true),
        ChannelAttemptFailure("extrator", "HTTP 404", false)
    ))
    check("agregacao lista tentativas",
        aggMsg.contains("resolve_url: HTTP 403") && aggMsg.contains("extrator: HTTP 404"), true)
    check("agregacao retryable", aggRetry, true)
    val (_, aggRetryFalse) = aggregateChannelFailure("o canal @x", listOf(
        ChannelAttemptFailure("página www", "HTTP 404", false)
    ))
    check("agregacao nao retryable", aggRetryFalse, false)
    check("causa 403", channelFailureReason(403, "HttpStatusException", "HTTP 403"),
        "HTTP 403" to true)
    check("causa 429", channelFailureReason(429, "HttpStatusException", "HTTP 429").second, true)
    check("causa timeout",
        channelFailureReason(0, "SocketTimeoutException", "timeout").first, "timeout")

    // --- 1.3.3: Content-Range / redirect / brotli (puros)
    check("content-range", parseContentRange("bytes 1048576-2097151/5000000"),
        ContentRange(1048576L, 2097151L, 5000000L))
    check("content-range total *", parseContentRange("bytes 0-99/*")?.total, -1L)
    check("content-range lixo", parseContentRange("banana"), null)
    check("redirect 302 post vira get", redirectDecision(302, "POST"), "GET" to false)
    check("redirect 307 preserva", redirectDecision(307, "POST"), "POST" to true)
    check("redirect 200 nao", redirectDecision(200, "GET"), null)
    check("strip br", stripBrotli("gzip, deflate, br"), "gzip, deflate")
    check("strip br so", stripBrotli("br"), "gzip")

    // --- 1.3.3: JavaScriptUtil do PO token (u8/base64, sem rede)
    check("stringToU8", stringToU8("abc"), "new Uint8Array([97,98,99])")
    check("u8ToBase64 abc", u8ToBase64("97,98,99"), "YWJj")
    check("u8ToBase64 url-safe", u8ToBase64("251,255"), "-_8=")
    val integrity = parseIntegrityTokenData("""["YWJj",3600]""")
    check("integrity u8", integrity.first, "new Uint8Array([97,98,99])")
    check("integrity validade", integrity.second, 3600L)
    val challengeJson = parseChallengeData(
        """[["msg1",["safe-js"],["trusted-url"],"hash1","program1","global1","x","blob1"]]"""
    )
    check("challenge messageId", challengeJson.contains("\"messageId\":\"msg1\""), true)
    check("challenge globalName", challengeJson.contains("global1"), true)

    // --- 1.3.3: pickAudioFormat evita dublada, muxado ultimo recurso
    fun playerCom(formatos: List<FormatInfo>) = PlayerData(
        videoId = "566t18zsoC8", title = "t", channelId = "UCx",
        author = "a", lengthSeconds = 10, viewCount = 0, year = "",
        formats = formatos, userAgent = "", clientName = "EXTRATOR"
    )
    val dublada = FormatInfo(140, "audio/mp4", "https://x/dub", 128_000,
        audioTrackType = "DUBBED", audioLocale = "en")
    val original = FormatInfo(251, "audio/webm", "https://x/orig", 160_000,
        audioTrackType = "ORIGINAL", audioLocale = "pt-BR")
    check("audio evita dublada",
        Downloader.pickAudioFormat(playerCom(listOf(dublada, original)))?.itag, 251)
    check("audio so dublada usa dublada",
        Downloader.pickAudioFormat(playerCom(listOf(dublada)))?.itag, 140)
    val muxado = FormatInfo(18, "video/mp4", "https://x/mux", 500_000,
        height = 360, muxed = true)
    check("audio muxado ultimo recurso",
        Downloader.pickAudioFormat(playerCom(listOf(muxado)))?.itag, 18)
    check("audio nenhum formato",
        Downloader.pickAudioFormat(playerCom(emptyList())), null)


    // --- 1.3.4: nome de canal nunca generico ("Inicio"), RSS, rename
    check("generico Inicio", YouTubeClient.isGenericChannelName("Início"), true)
    check("generico inicio sem acento", YouTubeClient.isGenericChannelName("inicio"), true)
    check("generico HOME", YouTubeClient.isGenericChannelName("HOME"), true)
    check("generico YouTube", YouTubeClient.isGenericChannelName("YouTube"), true)
    check("generico Pagina inicial",
        YouTubeClient.isGenericChannelName("Página inicial"), true)
    check("generico Canal", YouTubeClient.isGenericChannelName("Canal"), true)
    check("generico vazio", YouTubeClient.isGenericChannelName(""), true)
    check("generico null", YouTubeClient.isGenericChannelName(null), true)
    check("generico Inicio - YouTube",
        YouTubeClient.isGenericChannelName("Início - YouTube"), true)
    check("nome real nao generico",
        YouTubeClient.isGenericChannelName("UNIONZ GEEK"), false)
    check("nome real com inicio no meio",
        YouTubeClient.isGenericChannelName("Início do Fim Music"), false)

    val rssFixture = """
        <?xml version="1.0" encoding="UTF-8"?>
        <feed xmlns:yt="http://www.youtube.com/xml/schemas/2015">
         <title>Meu Canal &amp; Cia</title>
         <author><name>Meu Canal &amp; Cia</name>
          <uri>https://www.youtube.com/channel/UC1234567890123456789012</uri></author>
         <entry><title>Video Um</title>
          <author><name>Outro Nome</name></author></entry>
        </feed>
    """.trimIndent()
    check("rss nome autor do feed",
        YouTubeClient.parseRssChannelName(rssFixture), "Meu Canal & Cia")
    check("rss so titulo do feed",
        YouTubeClient.parseRssChannelName(
            "<feed><title>Canal do Ze</title><entry><title>V</title></entry></feed>"),
        "Canal do Ze")
    check("rss generico null",
        YouTubeClient.parseRssChannelName(
            "<feed><title>Início</title><entry><title>V</title></entry></feed>"),
        null)
    check("rss sem nome null",
        YouTubeClient.parseRssChannelName("<feed><entry><title>V</title></entry></feed>"),
        null)

    val paginaInicio = """
        <html><head><meta property="og:title" content="Início"></head>
        <body><script>var ytInitialData = {"externalId":"UC1234567890123456789012"};
        </script></body></html>
    """.trimIndent()
    check("pagina og Inicio sem nome",
        YouTubeClient.parseChannelPage(paginaInicio)?.name, "")
    val paginaC4 = """
        <html><head><meta property="og:title" content="Início"></head><body>
        <script>var ytInitialData = {"c4TabbedHeaderRenderer":{"title":"Canal Real",
        "channelId":"UC1234567890123456789012"}};</script></body></html>
    """.trimIndent()
    check("pagina c4 nome real",
        YouTubeClient.parseChannelPage(paginaC4)?.name, "Canal Real")
    val paginaHeader = """
        <html><head><meta property="og:title" content="Home"></head><body>
        <script>var ytInitialData = {"pageHeaderRenderer":{"title":{"content":
        "Outro Canal"},"channelId":"UC1234567890123456789012"}};</script>
        </body></html>
    """.trimIndent()
    check("pagina pageHeader nome real",
        YouTubeClient.parseChannelPage(paginaHeader)?.name, "Outro Canal")

    val generico = ChannelInfo("UC1", "Início", "@meucanal")
    val real = ChannelInfo("UC1", "Meu Canal", "@meucanal")
    check("merge prefere nome real",
        YouTubeClient.mergeChannel(generico, real).name, "Meu Canal")
    check("merge nao troca real por generico",
        YouTubeClient.mergeChannel(real, generico).name, "Meu Canal")
    check("needsReal generico", YouTubeClient.needsRealChannelName(generico), true)
    check("needsReal handle",
        YouTubeClient.needsRealChannelName(ChannelInfo("UC1", "@meucanal", "@meucanal")),
        true)
    check("needsReal real", YouTubeClient.needsRealChannelName(real), false)

    val renomeado = DownloadStore.applyRename(listOf(real), "UC1", "  Nome Meu  ")
    check("rename customName", renomeado[0].customName, "Nome Meu")
    check("rename displayName", renomeado[0].displayName, "Nome Meu")
    check("rename mantem nome real", renomeado[0].name, "Meu Canal")
    val autoDepois = DownloadStore.applyChannelUpdate(
        renomeado, ChannelInfo("UC1", "Nome Novo do YouTube", "@meucanal")
    )
    check("auto nao sobrescreve custom", autoDepois[0].displayName, "Nome Meu")
    check("auto atualiza nome real por baixo",
        autoDepois[0].name, "Nome Novo do YouTube")
    val limpo = DownloadStore.applyRename(autoDepois, "UC1", "")
    check("rename vazio volta ao real", limpo[0].displayName, "Nome Novo do YouTube")
    val corrigido = DownloadStore.applyChannelUpdate(listOf(generico), real)
    check("auto corrige Inicio", corrigido[0].displayName, "Meu Canal")


    // ---------- 1.4.0: cor dominante / fila / novos / estatísticas / backup / EQ ----------
    val vermelho = (0xFF shl 24) or (200 shl 16) or (30 shl 8) or 30
    val azul = (0xFF shl 24) or (30 shl 16) or (30 shl 8) or 200
    val pixels = IntArray(100) { if (it < 70) vermelho else azul }
    val dominante = dominantColor(pixels)
    check("dominante existe", dominante != null, true)
    check("dominante é o vermelho", ((dominante!! shr 16) and 0xFF) > 150, true)
    check("dominante ignora preto/branco/transparente",
        dominantColor(intArrayOf(0, 0xFF000000.toInt(), 0xFFFFFFFF.toInt())), null)
    check("darken metade", darkenColor(vermelho, 0.5f),
        (0xFF shl 24) or (100 shl 16) or (15 shl 8) or 15)
    check("blend meio", blendColors(0xFF000000.toInt(), 0xFFFFFFFF.toInt(), 0.5f),
        0xFF808080.toInt())

    fun song(id: Long) = Song(id, "M$id", "Artista", "Álbum", 1L, 1000L, "u$id", "/p$id", "/f")
    val fila = listOf(song(1), song(2), song(3))
    val (filaNext, idxNext) = QueueOps.playNext(fila, 0, song(9))
    check("playNext entra depois da atual", filaNext.map { it.id }, listOf(1L, 9L, 2L, 3L))
    check("playNext mantém índice", idxNext, 0)
    val (filaAdd, _) = QueueOps.addToQueue(fila, 1, song(9))
    check("addToQueue entra no fim", filaAdd.map { it.id }, listOf(1L, 2L, 3L, 9L))
    val (filaSem, idxSem) = QueueOps.removeAt(fila, 2, 0)!!
    check("remove antes ajusta índice", filaSem.map { it.id } to idxSem,
        listOf(2L, 3L) to 1)
    check("remove atual recusado", QueueOps.removeAt(fila, 1, 1), null)
    check("remove inválido recusado", QueueOps.removeAt(fila, 1, 9), null)
    check("upcoming", QueueOps.upcoming(fila, 0).map { it.id }, listOf(2L, 3L))
    check("playNext sem fila começa", QueueOps.playNext(emptyList(), -1, song(9)).first.map { it.id },
        listOf(9L))

    val v1 = VideoItem("aaaaaaaaaaa", "Um", publishedAt = 1000L)
    val v2 = VideoItem("bbbbbbbbbbb", "Dois", publishedAt = 5000L)
    val v3 = VideoItem("ccccccccccc", "Três", publishedAt = 9000L)
    check("novos primeira visita vazio",
        newVideoIds(listOf(v1, v2), emptySet(), emptySet(), 0L), emptySet<String>())
    check("novos nao vistos",
        newVideoIds(listOf(v1, v2, v3), setOf("aaaaaaaaaaa"), emptySet(), 2000L),
        setOf("bbbbbbbbbbb", "ccccccccccc"))
    check("novos exclui baixado",
        newVideoIds(listOf(v1, v2), setOf("aaaaaaaaaaa"), setOf("bbbbbbbbbbb"), 2000L),
        emptySet<String>())
    check("novos por data mesmo visto",
        newVideoIds(listOf(v3), setOf("ccccccccccc"), emptySet(), 2000L),
        setOf("ccccccccccc"))

    check("tempo total horas", formatTotalTime(3 * 3600_000L + 25 * 60_000L), "3 h 25 min")
    check("tempo total minutos", formatTotalTime(48 * 60_000L), "48 min")
    check("tempo total zero", formatTotalTime(0L), "0 min")
    check("bytes MB", formatBytes(812L * 1024 * 1024), "812 MB")
    check("bytes GB", formatBytes(1536L * 1024 * 1024), "1,5 GB")
    check("top tocadas",
        PlayCountStore.topPlayed(mapOf(1L to 3, 2L to 10, 3L to 10, 4L to 1), 2),
        listOf(2L to 10, 3L to 10))

    val backup = Backup.Data(
        channels = listOf(ChannelInfo("UC9", "Canal Nove", "@nove", "http://a", "Meu Nome")),
        playlists = mapOf("Favoritas do treino" to listOf(11L, 22L)),
        favoriteIds = setOf(11L, 33L)
    )
    val restaurado = Backup.parseJson(Backup.buildJson(backup))!!
    check("backup canais", restaurado.channels, backup.channels)
    check("backup playlists", restaurado.playlists, backup.playlists)
    check("backup favoritas", restaurado.favoriteIds, backup.favoriteIds)
    check("backup invalido", Backup.parseJson("nao é json"), null)
    val mesclado = Backup.mergeChannels(
        listOf(ChannelInfo("UC9", "Canal Nove", "@nove", "", "Nome Local")),
        listOf(
            ChannelInfo("UC9", "Outro Nome", "@nove", "http://foto", "Nome Importado"),
            ChannelInfo("UC10", "Canal Dez", "@dez")
        )
    )
    check("backup merge mantem custom local", mesclado[0].customName, "Nome Local")
    check("backup merge adiciona novo", mesclado.map { it.id }, listOf("UC9", "UC10"))

    check("eq normal zero", EqPresets.gainFor(0, 2, 5), 0f)
    check("eq grave banda baixa", EqPresets.gainFor(1, 0, 5), 0.9f)
    check("eq agudo banda alta", EqPresets.gainFor(2, 4, 5), 0.9f)
    check("eq interpola 9 bandas", EqPresets.gainFor(1, 2, 9), 0.6f)
    check("eq banda invalida", EqPresets.gainFor(1, 9, 5), 0f)

    // 1.4.1: lista efêmera do Colar link (sem persistir/duplicar)
    val salvos = listOf(
        ChannelInfo("UC1", "Canal Um", "@um", customName = "Meu Nome"),
        ChannelInfo("UC2", "Canal Dois", "@dois")
    )
    val donoNovo = ChannelInfo("UC9", "Canal Avulso")
    val efemera = ephemeralChannels(salvos, donoNovo)
    check("efemera adiciona dono", efemera.map { it.id }, listOf("UC1", "UC2", "UC9"))
    check("efemera nao altera salvos", salvos.map { it.id }, listOf("UC1", "UC2"))
    check("efemera dono ja salvo nao duplica",
        ephemeralChannels(salvos, ChannelInfo("UC1", "Outro Nome")).map { it.id },
        listOf("UC1", "UC2"))
    check("efemera preserva customName",
        ephemeralChannels(salvos, ChannelInfo("UC1", "Outro Nome"))[0].displayName,
        "Meu Nome")
    check("efemera dono nulo", ephemeralChannels(salvos, null), salvos)
    check("efemera dono sem id",
        ephemeralChannels(salvos, ChannelInfo("", "Sem Id")), salvos)
    check("efemera lista vazia",
        ephemeralChannels(emptyList(), donoNovo).map { it.id }, listOf("UC9"))
    check("efemera nome do dono p/ pasta", efemera.last().displayName, "Canal Avulso")

    // 1.4.3: exclusão do celular — limpeza de referências e da fila
    check("remocao favoritas", SongRemovalOps.withoutId(setOf(1L, 2L, 3L), 2L),
        setOf(1L, 3L))
    check("remocao recentes", SongRemovalOps.withoutId(listOf(2L, 1L, 2L), 2L),
        listOf(1L))
    check("remocao playlists",
        SongRemovalOps.withoutId(
            mapOf("Treino" to listOf(1L, 2L), "Calma" to listOf(3L)), 2L
        ),
        mapOf("Treino" to listOf(1L), "Calma" to listOf(3L)))
    val filaDup = listOf(song(1), song(2), song(3), song(2), song(4))
    val remAtual = QueueOps.removeSong(filaDup, 1, 2L)
    check("fila exclui atual e duplicada", remAtual.queue.map { it.id },
        listOf(1L, 3L, 4L))
    check("fila exclui atual pula p/ proxima",
        Triple(remAtual.currentIndex, remAtual.currentRemoved, remAtual.hasNext),
        Triple(1, true, true))
    val remUltima = QueueOps.removeSong(fila, 2, 3L)
    check("fila exclui ultima sem proxima",
        Triple(remUltima.queue.map { it.id }, remUltima.currentRemoved,
            remUltima.hasNext),
        Triple(listOf(1L, 2L), true, false))
    val remAntes = QueueOps.removeSong(fila, 2, 1L)
    check("fila exclui antes mantem atual",
        remAntes.queue.map { it.id } to remAntes.currentIndex,
        listOf(2L, 3L) to 1)
    check("fila exclui nao atual nao marca",
        QueueOps.removeSong(fila, 0, 3L).currentRemoved, false)
    val remTudo = QueueOps.removeSong(listOf(song(7)), 0, 7L)
    check("fila exclui unica esvazia",
        Triple(remTudo.queue, remTudo.currentIndex, remTudo.hasNext),
        Triple(emptyList<Song>(), -1, false))

    // ---------- 1.4.4 bug 1: capas repetidas no lote ----------
    // Causa: albumart do sistema é por álbum (álbum = nome do canal) e
    // vinha primeiro. Agora a embutida da própria música vem antes.
    check("capa embutida primeiro", COVER_SOURCE_ORDER.first(),
        CoverSource.EMBEDDED)
    check("albumart so reserva", COVER_SOURCE_ORDER.indexOf(CoverSource.ALBUM_ART) >
        COVER_SOURCE_ORDER.indexOf(CoverSource.EMBEDDED), true)
    check("ordem completa das fontes", COVER_SOURCE_ORDER, listOf(
        CoverSource.EMBEDDED, CoverSource.ALBUM_ART,
        CoverSource.THUMBNAIL, CoverSource.FOLDER_FILE
    ))
    val chaveA = coverCacheKey(10L, "content://media/10", 1000L, 111L, 200)
    val chaveB = coverCacheKey(11L, "content://media/11", 1000L, 111L, 200)
    check("chave de capa por musica", chaveA == chaveB, false)
    check("chave muda se arquivo muda",
        coverCacheKey(10L, "content://media/10", 2000L, 222L, 200) == chaveA,
        false)
    check("chave muda com tamanho alvo",
        coverCacheKey(10L, "content://media/10", 1000L, 111L, 800) == chaveA,
        false)
    check("chave estavel", coverCacheKey(10L, "content://media/10", 1000L, 111L, 200),
        chaveA)

    // ---------- 1.4.4 bug 2: selo reconciliado com o arquivo real ----------
    val invAudio = listOf(
        MediaFileEntry(true, "Blxck - A Crianca (Tema).mp3", "Music/BLXCK/",
            "Blxck - A Crianca (Tema)",
            "content://media/external/audio/media/1"),
        MediaFileEntry(true, "Blxck - Anoitecer (1).mp3", "Music/BLXCK",
            "Blxck - Anoitecer",
            "content://media/external/audio/media/2"),
        MediaFileEntry(false, "Blxck - Mr. 0.mp4", "Movies/BLXCK", "Blxck - Mr. 0",
            "content://media/external/video/media/3")
    )
    val conhecidos = listOf(
        KnownVideo("aaaaaaaaaaa", "Blxck - A Crianca (Tema)", "BLXCK"),
        KnownVideo("bbbbbbbbbbb", "Blxck - Anoitecer", "BLXCK"),
        KnownVideo("ccccccccccc", "Blxck - Canonico", "BLXCK"),
        KnownVideo("ddddddddddd", "Blxck - Mr. 0", "BLXCK")
    )
    // Registros antigos (so videoId) migram/localizam por titulo+pasta.
    val antigos = listOf(
        DownloadedRecord("aaaaaaaaaaa", true),
        DownloadedRecord("bbbbbbbbbbb", true),
        DownloadedRecord("ccccccccccc", true),
        DownloadedRecord("ddddddddddd", false)
    )
    val rec = DownloadedReconciler.reconcile(
        antigos, invAudio, conhecidos, audioVerified = true, videoVerified = true
    )
    check("reconcilia mantem existentes",
        rec.kept.map { it.videoId },
        listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "ddddddddddd"))
    check("reconcilia desmarca excluida",
        rec.removed.map { it.videoId }, listOf("ccccccccccc"))
    check("reconcilia enriquece arquivo real",
        rec.kept.first { it.videoId == "bbbbbbbbbbb" }.fileName,
        "Blxck - Anoitecer (1).mp3")
    check("reconcilia enriquece uri",
        rec.kept.first { it.videoId == "aaaaaaaaaaa" }.uri,
        "content://media/external/audio/media/1")
    // Sem consulta verificada, nada e desmarcado (sem permissao etc.).
    val recSemVerificar = DownloadedReconciler.reconcile(
        antigos, emptyList(), conhecidos,
        audioVerified = false, videoVerified = false
    )
    check("sem verificar mantem tudo", recSemVerificar.kept.size, 4)
    check("sem verificar nao remove", recSemVerificar.removed.size, 0)
    // Registro sem localizador e sem video conhecido fica (confere depois).
    val recDesconhecido = DownloadedReconciler.reconcile(
        listOf(DownloadedRecord("zzzzzzzzzzz", true)),
        invAudio, conhecidos, audioVerified = true, videoVerified = true
    )
    check("sem localizador mantem", recDesconhecido.kept.size, 1)
    // MP4 excluido perde o selo; MP3 de mesmo nome em outra pasta nao casa.
    val recMp4 = DownloadedReconciler.reconcile(
        listOf(DownloadedRecord("ddddddddddd", false, "Blxck - Mr. 0.mp4",
            "Movies/BLXCK", "Blxck - Mr. 0", "BLXCK")),
        invAudio.filter { it.isAudio }, conhecidos,
        audioVerified = true, videoVerified = true
    )
    check("mp4 sem arquivo desmarca", recMp4.removed.map { it.videoId },
        listOf("ddddddddddd"))
    check("nome igual pasta errada nao casa",
        DownloadedReconciler.existsIn(
            DownloadedRecord("aaaaaaaaaaa", true, "Blxck - A Crianca (Tema).mp3",
                "Music/OutroCanal", "", "OutroCanal"),
            invAudio
        ), false)
    check("normalizePath", DownloadedReconciler.normalizePath("Music\\BLXCK/"),
        "music/blxck")
    check("expectedRelativePath audio",
        DownloadedReconciler.expectedRelativePath(true, "BLXCK"), "Music/BLXCK")
    check("expectedRelativePath video",
        DownloadedReconciler.expectedRelativePath(false, "Canal: X"),
        "Movies/Canal- X")
    // Excluir pelo app desmarca na hora (registro novo e antigo).
    val registrosNovos = listOf(
        DownloadedRecord("aaaaaaaaaaa", true, "Blxck - A Crianca (Tema).mp3",
            "Music/BLXCK", "Blxck - A Crianca (Tema)", "BLXCK"),
        DownloadedRecord("ccccccccccc", true),
        DownloadedRecord("ddddddddddd", false, "Blxck - Mr. 0.mp4",
            "Movies/BLXCK", "Blxck - Mr. 0", "BLXCK")
    )
    check("excluir desmarca registro novo",
        DownloadedReconciler.matchingDeleted(
            registrosNovos, conhecidos, isAudio = true,
            fileName = "Blxck - A Crianca (Tema).mp3", relativePath = "Music/BLXCK",
            title = "Blxck - A Crianca (Tema)", channelName = "BLXCK"
        ).map { it.videoId }, listOf("aaaaaaaaaaa"))
    check("excluir desmarca registro antigo por titulo",
        DownloadedReconciler.matchingDeleted(
            registrosNovos, conhecidos, isAudio = true,
            fileName = "Blxck - Canonico.mp3", relativePath = "Music/BLXCK",
            title = "Blxck - Canonico", channelName = "BLXCK"
        ).map { it.videoId }, listOf("ccccccccccc"))
    check("excluir audio nao desmarca mp4",
        DownloadedReconciler.matchingDeleted(
            registrosNovos, conhecidos, isAudio = true,
            fileName = "Blxck - Mr. 0.mp3", relativePath = "Music/BLXCK",
            title = "Blxck - Mr. 0", channelName = "BLXCK"
        ).map { it.videoId }, emptyList<String>())


    // ---------- 1.5.0: duplicadas ----------
    fun dupSong(
        id: Long, title: String, duration: Long, artist: String = "BLXCK",
        album: String = "BLXCK", size: Long = 5_000_000L, added: Long = id
    ) = Song(id, title, artist, album, 9L, duration, "u$id",
        "/storage/Music/BLXCK/$title.mp3", "/storage/Music/BLXCK",
        dateAdded = added, sizeBytes = size)
    check("dup normaliza acento/caixa/copia",
        DuplicateFinder.normalizeTitle("  Blxck - A Criança (1) "),
        DuplicateFinder.normalizeTitle("blxck - a crianca"))
    check("dup normaliza sufixo copia",
        DuplicateFinder.normalizeTitle("Mr. 0 - cópia"),
        DuplicateFinder.normalizeTitle("Mr. 0"))
    val dupGroups = DuplicateFinder.findGroups(listOf(
        dupSong(1, "Blxck - A Criança", 302_000),
        dupSong(2, "Blxck - A Crianca (1)", 303_500),
        dupSong(3, "Blxck - A Criança", 400_000), // duração longe: não agrupa
        dupSong(4, "Blxck - Anoitecer", 306_000),
        dupSong(5, "Outra Música", 306_000, artist = "BLXCK") // só artista não agrupa
    ))
    check("dup grupos", dupGroups.size, 1)
    check("dup grupo ids", dupGroups[0].map { it.id }, listOf(1L, 2L))
    val keeperGroup = listOf(
        dupSong(10, "X", 100_000, artist = "<unknown>", album = "<unknown>", added = 1),
        dupSong(11, "X", 100_500, added = 50),
        dupSong(12, "X", 101_000, added = 20)
    )
    check("dup keeper metadados+antiga", DuplicateFinder.keeperOf(keeperGroup).id, 12L)
    check("dup selecao inicial mantem uma",
        DuplicateFinder.initialDeleteSelection(keeperGroup), setOf(10L, 11L))
    check("dup nunca apaga todas",
        DuplicateFinder.sanitizeSelection(keeperGroup, setOf(10L, 11L, 12L)),
        setOf(10L, 11L))
    check("dup sem duplicadas",
        DuplicateFinder.findGroups(listOf(dupSong(1, "A", 1000), dupSong(2, "B", 1000))).size, 0)

    // ---------- 1.5.0: só Wi-Fi ----------
    check("wifi bloqueia sem wifi", WifiPolicy.shouldBlock(true, false), true)
    check("wifi libera com wifi", WifiPolicy.shouldBlock(true, true), false)
    check("wifi desligado nao bloqueia", WifiPolicy.shouldBlock(false, false), false)

    // ---------- 1.5.0: fila pendente ----------
    val pending = listOf(
        PendingDownload("aaaaaaaaaaa", "Música A", true, "UC1", "Canal A"),
        PendingDownload("bbbbbbbbbbb", "Vídeo B", false, "UC2", "Canal B")
    )
    check("pending roundtrip",
        PendingQueueOps.fromJson(PendingQueueOps.toJson(pending)), pending)
    check("pending json invalido", PendingQueueOps.fromJson("lixo").size, 0)
    check("pending merge sem duplicar",
        PendingQueueOps.merge(pending, pending).size, 2)
    check("pending merge acrescenta",
        PendingQueueOps.merge(pending, listOf(
            PendingDownload("aaaaaaaaaaa", "Música A", false)
        )).size, 3)
    check("pending concluir remove",
        PendingQueueOps.without(pending, "aaaaaaaaaaa", true).map { it.videoId },
        listOf("bbbbbbbbbbb"))
    check("pending concluir formato errado mantem",
        PendingQueueOps.without(pending, "aaaaaaaaaaa", false).size, 2)

    // ---------- 1.5.0: continuar de onde parou ----------
    val state = PlaybackState(listOf(1L, 2L, 3L), 1, 45_000, true, 1, 3)
    check("estado roundtrip",
        PlaybackStateOps.fromJson(PlaybackStateOps.toJson(state)), state)
    check("estado invalido", PlaybackStateOps.fromJson(""), null)
    val library = listOf(dupSong(1, "A", 100_000), dupSong(3, "C", 100_000))
    val restoredDeleted = PlaybackStateOps.restore(state, library)
    check("estado atual excluida pula p/ proxima",
        restoredDeleted?.queue?.get(restoredDeleted.currentIndex)?.id, 3L)
    check("estado atual excluida zera posicao", restoredDeleted?.positionMs, 0)
    val restoredOk = PlaybackStateOps.restore(
        state, listOf(dupSong(1, "A", 100_000), dupSong(2, "B", 100_000),
            dupSong(3, "C", 100_000))
    )
    check("estado restaura indice", restoredOk?.currentIndex, 1)
    check("estado restaura posicao", restoredOk?.positionMs, 45_000)
    check("estado sem biblioteca", PlaybackStateOps.restore(state, emptyList()), null)

    // ---------- 1.5.0: crossfade ----------
    check("fade proxima normal",
        CrossfadeMath.nextIndex(3, 0, false, PlayerManager.REPEAT_OFF), 1)
    check("fade fim sem repetir",
        CrossfadeMath.nextIndex(3, 2, false, PlayerManager.REPEAT_OFF), null)
    check("fade fim repetir tudo",
        CrossfadeMath.nextIndex(3, 2, false, PlayerManager.REPEAT_ALL), 0)
    check("fade repetir uma nao troca",
        CrossfadeMath.nextIndex(3, 1, false, PlayerManager.REPEAT_ONE), null)
    check("fade aleatorio usa sorteio",
        CrossfadeMath.nextIndex(5, 1, true, PlayerManager.REPEAT_OFF, 4), 4)
    check("fade aleatorio sorteio invalido",
        CrossfadeMath.nextIndex(5, 1, true, PlayerManager.REPEAT_OFF, 1), 2)
    check("fade hora de comecar",
        CrossfadeMath.shouldStart(57_000, 60_000, 3_000, false), true)
    check("fade cedo demais",
        CrossfadeMath.shouldStart(50_000, 60_000, 3_000, false), false)
    check("fade ja rodando",
        CrossfadeMath.shouldStart(59_000, 60_000, 3_000, true), false)
    check("fade desligado",
        CrossfadeMath.shouldStart(59_000, 60_000, 0, false), false)
    val volStart = CrossfadeMath.volumes(0f)
    check("fade volume inicio", volStart.first > 0.99f && volStart.second < 0.01f, true)
    val volMid = CrossfadeMath.volumes(0.5f)
    check("fade volume meio potencia igual",
        kotlin.math.abs(volMid.first * volMid.first + volMid.second * volMid.second - 1f) < 0.001f,
        true)
    val volEnd = CrossfadeMath.volumes(1f)
    check("fade volume fim", volEnd.first < 0.01f && volEnd.second > 0.99f, true)


    // ---------- 1.6.0: sessão/temas/edição/compartilhar/gestos ----------
    check("sessao acoes play", MediaSessionManager.ACTIONS and
        android.media.session.PlaybackState.ACTION_PLAY != 0L, true)
    check("sessao acoes seek", MediaSessionManager.ACTIONS and
        android.media.session.PlaybackState.ACTION_SEEK_TO != 0L, true)
    check("tema padrao vermelho", SolTheme.paletteById(null).id, "vermelho")
    check("tema roxo", SolTheme.paletteById("roxo").label, "Roxo")
    check("tema invalido cai vermelho", SolTheme.paletteById("x").id, "vermelho")
    check("temas doze", SolTheme.PALETTES.size, 12)
    // 2.5.0: paleta antiga é só registro; quem manda na cor é
    // o modo de cor (vermelho/preto padrão).
    SolTheme.applyAppearance(Appearance())
    SolTheme.applyPalette(SolTheme.paletteById("azul"))
    check("paleta antiga nao sobrescreve cor vermelha",
        SolTheme.accent, AppColors.byId("vermelho").accent)
    SolTheme.applyPalette(SolTheme.paletteById("ambar"))

    check("editar titulo vazio", SongEditor.validate(" ", "A", "B") != null, true)
    check("editar valido", SongEditor.validate("T", "A", "B"), null)
    val audioBytes = byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 1, 2, 3, 4, 5)
    val cover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 9, 8, 0xFF.toByte(), 0xD9.toByte())
    val mp3 = SongEditor.rewriteMp3(audioBytes, "Novo Título", "Artista", "Álbum", cover)
    val offset = SongEditor.id3AudioOffset(mp3)
    check("id3 offset depois da tag", offset > 10, true)
    check("id3 audio intacto",
        mp3.copyOfRange(offset, mp3.size).toList(), audioBytes.toList())
    check("id3 apic roundtrip",
        SongEditor.extractApicJpeg(mp3)?.toList(), cover.toList())
    val mp3b = SongEditor.rewriteMp3(mp3, "Outro", "B", "C", null)
    check("id3 reescreve sem duplicar tag",
        mp3b.copyOfRange(SongEditor.id3AudioOffset(mp3b), mp3b.size).toList(),
        audioBytes.toList())
    check("id3 sem tag offset zero", SongEditor.id3AudioOffset(audioBytes), 0)

    check("zip nome seguro",
        ShareOps.safeEntryName("A/B: C?", "Artista*", "MP3"),
        "Artista_ - A_B_ C_.mp3")
    check("zip nomes unicos",
        ShareOps.uniqueEntryNames(listOf("a.mp3", "a.mp3", "b.mp3")),
        listOf("a.mp3", "a (2).mp3", "b.mp3"))
    check("share extensao", ShareOps.extensionOf("/x/y.MP3"), "mp3")

    check("gesto proxima", GestureMath.classify(-200f, 10f, -600f, 0f, 60f),
        GestureMath.Swipe.NEXT)
    check("gesto anterior", GestureMath.classify(200f, 10f, 600f, 0f, 60f),
        GestureMath.Swipe.PREVIOUS)
    check("gesto volume cima", GestureMath.classify(5f, -200f, 0f, -600f, 60f),
        GestureMath.Swipe.VOLUME_UP)
    check("gesto curto nada", GestureMath.classify(-20f, 0f, -600f, 0f, 60f),
        GestureMath.Swipe.NONE)

    // ---------- 1.6.0: volume nivelado + silêncio ----------
    check("ganho faixa no alvo", AudioMath.gainFor(AudioMath.TARGET_RMS), 1f)
    check("ganho faixa alta atenua", AudioMath.volumeScalar(0.32f), 0.5f)
    check("ganho faixa baixa teto", AudioMath.gainFor(0.01f), AudioMath.MAX_GAIN)
    check("boost faixa baixa com teto",
        AudioMath.boostDb(0.01f) <= AudioMath.MAX_BOOST_DB, true)
    check("boost faixa alta zero", AudioMath.boostDb(0.32f), 0f)
    check("rms silencio", AudioMath.rmsOf(floatArrayOf(0f, 0f)), 0f)
    val windows = listOf(0f, 0f, 0f, 0f, 0.2f, 0.3f, 0.25f, 0f, 0f, 0f, 0f)
    val bounds = AudioMath.silenceBounds(windows, 250, 2750)
    check("silencio inicio pula", bounds.first in 501..1000, true)
    check("silencio fim pula", bounds.second in 1750..2249, true)
    check("silencio tudo silencioso nao pula",
        AudioMath.silenceBounds(listOf(0f, 0f), 250, 500), 0 to 500)
    check("silencio curto nao pula",
        AudioMath.silenceBounds(listOf(0f, 0.3f, 0.3f), 250, 750).first, 0)


    // ---------- 1.6.0: busca em todos os canais ----------
    val chA = ChannelInfo("UCA", "Canal A")
    val chB = ChannelInfo("UCB", "Canal B")
    val vidsA = listOf(
        VideoItem("v1", "Rap do Naruto — Música Épica"),
        VideoItem("v2", "Geek Aleatório"))
    val vidsB = listOf(
        VideoItem("v1", "Rap do Naruto — Música Épica"),
        VideoItem("v3", "Naruto e Sasuke rap"))
    check("todos normaliza acento", AllChannelSearch.normalize("Música ÉPICA"), "musica epica")
    check("todos casa sem acento", AllChannelSearch.matches("musica naruto", vidsA[0].title), true)
    check("todos termo branco nao casa", AllChannelSearch.matches("  ", vidsA[0].title), false)
    val allRes = AllChannelSearch.search("naruto", listOf(chA to vidsA, chB to vidsB))
    check("todos dedupe mesmo video", allRes.map { it.video.videoId }, listOf("v1", "v3"))
    check("todos dono primeiro canal", allRes[0].channel.id, "UCA")
    check("todos dono segundo canal", allRes[1].channel.id, "UCB")
    val grouped = AllChannelSearch.groupResults(allRes)
    check("todos agrupado canais", grouped.keys.map { it.id }, listOf("UCA", "UCB"))
    check("todos sem termo vazio",
        AllChannelSearch.search("", listOf(chA to vidsA)).size, 0)
    check("todos needsFetch nunca buscou", AllChannelSearch.needsFetch(0, 1000), true)
    check("todos needsFetch fresco", AllChannelSearch.needsFetch(1000, 2000), false)
    check("todos needsFetch velho",
        AllChannelSearch.needsFetch(0 + 1, 1 + AllChannelSearch.FRESH_TTL_MILLIS), true)


    // foco de áudio (1.6.1): play não pausa sozinho
    val focus0 = AudioFocusPolicy.State()
    check("foco pede se nao tem", AudioFocusPolicy.shouldRequest(focus0), true)
    val focus1 = AudioFocusPolicy.onRequestResult(focus0, true)
    check("foco nao pede de novo tendo", AudioFocusPolicy.shouldRequest(focus1), false)
    val lossSelf = AudioFocusPolicy.onChange(focus1, AudioFocusPolicy.LOSS, true)
    check("foco perda permanente pausa", lossSelf.pause, true)
    check("foco perda permanente nao retoma", lossSelf.state.pausedByFocus, false)
    // 1.9.1: retomada por foco exige play explícito do usuário.
    val focusPlaying = AudioFocusPolicy.onExplicitPlay(focus1)
    val lossTransient = AudioFocusPolicy.onChange(focusPlaying, AudioFocusPolicy.LOSS_TRANSIENT, true)
    check("foco transitoria pausa", lossTransient.pause, true)
    check("foco transitoria marca retomar", lossTransient.state.pausedByFocus, true)
    val gainResume = AudioFocusPolicy.onChange(
        lossTransient.state, AudioFocusPolicy.GAIN, false)
    check("foco gain retoma se foi ele que pausou", gainResume.resume, true)
    check("foco gain restaura foco", gainResume.state.hasFocus, true)
    val userPaused = AudioFocusPolicy.onUserPause(lossTransient.state)
    val gainNoResume = AudioFocusPolicy.onChange(userPaused, AudioFocusPolicy.GAIN, false)
    check("foco gain nao retoma pausa do usuario", gainNoResume.resume, false)
    val duck = AudioFocusPolicy.onChange(focus1, AudioFocusPolicy.LOSS_TRANSIENT_CAN_DUCK, true)
    check("foco duck nao pausa", duck.pause, false)
    check("foco duck marca ducked", duck.state.ducked, true)
    val unduck = AudioFocusPolicy.onChange(duck.state, AudioFocusPolicy.GAIN, true)
    check("foco gain desfaz duck sem retomar", unduck.resume, false)
    check("foco gain desfaz duck", unduck.state.ducked, false)
    val lossPaused = AudioFocusPolicy.onChange(focus1, AudioFocusPolicy.LOSS, false)
    check("foco perda ja pausado idempotente", lossPaused.pause, false)
    check("foco abandon limpa", AudioFocusPolicy.onAbandon(), AudioFocusPolicy.State())

    // fundos configuráveis (1.6.1)
    check("fundo padrao preto", SolTheme.backgroundById(null).id, "preto")
    check("fundo invalido cai no padrao preto", SolTheme.backgroundById("nada").id, "preto")
    check("fundo preto puro", SolTheme.backgroundById("preto").bg, 0xFF000000.toInt())
    check("fundos ids unicos",
        SolTheme.BACKGROUNDS.map { it.id }.toSet().size, SolTheme.BACKGROUNDS.size)


    // ---------- 1.7.0 item 26: colar vários links ----------
    val batch1 = LinkBatch.extract(
        "https://youtu.be/566t18zsoC8\n" +
            "olha esse https://www.youtube.com/watch?v=Cu14hkMkE1Y&t=10 muito bom\n" +
            "https://youtube.com/shorts/ABCDEFGHIJK, e de novo youtu.be/566t18zsoC8"
    )
    check("lote links ids", batch1.videoIds,
        listOf("566t18zsoC8", "Cu14hkMkE1Y", "ABCDEFGHIJK"))
    check("lote links duplicado removido", batch1.duplicatesRemoved, 1)
    check("lote links sem ignorados", batch1.ignored, emptyList<String>())
    val batch2 = LinkBatch.extract(
        "https://www.youtube.com/@unionzgeekmusic\n" +
            "https://example.com/watch?v=566t18zsoC8\n" +
            "texto comum sem link nenhum\n" +
            "music.youtube.com/watch?v=ZZZZZZZZZZZ"
    )
    check("lote links music", batch2.videoIds, listOf("ZZZZZZZZZZZ"))
    check("lote links ignorados so urls", batch2.ignored.size, 2)
    check("lote id puro linha propria",
        LinkBatch.extract("566t18zsoC8").videoIds, listOf("566t18zsoC8"))
    check("lote vazio", LinkBatch.extract("   ").videoIds, emptyList<String>())

    // ---------- 1.7.0 item 27: faxina ----------
    fun cleanupSong(id: Long, title: String, artist: String, album: String, dur: Long) =
        Song(id, title, artist, album, 0, dur, "content://x/$id", "/Music/$title.mp3", "/Music")
    val cleanupSongs = listOf(
        cleanupSong(1, "AMOR DE MÃE", "BLXCK", "BLXCK", 200_000),
        cleanupSong(2, "Música  Boa (1)", "Início", "<unknown>", 180_000),
        cleanupSong(3, "Vinheta", "Canal", "Canal", 12_000),
        cleanupSong(4, "Tudo Certo", "Artista", "Álbum", 240_000)
    )
    val cleanupGroups = LibraryCleanup.scan(cleanupSongs, setOf(4L))
    check("faxina sem capa", cleanupGroups[LibraryCleanup.Issue.NO_COVER]?.map { it.id },
        listOf(4L))
    check("faxina generico", cleanupGroups[LibraryCleanup.Issue.GENERIC_METADATA]?.map { it.id },
        listOf(2L))
    check("faxina titulo baguncado",
        cleanupGroups[LibraryCleanup.Issue.MESSY_TITLE]?.map { it.id }, listOf(1L, 2L))
    check("faxina curta", cleanupGroups[LibraryCleanup.Issue.TOO_SHORT]?.map { it.id },
        listOf(3L))
    check("faxina generico inicio", LibraryCleanup.isGenericMetadata("Início"), true)
    check("faxina generico unknown", LibraryCleanup.isGenericMetadata("<unknown>"), true)
    check("faxina artista real nao generico",
        LibraryCleanup.isGenericMetadata("The Unknowns"), false)
    check("faxina ano nao eh copia", LibraryCleanup.isMessyTitle("Show (2024)"), false)
    check("faxina corrige caixa alta", LibraryCleanup.fixedTitle("AMOR DE MÃE"), "Amor de Mãe")
    check("faxina corrige espacos e copia",
        LibraryCleanup.fixedTitle("Música  Boa (1)"), "Música Boa")
    check("faxina titulo limpo igual",
        LibraryCleanup.fixedTitle("Tudo Certo"), "Tudo Certo")

    // ---------- 1.7.0 item 31: backup v2 + automático ----------
    val backupV2 = Backup.Data(
        channels = listOf(ChannelInfo("UC1", "Canal Um", "@um", "", "Meu Canal")),
        playlists = mapOf("Favoritas do carro" to listOf(1L, 2L)),
        favoriteIds = setOf(2L, 3L),
        settings = Backup.Settings(
            themeId = "azul", backgroundId = "preto", crossfadeSeconds = 5,
            normalizeVolume = true, skipSilence = true, wifiOnly = true
        )
    )
    val backupJson = Backup.buildJson(backupV2)
    check("backup versao atual v3", JSONObject(backupJson).optInt("backupVersion"), 3)
    val backupRoundtrip = Backup.parseJson(backupJson)
    check("backup v2 settings tema", backupRoundtrip?.settings?.themeId, "azul")
    check("backup v2 settings crossfade", backupRoundtrip?.settings?.crossfadeSeconds, 5)
    check("backup v2 canal custom", backupRoundtrip?.channels?.firstOrNull()?.customName,
        "Meu Canal")
    val backupV1 = Backup.parseJson(
        "{\"channels\":[],\"playlists\":{},\"favorites\":[7]}"
    )
    check("backup v1 sem settings", backupV1?.settings, null)
    check("backup v1 favoritas", backupV1?.favoriteIds, setOf(7L))
    val weekMs = 7L * 24 * 60 * 60 * 1000
    check("autobackup desligado nunca", AutoBackupPolicy.isDue(false, 0, 999_999_999), false)
    check("autobackup nunca fez devido", AutoBackupPolicy.isDue(true, 0, 1000), true)
    check("autobackup antes de 7 dias",
        AutoBackupPolicy.isDue(true, 1000, 1000 + weekMs - 1), false)
    check("autobackup com 7 dias",
        AutoBackupPolicy.isDue(true, 1000, 1000 + weekMs), true)
    check("autobackup aviso falha 1x dia",
        AutoBackupPolicy.shouldWarnFailure(1000, 1000 + 60_000), false)
    check("autobackup aviso falha depois de 1 dia",
        AutoBackupPolicy.shouldWarnFailure(1000, 1000 + 24L * 60 * 60 * 1000), true)
    check("autobackup max 2 arquivos", AutoBackupPolicy.MAX_FILES, 2)
    check("autobackup nomes rotacao", AutoBackupPolicy.FILE_NAMES,
        listOf("guren-player-backup.json", "guren-player-backup-anterior.json"))
    check("autobackup nome estranho nao eh backup",
        AutoBackupPolicy.isBackupFileName("outro.json"), false)


    // ---- 1.8.0 item 38: você já tem essa música ----
    check("equiv normaliza embalagem",
        SongEquivalence.normalize("Amor de Mãe (Clipe Oficial) [HD]"), "amor de mae")
    check("equiv normaliza acento/caixa",
        SongEquivalence.normalize("CANÔNICO (Miguel O'Hara)"),
        SongEquivalence.normalize("canonico (miguel o hara)"))
    check("equiv duracao texto", SongEquivalence.parseDurationText("4:31"), 271L)
    check("equiv duracao hora", SongEquivalence.parseDurationText("1:02:05"), 3725L)
    check("equiv duracao invalida", SongEquivalence.parseDurationText("abc"), 0L)
    check("equiv mesmo titulo outro canal",
        SongEquivalence.isEquivalent(
            "Blxck - Anoitecer Cruel (Kokushibo) | Outro Canal", 307, "Outro Canal",
            "Blxck - Anoitecer Cruel (Kokushibo)", 305_000), true)
    check("equiv prefixo artista",
        SongEquivalence.isEquivalent(
            "Anoitecer Cruel (Kokushibo)", 307, "BLXCK",
            "Blxck - Anoitecer Cruel (Kokushibo)", 306_000), true)
    check("equiv duracao divergente veta",
        SongEquivalence.isEquivalent(
            "Amor de Mãe", 180, "Canal",
            "Amor de Mãe", 420_000), false)
    check("equiv titulo diferente nao casa",
        SongEquivalence.isEquivalent(
            "Amor de Mãe", 200, "Canal",
            "Amor de Pai", 200_000), false)
    check("equiv contencao sem duracao nao casa",
        SongEquivalence.isEquivalent(
            "Amor", 0, "Canal",
            "Amor de Mãe", 200_000), false)
    val equivLibrary = listOf(
        Song(1, "Blxck - Anoitecer Cruel (Kokushibo)", "BLXCK", "BLXCK", 0,
            306_000, "u1", "/Music/BLXCK/a.mp3", "Music/BLXCK"),
        Song(2, "Outra Música", "Alguém", "Álbum", 0,
            180_000, "u2", "/Music/X/b.mp3", "Music/X")
    )
    check("equiv indice acha",
        SongEquivalence.Index(equivLibrary)
            .find("Anoitecer Cruel (Kokushibo) (Lyric Video)", 307, "Outro")?.id, 1L)
    check("equiv indice nao inventa",
        SongEquivalence.Index(equivLibrary)
            .find("Música Que Não Tenho", 200, "Outro"), null)

    // ---- 1.8.0 item 45: ordenação Novas primeiro ----
    val sortSongs = listOf(
        Song(1, "Antiga", "A", "", 0, 100_000, "u", "", "", dateAdded = 100),
        Song(2, "Nova", "A", "", 0, 300_000, "u", "", "", dateAdded = 900),
        Song(3, "Meio", "A", "", 0, 200_000, "u", "", "", dateAdded = 500)
    )
    check("ordenar novas primeiro",
        sortLibrarySongs(sortSongs, LibrarySort.RECENT).map { it.id },
        listOf(2L, 3L, 1L))
    check("ordenar maior tempo",
        sortLibrarySongs(sortSongs, LibrarySort.DURATION_DESC).map { it.id },
        listOf(2L, 3L, 1L))
    check("ordenacao persiste nome",
        LibrarySort.fromName("RECENT"), LibrarySort.RECENT)
    check("ordenacao invalida volta titulo",
        LibrarySort.fromName("lixo"), LibrarySort.TITLE)

    // ---- 1.8.0 item 18: mix + playlists automáticas ----
    val mixSongs = (1L..30L).map { id ->
        Song(id, "Música $id", "Artista", "", 0, 200_000, "u$id", "", "",
            dateAdded = id * 100)
    }
    val mixCounts = mapOf(1L to 50, 2L to 40, 3L to 30)
    val mix = SmartMix.build(mixSongs, mixCounts, listOf(1L), size = 20, seed = 42)
    check("mix tamanho", mix.size, 20)
    check("mix sem repetir", mix.map { it.id }.toSet().size, 20)
    check("mix mesma seed mesmo mix",
        SmartMix.build(mixSongs, mixCounts, listOf(1L), size = 20, seed = 42)
            .map { it.id },
        mix.map { it.id })
    check("mix biblioteca pequena",
        SmartMix.build(mixSongs.take(2), emptyMap(), seed = 1).size, 2)
    check("mix vazio", SmartMix.build(emptyList(), emptyMap()).size, 0)

    val nowSec = 1_800_000_000L
    val autoSongs = listOf(
        Song(1, "Nova da semana", "BLXCK", "BLXCK", 0, 200_000, "u", "",
            "Music/BLXCK", dateAdded = nowSec - 2 * 24 * 3600),
        Song(2, "Antiga tocada", "BLXCK", "BLXCK", 0, 200_000, "u", "",
            "Music/BLXCK", dateAdded = nowSec - 90L * 24 * 3600),
        Song(3, "Antiga esquecida", "Outro", "Outro", 0, 200_000, "u", "",
            "Music/Outro", dateAdded = nowSec - 90L * 24 * 3600)
    )
    val autoPlaylists = AutoPlaylists.build(
        autoSongs, mapOf(2L to 9),
        listOf(ChannelInfo("UCx", "BLXCK")), nowSeconds = nowSec
    )
    check("auto nomes", autoPlaylists.map { it.name },
        listOf("Baixadas esta semana", "Mais tocadas", "Nunca tocadas",
            "Canal: BLXCK"))
    check("auto semana so nova",
        autoPlaylists[0].songs.map { it.id }, listOf(1L))
    check("auto nunca tocadas",
        autoPlaylists[2].songs.map { it.id }.toSet(), setOf(1L, 3L))
    check("auto canal por pasta",
        autoPlaylists[3].songs.map { it.id }.toSet(), setOf(1L, 2L))

    // ---- 1.8.0 item 17: política de vídeo novo ----
    val newVideos = listOf(
        VideoItem("aaaaaaaaaaa", "Novo", publishedAt = 2000),
        VideoItem("bbbbbbbbbbb", "Velho conhecido", publishedAt = 500),
        VideoItem("ccccccccccc", "Já baixado", publishedAt = 2000)
    )
    val baseline = NewVideoPolicy.decide(
        newVideos, emptySet(), emptySet(), emptySet(), 0,
        alertsEnabled = true, autoDownloadChannel = true, onWifi = true
    )
    check("novos baseline nao avisa", baseline.toNotify.size, 0)
    check("novos baseline flag", baseline.isBaseline, true)
    val decision = NewVideoPolicy.decide(
        newVideos, setOf("bbbbbbbbbbb"), emptySet(),
        setOf("ccccccccccc"), 1000,
        alertsEnabled = true, autoDownloadChannel = true, onWifi = true
    )
    check("novos avisa so o novo",
        decision.toNotify.map { it.videoId }, listOf("aaaaaaaaaaa"))
    check("novos auto no wifi",
        decision.toAutoDownload.map { it.videoId }, listOf("aaaaaaaaaaa"))
    val noWifi = NewVideoPolicy.decide(
        newVideos, setOf("bbbbbbbbbbb"), setOf("aaaaaaaaaaa"),
        setOf("ccccccccccc"), 1000,
        alertsEnabled = true, autoDownloadChannel = true, onWifi = false
    )
    check("novos nao repete aviso", noWifi.toNotify.size, 0)
    check("novos sem wifi nao baixa", noWifi.toAutoDownload.size, 0)
    val alertsOff = NewVideoPolicy.decide(
        newVideos, setOf("bbbbbbbbbbb"), emptySet(),
        setOf("ccccccccccc"), 1000,
        alertsEnabled = false, autoDownloadChannel = false, onWifi = true
    )
    check("novos avisos desligados", alertsOff.toNotify.size, 0)
    check("novos intervalo verificacao",
        NewVideoPolicy.shouldCheck(1000, 1000 + 60_000), false)
    check("novos intervalo vencido",
        NewVideoPolicy.shouldCheck(1000, 1000 + 4L * 60 * 60 * 1000), true)

    // ---- 1.8.0 item 44: painel dos canais ----
    val panelChannels = listOf(
        ChannelInfo("UC1", "Canal Um"),
        ChannelInfo("UC2", "Canal Dois")
    )
    val panelStats = ChannelPanel.aggregate(
        channels = panelChannels,
        cacheByChannel = mapOf(
            "UC1" to listOf(
                VideoItem("aaaaaaaaaaa", "Novo", publishedAt = 2000),
                VideoItem("bbbbbbbbbbb", "Conhecido", publishedAt = 500)
            ),
            "UC2" to listOf(VideoItem("ddddddddddd", "Do dois", publishedAt = 500))
        ),
        seenByChannel = mapOf(
            "UC1" to setOf("bbbbbbbbbbb"),
            "UC2" to setOf("ddddddddddd")
        ),
        lastVisitByChannel = mapOf("UC1" to 1000L, "UC2" to 1000L),
        records = listOf(
            DownloadedRecord("bbbbbbbbbbb", true, channelName = "Canal Um"),
            DownloadedRecord("eeeeeeeeeee", false, channelName = "Canal Um"),
            DownloadedRecord("ddddddddddd", true, channelName = "Canal Dois")
        ),
        library = listOf(
            Song(10, "Do um", "Canal Um", "Canal Um", 0, 200_000, "u", "",
                "Music/Canal Um"),
            Song(11, "Do dois", "Canal Dois", "Canal Dois", 0, 200_000, "u",
                "", "Music/Canal Dois")
        ),
        mediaFiles = listOf(
            MediaFileEntry(true, "a.mp3", "Music/Canal Um", sizeBytes = 5_000_000),
            MediaFileEntry(false, "b.mp4", "Movies/Canal Um", sizeBytes = 50_000_000),
            MediaFileEntry(true, "c.mp3", "Music/Canal Dois", sizeBytes = 4_000_000)
        ),
        lastPlayedBySong = mapOf(10L to 9000L, 11L to 3000L),
        autoDownloadIds = setOf("UC2")
    )
    check("painel ordena por novidade",
        panelStats.map { it.channel.id }, listOf("UC1", "UC2"))
    check("painel novos", panelStats[0].newCount, 1)
    check("painel baixados mp3 mp4",
        panelStats[0].downloadedAudio to panelStats[0].downloadedVideo, 1 to 1)
    check("painel espaco", panelStats[0].bytes, 55_000_000L)
    check("painel ultima ouvida", panelStats[0].lastListenedAtMs, 9000L)
    check("painel auto download", panelStats[1].autoDownload, true)


    // ---- 1.9.0: aparência customizável ----
    check("aparencia padrao cartao", Appearance().cardStyle, "arredondado")
    check("aparencia invalida cai no padrao",
        Appearance(cardStyle = "x", coverShape = "y", density = "z",
            fontSize = "w", playerStyle = "v", libraryLayout = "u")
            .normalized().cardStyle, "arredondado")
    check("aparencia invalida capa padrao",
        Appearance(coverShape = "y").normalized().coverShape, "arredondada")
    check("aparencia fonte grande fator",
        Appearance(fontSize = Appearance.FONT_LARGE).fontFactor, 1.08f)
    check("aparencia fonte pequena fator",
        Appearance(fontSize = Appearance.FONT_SMALL).fontFactor, 0.92f)
    check("aparencia capa redonda raio",
        Appearance(coverShape = Appearance.COVER_CIRCLE).coverRadiusDp, 16)
    check("aparencia cartao quadrado raio",
        Appearance(cardStyle = Appearance.CARD_SQUARE).cardRadiusDp, 4)
    check("aparencia cor custom alfa forcado",
        Appearance(accentCustom = 0x00112233).normalized().accentCustom,
        0xFF112233.toInt())
    check("cor clarear", ColorMath.lighten(0xFF000000.toInt(), 1f),
        0xFFFFFFFF.toInt())
    check("cor escurecer", ColorMath.darken(0xFFFFFFFF.toInt(), 1f),
        0xFF000000.toInt())
    check("cor texto sobre dourado",
        ColorMath.onColor(0xFFFFB020.toInt()), 0xFF1A1405.toInt())
    check("cor texto sobre azul escuro",
        ColorMath.onColor(0xFF0D2A6B.toInt()), 0xFFFFFFFF.toInt())

    // Backup com aparência: roundtrip + backup antigo sem os campos.
    val backup190 = Backup.buildJson(
        Backup.Data(
            channels = emptyList(), playlists = emptyMap(),
            favoriteIds = emptySet(),
            settings = Backup.Settings(
                themeId = "turquesa", accentCustom = 0xFF2AD4C4.toInt(),
                cardStyle = "vidro", coverShape = "redonda",
                density = "compacta", fontSize = "grande",
                playerStyle = "classico", libraryLayout = "grade",
                animations = false
            )
        )
    )
    val parsed190 = Backup.parseJson(backup190)?.settings
    check("backup aparencia tema", parsed190?.themeId, "turquesa")
    check("backup aparencia cor", parsed190?.accentCustom, 0xFF2AD4C4.toInt())
    check("backup aparencia cartao", parsed190?.cardStyle, "vidro")
    check("backup aparencia grade", parsed190?.libraryLayout, "grade")
    check("backup aparencia animacoes", parsed190?.animations, false)
    val oldBackup = Backup.parseJson(
        """{"app":"Sol Player","backupVersion":2,"settings":{"theme_id":"azul"},"channels":[],"playlists":{},"favorites":[]}"""
    )?.settings
    check("backup antigo tema", oldBackup?.themeId, "azul")
    check("backup antigo aparencia padrao", oldBackup?.cardStyle, "arredondado")
    check("backup antigo animacoes padrao", oldBackup?.animations, true)

    // ---- 1.9.1: capa sem bandas + guarda anti-autoplay ----
    check("capa preenchimento padrao cortar", Appearance().coverFill, "cortar")
    check("capa preenchimento invalido cai no padrao",
        Appearance(coverFill = "x").normalized().coverFill, "cortar")
    check("capa quadrado central 16:9",
        CoverCropMath.centerSquare(1280, 720),
        CoverCropMath.Rect(280, 0, 1000, 720))
    // Capa baixada até a 1.9.0: bandas lisas (desfoque) + centro nítido.
    val bandedSharpness = DoubleArray(1000) { y ->
        if (y in 219 until 781) 40.0 else 3.0
    }
    check("capa bandas detectadas",
        CoverCropMath.bandContentRect(1000, 1000, bandedSharpness),
        CoverCropMath.Rect(0, 219, 1000, 781))
    check("capa cortar sem bandas",
        CoverCropMath.displayRect(1000, 1000, bandedSharpness, Appearance.FILL_CROP),
        CoverCropMath.Rect(0, 219, 1000, 781))
    check("capa inteira sem bandas",
        CoverCropMath.displayRect(1000, 1000, bandedSharpness, Appearance.FILL_FULL),
        CoverCropMath.Rect(0, 219, 1000, 781))
    check("capa desfocado mantem bandas",
        CoverCropMath.displayRect(1000, 1000, bandedSharpness, Appearance.FILL_BLUR),
        CoverCropMath.Rect(0, 219, 1000, 781))
    // Capa quadrada de verdade (a do Dio): detalhe em tudo, sem corte.
    val trueSquareSharpness = DoubleArray(1000) { 35.0 }
    check("capa quadrada real nao detecta bandas",
        CoverCropMath.bandContentRect(1000, 1000, trueSquareSharpness), null)
    check("capa quadrada real cortar nao estraga",
        CoverCropMath.displayRect(1000, 1000, trueSquareSharpness, Appearance.FILL_CROP),
        CoverCropMath.Rect(0, 0, 1000, 1000))
    // Um lado liso só (céu) não é banda: não corta.
    val oneSideSharpness = DoubleArray(1000) { y -> if (y < 219) 2.0 else 40.0 }
    check("capa um lado liso nao corta",
        CoverCropMath.bandContentRect(1000, 1000, oneSideSharpness), null)
    // Imagem 16:9 embutida: cortar vira quadrado central, inteira fica.
    check("capa 16:9 cortar",
        CoverCropMath.displayRect(1280, 720, DoubleArray(720) { 40.0 },
            Appearance.FILL_CROP),
        CoverCropMath.Rect(0, 0, 1280, 720))
    check("capa 16:9 inteira",
        CoverCropMath.displayRect(1280, 720, DoubleArray(720) { 40.0 },
            Appearance.FILL_FULL),
        CoverCropMath.Rect(0, 0, 1280, 720))
    check("capa cache separa preenchimento",
        coverCacheKey(1, "u", 10, 20, 200, "cortar") ==
            coverCacheKey(1, "u", 10, 20, 200, "desfocado"), false)
    val backup191 = Backup.buildJson(
        Backup.Data(
            channels = emptyList(), playlists = emptyMap(),
            favoriteIds = emptySet(),
            settings = Backup.Settings(coverFill = "inteira")
        )
    )
    check("backup preenchimento capa",
        Backup.parseJson(backup191)?.settings?.coverFill, "inteira")
    check("backup antigo preenchimento padrao", oldBackup?.coverFill, "cortar")

    // Anti-autoplay: abrir/restaurar/foco não tocam; play explícito toca.
    val restored = AudioFocusPolicy.onRestore()
    check("autoplay restaurar sem intencao", restored.explicitPlay, false)
    check("autoplay gain apos restaurar nao toca",
        AudioFocusPolicy.onChange(restored, AudioFocusPolicy.GAIN, false).resume,
        false)
    val explicit = AudioFocusPolicy.onExplicitPlay(restored)
    check("autoplay play explicito marca intencao", explicit.explicitPlay, true)
    val interrupted = AudioFocusPolicy.onChange(
        explicit, AudioFocusPolicy.LOSS_TRANSIENT, true)
    check("autoplay interrupcao pausa", interrupted.pause, true)
    check("autoplay gain retoma interrupcao explicita",
        AudioFocusPolicy.onChange(
            interrupted.state, AudioFocusPolicy.GAIN, false).resume, true)
    val pausedByUser = AudioFocusPolicy.onUserPause(interrupted.state)
    check("autoplay pausa do usuario apaga intencao",
        pausedByUser.explicitPlay, false)
    check("autoplay gain apos pausa do usuario nao toca",
        AudioFocusPolicy.onChange(pausedByUser, AudioFocusPolicy.GAIN, false).resume,
        false)
    // Perda transitória sem play explícito (restaurado pausado): nada retoma.
    val lossRestored = AudioFocusPolicy.onChange(
        restored, AudioFocusPolicy.LOSS_TRANSIENT, false)
    check("autoplay perda sem intencao nao marca retomar",
        lossRestored.state.pausedByFocus, false)
    check("autoplay gain depois disso nao toca",
        AudioFocusPolicy.onChange(lossRestored.state, AudioFocusPolicy.GAIN, false)
            .resume, false)

    // 1.10.0: central de notificações (persistência, badge, dedupe, teto)
    val n1 = AppNotification(
        id = "new:UC1:vid1", type = NotificationTypes.NEW_VIDEO,
        title = "Vídeo novo em Canal ✨", body = "Música Nova",
        channelId = "UC1", channelName = "Canal", videoId = "vid1",
        createdAt = 1000L,
        dedupeKey = NotificationCenterOps.newVideoDedupeKey("UC1", "vid1")
    )
    var center = NotificationCenterOps.add(emptyList(), n1)
    check("central adiciona", center.size, 1)
    check("central badge nao lidas", NotificationCenterOps.unreadCount(center), 1)
    // Mesmo vídeo novo em verificação repetida não duplica.
    center = NotificationCenterOps.add(center, n1.copy(createdAt = 2000L))
    check("central dedupe video novo", center.size, 1)
    val n2 = AppNotification(
        id = "done:vid2:3000", type = NotificationTypes.DOWNLOAD_DONE,
        title = "Download concluído ✓", body = "Outra Música",
        channelId = "UC1", channelName = "Canal", videoId = "vid2",
        createdAt = 3000L
    )
    center = NotificationCenterOps.add(center, n2)
    check("central recentes primeiro", center.first().id, n2.id)
    check("central badge duas", NotificationCenterOps.unreadCount(center), 2)
    center = NotificationCenterOps.markRead(center, n2.id)
    check("central marcar lida", NotificationCenterOps.unreadCount(center), 1)
    center = NotificationCenterOps.markAllRead(center)
    check("central marcar todas", NotificationCenterOps.unreadCount(center), 0)
    // JSON ida e volta preserva campos.
    val roundTrip = NotificationCenterOps.fromJson(
        NotificationCenterOps.toJson(center)
    )
    check("central json tamanho", roundTrip.size, 2)
    check("central json corpo", roundTrip.first().body, "Outra Música")
    check("central json lida", roundTrip.first().read, true)
    check("central json vazio", NotificationCenterOps.fromJson(null).size, 0)
    check("central json lixo", NotificationCenterOps.fromJson("nao-json").size, 0)
    // Teto de registros: o mais antigo sai.
    var capped = emptyList<AppNotification>()
    for (i in 1..105) {
        capped = NotificationCenterOps.add(
            capped,
            AppNotification(
                id = "done:v$i:$i", type = NotificationTypes.DOWNLOAD_DONE,
                title = "Download concluído ✓", body = "Música $i",
                videoId = "v$i", createdAt = i.toLong()
            )
        )
    }
    check("central teto 100", capped.size, 100)
    check("central teto mantem recente", capped.first().body, "Música 105")
    check("central teto descarta antigo",
        capped.any { it.body == "Música 1" }, false)

    // 1.10.0: fila persistida com force (JSON novo e antigo)
    val forced = PendingDownload(
        videoId = "vid9", title = "Música", isAudio = true,
        channelId = "UC1", channelName = "Canal", force = true
    )
    val queueRoundTrip = PendingQueueOps.fromJson(
        PendingQueueOps.toJson(listOf(forced))
    )
    check("fila force persiste", queueRoundTrip.first().force, true)
    val legacyQueue = PendingQueueOps.fromJson(
        "[{\"videoId\":\"vid8\",\"title\":\"Antiga\"," +
            "\"isAudio\":true,\"channelId\":\"UC1\"," +
            "\"channelName\":\"Canal\"}]"
    )
    check("fila antiga sem force", legacyQueue.first().force, false)
    check("fila merge nao duplica",
        PendingQueueOps.merge(listOf(forced), listOf(forced)).size, 1)


    // 1.11.0 (47): qualidade de download
    check("qualidade audio padrao", DownloadQuality.normalizedAudio(null),
        DownloadQuality.AUDIO_MP3_HIGH)
    check("qualidade audio lixo", DownloadQuality.normalizedAudio("x"),
        DownloadQuality.AUDIO_MP3_HIGH)
    check("qualidade mp3 alta bitrate",
        DownloadQuality.mp3BitrateKbps("mp3_alta"), 320)
    check("qualidade mp3 leve bitrate",
        DownloadQuality.mp3BitrateKbps("mp3_leve"), 128)
    check("qualidade original sem bitrate",
        DownloadQuality.mp3BitrateKbps("original"), 0)
    check("qualidade video padrao", DownloadQuality.normalizedVideoHeight(999), 720)
    check("qualidade video 1080", DownloadQuality.normalizedVideoHeight(1080), 1080)
    val qualityQueue = PendingQueueOps.fromJson(
        PendingQueueOps.toJson(listOf(PendingDownload(
            videoId = "vidq", title = "Q", isAudio = false,
            audioQuality = "original", videoQuality = 1080, attempts = 2
        )))
    )
    check("fila qualidade persiste", qualityQueue.first().audioQuality, "original")
    check("fila video qualidade persiste", qualityQueue.first().videoQuality, 1080)
    check("fila tentativas persiste", qualityQueue.first().attempts, 2)
    check("fila antiga qualidade vazia", legacyQueue.first().audioQuality, "")
    val mergedQuality = PendingQueueOps.merge(
        listOf(PendingDownload("vidq", "Q", true)),
        listOf(PendingDownload("vidq", "Q", true, audioQuality = "mp3_leve"))
    )
    check("fila merge atualiza qualidade", mergedQuality.first().audioQuality,
        "mp3_leve")
    check("fila merge qualidade nao duplica", mergedQuality.size, 1)

    // 1.11.0 (48): link de playlist
    check("playlist id simples",
        PlaylistLinkOps.extractPlaylistId(
            "https://www.youtube.com/playlist?list=PLabc123456789"),
        "PLabc123456789")
    check("playlist id com video",
        PlaylistLinkOps.extractPlaylistId(
            "https://www.youtube.com/watch?v=abcdefghijk&list=PLabc123456789"),
        "PLabc123456789")
    check("playlist mix recusado",
        PlaylistLinkOps.extractPlaylistId(
            "https://www.youtube.com/watch?v=abcdefghijk&list=RDabcdefghijk"),
        null)
    check("playlist watch later recusado",
        PlaylistLinkOps.extractPlaylistId(
            "https://www.youtube.com/playlist?list=WL"), null)
    check("playlist sem list",
        PlaylistLinkOps.extractPlaylistId("https://youtu.be/abcdefghijk"), null)

    // 1.11.0 (49): regras por canal + Shorts
    check("duracao texto", parseDurationTextToSeconds("4:31"), 271L)
    check("duracao texto hora", parseDurationTextToSeconds("1:02:03"), 3723L)
    check("duracao texto lixo", parseDurationTextToSeconds("abc"), 0L)
    check("short por marca",
        ChannelRulesOps.isShortVideo(VideoItem("v1", "Oi", isShort = true)), true)
    check("short por duracao",
        ChannelRulesOps.isShortVideo(
            VideoItem("v2", "Oi", durationText = "0:45")), true)
    check("musica nao e short",
        ChannelRulesOps.isShortVideo(
            VideoItem("v3", "Musica", durationText = "3:45")), false)
    val rules = ChannelRules(
        channelId = "UC1", ignoreShorts = true, maxDurationMinutes = 10,
        ignoreWords = "ao vivo, Compilação"
    )
    check("regra pula short",
        ChannelRulesOps.skipReason(
            VideoItem("v4", "Trecho", durationText = "0:30"), rules), "Short")
    check("regra pula longa",
        ChannelRulesOps.skipReason(
            VideoItem("v5", "Show", durationText = "25:00"), rules),
        "mais de 10 min")
    check("regra pula palavra sem acento",
        ChannelRulesOps.skipReason(
            VideoItem("v6", "COMPILACAO de temas", durationText = "5:00"),
            rules)?.startsWith("palavra ignorada"), true)
    check("regra deixa passar",
        ChannelRulesOps.skipReason(
            VideoItem("v7", "Tema do personagem", durationText = "4:00"),
            rules), null)
    val rulesRoundTrip = ChannelRulesOps.fromJson(
        ChannelRulesOps.toJson(listOf(rules.copy(preferredFormat = "video")))
    )
    check("regras json formato", rulesRoundTrip.first().preferredFormat, "video")
    check("regras json shorts padrao",
        ChannelRulesOps.fromJson("[{\"channelId\":\"UC2\"}]").first().ignoreShorts,
        true)
    check("regras json lixo", ChannelRulesOps.fromJson("x").size, 0)

    // 1.11.0 (52): letra sincronizada + USLT
    val lrc = "[ti:Tema]\n[00:01.00]Primeira linha\n" +
        "[00:05.50][00:20.00]Refrão\nlinha solta\n"
    val lrcLines = LyricsOps.parseSynced(lrc)
    check("lrc linhas", lrcLines.size, 3)
    check("lrc tempo fracao", lrcLines[1].timeMs, 5500L)
    check("lrc linha atual", LyricsOps.lineIndexAt(lrcLines, 6000), 1)
    check("lrc antes da primeira", LyricsOps.lineIndexAt(lrcLines, 500), -1)
    check("lrc texto puro", LyricsOps.plainText(lrc),
        "Primeira linha\nRefrão\nlinha solta")
    check("letra sem tempos nao sincroniza",
        LyricsOps.isSynced("só texto\noutra linha"), false)
    // USLT sintético ID3v2.3, encoding UTF-8, idioma por, descrição vazia.
    val usltText = "Letra embutida".toByteArray(Charsets.UTF_8)
    val usltFrame = byteArrayOf(3) + "por".toByteArray() + byteArrayOf(0) + usltText
    val id3 = ByteArray(10) + "USLT".toByteArray() +
        byteArrayOf(0, 0, 0, usltFrame.size.toByte()) + byteArrayOf(0, 0) +
        usltFrame
    id3[0] = 'I'.code.toByte(); id3[1] = 'D'.code.toByte()
    id3[2] = '3'.code.toByte(); id3[3] = 3
    val tagSize = id3.size - 10
    id3[6] = ((tagSize shr 21) and 0x7F).toByte()
    id3[7] = ((tagSize shr 14) and 0x7F).toByte()
    id3[8] = ((tagSize shr 7) and 0x7F).toByte()
    id3[9] = (tagSize and 0x7F).toByte()
    check("uslt embutido", LyricsOps.extractUslt(id3), "Letra embutida")
    check("uslt ausente", LyricsOps.extractUslt(byteArrayOf(1, 2, 3)), null)

    // 1.11.0 (54): reordenar fila
    fun qsong(id: Long) = Song(
        id, "M$id", "Artista", "Álbum", 1L, 1000L, "u$id", "/p$id", "/f"
    )
    val queueSongs = listOf(qsong(1), qsong(2), qsong(3), qsong(4))
    val moved = QueueMoveOps.move(queueSongs, 0, 3, 1)
    check("fila move ordem", moved?.first?.map { it.id }, listOf(1L, 4L, 2L, 3L))
    check("fila move mantem atual", moved?.second, 0)
    check("fila nao move atual", QueueMoveOps.move(queueSongs, 1, 1, 3), null)
    check("fila nao move para antes da atual",
        QueueMoveOps.move(queueSongs, 2, 3, 1), null)

    // 1.11.0 (56): playlists inteligentes por regra
    val smartSongs = listOf(
        Song(1, "Tema A", "AniRap", "AniRap", 1L, 180_000, "u1", "/p1",
            "/Music/AniRap", dateAdded = 1_000_000),
        Song(2, "Tema B", "7 Minutoz", "7 Minutoz", 1L, 600_000, "u2", "/p2",
            "/Music/7 Minutoz", dateAdded = 100),
        Song(3, "Tema C", "AniRap", "AniRap", 1L, 200_000, "u3", "/p3",
            "/Music/AniRap", dateAdded = 999_000)
    )
    val smartCounts = mapOf(1L to 5, 2L to 0, 3L to 2)
    check("smart nunca ouvi",
        SmartPlaylistOps.evaluate(
            smartSongs, SmartRule("r1", "Nunca", maxPlays = 0),
            smartCounts, emptySet(), nowSeconds = 1_000_000
        ).map { it.id }, listOf(2L))
    check("smart canal e favoritas",
        SmartPlaylistOps.evaluate(
            smartSongs,
            SmartRule("r2", "Fav", channelOrArtist = "anirap",
                favoritesOnly = true),
            smartCounts, setOf(3L), nowSeconds = 1_000_000
        ).map { it.id }, listOf(3L))
    check("smart semana e duracao",
        SmartPlaylistOps.evaluate(
            smartSongs,
            SmartRule("r3", "Semana", lastDays = 7, maxDurationMinutes = 5),
            smartCounts, emptySet(), nowSeconds = 1_000_000
        ).map { it.id }, listOf(1L, 3L))
    val smartRoundTrip = SmartPlaylistOps.fromJson(
        SmartPlaylistOps.toJson(listOf(SmartRule("r9", "Minha", minPlays = 3)))
    )
    check("smart json", smartRoundTrip.first().minPlays, 3)

    // 1.11.0 (58): coleções por tema
    var collection = SongCollection(
        name = "Naruto", keywords = "naruto, hokage", manualIds = listOf(2L)
    )
    val collectionSongs = listOf(
        Song(1, "Tema do Naruto", "AniRap", "AniRap", 1L, 1000, "u1", "/p1", "/f"),
        Song(2, "Outra", "X", "X", 1L, 1000, "u2", "/p2", "/f"),
        Song(3, "Hokage Rap", "Y", "Y", 1L, 1000, "u3", "/p3", "/f")
    )
    check("colecao palavra e manual",
        CollectionOps.songsFor(collectionSongs, collection).map { it.id },
        listOf(3L, 2L, 1L))
    collection = CollectionOps.removeManual(collection, 1L)
    check("colecao remocao prevalece",
        CollectionOps.songsFor(collectionSongs, collection).map { it.id },
        listOf(3L, 2L))
    collection = CollectionOps.addManual(collection, 1L)
    check("colecao readicionar manual",
        CollectionOps.songsFor(collectionSongs, collection).size, 3)
    val collectionRoundTrip = CollectionOps.fromJson(
        CollectionOps.toJson(listOf(collection))
    )
    check("colecao json", collectionRoundTrip.first().name, "Naruto")

    // 1.11.0 (57): armazenamento e duplicados exatos
    val storageEntries = listOf(
        StorageEntry("a.mp3", "Music/AniRap", true, 1000, "u1"),
        StorageEntry("b.mp4", "Movies/AniRap", false, 5000, "u2"),
        StorageEntry("c.mp3", "Music/Outro", true, 1000, "u3"),
        StorageEntry("d.mp3", "Music/Outro", true, 2000, "u4")
    )
    val storageGroups = StorageOps.groups(storageEntries)
    check("armazenamento grupo maior", storageGroups.first().folderName, "AniRap")
    check("armazenamento audio video separados",
        storageGroups.first().audioBytes to storageGroups.first().videoBytes,
        1000L to 5000L)
    check("armazenamento maiores",
        StorageOps.largest(storageEntries, 1).first().displayName, "b.mp4")
    val exactDupGroups = StorageOps.exactDuplicateGroups(
        storageEntries, mapOf("u1" to "hash1", "u3" to "hash1", "u4" to "hash2")
    )
    check("duplicados exatos hash", exactDupGroups.size, 1)
    check("duplicados exatos itens", exactDupGroups.first().size, 2)
    check("formatar bytes", StorageOps.formatBytes(1536), "2 KB")

    // 1.11.2: filtro rápido + ordenação da lista de download
    data class FakeRow(
        val id: String, val isNew: Boolean, val audio: Boolean,
        val video: Boolean, val equivalent: Boolean,
        val publishedAt: Long, val meta: String
    )
    val fakeRows = listOf(
        FakeRow("a", true, false, false, false, 300L,
            "2,4 mi de visualizações • há 2 anos"),
        FakeRow("b", true, true, false, false, 200L,
            "73 visualizações • há 1 dia"),
        FakeRow("c", false, false, false, true, 100L,
            "1,2 mil visualizações • há 3 dias"),
        FakeRow("d", false, false, true, false, 0L, "")
    )
    fun fakeFilter(filter: DownloadListFilter) = DownloadListOps.filter(
        fakeRows, filter,
        isNew = { it.isNew },
        audioDownloaded = { it.audio },
        videoDownloaded = { it.video },
        hasEquivalent = { it.equivalent }
    ).map { it.id }
    check("filtro todos", fakeFilter(DownloadListFilter.TODOS),
        listOf("a", "b", "c", "d"))
    check("filtro novos sem baixado", fakeFilter(DownloadListFilter.NOVOS),
        listOf("a"))
    check("filtro nao baixados exclui ja tem",
        fakeFilter(DownloadListFilter.NAO_BAIXADOS), listOf("a", "d"))
    check("filtro baixados audio ou video",
        fakeFilter(DownloadListFilter.BAIXADOS), listOf("b", "d"))
    check("ordenar recentes por data",
        DownloadListOps.sort(fakeRows, DownloadListSort.RECENTES,
            publishedAt = { it.publishedAt }, meta = { it.meta })
            .map { it.id },
        listOf("a", "b", "c", "d"))
    check("ordenar mais vistos, sem numero no fim",
        DownloadListOps.sort(fakeRows, DownloadListSort.MAIS_VISTOS,
            publishedAt = { it.publishedAt }, meta = { it.meta })
            .map { it.id },
        listOf("a", "c", "b", "d"))
    check("parse views milhoes",
        DownloadListOps.parseViews("2,4 mi de visualizações"), 2400000L)
    check("parse views mil",
        DownloadListOps.parseViews("1,2 mil visualizações"), 1200L)
    check("parse views puro",
        DownloadListOps.parseViews("73 visualizações"), 73L)
    check("parse views milhar com ponto",
        DownloadListOps.parseViews("1.234 visualizações"), 1234L)
    check("parse views desconhecido",
        DownloadListOps.parseViews("há 2 dias"), -1L)
    check("meta curto",
        DownloadListOps.shortMeta("2,4 mi de visualizações • há 2 anos"),
        "2,4 mi views • há 2 anos")
    check("filtro nome invalido volta todos",
        DownloadListFilter.fromName("x"), DownloadListFilter.TODOS)
    check("ordenacao nome invalido volta recentes",
        DownloadListSort.fromName(null), DownloadListSort.RECENTES)

    // 1.11.1: catálogo de ajudas ("?") íntegro e completo
    val helpKeys = HelpCatalog.entries.map { it.key }
    check("ajuda chaves unicas", helpKeys.size, helpKeys.toSet().size)
    check("ajuda titulo e texto preenchidos",
        HelpCatalog.entries.all {
            it.key.isNotBlank() && it.title.isNotBlank() &&
                it.body.length >= 40
        }, true)
    for (required in listOf(
        "crossfade", "volume_nivelado", "pular_silencio",
        "qualidade_audio", "qualidade_video", "ignorar_shorts",
        "regras_canal", "download_automatico", "wifi",
        "letra_automatica", "armazenamento", "duplicadas",
        "colecoes", "playlists_inteligentes", "backup",
        "backup_automatico", "equalizador", "timer_sono",
        "aviso_topo_central", "filtro_download", "ordenacao_download"
    )) {
        check("ajuda existe $required",
            HelpCatalog.get(required) != null, true)
    }
    check("ajuda shorts limite honesto",
        HelpCatalog.get("ignorar_shorts")!!.body.contains("60"), true)
    check("ajuda letra lrclib",
        HelpCatalog.get("letra_automatica")!!.body.contains("LRCLIB"),
        true)

    // 1.11.3: prévia da biblioteca + restauração de rolagem
    val previewList = AppearancePreview.spec(Appearance())
    check("previa lista 3 linhas", previewList.rows, 3)
    check("previa lista nao grade", previewList.grid, false)
    val previewGrid = AppearancePreview.spec(
        Appearance(libraryLayout = Appearance.LAYOUT_GRID)
    )
    check("previa grade 3 colunas", previewGrid.columns, 3)
    check("previa grade capa maior que lista",
        previewGrid.coverDp > previewList.coverDp, true)
    val previewCompact = AppearancePreview.spec(
        Appearance(density = Appearance.DENSITY_COMPACT)
    )
    check("previa compacta capa menor",
        previewCompact.coverDp < previewList.coverDp, true)
    check("previa compacta respiro menor",
        previewCompact.cardPaddingDp < previewList.cardPaddingDp, true)
    val previewLargeFont = AppearancePreview.spec(
        Appearance(fontSize = Appearance.FONT_LARGE)
    )
    check("previa letra grande maior",
        previewLargeFont.titleSp > previewList.titleSp, true)
    val previewSmallFont = AppearancePreview.spec(
        Appearance(fontSize = Appearance.FONT_SMALL)
    )
    check("previa letra pequena menor",
        previewSmallFont.titleSp < previewList.titleSp, true)
    check("rolagem sem ancora mantem posicao",
        ScrollRestore.restoredScrollY(500, null, null, 900), 500)
    check("rolagem ancora compensa altura acima",
        ScrollRestore.restoredScrollY(500, 700, 760, 900), 560)
    check("rolagem ancora compensa encolhimento",
        ScrollRestore.restoredScrollY(500, 700, 640, 900), 440)
    check("rolagem nao passa do fim",
        ScrollRestore.restoredScrollY(500, 700, 1200, 900), 900)
    check("rolagem nao fica negativa",
        ScrollRestore.restoredScrollY(100, 700, 100, 900), 0)
    check("rolagem conteudo curto volta ao topo",
        ScrollRestore.restoredScrollY(500, null, null, 0), 0)

    // ---- 1.12.0 busca no YouTube: preferência por músicas ----
    val ytMusic = YtSearchHit(
        "AAAAAAAAAAA", "Geek Aleatório", "UC1", "UNIONZ GEEK",
        durationSeconds = 270, fromMusicSongs = true
    )
    val ytOfficial = YtSearchHit(
        "BBBBBBBBBBB", "Geek Aleatório (Official Audio)", "UC2",
        "UNIONZ GEEK - Topic", durationSeconds = 271
    )
    val ytReact = YtSearchHit(
        "CCCCCCCCCCC", "REACT Geek Aleatório", "UC3", "Canal React",
        durationSeconds = 900
    )
    val ytShort = YtSearchHit(
        "DDDDDDDDDDD", "Geek Aleatório #shorts", "UC4", "Canal",
        durationSeconds = 30, isShort = true
    )
    check("busca yt musica do music primeiro",
        rankYtHits(listOf(ytReact, ytOfficial, ytMusic, ytShort))
            .map { it.videoId },
        listOf("AAAAAAAAAAA", "BBBBBBBBBBB", "CCCCCCCCCCC", "DDDDDDDDDDD"))
    check("busca yt score music maior que react",
        musicScore(ytMusic) > musicScore(ytReact), true)
    check("busca yt score official audio topic alto",
        musicScore(ytOfficial) > musicScore(ytShort), true)
    // Dedupe: mesmo vídeo nas duas fontes fica com a cópia de música.
    val ytDupVideo = ytMusic.copy(fromMusicSongs = false, viewCount = 10)
    val ytDeduped = rankYtHits(listOf(ytDupVideo, ytReact, ytMusic))
    check("busca yt dedupe tamanho", ytDeduped.size, 2)
    check("busca yt dedupe fica copia musica",
        ytDeduped.first().fromMusicSongs, true)
    check("busca yt ignora hit sem id/titulo",
        rankYtHits(listOf(
            YtSearchHit("", "Sem id"),
            YtSearchHit("EEEEEEEEEEE", "  ")
        )).size, 0)
    // Página nova: entra no fim ordenada, sem repetir nem reordenar.
    val ytPage2 = appendYtPage(
        listOf(ytMusic, ytOfficial),
        listOf(ytShort, ytMusic, ytReact)
    )
    check("busca yt pagina junta sem repetir",
        ytPage2.map { it.videoId },
        listOf("AAAAAAAAAAA", "BBBBBBBBBBB", "DDDDDDDDDDD", "CCCCCCCCCCC"))
    check("busca yt normaliza acento",
        normalizeForSearch("  Áudio   OFICIAL "), "audio oficial")
    check("busca yt meta views",
        ytSearchMeta(ytMusic.copy(viewCount = 1500))
            .contains("visualizações"), true)
    val ytRow = ytOfficial.toChannelVideo()
    check("busca yt linha canal dono", ytRow.channel.name,
        "UNIONZ GEEK - Topic")
    check("busca yt linha duracao", ytRow.video.durationText, "4:31")
    // Histórico de buscas.
    var ytHistory = addRecentSearch(emptyList(), "  geek   aleatorio ")
    ytHistory = addRecentSearch(ytHistory, "Dio")
    ytHistory = addRecentSearch(ytHistory, "GEEK ALEATORIO")
    check("busca yt historico dedupe e topo", ytHistory,
        listOf("GEEK ALEATORIO", "Dio"))
    check("busca yt historico teto",
        addRecentSearch((1..8).map { "termo$it" }, "novo").size, 8)
    check("busca yt historico vazio nao muda",
        addRecentSearch(ytHistory, "   "), ytHistory)
    // 1.13.1: digitar/debounce não grava; procurar grava uma vez.
    check("historico digitando nao grava",
        recentSearchAfter(ytHistory, "hisokab", record = false), ytHistory)
    check("historico procurar grava no topo",
        recentSearchAfter(ytHistory, "hisoka", record = true),
        listOf("hisoka", "GEEK ALEATORIO", "Dio"))
    check("historico procurar duplicado sobe sem repetir",
        recentSearchAfter(listOf("goku", "hisoka"), "Hisoka", record = true),
        listOf("Hisoka", "goku"))
    check("historico procurar vazio nao grava",
        recentSearchAfter(ytHistory, "  ", record = true), ytHistory)
    check("historico excluir termo",
        removeRecentSearch(listOf("goku", "hisoka"), "GOKU"),
        listOf("hisoka"))
    check("historico excluir ausente nao muda",
        removeRecentSearch(ytHistory, "xpto"), ytHistory)
    // 1.13.1: termos separados por modo, sem vazamento.
    var modeTerms = DownloadModeTerms()
        .withTerm(youtubeMode = true, term = "goku")
    check("termo youtube nao vaza pro canal",
        modeTerms.termFor(youtubeMode = false), "")
    modeTerms = modeTerms.withTerm(youtubeMode = false, term = "dio")
    check("termo canal preservado", modeTerms.termFor(false), "dio")
    check("termo youtube preservado ao voltar",
        modeTerms.termFor(true), "goku")


    // ---- 1.12.1 busca própria: parse WEB/Music/HTML + cascata ----
    val webFixture = org.json.JSONObject(
        """
        {"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":
        {"sectionListRenderer":{"contents":[{"itemSectionRenderer":
        {"contents":[
          {"videoRenderer":{"videoId":"AAAAAAAAAAA",
            "title":{"runs":[{"text":"Goku Rap (Official Audio)"}]},
            "ownerText":{"runs":[{"text":"Canal Geek - Topic",
              "navigationEndpoint":{"browseEndpoint":
              {"browseId":"UC1234567890123456789012"}}}]},
            "lengthText":{"simpleText":"4:31"},
            "viewCountText":{"simpleText":"1.462.848 visualizações"},
            "publishedTimeText":{"simpleText":"há 1 ano"},
            "ownerBadges":[{"metadataBadgeRenderer":
              {"style":"BADGE_STYLE_TYPE_VERIFIED",
               "icon":{"iconType":"CHECK_CIRCLE_THICK"}}}]}},
          {"videoRenderer":{"videoId":"BBBBBBBBBBB",
            "title":{"simpleText":"Goku edit rápido"},
            "lengthText":{"simpleText":"0:45"},
            "viewCountText":{"simpleText":"73 visualizações"}}},
          {"reelItemRenderer":{"videoId":"CCCCCCCCCCC",
            "headline":{"simpleText":"Goku shorts"},
            "viewCountText":{"simpleText":"1,2 mi de visualizações"}}},
          {"continuationItemRenderer":{"continuationEndpoint":
            {"continuationCommand":{"token":"TOKEN_WEB_1"}}}}
        ]}}]}}}}}
        """.trimIndent()
    )
    val webPage = parseYtWebSearch(webFixture)
    check("busca web parse itens", webPage.hits.size, 3)
    check("busca web parse titulo", webPage.hits[0].title,
        "Goku Rap (Official Audio)")
    check("busca web parse canal id", webPage.hits[0].channelId,
        "UC1234567890123456789012")
    check("busca web parse duracao", webPage.hits[0].durationSeconds, 271L)
    check("busca web parse views", webPage.hits[0].viewCount, 1462848L)
    check("busca web parse verificado", webPage.hits[0].uploaderVerified,
        true)
    check("busca web parse idade", webPage.hits[0].publishedText, "há 1 ano")
    check("busca web curto vira short", webPage.hits[1].isShort, true)
    check("busca web reel vira short", webPage.hits[2].isShort, true)
    check("busca web continuacao", webPage.continuation, "TOKEN_WEB_1")

    val musicFixture = org.json.JSONObject(
        """
        {"contents":{"tabbedSearchResultsRenderer":{"tabs":[{"tabRenderer":
        {"content":{"sectionListRenderer":{"contents":[
        {"musicShelfRenderer":{"title":{"runs":[{"text":"Músicas"}]},
         "contents":[
          {"musicResponsiveListItemRenderer":{
            "flexColumns":[
              {"musicResponsiveListItemFlexColumnRenderer":{"text":
                {"runs":[{"text":"GOKU RAP",
                  "navigationEndpoint":{"watchEndpoint":
                  {"videoId":"DDDDDDDDDDD"}}}]}}},
              {"musicResponsiveListItemFlexColumnRenderer":{"text":
                {"runs":[
                  {"text":"Zoiket","navigationEndpoint":
                    {"browseEndpoint":
                    {"browseId":"UCabcdefghijklmnopqrstuv"}}},
                  {"text":" • "},
                  {"text":"GOKU RAP","navigationEndpoint":
                    {"browseEndpoint":{"browseId":"MPREb_album"}}},
                  {"text":" • "},
                  {"text":"4:11"}]}}},
              {"musicResponsiveListItemFlexColumnRenderer":{"text":
                {"runs":[{"text":"Tocou 1,2 mi vezes"}]}}}
            ]}}
         ],
         "continuations":[{"nextContinuationData":
           {"continuation":"TOKEN_MUSIC_1"}}]}}
        ]}}}}]}}}
        """.trimIndent()
    )
    val musicPage = parseYtMusicSearch(musicFixture)
    check("busca music parse itens", musicPage.hits.size, 1)
    check("busca music parse titulo", musicPage.hits[0].title, "GOKU RAP")
    check("busca music parse artista", musicPage.hits[0].channelName,
        "Zoiket")
    check("busca music parse artista id", musicPage.hits[0].channelId,
        "UCabcdefghijklmnopqrstuv")
    check("busca music parse duracao", musicPage.hits[0].durationSeconds,
        251L)
    check("busca music parse tocou", musicPage.hits[0].viewCount,
        1200000L)
    check("busca music marca fonte", musicPage.hits[0].fromMusicSongs,
        true)
    check("busca music continuacao", musicPage.continuation,
        "TOKEN_MUSIC_1")

    val htmlFixture = "<html><script>var ytInitialData = " +
        webFixture.toString() +
        ";</script><script>var x = {\"a\":\"} nao fecha\"};</script></html>"
    val fromHtml = extractYtInitialData(htmlFixture)
    check("busca html extrai initial data", fromHtml != null, true)
    check("busca html parse igual web",
        fromHtml?.let { parseYtWebSearch(it).hits.size }, 3)
    check("busca html sem dados", extractYtInitialData("<html></html>"),
        null)

    // Cascata: primeira fonte falha, segunda entrega; log registra.
    val cascadeLog = ArrayList<String>()
    val cascade = runSearchCascade<List<String>>(
        attempts = listOf(
            "innertube" to {
                throw DownloadException(
                    "O YouTube respondeu com erro 429.", httpCode = 429
                )
            },
            "extractor" to { listOf("hit") },
            "html" to { listOf("nunca") }
        ),
        isEmpty = { it.isEmpty() },
        log = { cascadeLog.add(it) }
    )
    check("cascata para na primeira que entrega", cascade.value,
        listOf("hit"))
    check("cascata fonte", cascade.source, "extractor")
    check("cascata erro registrado", cascade.errors.size, 1)
    check("cascata erro bot", cascade.errors[0].kind,
        SearchFailureKind.BOT)
    check("cascata log tem causa",
        cascadeLog.any { it.contains("innertube") && it.contains("429") },
        true)
    // Todas vazias sem erro = sem resultado de verdade, sem erro.
    val cascadeEmpty = runSearchCascade<List<String>>(
        attempts = listOf(
            "a" to { emptyList<String>() },
            "b" to { emptyList<String>() }
        ),
        isEmpty = { it.isEmpty() }
    )
    check("cascata vazia sem erro", cascadeEmpty.errors.size, 0)
    check("cascata vazia valor", cascadeEmpty.value, emptyList<String>())

    check("classifica rede",
        classifySearchFailure(java.io.IOException("timeout")),
        SearchFailureKind.NETWORK)
    check("classifica bot por mensagem",
        classifySearchFailure(
            DownloadException("Faça login para confirmar que você " +
                "não é um bot")
        ),
        SearchFailureKind.BOT)
    check("classifica inesperado",
        classifySearchFailure(IllegalStateException("x")),
        SearchFailureKind.UNEXPECTED)
    check("mensagem erro rede",
        ytSearchErrorMessage(
            listOf(
                SearchAttemptError(
                    "innertube", SearchFailureKind.NETWORK, "x"
                )
            )
        ).contains("Sem conexão"), true)
    check("mensagem erro bot",
        ytSearchErrorMessage(
            listOf(
                SearchAttemptError(
                    "innertube", SearchFailureKind.BOT, "x"
                )
            )
        ).contains("bot check"), true)

    // ---- 1.12.1 Sem Shorts ----
    val shortsRows = listOf(
        VideoItem("AAAAAAAAAAA", "Música longa", durationText = "4:31"),
        VideoItem("BBBBBBBBBBB", "Short marcado", isShort = true),
        VideoItem("CCCCCCCCCCC", "Vídeo de 45s", durationText = "0:45"),
        VideoItem("DDDDDDDDDDD", "Outra longa", durationText = "3:00")
    )
    val (keptRows, hiddenShorts) = DownloadListOps.hideShorts(shortsRows) {
        ChannelRulesOps.isShortVideo(it)
    }
    check("sem shorts mantem longos", keptRows.map { it.videoId },
        listOf("AAAAAAAAAAA", "DDDDDDDDDDD"))
    check("sem shorts conta ocultados", hiddenShorts, 2)
    check("sem shorts lista vazia",
        DownloadListOps.hideShorts(emptyList<VideoItem>()) { true },
        emptyList<VideoItem>() to 0)

    // ---- 2.12.0 navegação única no topo ----
    check("nav abre em musicas", TopNavLogic.START, NavDest.MUSICAS)
    check("nav ordem quatro itens topo", TopNavLogic.ORDER.map { it.label },
        listOf("Músicas", "Baixar", "Playlists", "Artistas"))
    check("nav quatro destinos", TopNavLogic.ORDER.size, 4)
    check("nav destino antigo removido cai em musicas",
        listOf(
            TopNavLogic.fromName("PASTAS"),
            TopNavLogic.fromName("ALBUNS"),
            TopNavLogic.fromName("FAVORITAS"),
            TopNavLogic.fromName("RECENTES")
        ), List(4) { NavDest.MUSICAS })
    check("nav voltar de baixar", TopNavLogic.backTarget(NavDest.BAIXAR),
        NavDest.MUSICAS)
    check("nav voltar de playlists",
        TopNavLogic.backTarget(NavDest.PLAYLISTS), NavDest.MUSICAS)
    check("nav voltar de musicas sai",
        TopNavLogic.backTarget(NavDest.MUSICAS), null)
    check("nav destino desconhecido",
        TopNavLogic.fromName("XPTO"), NavDest.MUSICAS)
    check("batida cinco estilos distintos",
        Appearance.BEAT_STYLES.size to
            Appearance.BEAT_LABELS.distinct().size, 5 to 5)
    check("batida estilo invalido volta barras",
        Appearance(beatStyle = "xpto").normalized().beatStyle,
        Appearance.BEAT_BARS)
    check("batida estimada nunca morta",
        (0..40).all {
            BeatOps.estimatedEnergy(it * 250) in 0.15f..1f
        }, true)
    check("batida estimada varia com a posicao",
        BeatOps.estimatedEnergy(0) !=
            BeatOps.estimatedEnergy(700), true)
    check("nav destino playlists",
        TopNavLogic.fromName("PLAYLISTS"), NavDest.PLAYLISTS)

    // ---- 1.13.0 fila de streaming ----
    check("stream proxima", StreamQueueLogic.nextIndex(0, 3, false, 0, false), 1)
    check("stream fim sem repetir",
        StreamQueueLogic.nextIndex(2, 3, false, 0, false), -1)
    check("stream repetir tudo volta",
        StreamQueueLogic.nextIndex(2, 3, false, 1, false), 0)
    check("stream repetir uma segura",
        StreamQueueLogic.nextIndex(1, 3, false, 2, false), 1)
    check("stream repetir uma manual avanca",
        StreamQueueLogic.nextIndex(1, 3, false, 2, true), 2)
    check("stream aleatorio difere",
        StreamQueueLogic.nextIndex(
            1, 5, true, 0, false, kotlin.random.Random(7)
        ) != 1, true)
    check("stream anterior volta de verdade",
        StreamQueueLogic.prevIndex(2, 3), 1)
    check("stream anterior no inicio gira",
        StreamQueueLogic.prevIndex(0, 3), 2)
    check("stream anterior fila vazia",
        StreamQueueLogic.prevIndex(0, 0), -1)
    check("stream tempo", StreamQueueLogic.formatTime(65_000), "1:05")
    check("stream tempo zero", StreamQueueLogic.formatTime(0), "0:00")


    // ---- 1.14.0 atualização dentro do app (item 61) ----
    val updJson = """{"versionCode":34,"versionName":"1.14.1","apkUrl":"https://drive.usercontent.google.com/download?id=1Ax8XJcnob21FhWu49_t9dQ4ZO450BVwC&export=download&confirm=t","notes":"Novidades","sha256":"abc123","size":5037130}"""
    val upd = UpdateLogic.parse(updJson)
    check("update parse codigo", upd?.versionCode, 34)
    check("update parse nome", upd?.versionName, "1.14.1")
    check("update parse hash", upd?.sha256, "abc123")
    check("update parse tamanho", upd?.size, 5037130L)
    val updSemHash = UpdateLogic.parse(
        """{"versionCode":34,"versionName":"1.14.1","apkUrl":"https://drive.google.com/uc?id=1Ax8XJcnob21FhWu49_t9dQ4ZO450BVwC","notes":"x"}""")
    check("update parse sem hash", updSemHash?.sha256, "")
    check("update parse sem tamanho", updSemHash?.size, 0L)
    check("update parse invalido", UpdateLogic.parse("nao e json"), null)
    check("update parse sem codigo",
        UpdateLogic.parse("""{"apkUrl":"https://drive.google.com/x"}"""), null)
    check("update avisa maior",
        UpdateLogic.decide(33, 34, 0, false), UpdateLogic.Decision.SHOW)
    check("update igual nao avisa",
        UpdateLogic.decide(33, 33, 0, false), UpdateLogic.Decision.UP_TO_DATE)
    check("update menor nao avisa",
        UpdateLogic.decide(33, 32, 0, true), UpdateLogic.Decision.UP_TO_DATE)
    check("update adiada nao insiste",
        UpdateLogic.decide(33, 34, 34, false), UpdateLogic.Decision.POSTPONED)
    check("update mais nova que adiada avisa",
        UpdateLogic.decide(33, 35, 34, false), UpdateLogic.Decision.SHOW)
    check("update manual ignora adiada",
        UpdateLogic.decide(33, 34, 34, true), UpdateLogic.Decision.SHOW)
    check("update throttle primeira vez",
        UpdateLogic.shouldCheckNow(0, 1_000_000), true)
    check("2.7.1 throttle dentro de 30 min",
        UpdateLogic.shouldCheckNow(
            1_000_000, 1_000_000 + 29L * 60_000L), false)
    check("2.7.1 throttle depois de 30 min",
        UpdateLogic.shouldCheckNow(
            1_000_000, 1_000_000 + 30L * 60_000L), true)
    check("2.7.1 throttle uma hora ja consulta",
        UpdateLogic.shouldCheckNow(1_000_000, 1_000_000 + 3_600_000), true)
    check("2.7.1 intervalo silencioso 30 min",
        UpdateLogic.CHECK_INTERVAL_MS, 30L * 60L * 1000L)
    check("update url do repositorio confiavel",
        UpdateLogic.isTrustedApkUrl(UpdateLogic.apkUrlFor("2.18.0")), true)
    check("update url outro site recusada", UpdateLogic.isTrustedApkUrl(
        "https://example.com/sol-player.apk"), false)
    check("update url http recusada", UpdateLogic.isTrustedApkUrl(
        UpdateLogic.apkUrlFor("2.18.0").replace("https:", "http:")), false)
    check("update url outro repositorio recusada",
        UpdateLogic.isTrustedApkUrl(
            "https://raw.githubusercontent.com/outro/app/main/apk/x.apk"),
        false)
    check("update url fora da pasta apk recusada",
        UpdateLogic.isTrustedApkUrl(
            UpdateChecker.UPDATE_BASE_URL + "../x.apk"), false)
    check("update redireciona para o github",
        UpdateLogic.isTrustedRedirect(
            "https://release-assets.githubusercontent.com/arquivo"), true)
    check("update redireciona para fora recusado",
        UpdateLogic.isTrustedRedirect("https://example.com/x"), false)
    check("update apk de verdade",
        UpdateLogic.looksLikeApk(byteArrayOf(0x50, 0x4B, 3, 4)), true)
    check("update html nao e apk",
        UpdateLogic.looksLikeApk("<htm".toByteArray()), false)
    check("update vazio nao e apk",
        UpdateLogic.looksLikeApk(ByteArray(0)), false)

    // ---- 1.15.0 temas da área Baixar ----
    check("tema baixar padrao classico",
        Appearance().downloadTheme, Appearance.DOWNLOAD_CLASSIC)
    check("tema baixar lista valido",
        Appearance(downloadTheme = "lista_elegante").normalized().downloadTheme,
        Appearance.DOWNLOAD_LIST)
    check("tema baixar desconhecido cai no classico",
        Appearance(downloadTheme = "neon").normalized().downloadTheme,
        Appearance.DOWNLOAD_CLASSIC)
    check("temas baixar quatro opcoes",
        Appearance.DOWNLOAD_THEMES.size, 4)
    check("temas baixar rotulos",
        Appearance.DOWNLOAD_THEME_LABELS.size, 4)
    check("temas baixar descricoes",
        Appearance.DOWNLOAD_THEME_DESCRIPTIONS.size, 4)

    // ---- 1.15.1 Aparência do Baixar separada da principal ----
    check("ajuda tema baixar mora na engrenagem do Baixar",
        HelpCatalog.get("tema_baixar")!!.body
            .contains("engrenagem da tela Baixar"), true)
    check("ajuda personalizacao geral cor vermelha e temas",
        HelpCatalog.get("aparencia")!!.body.let {
            it.contains("vermelho com fundo preto é o padrão") &&
                it.contains("multicolorido são só") &&
                it.contains("salve em Temas")
        }, true)
    check("fallback tema lista volta classico",
        DownloadThemeSafety.shouldFallback(Appearance.DOWNLOAD_LIST), true)
    check("fallback tema grade volta classico",
        DownloadThemeSafety.shouldFallback(Appearance.DOWNLOAD_GRID), true)
    check("fallback tema banner volta classico",
        DownloadThemeSafety.shouldFallback(Appearance.DOWNLOAD_BANNER), true)
    check("fallback classico nao volta",
        DownloadThemeSafety.shouldFallback(Appearance.DOWNLOAD_CLASSIC), false)
    check("fallback tema efetivo classico",
        DownloadThemeSafety.themeAfterFailure(Appearance.DOWNLOAD_GRID),
        Appearance.DOWNLOAD_CLASSIC)

    // ---- 1.15.0 fila visível (63): mover para a frente ----
    val qItem = { id: String, audio: Boolean ->
        PendingDownload(videoId = id, title = id, isAudio = audio,
            channelId = "c", channelName = "Canal")
    }
    val queue3 = listOf(qItem("a", true), qItem("b", true), qItem("c", false))
    check("fila frente sem atual",
        PendingQueueOps.moveToFront(queue3, "c", false).map { it.videoId },
        listOf("c", "a", "b"))
    check("fila frente vira proximo do atual",
        PendingQueueOps.moveToFront(queue3, "c", false, "a", true)
            .map { it.videoId },
        listOf("a", "c", "b"))
    check("fila frente atual nao mexe",
        PendingQueueOps.moveToFront(queue3, "a", true, "a", true)
            .map { it.videoId },
        listOf("a", "b", "c"))
    check("fila frente inexistente nao mexe",
        PendingQueueOps.moveToFront(queue3, "z", true).map { it.videoId },
        listOf("a", "b", "c"))
    check("fila frente mesmo video outro formato",
        PendingQueueOps.moveToFront(
            listOf(qItem("a", true), qItem("a", false)), "a", false, "a", true
        ).map { it.isAudio },
        listOf(true, false))

    // ---- 1.15.0 backup portátil (60) ----
    val songA = Song(10, "Coral da Agonia", "BLXCK", "BLXCK", 1, 343000, "", "", "")
    val songB = Song(11, "Geek Aleatório", "UNIONZ GEEK", "UNIONZ GEEK", 2, 270000, "", "", "")
    val songC = Song(12, "Coral da Agonia", "Outro Canal", "Outro", 3, 343000, "", "", "")
    val portableLibrary = listOf(songA, songB, songC)
    check("portatil casa por id compativel",
        PortableBackupOps.match(
            listOf(Backup.SongRef(id = 11, title = "Geek Aleatório",
                artist = "UNIONZ GEEK", durationMs = 270000)), portableLibrary
        ).matchedIds, listOf(11L))
    // 2.16.2: id de outro celular sem metadados compatíveis não casa
    // com a música errada; fica pendente.
    check("portatil id incompativel nao casa errado",
        PortableBackupOps.match(
            listOf(Backup.SongRef(id = 11, title = "x")), portableLibrary
        ).matchedIds, emptyList<Long>())
    check("portatil casa por nome e artista sem id",
        PortableBackupOps.match(
            listOf(Backup.SongRef(title = "coral da agonia", artist = "blxck",
                durationMs = 342000)), portableLibrary
        ).matchedIds, listOf(10L))
    check("portatil artista diferente nao casa",
        PortableBackupOps.match(
            listOf(Backup.SongRef(title = "Coral da Agonia",
                artist = "Ninguém", durationMs = 343000)), portableLibrary
        ).matchedIds, emptyList<Long>())
    check("portatil duracao longe nao casa",
        PortableBackupOps.match(
            listOf(Backup.SongRef(title = "Geek Aleatório",
                artist = "UNIONZ GEEK", durationMs = 100000)), portableLibrary
        ).matchedIds, emptyList<Long>())
    check("portatil sem artista casa pelo titulo",
        PortableBackupOps.match(
            listOf(Backup.SongRef(title = "Geek Aleatorio")), portableLibrary
        ).matchedIds, listOf(11L))
    val unmatchedResult = PortableBackupOps.match(
        listOf(Backup.SongRef(title = "Não Existe", artist = "Alguém")),
        portableLibrary
    )
    check("portatil nao encontrada vira pendente",
        unmatchedResult.unmatched.size, 1)
    check("portatil duplicada entra uma vez",
        PortableBackupOps.match(
            listOf(
                Backup.SongRef(id = 10, title = "Coral da Agonia"),
                Backup.SongRef(title = "Coral da Agonia", artist = "BLXCK")
            ), portableLibrary
        ).matchedIds, listOf(10L))
    check("portatil refs da biblioteca",
        PortableBackupOps.refsFor(listOf(10L, 99L), portableLibrary)
            .map { it.title },
        listOf("Coral da Agonia", ""))

    // Backup v3: round-trip com refs + tema; v1/v2 continuam lendo.
    val backupV3 = Backup.buildJson(
        Backup.Data(
            channels = emptyList(),
            playlists = mapOf("Favoritas do treino" to listOf(10L)),
            favoriteIds = setOf(11L),
            settings = Backup.Settings(
                downloadTheme = Appearance.DOWNLOAD_GRID
            ),
            playlistRefs = mapOf(
                "Favoritas do treino" to listOf(
                    Backup.SongRef(10, "Coral da Agonia", "BLXCK",
                        "BLXCK", 343000)
                )
            ),
            favoriteRefs = listOf(
                Backup.SongRef(11, "Geek Aleatório", "UNIONZ GEEK",
                    "UNIONZ GEEK", 270000)
            )
        )
    )
    val parsedV3 = Backup.parseJson(backupV3)
    check("backup v3 versao no json",
        backupV3.contains("\"backupVersion\": 3"), true)
    check("backup v3 refs playlist",
        parsedV3?.playlistRefs?.get("Favoritas do treino")
            ?.firstOrNull()?.title, "Coral da Agonia")
    check("backup v3 refs favoritas",
        parsedV3?.favoriteRefs?.firstOrNull()?.artist, "UNIONZ GEEK")
    check("backup v3 tema baixar",
        parsedV3?.settings?.downloadTheme, Appearance.DOWNLOAD_GRID)
    check("backup v3 ids antigos preservados",
        parsedV3?.playlists?.get("Favoritas do treino"), listOf(10L))
    val parsedV1 = Backup.parseJson(
        """{"app":"Sol Player","backupVersion":1,"channels":[],
        "playlists":{"Antiga":[10,11]},"favorites":[11]}"""
    )
    check("backup v1 importa",
        parsedV1?.playlists?.get("Antiga"), listOf(10L, 11L))
    check("backup v1 sem refs",
        parsedV1?.playlistRefs?.isEmpty(), true)
    check("backup v1 sem settings", parsedV1?.settings, null)
    val parsedDamaged = Backup.parseJson(
        """{"backupVersion":3,"channels":[],
        "playlists":{"X":[10,"lixo",-5,null]},
        "playlist_songs":{"X":[{"id":10,"title":"Coral da Agonia",
        "artist":"BLXCK","duration_ms":343000},"lixo",null,
        {"title":""},"7",{"id":0,"title":"Geek Aleatório",
        "artist":"UNIONZ GEEK"}]},
        "favorite_songs":[11,{"title":"Geek Aleatório"}],
        "favorites":[11],"settings":{"download_theme":"banner_cards"}}"""
    )
    check("backup danificado refs validas",
        parsedDamaged?.playlistRefs?.get("X")?.map { it.title },
        listOf("Coral da Agonia", "", "Geek Aleatório"))
    check("backup danificado ids filtrados",
        parsedDamaged?.playlists?.get("X"), listOf(10L))
    check("backup danificado tema",
        parsedDamaged?.settings?.downloadTheme,
        Appearance.DOWNLOAD_BANNER)
    check("backup danificado favoritas refs",
        parsedDamaged?.favoriteRefs?.size, 2)
    // Reencaixe completo: backup de outro celular (ids diferentes).
    val otherPhone = Backup.parseJson(
        """{"backupVersion":3,"channels":[],
        "playlists":{"Treino":[777,888]},
        "playlist_songs":{"Treino":[
        {"id":777,"title":"Coral da Agonia","artist":"BLXCK",
        "duration_ms":343500},
        {"id":888,"title":"Música Que Não Tenho","artist":"Alguém"}]},
        "favorites":[],"favorite_songs":[]}"""
    )
    val rematch = PortableBackupOps.match(
        otherPhone?.playlistRefs?.get("Treino") ?: emptyList(), portableLibrary
    )
    check("backup outro celular encaixa por nome",
        rematch.matchedIds, listOf(10L))
    check("backup outro celular pendente",
        rematch.unmatched.map { it.title },
        listOf("Música Que Não Tenho"))
    check("pendentes sem duplicar",
        PortablePendingStore.mergeRefs(
            listOf(Backup.SongRef(title = "A", artist = "B")),
            listOf(
                Backup.SongRef(title = "a", artist = "b"),
                Backup.SongRef(title = "C", artist = "D")
            )
        ).size, 2)



    // ---- 1.16.0 customização granular da área Baixar ----
    // Migração: tema da 1.15.x vira opções equivalentes, mesmo visual.
    check("migracao classico padrao",
        Appearance(downloadTheme = "classico").normalized()
            .effectiveDownload(),
        DownloadAppearance.default())
    val migratedList = Appearance(downloadTheme = "lista_elegante")
        .normalized().effectiveDownload()
    check("migracao lista preset", migratedList.preset,
        Appearance.DOWNLOAD_LIST)
    check("migracao lista layout", migratedList.layout,
        DownloadAppearance.LAYOUT_LISTA)
    check("migracao lista sem cartao", migratedList.cardStyle,
        DownloadAppearance.CARD_SEM)
    check("migracao lista redondo", migratedList.actions,
        DownloadAppearance.ACTIONS_REDONDO)
    check("migracao lista miniatura media 132x78",
        migratedList.thumbSpec(),
        DownloadAppearance.ThumbSpec(152, 86, 12))
    check("migracao lista avatares grandes", migratedList.channelStyle,
        DownloadAppearance.CHANNEL_AVATARES)
    val migratedBanner = Appearance(downloadTheme = "banner_cards")
        .normalized().effectiveDownload()
    check("migracao banner cards", migratedBanner.layout,
        DownloadAppearance.LAYOUT_CARDS)
    check("migracao banner destaque", migratedBanner.showBanner, true)
    check("migracao banner titulo grande", migratedBanner.showBigTitle,
        true)
    check("migracao banner miniatura 168",
        migratedBanner.thumbSpec().heightDp, 202)
    val migratedGrid = Appearance(downloadTheme = "grade_capas")
        .normalized().effectiveDownload()
    check("migracao grade layout", migratedGrid.layout,
        DownloadAppearance.LAYOUT_GRADE)
    check("migracao grade miniatura 150",
        migratedGrid.thumbSpec().heightDp, 172)
    check("migracao tema desconhecido classico",
        Appearance(downloadTheme = "neon").normalized()
            .effectiveDownload().preset,
        Appearance.DOWNLOAD_CLASSIC)
    // Presets novos: 12 atalhos, todos normalizados e distintos.
    check("presets quatorze atalhos",
        DownloadAppearance.PRESET_IDS.size, 14)
    check("presets rotulos quatorze",
        DownloadAppearance.PRESET_LABELS.size, 14)
    check("presets descricoes quatorze",
        DownloadAppearance.PRESET_DESCRIPTIONS.size, 14)
    for (presetId in DownloadAppearance.PRESET_IDS) {
        val preset = DownloadAppearance.presetFor(presetId)
        check("preset $presetId normalizado", preset.normalized(), preset)
        check("preset $presetId id", preset.preset, presetId)
    }
    check("preset streaming quadrada sem cartao",
        DownloadAppearance.presetFor(
            DownloadAppearance.PRESET_STREAMING
        ).let { it.thumbShape to it.cardStyle },
        DownloadAppearance.SHAPE_RETANGULAR to
            DownloadAppearance.CARD_SEM)
    check("preset compacto denso enxuto",
        DownloadAppearance.presetFor(
            DownloadAppearance.PRESET_COMPACTO
        ).let { it.density to it.actions },
        DownloadAppearance.DENSITY_COMPACTA to
            DownloadAppearance.ACTIONS_ENXUTO)
    check("preset foco capa grade quadrada grande",
        DownloadAppearance.presetFor(
            DownloadAppearance.PRESET_FOCO_CAPA
        ).let { listOf(it.layout, it.thumbSize, it.thumbShape) },
        listOf(
            DownloadAppearance.LAYOUT_GRADE,
            DownloadAppearance.THUMB_GRANDE,
            DownloadAppearance.SHAPE_RETANGULAR
        ))
    check("preset cinema titulo sobre arte",
        DownloadAppearance.presetFor(
            DownloadAppearance.PRESET_CINEMA
        ).titleOverThumb, true)
    check("preset editorial banner enorme separados",
        DownloadAppearance.presetFor(
            DownloadAppearance.PRESET_EDITORIAL
        ).let {
            listOf(it.showBanner, it.thumbSize, it.actions)
        },
        listOf(
            true, DownloadAppearance.THUMB_GRANDE,
            DownloadAppearance.ACTIONS_SEPARADOS
        ))
    check("preset galeria quase sem meta",
        DownloadAppearance.presetFor(
            DownloadAppearance.PRESET_GALERIA
        ).let { listOf(it.showMeta, it.showDuration, it.showBadges) },
        listOf(false, false, false))
    check("preset claro baixar segue o aplicativo",
        DownloadAppearance.presetFor(
            DownloadAppearance.PRESET_CLARO
        ).backgroundId, "")
    check("preset neon contorno baixar segue aplicativo",
        DownloadAppearance.presetFor(
            DownloadAppearance.PRESET_NEON
        ).let { it.cardStyle to it.backgroundId },
        DownloadAppearance.CARD_CONTORNO to "")
    // Preset depois personalizado; tocar na mesma opção não descola.
    val appliedGrid = DownloadAppearance.presetFor(
        Appearance.DOWNLOAD_GRID
    )
    check("preset mesma opcao mantem atalho",
        appliedGrid.customized { it.copy(layout = it.layout) }.preset,
        Appearance.DOWNLOAD_GRID)
    val customizedGrid = appliedGrid.customized {
        it.copy(showBadges = !it.showBadges)
    }
    check("ajustar vira personalizado", customizedGrid.preset,
        DownloadAppearance.PERSONALIZADO)
    check("personalizado mantem o resto", customizedGrid.layout,
        DownloadAppearance.LAYOUT_GRADE)
    check("personalizado resumo",
        customizedGrid.summaryLabel().startsWith("Personalizado"),
        true)
    check("voltar ao padrao classico",
        DownloadAppearance.default().preset,
        Appearance.DOWNLOAD_CLASSIC)
    // Valores desconhecidos caem no seguro, sem quebrar.
    val damagedDl = DownloadAppearance(
        preset = "xyz", layout = "diagonal", thumbSize = "gigante",
        thumbShape = "triangulo", cardStyle = "neon",
        density = "apertada", actions = "nenhum", titleLines = 9,
        channelStyle = "foto", tabsStyle = "circular",
        backgroundId = "arco-iris"
    ).normalized()
    check("opcoes desconhecidas seguras",
        listOf(
            damagedDl.preset, damagedDl.layout, damagedDl.thumbSize,
            damagedDl.actions, damagedDl.backgroundId
        ),
        listOf(
            DownloadAppearance.PERSONALIZADO,
            DownloadAppearance.LAYOUT_LISTA,
            DownloadAppearance.THUMB_GRANDE,
            DownloadAppearance.ACTIONS_SEPARADOS, ""
        ))
    check("linhas titulo limitadas", damagedDl.titleLines, 3)
    // Persistência ida/volta pelo modelo + Appearance (normalização).
    val customDl = DownloadAppearance.presetFor(
        DownloadAppearance.PRESET_CINEMA
    ).customized {
        it.copy(
            density = DownloadAppearance.DENSITY_COMPACTA,
            showBadges = false, titleLines = 3
        )
    }
    val dlRoundTrip = Appearance(
        downloadTheme = Appearance.DOWNLOAD_GRID, download = customDl
    ).normalized()
    check("persistencia opcoes ida e volta",
        dlRoundTrip.effectiveDownload(), customDl)
    check("persistencia tema antigo preservado no personalizado",
        dlRoundTrip.downloadTheme, Appearance.DOWNLOAD_GRID)
    check("reset principal nao mexe no baixar",
        Appearance(
            downloadTheme = dlRoundTrip.downloadTheme,
            download = dlRoundTrip.effectiveDownload()
        ).normalized().effectiveDownload(), customDl)
    // Rede de segurança de qualquer combinação.
    check("fallback personalizado volta padrao",
        DownloadThemeSafety.shouldFallback(customDl), true)
    check("fallback padrao nao volta",
        DownloadThemeSafety.shouldFallback(
            DownloadAppearance.default()
        ), false)
    check("fallback visual seguro classico",
        DownloadThemeSafety.downloadAfterFailure(customDl),
        DownloadAppearance.default())
    // Backup com chaves novas, sem chaves e com lixo.
    val backupDl = Backup.buildJson(
        Backup.Data(
            channels = emptyList(), playlists = emptyMap(),
            favoriteIds = emptySet(),
            settings = Backup.Settings(
                downloadTheme = Appearance.DOWNLOAD_GRID,
                downloadAppearance = customDl
            )
        )
    )
    check("backup leva opcoes baixar",
        Backup.parseJson(backupDl)?.settings?.downloadAppearance,
        customDl)
    check("backup leva tema antigo junto",
        Backup.parseJson(backupDl)?.settings?.downloadTheme,
        Appearance.DOWNLOAD_GRID)
    val backupOldTheme = Backup.parseJson(
        """{"backupVersion":3,"channels":[],"playlists":{},
        "favorites":[],"settings":{"download_theme":"lista_elegante"}}"""
    )
    check("backup antigo sem opcoes novas",
        backupOldTheme?.settings?.downloadAppearance, null)
    check("backup antigo tema preservado",
        backupOldTheme?.settings?.downloadTheme,
        Appearance.DOWNLOAD_LIST)
    val backupDamagedDl = Backup.parseJson(
        """{"backupVersion":3,"channels":[],"playlists":{},
        "favorites":[],"settings":{"download_theme":"grade_capas",
        "download_appearance":{"preset":"cinema","layout":"grade_capas",
        "thumb_size":"enorme","actions":"redondo","title_lines":99,
        "show_badges":"lixo","campo_novo":123}}}"""
    )
    check("backup opcoes danificadas toleradas",
        backupDamagedDl?.settings?.downloadAppearance?.let {
            listOf(it.preset, it.thumbSize, it.titleLines.toString())
        },
        listOf(
            DownloadAppearance.PRESET_CINEMA,
            DownloadAppearance.THUMB_GRANDE, "3"
        ))
    // Ajudas novas no catálogo.
    for (helpKey in listOf(
        "baixar_layout", "baixar_cartao",
        "baixar_densidade", "baixar_botoes", "baixar_mostrar",
        "baixar_canais", "baixar_cor"
    )) {
        check("ajuda $helpKey existe",
            HelpCatalog.get(helpKey) != null, true)
    }
    check("preset poster grade retrato titulo sobre arte",
        DownloadAppearance.presetFor(
            DownloadAppearance.PRESET_POSTER
        ).let {
            listOf(it.layout, it.thumbShape, it.titleOverThumb.toString())
        },
        listOf(
            DownloadAppearance.LAYOUT_GRADE,
            DownloadAppearance.SHAPE_RETANGULAR, "true"
        ))
    check("miniatura poster grade grande retrato",
        DownloadAppearance.presetFor(
            DownloadAppearance.PRESET_POSTER
        ).thumbSpec(),
        DownloadAppearance.ThumbSpec(0, 172, 12))
    check("preset vidro cartao vidro baixar segue aplicativo",
        DownloadAppearance.presetFor(
            DownloadAppearance.PRESET_VIDRO
        ).let { it.cardStyle to it.backgroundId },
        DownloadAppearance.CARD_VIDRO to "")
    check("ajuda tema baixar aponta personalizacao e temas dele",
        HelpCatalog.get("tema_baixar")!!.body.let {
            it.contains("Personalização geral") &&
                it.contains("salve em") &&
                !it.contains("Pôster e Vidro")
        }, true)
    check("ajuda botoes garante funcoes",
        HelpCatalog.get("baixar_botoes")!!.body.contains("MP4"), true)

    // ---- 2.0.0: Multi Play (nome e ícone novos, tudo preservado) ----
    check("backup feito como Multiplayer continua importando",
        Backup.parseJson(
            Backup.buildJson(Backup.Data(emptyList(), emptyMap(), emptySet()))
                .replace("Multi Music", "Multiplayer")
        ) != null, true)
    check("backup novo leva nome Multi Music",
        Backup.buildJson(Backup.Data(emptyList(), emptyMap(), emptySet())).contains("\"app\": \"Multi Music\""),
        true)
    check("backup era Sol Player ainda importa",
        Backup.parseJson(
            """{"app":"Sol Player","backupVersion":3,"channels":[],
            "playlists":{},"favorites":[],
            "settings":{"theme_id":"ambar"}}"""
        )?.settings?.themeId, "ambar")
    check("backup Guren Player ainda importa",
        Backup.parseJson(
            """{"app":"Guren Player","backupVersion":3,"channels":[],
               "playlists":{},"favorites":[]}"""
        ) != null, true)
    check("backup Multi Play importa",
        Backup.parseJson(
            """{"app":"Multi Play","backupVersion":3,"channels":[],
            "playlists":{},"favorites":[],
            "settings":{"theme_id":"turquesa"}}"""
        )?.settings?.themeId, "turquesa")
    check("autobackup restaura nome novo antes do antigo",
        AutoBackupPolicy.RESTORE_FILE_NAMES,
        listOf(
            "guren-player-backup.json", "guren-player-backup-anterior.json",
            "multi-play-backup.json", "multi-play-backup-anterior.json",
            "sol-player-backup.json", "sol-player-backup-anterior.json"
        ))
    check("autobackup reconhece arquivo antigo para limpar",
        AutoBackupPolicy.isBackupFileName("sol-player-backup.json"), true)
    check("autobackup reconhece arquivo novo",
        AutoBackupPolicy.isBackupFileName("multi-play-backup.json"), true)
    check("paleta dourado mantem id persistido",
        SolTheme.PALETTES.firstOrNull { it.id == "dourado" }?.label,
        "Dourado")
    check("ajudas sem nome antigo do app",
        HelpCatalog.entries.none {
            it.body.contains("Sol Player") ||
                it.body.contains("Multi Play")
        }, true)

    // ---- 2.1.0: temas do aplicativo inteiro + temas salvos ----
    val visualAtual = ThemeSnapshot(
        paletteId = "roxo",
        backgroundId = "roxo",
        appearance = Appearance(
            accentCustom = 0xFFE040FB.toInt(),
            cardStyle = Appearance.CARD_GLASS,
            coverShape = Appearance.COVER_CIRCLE,
            coverFill = Appearance.FILL_FULL,
            density = Appearance.DENSITY_COMPACT,
            fontSize = Appearance.FONT_LARGE,
            playerStyle = Appearance.PLAYER_CLASSIC,
            libraryLayout = Appearance.LAYOUT_GRID,
            animations = false,
            download = DownloadAppearance.presetFor(
                DownloadAppearance.PRESET_CINEMA
            ).customized { it.copy(showBadges = false) }
        )
    )
    // Captura/restauração completa (principal + Baixar) pelo JSON.
    val snapshotRoundTrip = AppThemes.snapshotFromJson(
        AppThemes.snapshotToJson(visualAtual)
    )
    check("tema captura e restaura visual completo",
        snapshotRoundTrip, visualAtual.normalized())
    check("tema mesmo visual ignora rotulo do baixar",
        visualAtual.sameVisualAs(
            visualAtual.copy(
                appearance = visualAtual.appearance.copy(
                    download = visualAtual.appearance
                        .effectiveDownload()
                        .copy(preset = DownloadAppearance.PRESET_NEON)
                )
            )
        ), true)
    // Os 14 prontos definem os dois lados e preservam a letra dele.
    check("layouts internos continuam 14",
        DownloadAppearance.PRESET_IDS.size, 14)
    check("descricoes temas app inteiro 14",
        AppThemes.PRESET_DESCRIPTIONS_WHOLE_APP.size, 14)
    for (presetId in DownloadAppearance.PRESET_IDS) {
        val preset = AppThemes.presetSnapshot(presetId, visualAtual)
        check("tema pronto $presetId define baixar",
            preset.appearance.effectiveDownload().preset, presetId)
        check("tema pronto $presetId preserva letra",
            preset.appearance.fontSize, Appearance.FONT_LARGE)
    }
    val temaClaro = AppThemes.presetSnapshot(
        DownloadAppearance.PRESET_CLARO, visualAtual
    )
    check("tema claro fundo claro no app inteiro",
        temaClaro.backgroundId, "claro")
    check("tema claro baixar segue o app",
        temaClaro.appearance.effectiveDownload().backgroundId, "")
    check("fundo claro existe no tema global",
        SolTheme.BACKGROUNDS.any { it.id == "claro" }, true)
    check("fundo vidro existe no tema global",
        SolTheme.BACKGROUNDS.any { it.id == "vidro" }, true)
    val temaNeon = AppThemes.presetSnapshot(
        DownloadAppearance.PRESET_NEON, visualAtual
    )
    check("tema neon preto e roxo da ilustracao",
        temaNeon.backgroundId to temaNeon.paletteId,
        "preto" to "roxo")
    val temaCompacto = AppThemes.presetSnapshot(
        DownloadAppearance.PRESET_COMPACTO, visualAtual
    )
    check("tema compacto denso na biblioteca",
        temaCompacto.appearance.density,
        Appearance.DENSITY_COMPACT)
    check("tema compacto tem cor propria azul",
        temaCompacto.paletteId, "azul")
    val temaClassico = AppThemes.presetSnapshot(
        Appearance.DOWNLOAD_CLASSIC, visualAtual
    )
    check("tema classico volta padrao app inteiro",
        temaClassico.paletteId to temaClassico.backgroundId,
        "ambar" to "grafite")
    // Migração: visual atual não muda ao virar snapshot/tema.
    check("migracao visual atual sem mudanca",
        visualAtual.normalized().sameVisualAs(visualAtual), true)
    // Salvar, renomear, duplicar, atualizar, excluir.
    var meusTemas = AppThemes.add(
        emptyList(),
        SavedTheme("t1", "  Meu   visual ", visualAtual, 10L)
    )!!
    check("tema salvo nome limpo", meusTemas[0].name, "Meu visual")
    meusTemas = AppThemes.add(
        meusTemas, SavedTheme("t2", "Meu visual", temaClaro, 11L)
    )!!
    check("tema nome duplicado vira unico",
        meusTemas[1].name, "Meu visual (2)")
    check("tema nome ocupado detectado",
        AppThemes.nameTaken(meusTemas, "meu visual"), true)
    meusTemas = AppThemes.rename(meusTemas, "t1", "Noite roxa")
    check("tema renomeado", meusTemas[0].name, "Noite roxa")
    meusTemas = AppThemes.duplicate(meusTemas, "t1", "t3", 12L)!!
    check("tema duplicado nome copia",
        meusTemas.last().name, "Noite roxa (cópia)")
    meusTemas = AppThemes.update(meusTemas, "t1", temaNeon, 13L)
    check("tema atualizado com visual novo",
        meusTemas[0].snapshot, temaNeon.normalized())
    meusTemas = AppThemes.delete(meusTemas, "t2")
    check("tema excluido some da lista",
        meusTemas.map { it.id }, listOf("t1", "t3"))
    val cheio = (1..AppThemes.MAX_SAVED).map {
        SavedTheme("c$it", "Tema $it", visualAtual)
    }
    check("tema limite generoso",
        AppThemes.add(
            cheio, SavedTheme("extra", "Extra", visualAtual)
        ), null)
    // Backup com temas, sem temas e com tema danificado.
    val backupTemas = Backup.buildJson(
        Backup.Data(
            channels = emptyList(), playlists = emptyMap(),
            favoriteIds = emptySet(), savedThemes = meusTemas
        )
    )
    check("backup leva temas salvos",
        Backup.parseJson(backupTemas)?.savedThemes?.map { it.name },
        meusTemas.map { it.name })
    check("backup temas snapshot ida e volta",
        Backup.parseJson(backupTemas)?.savedThemes?.get(0)?.snapshot,
        meusTemas[0].snapshot)
    check("backup antigo sem temas importa vazio",
        Backup.parseJson(
            """{"backupVersion":3,"channels":[],"playlists":{},
            "favorites":[]}"""
        )?.savedThemes, emptyList<SavedTheme>())
    val backupTemaDanificado = Backup.parseJson(
        """{"backupVersion":3,"channels":[],"playlists":{},
        "favorites":[],"app_themes":[
          {"id":"ok","name":"Bom","snapshot":{"palette_id":"azul",
           "background_id":"azulado","download":{"layout":"grade_capas"}}},
          {"id":"sem-nome","snapshot":{"palette_id":"azul"}},
          {"id":"sem-snapshot","name":"Quebrado"},
          "lixo", 42,
          {"id":"ok2","name":"Bom","snapshot":{"palette_id":"rosa",
           "background_id":"grafite","download":{}}}
        ]}"""
    )
    check("backup tema danificado pulado sem falhar",
        backupTemaDanificado?.savedThemes?.map { it.name },
        listOf("Bom", "Bom (2)"))
    check("mescla temas local ganha",
        AppThemes.merge(meusTemas, backupTemaDanificado!!.savedThemes)
            .map { it.name },
        listOf("Noite roxa", "Noite roxa (cópia)", "Bom", "Bom (2)"))
    check("ajuda temas app existe",
        HelpCatalog.get("temas_app") != null, true)
    check("nenhuma ajuda fala atalhos prontos",
        HelpCatalog.entries.none {
            it.title.contains("Atalhos prontos") ||
                it.body.contains("Atalhos prontos")
        }, true)
    check("ajuda tema baixar sem temas prontos",
        HelpCatalog.get("tema_baixar")!!.body.let {
            !it.contains("Temas prontos") &&
                it.contains("Personalização geral")
        }, true)


    // ---- 2.1.0: barra lateral pelo ícone do app ----
    check("2.20 configuracoes gerais sem botao repetido",
        AppMenuLogic.ENTRIES.map { it.label },
        listOf(
            "Personalização geral", "Configurações avançadas",
            "Notificações", "Armazenamento", "Sobre e atualização"
        ))
    check("menu tela inteira sem conta nem login",
        (AppMenuLogic.ENTRIES.flatMap {
            listOf(it.label, it.description)
        } + listOf(
            AppMenuLogic.HEADER_TITLE,
            AppMenuLogic.HEADER_NOTE
        )).none {
            val t = it.lowercase()
            t.contains("conta") || t.contains("login") ||
                t.contains("entrar com") || t.contains("perfil")
        }, true)
    check("menu tela inteira cabecalho multi play local",
        AppMenuLogic.HEADER_TITLE to AppMenuLogic.HEADER_NOTE,
        "Configurações gerais" to "Tudo salvo neste celular")
    check("ajuda temas aponta menu engrenagem",
        HelpCatalog.get("temas_app")!!.body
            .contains("engrenagem"), true)
    check("ajuda temas sem conta login",
        HelpCatalog.get("temas_app")!!.body.let {
            !it.contains("login") && !it.contains("conta")
        }, true)


    // ---- 2.2.0: tema vale para o app inteiro, Baixar incluído ----
    // Causa raiz: cor/fundo próprios antigos do Baixar (magenta do
    // print) sobreviviam à troca de tema/cor. Agora aplicar tema
    // limpa o resíduo e os 14 prontos definem biblioteca e Baixar.
    val magenta = 0xFFE040FB.toInt()
    val visualMagenta = ThemeSnapshot(
        paletteId = "rosa",
        backgroundId = "roxo",
        appearance = Appearance(
            accentCustom = magenta,
            fontSize = Appearance.FONT_LARGE,
            download = DownloadAppearance.presetFor(
                DownloadAppearance.PRESET_CINEMA
            ).customized {
                it.copy(
                    accentCustom = magenta, backgroundId = "roxo",
                    showBadges = false
                )
            }
        )
    )
    for (presetId in DownloadAppearance.PRESET_IDS) {
        val applied = AppThemes.presetSnapshot(presetId, visualMagenta)
        val identity = AppThemes.presetIdentity(presetId)
        val colors = AppThemes.effectiveColors(applied)
        check("2.2 tema $presetId paleta e fundo do tema",
            applied.paletteId to applied.backgroundId,
            identity.paletteId to identity.backgroundId)
        check("2.2 tema $presetId baixar segue o aplicativo",
            applied.appearance.effectiveDownload().let {
                it.accentCustom to it.backgroundId
            }, 0 to "")
        check("2.2 tema $presetId cor biblioteca igual baixar",
            colors.libraryAccent to colors.libraryBackground,
            colors.downloadAccent to colors.downloadBackground)
        check("2.2 tema $presetId sem residuo magenta",
            colors.downloadAccent != magenta &&
                colors.libraryAccent != magenta, true)
        check("2.2 tema $presetId preserva letra grande",
            applied.appearance.fontSize, Appearance.FONT_LARGE)
    }
    // Tema salvo aplicado também limpa o Baixar divergente.
    val temaSalvoAzul = SavedTheme(
        id = "salvo-azul", name = "Azul meu",
        snapshot = AppThemes.presetSnapshot(
            DownloadAppearance.PRESET_CINEMA, visualMagenta
        ),
        updatedAtMs = 1L
    )
    val reparadoSalvo = AppThemes.repairedSnapshot(
        visualMagenta, temaSalvoAzul.id, listOf(temaSalvoAzul)
    )
    check("2.2 migracao tema salvo limpa baixar magenta",
        AppThemes.effectiveColors(reparadoSalvo).let {
            it.downloadAccent to it.downloadBackground
        },
        AppThemes.effectiveColors(temaSalvoAzul.snapshot).let {
            it.downloadAccent to it.downloadBackground
        })
    check("2.2 migracao preserva personalizacao nao cor",
        reparadoSalvo.appearance.effectiveDownload().showBadges, false)
    // Quem estava num tema pronto na 2.1.0 com Baixar divergente.
    val reparadoPronto = AppThemes.repairedSnapshot(
        visualMagenta, DownloadAppearance.PRESET_NEON, emptyList()
    )
    check("2.2 migracao tema pronto reaplica cores no baixar",
        AppThemes.effectiveColors(reparadoPronto).let {
            it.libraryAccent to it.downloadAccent
        }, 0xFF9D6BFF.toInt() to 0xFF9D6BFF.toInt())
    check("2.2 migracao tema pronto fundo preto nos dois",
        reparadoPronto.backgroundId to
            reparadoPronto.appearance.effectiveDownload().backgroundId,
        "preto" to "")
    // Personalizado sem tema: preservado exatamente.
    check("2.2 personalizado sem tema preservado",
        AppThemes.repairedSnapshot(visualMagenta, "", emptyList())
            .sameVisualAs(visualMagenta), true)
    check("2.2 personalizado tema desconhecido preservado",
        AppThemes.repairedSnapshot(
            visualMagenta, "tema-que-sumiu", emptyList()
        ).sameVisualAs(visualMagenta), true)
    // Galeria como na ilustração: textos conferidos no código-fonte
    // pelo teste de integração abaixo (arquivo lido se existir).
    val themesUiSource = listOf(
        java.io.File(
            "app/src/main/java/com/sol/player/ThemesUi.kt"
        ),
        java.io.File(
            "../app/src/main/java/com/sol/player/ThemesUi.kt"
        )
    ).firstOrNull { it.exists() }?.readText().orEmpty()
    if (themesUiSource.isNotEmpty()) {
        check("2.2 galeria titulo temas subtitulo app inteiro",
            themesUiSource.contains("ThemeGalleryLabels.TITLE") &&
                themesUiSource.contains("ThemeGalleryLabels.SUBTITLE") &&
                themesUiSource.contains("R.drawable.ic_palette"),
            true)
        check("2.6.2 galeria grade direta sem ver todos",
            themesUiSource.contains("ThemeGalleryLabels.MY_THEMES") &&
                themesUiSource.contains("themeGrid(") &&
                !themesUiSource.contains("HorizontalScrollView") &&
                !themesUiSource.contains("showAllSaved") &&
                themesUiSource.contains("ThemeGalleryLabels.SAVE_MY_THEME") &&
                themesUiSource.contains("ThemeGalleryLabels.CUSTOM"),
            true)
        check("2.5 galeria sem secao de prontos",
            !themesUiSource.contains("READY_THEMES") &&
                !themesUiSource.contains("Temas prontos"),
            true)
        check("2.2 galeria sem atalhos prontos",
            themesUiSource.contains("Atalhos prontos"), false)
    }


    // ---- 2.3.0: autoatualização só no Wi-Fi, sem interromper ----
    check("2.3 auto desligado nao faz nada",
        AutoUpdatePolicy.decide(
            enabled = false, onWifi = true, mediaDownloading = false,
            installedCode = 39, remoteCode = 40, readyCode = null
        ), AutoUpdatePolicy.Action.DISABLED)
    check("2.3 auto sem wifi espera",
        AutoUpdatePolicy.decide(
            enabled = true, onWifi = false, mediaDownloading = false,
            installedCode = 39, remoteCode = 40, readyCode = null
        ), AutoUpdatePolicy.Action.WAIT_WIFI)
    check("2.3 auto wifi baixa versao nova",
        AutoUpdatePolicy.decide(
            enabled = true, onWifi = true, mediaDownloading = false,
            installedCode = 39, remoteCode = 40, readyCode = null
        ), AutoUpdatePolicy.Action.DOWNLOAD)
    check("2.3 auto nao baixa versao ja instalada",
        AutoUpdatePolicy.decide(
            enabled = true, onWifi = true, mediaDownloading = false,
            installedCode = 40, remoteCode = 40, readyCode = null
        ), AutoUpdatePolicy.Action.UP_TO_DATE)
    check("2.3 auto nao baixa versao antiga",
        AutoUpdatePolicy.decide(
            enabled = true, onWifi = true, mediaDownloading = false,
            installedCode = 40, remoteCode = 39, readyCode = null
        ), AutoUpdatePolicy.Action.UP_TO_DATE)
    check("2.3 auto espera download de midia",
        AutoUpdatePolicy.decide(
            enabled = true, onWifi = true, mediaDownloading = true,
            installedCode = 39, remoteCode = 40, readyCode = null
        ), AutoUpdatePolicy.Action.WAIT_MEDIA_DOWNLOAD)
    check("2.3 auto pronta prevalece",
        AutoUpdatePolicy.decide(
            enabled = true, onWifi = false, mediaDownloading = true,
            installedCode = 39, remoteCode = 40, readyCode = 40
        ), AutoUpdatePolicy.Action.READY)
    check("2.3 auto sem remoto consulta no wifi",
        AutoUpdatePolicy.decide(
            enabled = true, onWifi = true, mediaDownloading = false,
            installedCode = 39, remoteCode = null, readyCode = null
        ), AutoUpdatePolicy.Action.CHECK)
    check("2.3 apresenta instalador ocioso em primeiro plano",
        AutoUpdatePolicy.shouldPresentInstaller(
            appForeground = true, ready = true,
            playing = false, mediaDownloading = false
        ), true)
    check("2.3 nao interrompe musica tocando",
        AutoUpdatePolicy.shouldPresentInstaller(
            appForeground = true, ready = true,
            playing = true, mediaDownloading = false
        ), false)
    check("2.3 nao interrompe download de midia",
        AutoUpdatePolicy.shouldPresentInstaller(
            appForeground = true, ready = true,
            playing = false, mediaDownloading = true
        ), false)
    check("2.3 nao apresenta em segundo plano",
        AutoUpdatePolicy.shouldPresentInstaller(
            appForeground = false, ready = true,
            playing = false, mediaDownloading = false
        ), false)
    val apkBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4)
    val apkSha = java.security.MessageDigest.getInstance("SHA-256")
        .digest(apkBytes)
        .joinToString("") { "%02x".format(it) }
    check("2.3 apk integro aceito",
        AutoUpdatePolicy.validApk(
            apkBytes.size.toLong(), apkBytes.size.toLong(),
            apkSha, apkSha, startsLikeZip = true
        ), true)
    check("2.3 apk tamanho divergente recusado",
        AutoUpdatePolicy.validApk(
            999L, apkBytes.size.toLong(), apkSha, apkSha,
            startsLikeZip = true
        ), false)
    check("2.3 apk hash divergente recusado",
        AutoUpdatePolicy.validApk(
            apkBytes.size.toLong(), apkBytes.size.toLong(),
            "0".repeat(64), apkSha, startsLikeZip = true
        ), false)
    check("2.3 apk nao zip recusado",
        AutoUpdatePolicy.validApk(
            4L, 4L, apkSha, apkSha, startsLikeZip = false
        ), false)
    check("2.3 auto exige tamanho e hash publicados",
        AutoUpdatePolicy.canAutoDownload(100L, apkSha) &&
            !AutoUpdatePolicy.canAutoDownload(0L, apkSha) &&
            !AutoUpdatePolicy.canAutoDownload(100L, "") &&
            !AutoUpdatePolicy.canAutoDownload(100L, "curto"),
        true)
    check("2.3 retomada parcial menor continua",
        AutoUpdatePolicy.resumeOffset(40L, 100L), 40L)
    check("2.3 retomada parcial maior recomeca",
        AutoUpdatePolicy.resumeOffset(120L, 100L), 0L)
    check("2.3 retomada sem parcial comeca do zero",
        AutoUpdatePolicy.resumeOffset(0L, 100L), 0L)
    check("2.3 consulta respeita intervalo",
        AutoUpdatePolicy.shouldCheckNow(1_000L, 2_000L, false) to
            AutoUpdatePolicy.shouldCheckNow(
                1_000L,
                1_000L + AutoUpdatePolicy.CHECK_INTERVAL_MS,
                false
            ) to
            AutoUpdatePolicy.shouldCheckNow(1_000L, 2_000L, true),
        (false to true) to true)
    // ---- 2.7.1: direto para a última, sem intermediária ----
    check("2.7.1 pendente recente usa pendente",
        AutoUpdatePolicy.pendingAction(
            installedCode = 48, pendingCode = 49,
            publishedCode = null, checkDue = false, force = false
        ), AutoUpdatePolicy.PendingAction.USE_PENDING)
    check("2.7.1 pendente vencido reconsulta antes",
        AutoUpdatePolicy.pendingAction(
            installedCode = 48, pendingCode = 49,
            publishedCode = null, checkDue = true, force = false
        ), AutoUpdatePolicy.PendingAction.RECHECK_FIRST)
    check("2.7.1 pendente forcado reconsulta antes",
        AutoUpdatePolicy.pendingAction(
            installedCode = 48, pendingCode = 49,
            publishedCode = null, checkDue = false, force = true
        ), AutoUpdatePolicy.PendingAction.RECHECK_FIRST)
    check("2.7.1 mais nova descarta pendente 2.6.2",
        AutoUpdatePolicy.pendingAction(
            installedCode = 48, pendingCode = 49,
            publishedCode = 51, checkDue = true, force = false
        ), AutoUpdatePolicy.PendingAction.DISCARD_PENDING)
    check("2.7.1 pendente ja instalado nao oferece",
        AutoUpdatePolicy.pendingAction(
            installedCode = 51, pendingCode = 49,
            publishedCode = 51, checkDue = true, force = false
        ), AutoUpdatePolicy.PendingAction.UP_TO_DATE)
    check("2.7.1 publicada igual nao substitui pendente",
        AutoUpdatePolicy.supersedes(49, 49, 48), false)
    check("2.7.1 publicada maior substitui pendente",
        AutoUpdatePolicy.supersedes(51, 49, 48), true)
    check("2.7.1 adiada nao insiste",
        AutoUpdatePolicy.shouldPrompt(48, 49, 49, false), false)
    check("2.7.1 mais nova que adiada avisa",
        AutoUpdatePolicy.shouldPrompt(48, 51, 49, false), true)
    check("2.7.1 manual ignora adiada e pula intermediarias",
        AutoUpdatePolicy.shouldPrompt(48, 51, 49, true), true)
    check("2.7.1 manual na ultima nao avisa",
        AutoUpdatePolicy.shouldPrompt(51, 51, 0, true), false)
    check("2.3 texto auto explica limite android",
        UpdateTexts.AUTO_HELP.contains("tenta instalar") &&
            UpdateTexts.AUTO_HELP.contains("dados móveis") &&
            UpdateTexts.AUTO_HELP.contains("não interrompe"),
        true)
    check("2.3 texto play protect explica causa e toque",
        UpdateTexts.PLAY_PROTECT_BODY.contains("fora da Play Store") &&
            UpdateTexts.PLAY_PROTECT_BODY.contains("GitHub") &&
            UpdateTexts.PLAY_PROTECT_BODY.contains("Não é o Multi Music") &&
            UpdateTexts.PLAY_PROTECT_BODY.contains("Instalar assim mesmo"),
        true)
    check("2.5 galeria rotulos so temas dele",
        ThemeGalleryLabels.MY_THEMES to
            ThemeGalleryLabels.SAVE_MY_THEME to
            ThemeGalleryLabels.ALL.none {
                it.contains("prontos")
            },
        ("Meus temas" to "Salvar meu tema") to true)
    // Tema não é só cor: assinaturas estruturais distintas.
    val signatures = DownloadAppearance.PRESET_IDS.map { presetId ->
        val snap = AppThemes.presetSnapshot(presetId, visualMagenta)
        val a = snap.appearance
        val d = a.effectiveDownload()
        listOf(
            a.libraryLayout, a.cardStyle, a.coverShape, a.density,
            a.playerStyle, d.layout, d.actions, d.cardStyle,
            d.thumbSize, d.thumbShape, d.channelStyle,
            d.showBanner.toString(), d.titleOverThumb.toString()
        ).joinToString("|")
    }
    check("2.3 layouts diferem na estrutura nao so cor",
        signatures.toSet().size >= 12, true)
    val manifestSource = listOf(
        java.io.File("app/src/main/AndroidManifest.xml"),
        java.io.File("../app/src/main/AndroidManifest.xml")
    ).firstOrNull { it.exists() }?.readText().orEmpty()
    if (manifestSource.isNotEmpty()) {
        check("2.3 manifest sem wake lock desnecessario",
            manifestSource.contains("android.permission.WAKE_LOCK"), false)
        check("2.3 manifest job autoatualizacao declarado",
            manifestSource.contains("UpdateJobService") &&
                manifestSource.contains("BIND_JOB_SERVICE"),
            true)
    }
    val mainSource = fonteDeMainActivity()
    if (mainSource.isNotEmpty()) {
        check("2.3 configuracao atualizar automaticamente wifi",
            mainSource.contains("UpdateTexts.AUTO_TITLE") &&
                UpdateTexts.AUTO_TITLE ==
                    "Atualizar automaticamente no Wi-Fi",
            true)
    }


    // ---- 2.4.0: sistema visual dedicado, não recolor ----
    check("2.4 componentes neo presentes",
        NeoSpec.COMPONENTS.containsAll(listOf(
            "NeoBackgroundDrawable", "NeoGlassDrawable",
            "NeoPillDrawable", "NeoCircleDrawable",
            "NeoRingDrawable", "NeoProgressDrawable"
        )), true)
    check("2.4 proporcoes ilustracao",
        NeoSpec.GRID_COVER_RATIO > 1.7f &&
            NeoSpec.SEARCH_HEIGHT_DP == 46 &&
            NeoSpec.DOWNLOAD_THUMB_WIDTH_DP == 128 &&
            NeoSpec.DOWNLOAD_THUMB_HEIGHT_DP == 72, true)
    fun sourceOf(name: String): String = fonteDoArquivo(name)
    val neoSource = sourceOf("NeoUi.kt")
    val main24 = sourceOf("MainActivity.kt")
    val player24 = sourceOf("PlayerActivity.kt")
    val download24 = sourceOf("DownloadActivity.kt")
    val themes24 = sourceOf("ThemesUi.kt")
    if (neoSource.isNotEmpty()) {
        check("2.4 neo fundo vidro contorno glow proprios",
            neoSource.contains("class NeoBackgroundDrawable") &&
                neoSource.contains("class NeoGlassDrawable") &&
                neoSource.contains("RadialGradient") &&
                neoSource.contains("LinearGradient"), true)
        check("2.12 biblioteca topo compacto sem saudacao",
            main24.contains("NeoUi.brandText") &&
                main24.contains("GearButton.build") &&
                main24.contains("NeoUi.glass") &&
                !main24.contains("O que você quer ouvir hoje?"), true)
        check("2.4 player usa neo capa progresso play letra fila",
            player24.contains("NeoUi.background") &&
                player24.contains("WaveformProgress") &&
                player24.contains("NeoUi.circle") &&
                player24.contains("Letra") &&
                player24.contains("A seguir"), true)
        check("2.4 baixar usa neo canais ouvir mp3 mp4",
            download24.contains("NeoUi.ring") &&
                download24.contains("NeoUi.pill") &&
                download24.contains("Ouvir") &&
                download24.contains("MP3") &&
                download24.contains("MP4") &&
                download24.contains("Canais"), true)
        check("2.4 galeria usa neo sem atalhos prontos",
            themes24.contains("NeoUi.background") &&
                themes24.contains("NeoUi.glass") &&
                !themes24.contains("Atalhos prontos"), true)
        check("2.4 ferramentas principais acessiveis",
            main24.contains("showAppMenu") &&
                download24.contains("Buscar no YouTube") &&
                download24.contains("showPasteLinkDialog") &&
                player24.contains("showLyricsDialog") &&
                player24.contains("showQueueDialog"), true)
    }
    check("2.4 auto wifi e play protect preservados",
        UpdateTexts.AUTO_TITLE.contains("Wi-Fi") &&
            UpdateTexts.PLAY_PROTECT_BODY.contains("Instalar assim mesmo"),
        true)



    // ---- 2.4.1: parte de cima organizada, filtros fechados ----
    // O formato da capa/cartão é personalização dele: a correção
    // não reduz nem força formato nenhum, só fecha a parte de cima.
    check("2.4.1 tetos so da parte de cima",
        DownloadDensity.HEADER_DP <= 44 &&
            DownloadDensity.SEARCH_DP <= 46 &&
            DownloadDensity.CHANNEL_ROW_DP <= 78 &&
            DownloadDensity.CONTROL_ROW_DP <= 38 &&
            DownloadDensity.CONTROL_ROWS == 1 &&
            DownloadDensity.BOTTOM_NAV_DP <= 56, true)
    check("2.4.1 parte de cima deixa de comer a tela",
        DownloadDensity.beforeListDp() <= 230 &&
            DownloadDensity.topFraction(800) < 0.30f, true)
    check("2.4.1 capa e cartao no formato escolhido por ele",
        DownloadAppearance.presetFor(
            Appearance.DOWNLOAD_BANNER
        ).thumbSpec() ==
            DownloadAppearance.ThumbSpec(0, 202, 12) &&
            DownloadAppearance(
                layout = DownloadAppearance.LAYOUT_CARDS,
                thumbSize = DownloadAppearance.THUMB_ENORME
             ).thumbSpec().heightDp == 202 &&
            DownloadAppearance.presetFor(
                DownloadAppearance.PRESET_POSTER
            ).thumbSpec() ==
                DownloadAppearance.ThumbSpec(0, 172, 12) &&
            DownloadAppearance.presetFor(
                Appearance.DOWNLOAD_LIST
            ).thumbSpec() ==
                DownloadAppearance.ThumbSpec(152, 86, 12), true)
    if (download24.isNotEmpty()) {
        check("2.4.1 baixar sem titulo gigante nem subtitulo",
            !download24.contains("Músicas e vídeos dos seus canais") &&
                download24.contains("DownloadDensity.HEADER_DP") &&
                download24.contains("channelsrow"), true)
        check("2.4.1 filtros fechados atras de botao com resumo",
            download24.contains("showFiltersPanel") &&
                download24.contains("updateFiltersButtonSummary") &&
                download24.contains("filtersPanel") &&
                download24.contains("Filtros · "), true)
        check("2.4.1 painel guarda modo escopo filtros e ajudas",
            download24.contains("Meus canais") &&
                download24.contains("Buscar no YouTube") &&
                download24.contains("Canal atual") &&
                download24.contains("Todos os canais") &&
                download24.contains("Sem Shorts") &&
                download24.contains("filtro_download") &&
                download24.contains("busca_youtube") &&
                download24.contains("showPasteLinkDialog"), true)
    }
    check("2.4.1 layouts estruturais distintos sem atalhos prontos",
        signatures.toSet().size >= 12 &&
            !themes24.contains("Atalhos prontos"), true)

    // ---- 2.5.0: barra lateral, perfil com selo, cor vinho ----
    check("2.5.2 vermelho e a cor padrao",
        Appearance().colorMode, Appearance.COLOR_RED)
    check("2.5 opcoes de cor com multicolorido como opcao",
        AppColors.OPTIONS.map { it.id },
        listOf(
            "vermelho", "vinho", "ambar", "magenta", "roxo",
            "azul", "turquesa", "verde", "laranja",
            "multicolorido", "musical"
        ))
    check("2.5.2 fundo preto padrao existe",
        SolTheme.BACKGROUNDS.first().id, "preto")
    // Degradê sólido não tem arco-íris escondido.
    SolTheme.applyAppearance(Appearance(colorMode = "vinho"))
    val wineGradient = NeoUi.gradientColors().toList()
    check("2.5 degradê vinho sem ambar magenta violeta",
        wineGradient.none {
            it == NeoUi.amber || it == NeoUi.magenta ||
                it == NeoUi.violet || it == NeoUi.amberSoft
        } && !NeoUi.multicolor(), true)
    check("2.5 cor solida secundaria e tom da propria cor",
        NeoUi.secondary() ==
            ColorMath.lighten(SolTheme.accent, 0.30f), true)
    SolTheme.applyAppearance(
        Appearance(colorMode = Appearance.COLOR_MULTICOLOR)
    )
    check("2.5 multicolorido so quando escolhido",
        NeoUi.multicolor() &&
            NeoUi.gradientColors().contains(NeoUi.amber) &&
            NeoUi.gradientColors().contains(NeoUi.magenta), true)
    SolTheme.applyAppearance(Appearance())
    // Trocar a cor vale para biblioteca e Baixar, sem resíduo.
    for (option in AppColors.OPTIONS) {
        val snap = ThemeSnapshot(
            paletteId = "ambar",
            backgroundId = option.backgroundId,
            appearance = Appearance(
                colorMode = option.id,
                download = DownloadAppearance.default().copy(
                    accentCustom = 0, backgroundId = ""
                )
            )
        )
        val colors = AppThemes.effectiveColors(snap)
        check("2.5 cor ${option.id} biblioteca igual baixar",
            colors.libraryAccent to colors.libraryBackground,
            colors.downloadAccent to colors.downloadBackground)
        check("2.5 cor ${option.id} destaque da opcao",
            colors.libraryAccent, option.accent)
    }
    // Tema salvo dele preservado; antigo sem color_mode volta
    // no visual multicolorido em que foi montado.
    val temaTeste1 = AppThemes.savedFromJson(
        """[{"id":"teste1","name":"teste 1","snapshot":{
          "palette_id":"roxo","background_id":"roxo",
          "accent_custom":-2012213,
          "download":{"layout":"cards_grandes"}}}]"""
    )
    check("2.5 tema salvo antigo preservado aplicavel",
        temaTeste1.map { it.name } to
            temaTeste1[0].snapshot.appearance.colorMode,
        listOf("teste 1") to Appearance.COLOR_MULTICOLOR)
    val temaVinho = SavedTheme(
        "v1", "Meu vinho",
        ThemeSnapshot(
            backgroundId = "vinho",
            appearance = Appearance(colorMode = "vinho")
        )
    )
    check("2.5 tema salvo novo guarda cor vinho",
        AppThemes.snapshotFromJson(
            AppThemes.snapshotToJson(temaVinho.snapshot)
        )?.appearance?.colorMode, "vinho")
    // Backup leva color_mode; backup antigo tolerado sem resetar.
    val backupCor = Backup.buildJson(
        Backup.Data(
            emptyList(), emptyMap(), emptySet(),
            settings = Backup.Settings(colorMode = "magenta"),
            savedThemes = listOf(temaVinho)
        )
    )
    check("2.5 backup leva modo de cor e temas dele",
        Backup.parseJson(backupCor)?.settings?.colorMode to
            Backup.parseJson(backupCor)?.savedThemes?.map { it.name },
        "magenta" to listOf("Meu vinho"))
    check("2.5 backup antigo sem cor tolerado",
        Backup.parseJson(
            """{"backupVersion":3,"channels":[],"playlists":{},
            "favorites":[],"settings":{"theme_id":"ambar"},
            "app_themes":[{"id":"x","name":"Antigo","snapshot":{
              "palette_id":"azul","background_id":"azulado",
              "download":{}}}]}"""
        )?.let {
            it.settings?.colorMode to
                it.savedThemes.map { t -> t.name }
        }, "" to listOf("Antigo"))
    // Topo de Músicas e perfil, conferidos no código/layout.
    val main25 = sourceOf("MainActivity.kt")
    val layout25 = listOf(
        java.io.File("app/src/main/res/layout/activity_main.xml"),
        java.io.File("../app/src/main/res/layout/activity_main.xml")
    ).firstOrNull { it.exists() }?.readText().orEmpty()
    val drawer25 = sourceOf("AppMenu.kt")
    val appearance25 = sourceOf("AppearanceUi.kt")
    if (main25.isNotEmpty()) {
        check("2.12 topo musicas sem sino com engrenagem menu",
            !layout25.contains("bellWrap") &&
                layout25.contains("gearButtonWrap") &&
                !main25.contains("BellButton.create"), true)
        check("2.12 selo na engrenagem que abre menu",
            !layout25.contains("profileBadge") &&
                main25.contains("refreshAppIconBadge") &&
                main25.contains("GearButton.refresh"),
            true)
        check("2.5 selo mesmo numero icone e barra lateral",
            drawer25.contains("unreadNotifications") &&
                drawer25.contains("MenuAction.NOTIFICACOES"),
            true)
        check("2.5 personalizacao geral com opcoes de cor",
            appearance25.contains("Personalização geral") &&
                appearance25.contains("AppColors.OPTIONS") &&
                appearance25.contains("Aparência do Baixar"), true)
        check("2.5 galeria sem prontos no codigo",
            !themes24.contains("Temas prontos") &&
                !themes24.contains("Atalhos prontos"), true)
    }



    // ---- 2.5.1: ícone único, ordem da barra e canais ----
    check("2.14.1 hub topo igual barra antiga",
        TopNavLogic.ORDER.map { it.label },
        listOf("Músicas", "Baixar", "Playlists", "Artistas"))
    check("2.5.1 app continua abrindo em musicas",
        TopNavLogic.START, NavDest.MUSICAS)
    check("2.5.1 selo do icone some ao zerar e limita",
        listOf(
            AppIconSpec.badgeText(0), AppIconSpec.badgeText(2),
            AppIconSpec.badgeText(150)
        ), listOf("", "2", "99+"))
    check("2.11.1 icone novo com fundo proprio cabe no toque",
        AppIconSpec.HAS_BACKGROUND &&
            AppIconSpec.artDp(52) == 44, true)
    check("2.5.1 canais com altura para avatar e nome",
        DownloadDensity.CHANNEL_ROW_DP >=
            DownloadDensity.CHANNEL_AVATAR_DP +
                DownloadDensity.CHANNEL_NAME_DP + 6 &&
            DownloadDensity.topFraction(800) < 0.30f, true)
    val appIcon251 = sourceOf("AppIcon.kt")
    val download251 = sourceOf("DownloadActivity.kt")
    val themes251 = sourceOf("ThemesUi.kt")
    if (main25.isNotEmpty()) {
        check("2.12 um icone so a esquerda engrenagem abre menu",
            layout25.contains("drawerButtonWrap") &&
                layout25.contains("gearButtonWrap") &&
                !layout25.contains("profileAvatarWrap") &&
                !layout25.contains("profileBadge") &&
                main25.contains("AppIcon.build(") &&
                main25.contains("playWiggle") &&
                main25.contains("showAppMenu()") &&
                appIcon251.contains("ic_app_icon") &&
                !appIcon251.contains("NeoUi.circle") &&
                appIcon251.contains("app_icon_badge"), true)
        check("2.12 mesmo icone no baixar engrenagem menu sem sino",
            download251.contains("AppIcon.build(") &&
                download251.contains("GearButton.build(") &&
                !download251.contains("BellButton") &&
                !download251.contains("bellWrap") &&
                download251.contains("GearButton.refresh"), true)
        check("2.5.1 previa usa icone unico e nova ordem",
            themes251.contains("AppIcon.build") &&
                themes251.contains("TopNavLogic.ORDER") &&
                !themes251.contains("R.mipmap.ic_launcher") &&
                !themes251.contains("ic_bell"), true)
        check("2.5.1 avatar canal dentro do anel nome reservado",
            download251.contains("CHANNEL_AVATAR_DP") &&
                download251.contains("maxLines = 2") &&
                download251.contains("SolTheme.clipCircle(avatar)") &&
                download251.contains("Gravity.CENTER") &&
                download251.contains("Ver todos ›"), true)
        check("2.5.1 canal selecionado destacado avatar e so nome",
            download251.contains("!searchAllChannels") &&
                download251.contains(", selecionado") &&
                download251.contains("3.5f") &&
                download251.contains("dlPill()") &&
                download251.contains("rebuildChannelChips()"), true)
        check("2.5.1 barra lateral e sem prontos preservados",
            !drawer25.contains("MenuAction.TEMAS") &&
                drawer25.indexOf("MenuAction.PERSONALIZACAO") <
                    drawer25.indexOf("MenuAction.CONFIGURACOES") &&
                drawer25.indexOf("MenuAction.CONFIGURACOES") <
                    drawer25.indexOf("MenuAction.NOTIFICACOES") &&
                Appearance().colorMode == Appearance.COLOR_RED &&
                !themes251.contains("Temas prontos") &&
                !themes251.contains("Atalhos prontos"), true)
    }

    // ---- 2.5.2: capas proporcionais, selo e vermelho/preto ----
    check("2.5.3 capa antiga inteira vira preenchimento total",
        CoverDisplay.scaleType(Appearance.FILL_FULL),
        android.widget.ImageView.ScaleType.CENTER_CROP)
    check("2.5.2 capa cortar recorte central proporcional",
        CoverDisplay.scaleType(Appearance.FILL_CROP),
        android.widget.ImageView.ScaleType.CENTER_CROP)
    check("2.5.2 mini player forca recorte mesmo em inteira",
        CoverDisplay.scaleType(
            Appearance.FILL_FULL, forceCrop = true
        ),
        android.widget.ImageView.ScaleType.CENTER_CROP)
    check("2.5.2 capa quadrada inteira em cartao largo",
        CoverDisplay.fittedSize(1000, 1000, 320, 180),
        180 to 180)
    check("2.5.2 capa larga inteira em espaco quadrado",
        CoverDisplay.fittedSize(1280, 720, 200, 200),
        200 to 112)
    check("2.5.2 capa vertical inteira proporcional",
        CoverDisplay.fittedSize(720, 1280, 320, 180),
        101 to 180)
    check("2.5.2 recorte central quadrada em cartao largo",
        CoverDisplay.cropRect(1000, 1000, 320, 180),
        CoverCropMath.Rect(0, 219, 1000, 781))
    check("2.5.2 recorte central larga no mini quadrado",
        CoverDisplay.cropRect(1280, 720, 56, 56),
        CoverCropMath.Rect(280, 0, 1000, 720))
    check("2.5.2 mini player fotinha quadrada fixa",
        CoverDisplay.MINI_COVER_DP to
            CoverDisplay.MINI_COVER_RADIUS_DP,
        56 to 14)
    check("2.5.2 fundo inteira media das bordas",
        CoverDisplay.averageColor(
            listOf(0xFFFF0000.toInt(), 0xFF0000FF.toInt())
        ),
        0xFF7F007F.toInt())
    check("2.5.3 selo inteiro dentro da area do icone",
        AppIconSpec.BADGE_OFFSET_X_DP == 0 &&
            AppIconSpec.BADGE_OFFSET_Y_DP == 0 &&
            AppIconSpec.BADGE_ELEVATION_DP > 5, true)
    check("2.5.2 vermelho preto padrao e opcoes preservadas",
        Appearance().colorMode to
            AppColors.byId(Appearance.COLOR_RED).backgroundId,
        Appearance.COLOR_RED to "preto")
    check("2.5.2 vinho ambar magenta multicolorido opcoes",
        AppColors.OPTIONS.map { it.id }.containsAll(
            listOf("vinho", "ambar", "magenta", "multicolorido")
        ), true)
    check("2.5.2 fundo preto de verdade",
        SolTheme.backgroundById("preto").bg, 0xFF000000.toInt())
    SolTheme.applyAppearance(Appearance())
    val redGradient = NeoUi.gradientColors().toList()
    check("2.5.2 vermelho sem arco iris escondido",
        !NeoUi.multicolor() &&
            redGradient.none {
                it == NeoUi.amber || it == NeoUi.magenta ||
                    it == NeoUi.violet
            }, true)
    val cover252 = sourceOf("CoverFill.kt")
    val converter252 = sourceOf("Converter.kt")
    val downloader252 = sourceOf("Downloader.kt")
    val neo252 = sourceOf("NeoUi.kt")
    val appIcon252 = sourceOf("AppIcon.kt")
    val appearance252 = sourceOf("Appearance.kt")
    if (main25.isNotEmpty()) {
        check("2.5.2 nenhuma capa esticada no codigo",
            listOf(
                main25, cover252, converter252, downloader252,
                sourceOf("SongAdapter.kt"),
                sourceOf("PlayerActivity.kt"),
                sourceOf("GroupAdapter.kt"),
                sourceOf("AppearanceUi.kt"),
                sourceOf("DownloadActivity.kt")
            ).none { it.contains("FIT_XY") }, true)
        check("2.5.2 download guarda arte inteira proporcional",
            converter252.contains("fun makeCover") &&
                converter252.contains("1280") &&
                !converter252.contains("centerSquare(src.width") &&
                downloader252.contains("Converter.makeCover(bytes)"),
            true)
        // 2.7.0: vidro sem contorno/glow/arco — superfície
        // sólida limpa; capa inteira segue com fundo das bordas.
        check("2.5.2 inteira com fundo das bordas sem oval",
            cover252.contains("CoverBackdrop") &&
                cover252.contains("edgeAverage") &&
                !neo252.contains("drawArc") &&
                !neo252.contains("glowColors"),
            true)
        check("2.5.2 mini player quadrado independente da grade",
            main25.contains("CoverDisplay.MINI_COVER_DP") &&
                main25.contains("forceCrop = true") &&
                layout25.contains("android:layout_width=\"56dp\""),
            true)
        check("2.12 selo inteiro na engrenagem sem corte",
            appIcon252.contains("BADGE_ELEVATION_DP") &&
                AppIconSpec.BADGE_OFFSET_X_DP == 0 &&
                AppIconSpec.BADGE_OFFSET_Y_DP == 0 &&
                appIcon252.contains("Gravity.TOP or Gravity.END") &&
                download251.contains("clipChildren = false"),
            true)
        check("2.5.2 migracao vermelho preto uma vez temas intactos",
            appearance252.contains(
                "appearance_red_black_default_v252"
            ) &&
                appearance252.contains("Appearance.COLOR_RED") &&
                appearance252.contains("\"preto\"") &&
                !appearance252.contains("savedThemes"),
            true)
        check("2.5.2 barra inferior e lateral preservadas",
            TopNavLogic.ORDER.map { it.label } ==
                listOf("Músicas", "Baixar", "Playlists", "Artistas") &&
                !themes251.contains("Temas prontos"),
            true)
    }

    // ---- 2.5.3: capa perfeita sem opcao que quebre ----
    val oldCover253 = Appearance(
        coverShape = Appearance.COVER_SQUARE,
        coverFill = Appearance.FILL_FULL,
        download = DownloadAppearance(
            layout = DownloadAppearance.LAYOUT_GRADE,
            thumbSize = DownloadAppearance.THUMB_ENORME,
            thumbShape = DownloadAppearance.SHAPE_POSTER
        )
    ).normalized()
    check("2.5.3 valores antigos de capa ignorados",
        listOf(
            oldCover253.coverShape, oldCover253.coverFill,
            oldCover253.effectiveDownload().thumbSize,
            oldCover253.effectiveDownload().thumbShape
        ),
        listOf(
            Appearance.COVER_ROUNDED, Appearance.FILL_CROP,
            DownloadAppearance.THUMB_GRANDE,
            DownloadAppearance.SHAPE_RETANGULAR
        ))
    check("2.5.3 grade baixar capa larga de ponta a ponta",
        oldCover253.effectiveDownload().thumbSpec(),
        DownloadAppearance.ThumbSpec(0, 172, 12))
    check("2.5.3 lista baixar miniatura larga fixa",
        DownloadAppearance(
            layout = DownloadAppearance.LAYOUT_LISTA,
            thumbSize = DownloadAppearance.THUMB_PEQUENA,
            thumbShape = DownloadAppearance.SHAPE_REDONDA
        ).thumbSpec(),
        DownloadAppearance.ThumbSpec(152, 86, 12))
    check("2.5.3 capa sempre recorte central total",
        listOf(
            CoverDisplay.scaleType(Appearance.FILL_FULL),
            CoverDisplay.scaleType(Appearance.FILL_BLUR),
            CoverDisplay.scaleType(Appearance.FILL_CROP)
        ).all {
            it == android.widget.ImageView.ScaleType.CENTER_CROP
        }, true)
    val appearanceUi253 = sourceOf("AppearanceUi.kt")
    val settings253 = sourceOf("SettingsUi.kt")
    val song253 = sourceOf("SongAdapter.kt")
    val theme253 = sourceOf("Theme.kt")
    val icon253 = sourceOf("AppIcon.kt")
    if (main25.isNotEmpty()) {
        check("2.5.3 nenhuma opcao de capa na interface",
            listOf(
                appearanceUi253, download251, settings253
            ).none {
                it.contains("\"Formato das capas\"") ||
                    it.contains("\"Preenchimento da capa\"") ||
                    it.contains("\"Tamanho da miniatura\"") ||
                    it.contains("\"Formato da miniatura\"") ||
                    it.contains("preenchimento_capa") ||
                    it.contains("baixar_miniatura")
            }, true)
        check("2.12 grade musicas capa quadrada grande total",
            song253.contains("columnWidth") &&
                song253.contains("CENTER_CROP") &&
                !song253.contains("COVER_SQUARE -> 150") &&
                theme253.contains(
                    "view.scaleType = ImageView.ScaleType.CENTER_CROP"
                ) &&
                !theme253.contains("CoverBackdrop.drawable"),
            true)
        check("2.11.1 icone opcao 2 sem disco nem anel extra",
            AppIconSpec.HAS_BACKGROUND &&
                !icon253.contains("NeoUi.circle") &&
                !icon253.contains("NeoUi.ring") &&
                icon253.contains("ic_app_icon"),
            true)
        check("2.5.3 selo inteiro acima do lado sem corte",
            AppIconSpec.BADGE_OFFSET_X_DP == 0 &&
                AppIconSpec.BADGE_OFFSET_Y_DP == 0 &&
                AppIconSpec.BADGE_MIN_DP >= 20 &&
                icon253.contains("Gravity.TOP or Gravity.END") &&
                icon253.contains("Gravity.BOTTOM or Gravity.START"),
            true)
        check("2.5.3 vermelho preto barras e sem prontos",
            Appearance().colorMode == Appearance.COLOR_RED &&
                SolTheme.backgroundById("preto").bg ==
                    0xFF000000.toInt() &&
                TopNavLogic.ORDER.map { it.label } ==
                    listOf("Músicas", "Baixar", "Playlists", "Artistas") &&
                !themes251.contains("Temas prontos") &&
                !themes251.contains("Atalhos prontos"),
            true)
    }

    // ---- 2.6.0 otimização (cache de canal + cache de busca) ----
    run {
        val now = 1_000_000_000L
        check("2.6.0 cache canal fresco dentro de 10min",
            ChannelCachePolicy.isFresh(now - 60_000L, now), true)
        check("2.6.0 cache canal velho fora de 10min",
            ChannelCachePolicy.isFresh(
                now - ChannelCachePolicy.FRESH_TTL_MILLIS, now
            ), false)
        check("2.6.0 cache canal nunca gravado nao e fresco",
            ChannelCachePolicy.isFresh(0L, now), false)
        check("2.6.0 cache canal relogio para tras nao e fresco",
            ChannelCachePolicy.isFresh(now + 60_000L, now), false)

        val cache = TimedLruCache<String, Int>(maxEntries = 3, ttlMillis = 1_000L)
        cache.put("a", 1, now)
        cache.put("b", 2, now)
        check("2.6.0 cache busca acerta dentro da validade",
            cache.get("a", now + 500L), 1)
        check("2.6.0 cache busca expira apos validade",
            cache.get("b", now + 1_000L), null)
        cache.put("c", 3, now)
        cache.put("d", 4, now)
        cache.put("e", 5, now)
        check("2.6.0 cache busca limitado em entradas",
            cache.size() <= 3, true)
        check("2.6.0 cache busca mantem mais recentes",
            cache.get("e", now + 10L), 5)
    }

    // ---- 2.6.2 capa: arte de exemplo só sem capa confirmada ----
    check("2.6.2 carregando e neutro, sem arte de exemplo",
        coverDisplayState(loadFinished = false, hasBitmap = false),
        CoverDisplayState.LOADING)
    check("2.6.2 capa real vence",
        coverDisplayState(loadFinished = true, hasBitmap = true),
        CoverDisplayState.COVER)
    check("2.6.2 sem capa confirmada mostra arte gerada",
        coverDisplayState(loadFinished = true, hasBitmap = false),
        CoverDisplayState.NO_COVER)
    check("2.6.2 bitmap em cache ja e capa",
        coverDisplayState(loadFinished = false, hasBitmap = true),
        CoverDisplayState.COVER)

    // ---- 2.7.0 meta sem duplicar + biblioteca igual ----
    check("2.7.0 meta artista igual album nao repete",
        songMetaLine("BLXCK", "BLXCK"), "BLXCK")
    check("2.7.0 meta caixa diferente nao repete",
        songMetaLine("Blxck", " BLXCK "), "Blxck")
    check("2.7.0 meta diferente mantem os dois",
        songMetaLine("BLXCK", "Anoitecer"), "BLXCK • Anoitecer")
    check("2.7.0 meta album vazio so artista",
        songMetaLine("BLXCK", ""), "BLXCK")
    check("2.7.0 meta artista vazio so album",
        songMetaLine("", "Anoitecer"), "Anoitecer")
    run {
        val base = Song(1L, "A", "BLXCK", "BLXCK", 1L, 1000L,
            "u", "/p", "/f", 10L, 100L, 20L)
        check("2.7.0 biblioteca igual nao remonta",
            sameLibrary(listOf(base), listOf(base.copy())), true)
        check("2.7.0 biblioteca com musica nova muda",
            sameLibrary(listOf(base),
                listOf(base, base.copy(id = 2L))), false)
        check("2.7.0 biblioteca editada muda",
            sameLibrary(listOf(base),
                listOf(base.copy(title = "B"))), false)
        check("2.7.0 biblioteca vazia igual",
            sameLibrary(emptyList(), emptyList()), true)
    }

    // ---- 2.8.0 estilos de cartão de verdade ----
    check("2.8.0 arredondado raio grande",
        Appearance(cardStyle = Appearance.CARD_ROUNDED).cardRadiusDp, 22)
    check("2.8.0 mais quadrado raio pequeno",
        Appearance(cardStyle = Appearance.CARD_SQUARE).cardRadiusDp, 4)
    check("2.8.0 mais quadrado capa quadrada",
        Appearance(cardStyle = Appearance.CARD_SQUARE).coverRadiusDp, 4)
    check("2.8.0 arredondado capa redonda",
        Appearance(cardStyle = Appearance.CARD_ROUNDED).coverRadiusDp, 16)
    check("2.8.0 vidro e translucido",
        Appearance(cardStyle = Appearance.CARD_GLASS).glassCards, true)
    check("2.8.0 arredondado nao e vidro",
        Appearance(cardStyle = Appearance.CARD_ROUNDED).glassCards, false)
    check("2.8.0 player imersivo difere do classico",
        Appearance(playerStyle = Appearance.PLAYER_IMMERSIVE)
            .immersivePlayer &&
            !Appearance(playerStyle = Appearance.PLAYER_CLASSIC)
                .immersivePlayer, true)

    // ---- 2.8.0 letra: titulo limpo e variantes ----
    check("2.8.0 letra limpa prefixo e parenteses",
        LyricsSearch.cleanTrack(
            "Blxck - Agente do Caos (Shadow)", "BLXCK"),
        "Agente do Caos")
    check("2.8.0 letra limpa sem artista conhecido",
        LyricsSearch.cleanTrack(
            "Blxck - Agente do Caos (Shadow)", ""),
        "Agente do Caos")
    check("2.8.0 letra titulo simples intacto",
        LyricsSearch.cleanTrack("Anoitecer Cruel", "BLXCK"),
        "Anoitecer Cruel")
    check("2.8.0 letra tira feat e colchetes",
        LyricsSearch.cleanTrack(
            "Canônico [Official] feat. Alguém", "BLXCK"),
        "Canônico")
    check("2.8.0 letra primeira variante e a limpa",
        LyricsSearch.variants(
            "Blxck - Agente do Caos (Shadow)", "BLXCK").first(),
        "Agente do Caos" to "BLXCK")
    check("2.8.0 letra variantes sem repetir",
        LyricsSearch.variants("Anoitecer Cruel", "BLXCK")
            .distinct().size,
        LyricsSearch.variants("Anoitecer Cruel", "BLXCK").size)
    check("2.8.0 letra candidato certo casa",
        LyricsSearch.candidateMatches(
            "Agente do Caos", "Blxck",
            "Blxck - Agente do Caos (Shadow)", "BLXCK"), true)
    check("2.8.0 letra candidato com sufixo casa",
        LyricsSearch.candidateMatches(
            "Anoitecer Cruel, Kokushibo", "BLXCK",
            "Anoitecer Cruel", "BLXCK"), true)
    check("2.8.0 letra outro artista nao casa",
        LyricsSearch.candidateMatches(
            "Dia De Sorte", "Houdini",
            "Dia de Sorte", "BLXCK"), false)
    check("2.8.0 letra outra musica nao casa",
        LyricsSearch.candidateMatches(
            "Evento Canônico", "Doazin",
            "Canônico", "BLXCK"), false)
    check("2.8.0 letra duracao perto pontua",
        LyricsSearch.candidateScore(288, 288, false), 0)
    check("2.8.0 letra sincronizada ganha desconto",
        (LyricsSearch.candidateScore(290, 288, true) ?: 99) <
            (LyricsSearch.candidateScore(290, 288, false) ?: 99), true)
    check("2.8.0 letra duracao longe recusa",
        LyricsSearch.candidateScore(200, 288, false), null)
    check("2.8.0 letra cache por titulo estavel",
        LyricsSearch.cacheKey(
            "Blxck - Agente do Caos (Shadow)", "BLXCK"),
        LyricsSearch.cacheKey("Agente do Caos", "blxck"))

    // ---- 2.8.0 novidades em topicos ----
    check("2.8.0 notas uma por linha",
        UpdateNotes.bullets("Um.\nDois.\nTrês."),
        listOf("Um.", "Dois.", "Três."))
    check("2.8.0 notas tira marcador",
        UpdateNotes.bullets("• Um\n- Dois"),
        listOf("Um", "Dois"))
    check("2.8.0 notas paragrafo vira frases",
        UpdateNotes.bullets("Mudou isto. E aquilo também."),
        listOf("Mudou isto.", "E aquilo também."))
    check("2.8.0 notas vazias tem padrao",
        UpdateNotes.bullets("  "),
        listOf("Correções e melhorias."))
    check("2.8.0 notas no maximo seis",
        UpdateNotes.bullets(
            (1..9).joinToString("\n") { "Item $it" }).size, 6)

    // ---- 2.8.0 sem play sobre a capa, capa maior ----
    run {
        val adapter280 = File(
            "app/src/main/java/com/sol/player/SongAdapter.kt"
        ).readText()
        val grid280 = File(
            "app/src/main/res/layout/item_song_grid.xml"
        ).readText()
        check("2.8.0 sem botao play sobre a capa",
            !adapter280.contains("playBadge") &&
                !grid280.contains("itemPlayBadge"), true)
        check("2.12 capa da grade quadrada maior que 118",
            adapter280.contains("columnWidth") &&
                adapter280.contains("coerceAtLeast(118)"), true)
        check("2.8.0 indicador tocando continua discreto",
            grid280.contains("itemNowPlaying"), true)
    }

    tests290()
    tests291()
    tests292()
    tests293()
    tests294()
    tests2100()
    testsBeatNovo()
    testsMotion()
    tests2152()
    if (falhas > 0) {
        println("TESTES COM FALHA: $falhas")
        kotlin.system.exitProcess(1)
    }
    println("TODOS OS TESTES PASSARAM")
}

fun tests2100() {
    fun s(id: Long, title: String, artist: String, album: String, folder: String) =
        Song(id, title, artist, album, 1L, 1000L, "u$id", "/p$id", "/Music/$folder")
    val songs = listOf(
        s(1, "Agente do Caos", "BLXCK", "BLXCK", "BLXCK"),
        s(2, "Canônico", "BLXCK", "BLXCK", "BLXCK"),
        s(3, "Morte | Big Bad Wolf Song", "Morte | Big Bad Wolf Song (Puss in Boots)", "BLXCK", "BLXCK"),
        s(4, "Kono Dio Da", "Kono Dio Da! | Dio Brando (JoJo)", "AniRap", "AniRap"),
        s(5, "Outra", "AniRap", "AniRap", "AniRap"),
        s(6, "Solo Real", "Artista Real", "Disco X", "Pasta Y")
    )
    val groups = LibraryOps.groupArtists(songs)
    check("2.10.0 artista-titulo agrupa no canal",
        groups.firstOrNull { it.name == "BLXCK" }?.songs?.size, 3)
    check("2.10.0 artista com pipe agrupa no canal",
        groups.firstOrNull { it.name == "AniRap" }?.songs?.size, 2)
    check("2.10.0 artista real de 1 musica preservado",
        groups.any { it.name == "Artista Real" }, true)
    check("2.10.0 sem grupo titulo",
        groups.none { it.name.contains('|') }, true)
    val adapter = File(
        "app/src/main/java/com/sol/player/GroupAdapter.kt"
    ).readText()
    check("2.10.0 capa grupo sem descarte por parent",
        !adapter.contains("if (cover.parent == null) return"), true)
    check("2.10.0 cartao grupo altura fixa",
        adapter.contains("AbsListView.LayoutParams"), true)
    check("2.10.0 entrada grupo so fade",
        adapter.contains("Anim.fadeEnter"), true)
    val main = fonteDeMainActivity()
    check("2.10.0 presets nao duplicam automaticas",
        main.contains("val smartGroups = SmartPlaylistStore(this).load()"), true)

    // ---- 2.11.0 letra: canal nem sempre e o artista ----
    check("2.11.0 identidade artista no titulo",
        LyricsSearch.identities(
            "Blxck - Agente do Caos (Shadow)", "UNIONZ GEEK"
        ).any { it.first == "Agente do Caos" && it.second == "Blxck" },
        true)
    check("2.11.0 identidade pipe com subtitulo",
        LyricsSearch.identities(
            "♪ Madara Uchiha | Sonho Perfeito | AniRap", "UNIONZ GEEK"
        ).any { it.second == "AniRap" }, true)
    check("2.11.0 candidato de outro canal casa pelo titulo",
        LyricsSearch.candidateAcceptable(
            "Agente do Caos", "Blxck", 288,
            "Blxck - Agente do Caos (Shadow)", "UNIONZ GEEK", 288
        ), true)
    check("2.11.0 candidato pipe casa",
        LyricsSearch.candidateAcceptable(
            "Sonho Perfeito", "AniRap", 200,
            "♪ Madara Uchiha | Sonho Perfeito | AniRap",
            "UNIONZ GEEK", 201
        ), true)
    check("2.11.0 outro artista sem duracao nao casa",
        LyricsSearch.candidateAcceptable(
            "Dia De Sorte", "Houdini", 180,
            "Dia de Sorte", "BLXCK", 0
        ), false)
    check("2.11.0 duracao exata prova repost",
        LyricsSearch.candidateAcceptable(
            "Pressão", "BLXCK", 252,
            "Pressão (Zaraki Kenpachi)", "BLXCK Music", 252
        ), true)
    check("2.11.0 duracao longe recusa mesmo artista certo",
        LyricsSearch.candidateAcceptable(
            "Agente do Caos", "Blxck", 100,
            "Agente do Caos", "BLXCK", 288
        ), false)
    check("2.11.0 sincronizada ganha de simples",
        LyricsSearch.finalScore(290, 288, true, true) <
            LyricsSearch.finalScore(288, 288, false, true), true)
    check("2.11.0 stripNoise tira feat e oficial",
        LyricsSearch.stripNoise("Tema (Official Video) feat. X"),
        "Tema")

    // ---- 2.11.0 legenda do video -> LRC ----
    val srv3 = (0 until 10).joinToString("") { i ->
        "<p t=\"${i * 2000}\" d=\"1800\"><s>Linha $i</s></p>"
    }
    val captionLrc = CaptionLyrics.toLrc(
        "<timedtext format=\"3\"><body>$srv3</body></timedtext>"
    )
    check("2.11.0 legenda srv3 vira lrc",
        captionLrc?.lines()?.size, 10)
    check("2.11.0 legenda lrc sincroniza",
        captionLrc?.let { LyricsOps.parseSynced(it).size }, 10)
    check("2.11.0 legenda curta demais recusa",
        CaptionLyrics.toLrc("<p t=\"0\">oi</p>"), null)
    val vtt = "WEBVTT\n\n" + (0 until 9).joinToString("\n\n") { i ->
        "00:0$i.000 --> 00:0$i.900\nVerso $i"
    }
    check("2.11.0 legenda vtt vira lrc",
        CaptionLyrics.toLrc(vtt)?.lines()?.size, 9)
    check("2.11.0 legenda manual pt preferida",
        CaptionLyrics.pickTrack(
            listOf(
                CaptionTrack("a", "en", autoGenerated = true),
                CaptionTrack("b", "pt-BR", autoGenerated = true),
                CaptionTrack("c", "pt", autoGenerated = false)
            )
        )?.url, "c")

    // ---- 2.11.0 toque toca aquela musica ----
    fun tsong(id: Long) = Song(
        id, "M$id", "Artista", "Album", 1L, 1000L, "u$id", "/p$id", "/f"
    )
    val tapSongs = listOf(tsong(1), tsong(2), tsong(3), tsong(4))
    check("2.11.0 toque resolve exibido",
        TapPlayOps.resolve(tapSongs, 2)?.second, 2)
    check("2.11.0 toque fila e a exibida",
        TapPlayOps.resolve(tapSongs, 2)?.first?.map { it.id },
        listOf(1L, 2L, 3L, 4L))
    val filteredTap = listOf(tsong(4), tsong(2))
    check("2.11.0 toque em lista filtrada",
        TapPlayOps.resolve(filteredTap, 1)?.let {
            it.first[it.second].id
        }, 2L)
    check("2.11.0 toque fora da lista nao toca nada",
        TapPlayOps.resolve(tapSongs, 9), null)
    check("2.11.0 falha avanca em ordem",
        PlaybackFailureOps.nextIndexAfterFailure(10, 3, 1), 4)
    check("2.11.0 falha no fim para",
        PlaybackFailureOps.nextIndexAfterFailure(10, 9, 1), null)
    check("2.11.0 falhas seguidas param",
        PlaybackFailureOps.nextIndexAfterFailure(10, 3, 5), null)

    // ---- 2.16.1 falha transitória ganha nova tentativa ----
    check("2.16.1 primeira falha tenta de novo",
        PlaybackFailureOps.shouldRetry(0, true), true)
    check("2.16.1 segunda falha tenta de novo",
        PlaybackFailureOps.shouldRetry(1, true), true)
    check("2.16.1 esgotou tentativas pula",
        PlaybackFailureOps.shouldRetry(2, true), false)
    check("2.16.1 pausado nao tenta sozinho",
        PlaybackFailureOps.shouldRetry(0, false), false)
    check("2.16.1 espera curta crescente",
        PlaybackFailureOps.retryDelayMs(2) >
            PlaybackFailureOps.retryDelayMs(1), true)
    check("2.16.1 erro no meio retoma da posicao",
        PlaybackFailureOps.resumePositionAfterFailure(60_000, 180_000),
        60_000)
    check("2.16.1 erro no preparo recomeça",
        PlaybackFailureOps.resumePositionAfterFailure(0, 180_000), 0)
    check("2.16.1 erro colado no fim recomeça",
        PlaybackFailureOps.resumePositionAfterFailure(179_000, 180_000), 0)
    check("2.16.1 tocou alem da falha zera contador",
        PlaybackFailureOps.failureClearedByProgress(70_000, 60_000), true)
    check("2.16.1 falhando no mesmo ponto nao zera",
        PlaybackFailureOps.failureClearedByProgress(61_000, 60_000), false)

    // ---- 2.11.0 Cor musical tinge o Baixar ----
    val musicalAppearance = Appearance(
        colorMode = Appearance.COLOR_MUSICAL
    )
    SolTheme.applyAppearance(musicalAppearance)
    SolTheme.applyMusicalPalette(
        CoverPaletteOps.paletteFrom(0xFF224466.toInt(), 0xFF33AAFF.toInt())
    )
    check("2.11.0 musical ativa com paleta",
        SolTheme.musicalActive(), true)
    val dlOwnColor = DownloadAppearance(accentCustom = 0xFFFF0000.toInt())
    check("2.11.0 baixar segue paleta nao cor propria velha",
        SolTheme.downloadColors(dlOwnColor).accent, SolTheme.accent)
    val dlClaro = DownloadAppearance(
        backgroundId = DownloadAppearance.BACKGROUND_CLARO
    )
    check("2.11.0 baixar claro segue paleta nao ambar",
        SolTheme.downloadColors(dlClaro).accent, SolTheme.accent)
    SolTheme.applyMusicalPalette(null)
    check("2.11.0 sem paleta volta cor escolhida",
        SolTheme.musicalActive(), false)
    SolTheme.applyAppearance(Appearance())

    // ---- 2.12.0 fundo com foto, opacidade e holofote ----
    check("2.12 foto alfa opacidade",
        listOf(
            WallpaperOps.photoAlpha(0), WallpaperOps.photoAlpha(60),
            WallpaperOps.photoAlpha(100), WallpaperOps.photoAlpha(150)
        ), listOf(0, 153, 255, 255))
    check("2.12 veu cresce com opacidade legibilidade",
        WallpaperOps.veilAlpha(0) < WallpaperOps.veilAlpha(60) &&
            WallpaperOps.veilAlpha(60) < WallpaperOps.veilAlpha(100) &&
            WallpaperOps.veilAlpha(100) <= 200, true)
    check("2.12 holofote borda cresce com opacidade",
        WallpaperOps.spotlightEdgeAlpha(0) <
            WallpaperOps.spotlightEdgeAlpha(100) &&
            WallpaperOps.spotlightEdgeAlpha(100) <= 235, true)
    check("2.12 id foto sanitizado",
        WallpaperOps.sanitizeId("../wp_abc-123!@#"), "wp_abc-123")
    check("2.12 foto reduz mantendo proporcao",
        WallpaperOps.scaledSize(4000, 2000, 1440), 1440 to 720)
    check("2.12 foto pequena nao amplia",
        WallpaperOps.scaledSize(800, 600, 1440), 800 to 600)
    check("2.12 amostra potencia de dois",
        WallpaperOps.sampleSize(4000, 3000, 1440), 2)
    val appearanceFoto = Appearance(
        wallpaperId = "wp_teste", wallpaperOpacity = 140,
        wallpaperSpotlight = true, beatVisualizer = false
    ).normalized()
    check("2.12 aparencia foto normalizada",
        listOf(
            appearanceFoto.hasWallpaper,
            appearanceFoto.wallpaperOpacity,
            appearanceFoto.wallpaperSpotlight,
            appearanceFoto.beatVisualizer
        ), listOf(true, 100, true, false))
    check("2.12 aparencia padrao sem foto batida ligada",
        Appearance().hasWallpaper to Appearance().beatVisualizer,
        false to true)
    check("2.12 secao fundo antes cartoes baixar por ultimo",
        AppearanceUi.SECTION_ORDER.indexOf("Fundo com foto") in
            1 until AppearanceUi.SECTION_ORDER.indexOf("Cartões") &&
            AppearanceUi.SECTION_ORDER.takeLast(2) ==
                listOf("Área Baixar", "Pronto"), true)

    // Tema com foto ida e volta; tema antigo sem foto nao quebra.
    val temaFoto = ThemeSnapshot(
        appearance = Appearance(
            wallpaperId = "wp_tema", wallpaperOpacity = 45,
            wallpaperSpotlight = true, beatVisualizer = false
        )
    )
    val temaFotoLido = AppThemes.snapshotFromJson(
        AppThemes.snapshotToJson(temaFoto)
    )
    check("2.12 tema guarda foto opacidade holofote batida",
        listOf(
            temaFotoLido?.appearance?.wallpaperId,
            temaFotoLido?.appearance?.wallpaperOpacity,
            temaFotoLido?.appearance?.wallpaperSpotlight,
            temaFotoLido?.appearance?.beatVisualizer
        ), listOf("wp_tema", 45, true, false))
    val temaAntigo = AppThemes.snapshotFromJson(
        org.json.JSONObject()
            .put("palette_id", "vermelho")
            .put("background_id", "preto")
    )
    check("2.12 tema antigo sem foto cai no padrao",
        listOf(
            temaAntigo?.appearance?.hasWallpaper,
            temaAntigo?.appearance?.wallpaperOpacity,
            temaAntigo?.appearance?.wallpaperSpotlight,
            temaAntigo?.appearance?.beatVisualizer
        ), listOf(false, 60, false, true))

    // Backup com foto (bytes junto) e backup antigo sem campos.
    val backupFoto = Backup.Data(
        channels = emptyList(), playlists = emptyMap(),
        favoriteIds = emptySet(),
        settings = Backup.Settings(
            wallpaperId = "wp_backup", wallpaperOpacity = 70,
            wallpaperSpotlight = true, beatVisualizer = false
        ),
        wallpaperImages = mapOf("wp_backup" to "QUJD")
    )
    val backupFotoLido = Backup.parseJson(Backup.buildJson(backupFoto))
    check("2.12 backup guarda foto e bytes",
        listOf(
            backupFotoLido?.settings?.wallpaperId,
            backupFotoLido?.settings?.wallpaperOpacity,
            backupFotoLido?.settings?.wallpaperSpotlight,
            backupFotoLido?.settings?.beatVisualizer,
            backupFotoLido?.wallpaperImages?.get("wp_backup")
        ), listOf("wp_backup", 70, true, false, "QUJD"))
    val backupAntigoLido = Backup.parseJson(
        """{"app":"Multi Play","backupVersion":2,"channels":[],""" +
            """"playlists":{},"favoriteIds":[],"settings":{}}"""
    )
    check("2.12 backup antigo nao reseta foto nem batida",
        listOf(
            backupAntigoLido?.settings?.wallpaperId,
            backupAntigoLido?.settings?.wallpaperOpacity,
            backupAntigoLido?.settings?.beatVisualizer,
            backupAntigoLido?.wallpaperImages?.isEmpty()
        ), listOf(null, null, null, true))

    // ---- 2.12.0 visual que reage a batida ----
    run {
        val d = BeatDynamics(32)
        repeat(60) { d.process(FloatArray(32) { 0.2f }, 16L) }
        val golpe = FloatArray(32) { if (it < 8) 0.9f else 0.2f }
        d.process(golpe, 16L)
        check("2.20 grave forte vira batida", d.struck && d.kick > 0.5f, true)
        repeat(30) { d.process(FloatArray(32) { 0.2f }, 16L) }
        check("2.20 batida apaga depois do golpe", d.kick < 0.1f, true)
        val mudo = FloatArray(32)
        d.process(mudo, 16L)
        check("2.20 silencio continua baixo", mudo.all { it < 0.05f }, true)
    }
    val envelope = BeatOps.normalizeEnvelope(
        listOf(0.01f, 0.5f, 0.02f, 0.45f, 0.01f)
    )
    check("2.12 envelope pico alto vale alto",
        envelope[1] > 0.9f && envelope[0] < 0.2f, true)
    check("2.12 energia na posicao interpola",
        BeatOps.energyAt(floatArrayOf(0f, 1f), 25) in 0.49f..0.51f,
        true)
    check("2.12 suavizacao ataque rapido queda lenta",
        BeatOps.smooth(0f, 1f, 50) > 0.6f &&
            BeatOps.smooth(1f, 0f, 50) > 0.75f, true)
    val barras = BeatOps.barsFromHistory(
        FloatArray(48) { 0.8f }, 5
    )
    check("2.12 barras centro mais alto que bordas",
        barras[2] > barras[0] && barras.all { it in 0.05f..1f },
        true)
    check("2.12 visual so tocando visivel opcao animacoes",
        listOf(
            BeatOps.shouldRun(true, true, true, true),
            BeatOps.shouldRun(false, true, true, true),
            BeatOps.shouldRun(true, false, true, true),
            BeatOps.shouldRun(true, true, false, true),
            BeatOps.shouldRun(true, true, true, false)
        ), listOf(true, false, false, false, false))
    check("2.12 onda visualizer silencio zero",
        BeatOps.waveformEnergy(ByteArray(16) { 128.toByte() }), 0f)
    check("2.12 onda visualizer forte alto",
        BeatOps.waveformEnergy(
            ByteArray(16) { if (it % 2 == 0) 0 else 255.toByte() }
        ) > 0.9f, true)

    // ---- 2.12.0 equalizador estilo Lark ----
    check("2.12 presets novos sem perder antigos",
        EqPresets.NAMES.take(6) == listOf(
            "Normal", "Grave+", "Agudo+", "Vocal", "Festa", "Suave"
        ) && EqPresets.NAMES.containsAll(
            listOf("Rock", "Pop", "Jazz", "Clássico", "Dance")
        ), true)
    check("2.12 preset rock graves e agudos sobem",
        EqPresets.gainsFor("Rock", 5).let {
            it[0] > 0.5f && it[2] < 0f && it[4] > 0.5f
        }, true)
    check("2.12 ganhos reamostram para outra banda",
        EqPresets.resample(listOf(1f, 0f, -1f), 5),
        listOf(1f, 0.5f, 0f, -0.5f, -1f))
    check("2.12 rotulos frequencia e db",
        listOf(
            EqPresets.freqLabel(60), EqPresets.freqLabel(910),
            EqPresets.freqLabel(3600), EqPresets.freqLabel(14000),
            EqPresets.dbLabel(0.5f, 15f), EqPresets.dbLabel(-1f, 15f)
        ), listOf("60", "910", "3,6k", "14k", "+7,5 dB", "-15 dB"))
    check("2.12 ganhos manuais csv ida e volta",
        EqPresets.gainsFromCsv(
            EqPresets.gainsToCsv(listOf(0.5f, -0.25f, 2f))
        ), listOf(0.5f, -0.25f, 1f))

    // ---- 2.12.0 fila estilo Lark e aleatorio na ordem exibida ----
    val fila = listOf(
        tsong(1), tsong(2), tsong(3), tsong(4), tsong(5), tsong(6)
    )
    val embaralhada = QueueOrderOps.shuffled(
        fila, 1, kotlin.random.Random(42)
    )
    check("2.12 aleatorio mantem atual e historico embaralha proximas",
        embaralhada.take(2).map { it.id } == listOf(1L, 2L) &&
            embaralhada.drop(2).map { it.id }.sorted() ==
                listOf(3L, 4L, 5L, 6L), true)
    val restaurada = QueueOrderOps.restored(
        embaralhada, 1, QueueOrderOps.ranksOf(fila)
    )
    check("2.12 desligar aleatorio restaura ordem original",
        restaurada.map { it.id }, listOf(1L, 2L, 3L, 4L, 5L, 6L))
    val reembaralhada = QueueOrderOps.reshuffledAll(
        fila, 5, kotlin.random.Random(7)
    )
    check("2.12 repetir tudo reembaralha sem repetir a ultima",
        reembaralhada.second == 0 &&
            reembaralhada.first.first().id != 6L &&
            reembaralhada.first.map { it.id }.sorted() ==
                listOf(1L, 2L, 3L, 4L, 5L, 6L), true)
    check("2.12 proxima da fila e a exibida",
        listOf(
            QueueOrderOps.nextIndex(6, 1, false),
            QueueOrderOps.nextIndex(6, 5, false),
            QueueOrderOps.nextIndex(6, 5, true)
        ), listOf(2, null, 0))
    // 2.15.1: anterior manual sempre volta (nunca reinicia a
    // atual, em qualquer ponto dela); na primeira gira para a
    // última, como o próxima gira no fim.
    check("2.15 anterior volta e gira na primeira",
        listOf(
            QueueOrderOps.prevIndex(6, 3),
            QueueOrderOps.prevIndex(6, 1),
            QueueOrderOps.prevIndex(6, 0),
            QueueOrderOps.prevIndex(1, 0),
            QueueOrderOps.prevIndex(0, 0),
            QueueOrderOps.prevIndex(6, 9)
        ), listOf(2, 0, 5, 0, null, null))
    check("2.15 anterior no aleatorio e a que tocou antes",
        embaralhada[
            QueueOrderOps.prevIndex(embaralhada.size, 3)!!
        ].id == embaralhada[2].id &&
            QueueOrderOps.prevIndex(embaralhada.size, 1) == 0,
        true)
    check("2.12 limpar fila mantem atual e historico",
        QueueOrderOps.clearedUpcoming(fila, 2).let {
            it.first.map { s -> s.id } to it.second
        }, listOf(1L, 2L, 3L) to 2)
    check("2.12 mover proxima nao move atual nem passa dela",
        QueueMoveOps.move(fila, 1, 4, 2)?.first?.map { it.id } ==
            listOf(1L, 2L, 5L, 3L, 4L, 6L) &&
            QueueMoveOps.move(fila, 1, 1, 3) == null &&
            QueueMoveOps.move(fila, 1, 3, 1) == null, true)
    check("2.12 remover da fila nao remove atual",
        QueueOps.removeAt(fila, 1, 3)?.first?.map { it.id } ==
            listOf(1L, 2L, 3L, 5L, 6L) &&
            QueueOps.removeAt(fila, 1, 1) == null, true)

    // ---- 2.12.0 menu tela inteira e topo novo ----
    check("2.12 menu grupos ordem logica sem duplicar",
        AppMenuLogic.GROUPS.flatMap { it.second } ==
            AppMenuLogic.ENTRIES.map { it.action } &&
            MenuAction.values().size == AppMenuLogic.ENTRIES.size, true)
    check("2.20 novidades em no maximo 6 linhas curtas",
        org.json.JSONObject(java.io.File("version.json").readText())
            .getString("notes").lines().let { notas ->
                notas.size <= 6 && notas.all { it.length in 1..80 }
            }, true)
    check("2.20 parte do espaco",
        listOf(
            StorageOps.share(0, 0), StorageOps.share(5, 10),
            StorageOps.share(20, 10)
        ), listOf(0f, 0.5f, 1f))
    val main212 = fonteDeMainActivity()
    val layout212 = listOf(
        java.io.File("app/src/main/res/layout/activity_main.xml"),
        java.io.File("../app/src/main/res/layout/activity_main.xml")
    ).firstOrNull { it.exists() }?.readText().orEmpty()
    if (main212.isNotEmpty()) {
        check("2.12 topo sem saudacao sem ver tudo sem barra inferior",
            !layout212.contains("greetingView") &&
                !layout212.contains("Para ouvir agora") &&
                !layout212.contains("Ver tudo") &&
                !layout212.contains("bottomNavWrap") &&
                layout212.contains("searchToggleButton") &&
                layout212.contains("gearButtonWrap") &&
                layout212.contains("topNavWrap") &&
                !layout212.contains("tabAlbums") &&
                !layout212.contains("tabFolders"), true)
        check("2.12 engrenagem abre menu icone so anima",
            main212.contains("GearButton.build(this, 48)") &&
                main212.contains("showAppMenu()") &&
                main212.contains("AppIcon.playWiggle"), true)
    }

    // ---- 2.13.0 defeitos dos videos (nivel Lark) ----
    run {
        val root = java.io.File("app/src/main/java/com/sol/player")
        val player = java.io.File(root, "PlayerActivity.kt").readText()
        val queue = java.io.File(root, "QueueUi.kt").readText()
        val sheets = java.io.File(root, "PlayerSheets.kt").readText()
        val settings = java.io.File(root, "SettingsUi.kt").readText()
        val eq = java.io.File(root, "EqualizerUi.kt").readText()
        val anim = java.io.File(root, "Anim.kt").readText()
        val layout = java.io.File(
            "app/src/main/res/layout/activity_player.xml"
        ).readText()
        val colors = java.io.File(
            "app/src/main/res/values/colors.xml"
        ).readText()
        check("2.13 fila em folha Lark sem ListView reciclada",
            queue.contains("LarkSheet.show") &&
                !queue.contains("android.widget.ListView") &&
                !queue.contains("AlertDialog"), true)
        check("2.13 fila sem chip truncado nem FECHAR amarelo",
            !queue.contains("Aleatório:") &&
                !queue.contains("FECHAR") &&
                queue.contains("Limpar próximas"), true)
        check("2.13 escolha (timer/crossfade) em folha Lark",
            settings.contains("Escolha única em folha inferior Lark"), true)
        check("2.13 equalizador em folha Lark",
            eq.contains("LarkSheet.show(activity, \"Equalizador\")"), true)
        check("2.13 letra em folha Lark",
            player.contains("LarkSheet.show(this, \"Letra\")"), true)
        check("2.13 sem amarelo legado no accent do sistema",
            colors.contains("#FF8A80") && !colors.contains("#FFC24B"), true)
        check("2.13 capa cabe na tela sem virar faixa",
            player.contains("Capa quadrada que CABE na tela"), true)
        check("2.13 sem contorno colorido ao redor da capa",
            player.contains("sem contorno colorido ao redor da capa"), true)
        check("2.13 troca de capa sem deslize fantasma",
            anim.contains("sem deslize horizontal"), true)
        check("2.13.1 paleta nao reconstrói A seguir (saiu)",
            !player.contains("updateNextUp"), true)
        check("2.13.1 barra velocidade/volume saiu do player",
            !layout.contains("Velocidade") &&
                !layout.contains("volumeSeek"), true)
        check("2.13 sem toast de velocidade sobre a lista",
            !player.contains("Toast.makeText(this, \"Velocidade:"), true)
        check("2.13 sem trecho de letra poluindo o player",
            !layout.contains("lyricExcerpt"), true)
        check("2.13 confirmacao destrutiva em folha",
            sheets.contains("fun confirmDanger") &&
                player.contains("LarkSheet.confirmDanger"), true)
        check("2.13 haptic leve nos controles",
            player.contains("HapticFeedbackConstants.VIRTUAL_KEY"), true)
    }

    // ---- 2.13.0 ficha nova + configuracoes do player ----
    check("2.13 ficha completa preserva todas as acoes",
        SongSheetOps.actionKeys(
            hasVideo = true, inCollection = true,
            hasLyrics = true, hasShare = true
        ), listOf(
            "play_next", "add_queue", "favorite", "add_playlist",
            "add_collection", "remove_collection", "lyrics",
            "edit", "share", "ringtone", "open_video", "copy_link",
            "delete"
        ))
    check("2.13 ficha sem video nem colecao nao inventa acao",
        SongSheetOps.actionKeys(
            hasVideo = false, inCollection = false,
            hasLyrics = false, hasShare = false
        ), listOf(
            "play_next", "add_queue", "favorite", "add_playlist",
            "add_collection", "edit", "ringtone", "delete"
        ))
    check("2.13 ficha excluir sempre por ultimo",
        SongSheetOps.actionKeys(true, true, true, true).last(),
        "delete")
    val fields213 = SongSheetOps.infoFields(
        durationLabel = "4:10", sizeLabel = "9,8 MB",
        formatLabel = "MP3", qualityLabel = "320 kbps",
        folder = "Music/BLXCK", channelName = "BLXCK",
        downloadedAtLabel = "20/12/2026 às 21:00",
        inLibrarySinceLabel = null, plays = 1,
        lastPlayedLabel = null
    )
    check("2.13 detalhes grade sem campo vazio",
        fields213.map { it.label }, listOf(
            "Duração", "Tamanho", "Formato", "Qualidade",
            "Pasta", "Canal de origem", "Baixada em",
            "Vezes ouvida"
        ))
    check("2.13 detalhes uma vez no singular",
        fields213.last().value, "1 vez")
    check("2.13 detalhes sem registro nao vira parede",
        SongSheetOps.infoFields(
            "3:00", null, null, null, null, null, null, null,
            0, null
        ).map { it.label },
        listOf("Duração", "Vezes ouvida"))
    check("2.13 rotulos configuracoes player",
        SongSheetOps.crossfadeLabel(0) == "Desligado" &&
            SongSheetOps.crossfadeLabel(5) == "5s" &&
            SongSheetOps.speedLabel(1f) == "1x" &&
            SongSheetOps.speedLabel(1.25f) == "1.25x" &&
            SongSheetOps.sleepLabel(false, 0) == "Desligado" &&
            SongSheetOps.sleepLabel(true, 14) == "Para em 14 min",
        true)
    check("2.13 ajuda velocidade existe",
        HelpCatalog.get("velocidade") != null, true)
    val player213 = listOf(
        java.io.File(
            "app/src/main/java/com/sol/player/PlayerActivity.kt"
        ),
        java.io.File(
            "../app/src/main/java/com/sol/player/PlayerActivity.kt"
        )
    ).firstOrNull { it.exists() }?.readText().orEmpty()
    val playerLayout213 = listOf(
        java.io.File("app/src/main/res/layout/activity_player.xml"),
        java.io.File("../app/src/main/res/layout/activity_player.xml")
    ).firstOrNull { it.exists() }?.readText().orEmpty()
    if (player213.isNotEmpty()) {
        check("2.13 engrenagem no player abre configuracoes",
            playerLayout213.contains("playerSettingsButton") &&
                playerLayout213.contains("ic_settings") &&
                player213.contains("showPlayerSettings()") &&
                player213.contains("PlayerSettingsUi.show"),
            true)
        check("2.13 ficha folha nova sem estrelinhas",
            playerLayout213.contains("ic_info") &&
                !playerLayout213.contains("ic_sparkles") &&
                player213.contains("SongSheetUi.show"),
            true)
    }
    // ---- 2.13.1: correções dos prints/vídeos do Fabricio ----
    check("2.13.1 celula grade altura fixa 2 linhas titulo",
        GridCellOps.cellHeightPx(300, 45, 70, 55) == 540,
        true)
    check("2.20 grade em pe, deitada e em tela grande",
        listOf(360f, 392f, 411f, 780f, 870f).map(GridCellOps::columns),
        listOf(2, 2, 2, 4, 4))
    check("2.20 grade deitada cabe a capa inteira",
        listOf(780f, 870f).map { GridCellOps.columns(it, low = true) },
        listOf(5, 6))
    run {
        // 480x360 do YouTube: 45 linhas pretas, 270 de imagem, 45 pretas.
        val tarjas = IntArray(360) { if (it in 45 until 315) 180 else 6 }
        check("2.20 tarja preta da miniatura sai",
            CoverCropMath.blackBarRect(480, 360, tarjas),
            CoverCropMath.Rect(0, 46, 480, 314))
        check("2.20 arte sem tarja fica inteira",
            CoverCropMath.blackBarRect(480, 360, IntArray(360) { 90 }),
            null)
        check("2.20 arte escura so de um lado nao e cortada",
            CoverCropMath.blackBarRect(
                480, 360, IntArray(360) { if (it < 90) 4 else 120 }
            ), null)
    }
    check("2.13.1 capa grade quadrada com padding",
        GridCellOps.coverDp(392f) == 173 &&
            GridCellOps.coverDp(200f) == 114,
        true)
    if (player213.isNotEmpty()) {
        check("2.13.1 player sem barra nem A seguir",
            !playerLayout213.contains("speedButton") &&
                !playerLayout213.contains("nextSection") &&
                !player213.contains("updateNextUp") &&
                playerLayout213.contains("lyricsQueueRow"),
            true)
    }
    val sheets2131 = listOf(
        java.io.File(
            "app/src/main/java/com/sol/player/PlayerSheets.kt"
        ),
        java.io.File(
            "../app/src/main/java/com/sol/player/PlayerSheets.kt"
        )
    ).firstOrNull { it.exists() }?.readText().orEmpty()
    if (sheets2131.isNotEmpty()) {
        check("2.13.1 folha sem translacao fantasma e com rede",
            !sheets2131.contains("translationY = SolTheme.dp(activity, 420)") &&
                sheets2131.contains("catch (t: Throwable)") &&
                sheets2131.contains("Volume"),
            true)
    }
    val queue2131 = listOf(
        java.io.File(
            "app/src/main/java/com/sol/player/QueueUi.kt"
        ),
        java.io.File(
            "../app/src/main/java/com/sol/player/QueueUi.kt"
        )
    ).firstOrNull { it.exists() }?.readText().orEmpty()
    if (queue2131.isNotEmpty()) {
        check("2.13.1 fila nao reconstroi no meio do toque",
            queue2131.contains("renderNow") &&
                queue2131.contains("content.post"),
            true)
    }

    // ---- 2.14.0: auditoria completa ----
    run {
        fun s2(id: Long, title: String = "Música $id",
               artist: String = "BLXCK", path: String = "/Music/BLXCK/$id.mp3",
               folder: String = "/Music/BLXCK") =
            Song(id, title, artist, "BLXCK", 1, 200_000,
                "u$id", path, folder)
        check("2.14 duracao zero nao some da biblioteca",
            LibraryOps.libraryRowDropReason(1, 0, "audio/mpeg"), null)
        check("2.14 is_music zero com mime audio fica",
            LibraryOps.libraryRowDropReason(0, 200_000, "audio/ogg"), null)
        check("2.14 nao-audio sai",
            LibraryOps.libraryRowDropReason(0, 200_000, "video/mp4"),
            "nao-musica")
        check("2.14 som curtissimo conhecido sai",
            LibraryOps.libraryRowDropReason(1, 500, "audio/mpeg"),
            "curta")
        check("2.14 busca sem acento acha",
            LibraryOps.matchesLibrarySearch(s2(1), "musica"), true)
        check("2.14 busca por pasta/canal acha",
            LibraryOps.matchesLibrarySearch(s2(1), "blxck"), true)
        check("2.14 busca vazia mostra tudo",
            LibraryOps.matchesLibrarySearch(s2(1), ""), true)
        check("2.14 dedupe descartada nao envenena caminho",
            LibraryOps.dedupeSongs(listOf(
                s2(1, path = "/m/a.mp3"),
                s2(1, path = "/m/b.mp3"),
                s2(2, path = "/m/b.mp3")
            )).map { it.id }, listOf(1L, 2L))
        check("2.14 sameLibrary ve mudanca de pasta",
            sameLibrary(
                listOf(s2(1)),
                listOf(s2(1, path = "/Music/Outro/1.mp3",
                    folder = "/Music/Outro"))
            ), false)
        check("2.14 grupos conservam todas as musicas",
            LibraryOps.groupArtists(
                listOf(s2(1), s2(2), s2(3, artist = "Outro"))
            ).sumOf { it.count }, 3)
        check("2.14 timer 14 min nao marca desligado",
            SongSheetOps.sleepCheckedIndex(
                intArrayOf(0, 15, 30, 45, 60), true, 14), -1)
        check("2.14 timer desligado marca desligado",
            SongSheetOps.sleepCheckedIndex(
                intArrayOf(0, 15, 30, 45, 60), false, 0), 0)
        check("2.14 timer 30 marca 30",
            SongSheetOps.sleepCheckedIndex(
                intArrayOf(0, 15, 30, 45, 60), true, 30), 2)
        check("2.14 backup json estranho rejeitado",
            Backup.parseJson("{\"foo\": 1}"), null)
        check("2.14 backup vazio rejeitado",
            Backup.parseJson("{}"), null)
    }
}

fun testsBeatNovo() {
    // ---- Visual da batida refeito: espectro de verdade ----

    // FFT pura: senoide cai no bin certo.
    run {
        val n = 1024
        val re = DoubleArray(n) { i ->
            kotlin.math.sin(2.0 * Math.PI * 32 * i / n)
        }
        val im = DoubleArray(n)
        Fft.transform(re, im)
        var peakBin = 0
        var peakMag = 0.0
        for (bin in 1 until n / 2) {
            val mag = kotlin.math.sqrt(re[bin] * re[bin] + im[bin] * im[bin])
            if (mag > peakMag) { peakMag = mag; peakBin = bin }
        }
        check("batida FFT senoide no bin certo", peakBin, 32)
    }

    // Bandas do PCM: grave puro acende os graves, agudo puro
    // acende os agudos (espectro, nao fileira uniforme).
    fun sineBands(freqHz: Double): FloatArray {
        val sampleRate = 44100
        val samples = FloatArray(4410) { i ->
            (0.85 * kotlin.math.sin(
                2.0 * Math.PI * freqHz * i / sampleRate
            )).toFloat()
        }
        return SpectrumMath.bandsFromPcm(samples, sampleRate)
    }
    val grave = sineBands(70.0)
    val agudo = sineBands(9000.0)
    check("batida espectro grave nos graves",
        grave.take(4).max() > grave.takeLast(4).max() * 3f, true)
    check("batida espectro agudo nos agudos",
        agudo.takeLast(4).max() > agudo.take(4).max() * 3f, true)
    check("batida espectro silencio zero",
        SpectrumMath.bandsFromPcm(FloatArray(4410), 44100)
            .all { it == 0f }, true)
    check("batida bordas log crescentes",
        SpectrumMath.bandEdges(20, 44100).let { edges ->
            edges.size == 21 &&
                (1 until edges.size).all { edges[it] > edges[it - 1] } &&
                edges.first() == 40.0
        }, true)

    // Normalizacao do espectro: 0..1, quadro forte > fraco,
    // agudo fraco nao some (equalizacao parcial por banda).
    run {
        val frames = listOf(
            FloatArray(20) { if (it < 4) 1.0f else 0.05f },
            FloatArray(20) { if (it < 4) 0.25f else 0.01f },
            FloatArray(20) { if (it < 4) 0.9f else 0.04f }
        )
        val normalized = SpectrumMath.normalizeSpectrum(frames)
        check("batida espectro normalizado 0..1",
            normalized.all { frame -> frame.all { it in 0f..1f } },
            true)
        check("batida espectro forte maior que fraco",
            normalized[0][0] > normalized[1][0] + 0.2f, true)
        check("batida espectro agudo visivel",
            normalized[0][19] > 0.05f, true)
    }

    // FFT do Visualizer: bytes no formato do Android.
    run {
        val fft = ByteArray(1024)
        // Energia num bin grave (~86Hz a 44.1k/1024*2) e nada mais.
        fft[2 * 2] = 100
        fft[2 * 2 + 1] = 60
        val bands = BeatOps.fftBands(fft, 32, 44100)
        check("batida FFT visualizer grave a esquerda",
            bands.take(6).max() > 0.4f &&
                bands.takeLast(6).max() < 0.05f, true)
        check("batida FFT visualizer silencio zero",
            BeatOps.fftBands(ByteArray(1024), 32, 44100)
                .all { it == 0f }, true)
        val fftAgudo = ByteArray(1024)
        fftAgudo[2 * 200] = 100
        fftAgudo[2 * 200 + 1] = 60
        val bandsAgudo = BeatOps.fftBands(fftAgudo, 32, 44100)
        check("batida FFT visualizer agudo a direita",
            bandsAgudo.takeLast(8).max() >
                bandsAgudo.take(6).max() + 0.3f, true)
    }

    // Espectro sintetizado do envelope: graves maiores que
    // agudos, variacao entre bandas e no tempo, batida
    // empurra os graves, silencio repousa baixo.
    run {
        val bands = BeatOps.synthesizedBands(0.85f, 0.2f, 5000, 32)
        check("batida sintetizado graves maiores",
            bands.take(5).average() > bands.takeLast(5).average() + 0.15,
            true)
        check("batida sintetizado nao e uniforme",
            bands.max() - bands.min() > 0.35f &&
                bands.toSet().size > 20, true)
        val later = BeatOps.synthesizedBands(0.85f, 0.2f, 5700, 32)
        check("batida sintetizado varia no tempo",
            bands.indices.any {
                kotlin.math.abs(bands[it] - later[it]) > 0.05f
            }, true)
        val semBatida = BeatOps.synthesizedBands(0.7f, 0f, 5000, 32)
        val comBatida = BeatOps.synthesizedBands(0.7f, 1f, 5000, 32)
        check("batida fluxo empurra graves",
            comBatida[1] > semBatida[1] + 0.25f &&
                comBatida[30] < semBatida[30] + 0.25f, true)
        val silencio = BeatOps.synthesizedBands(0f, 0f, 5000, 32)
        check("batida sintetizado silencio baixo variado",
            silencio.all { it < 0.22f } &&
                silencio.max() > silencio.min(), true)
        check("batida sintetizado deterministico",
            BeatOps.synthesizedBands(0.6f, 0.3f, 1234, 16)
                .contentEquals(
                    BeatOps.synthesizedBands(0.6f, 0.3f, 1234, 16)
                ), true)
    }

    // Suavizacao por banda: ataque rapido, queda macia,
    // graves caem mais devagar que agudos.
    run {
        val zero = FloatArray(32)
        val full = FloatArray(32) { 1f }
        val attacked = BeatOps.smoothBands(zero, full, 50)
        check("batida ataque rapido graves",
            attacked[0] > 0.65f, true)
        val fallen = BeatOps.smoothBands(full, zero, 50)
        check("batida queda macia nao despenca",
            fallen[0] > 0.78f && fallen[31] < fallen[0], true)
        val settled = BeatOps.smoothBands(full, full, 33)
        check("batida suavizacao estavel no alvo",
            settled.all { it == 1f }, true)
    }

    // Picos flutuantes caem com gravidade e nunca abaixo da banda.
    run {
        val peaks = floatArrayOf(1f, 0.5f, 0.2f)
        BeatOps.updatePeaks(peaks, floatArrayOf(0.3f, 0.6f, 0.1f), 100)
        check("batida picos caem e acompanham",
            peaks[0] in 0.9f..0.96f && peaks[1] == 0.6f &&
                peaks[2] >= 0.1f, true)
    }

    // Repouso, onda e anel: formas bonitas e continuas.
    run {
        val rest = BeatOps.restingBands(32)
        check("batida repouso baixo e variado",
            rest.all { it in 0.03f..0.25f } &&
                rest.max() - rest.min() > 0.05f, true)
        val wave = BeatOps.waveAmplitudes(
            FloatArray(32) { if (it in 12..20) 1f else 0.1f }, 56
        )
        check("batida onda suave pontas assentadas",
            wave.size == 56 && wave[28] > wave[2] &&
                wave.first() < wave[28] &&
                (1 until wave.size).all {
                    kotlin.math.abs(wave[it] - wave[it - 1]) < 0.2f
                }, true)
        val ring = BeatOps.ringAmplitudes(
            BeatOps.synthesizedBands(0.9f, 0.5f, 3000, 32), 44
        )
        check("batida anel emenda continua",
            kotlin.math.abs(ring.first() - ring.last()) < 0.08f &&
                ring.max() - ring.min() > 0.2f, true)
    }

    // Pacote espectro+envelope: ida e volta, interpolacao e
    // legado (so envelope) continua legivel.
    run {
        val spectrum = listOf(
            FloatArray(20) { 0.2f },
            FloatArray(20) { if (it < 5) 1f else 0.3f },
            FloatArray(20) { 0.4f }
        )
        val envelope = floatArrayOf(0.1f, 0.9f, 0.5f, 0.2f)
        val packed = BeatData.pack(spectrum, envelope)
        check("batida pacote reconhecido",
            BeatData.isPacked(packed) &&
                BeatData.bandCount(packed) == 20 &&
                BeatData.frameCount(packed) == 3, true)
        check("batida pacote envelope preservado",
            BeatData.envelopeOf(packed).contentEquals(envelope), true)
        check("batida pacote energia na posicao",
            BeatData.energyAtData(packed, 50) in 0.85f..0.95f, true)
        val out = FloatArray(32)
        check("batida pacote espectro na posicao",
            BeatData.spectrumAt(packed, 100, out) &&
                out[0] > 0.85f && out[31] in 0.2f..0.45f, true)
        val between = FloatArray(32)
        BeatData.spectrumAt(packed, 50, between)
        check("batida pacote espectro interpola quadros",
            between[0] in 0.45f..0.75f, true)
        val legacy = floatArrayOf(0.2f, 0.8f, 0.4f)
        check("batida legado nao e pacote",
            !BeatData.isPacked(legacy) &&
                BeatData.energyAtData(legacy, 50) in 0.75f..0.85f &&
                !BeatData.spectrumAt(legacy, 50, FloatArray(8)), true)
        check("batida pacote vazio vira envelope",
            BeatData.pack(emptyList(), envelope)
                .contentEquals(envelope), true)
    }

    // Fonte do arquivo: espectro guardado, legado sintetizado
    // e sem dado nenhum pulso estimado — nunca parado.
    run {
        val packed = BeatData.pack(
            listOf(
                FloatArray(20) { if (it < 5) 0.95f else 0.25f },
                FloatArray(20) { if (it < 5) 0.9f else 0.2f }
            ),
            floatArrayOf(0.2f, 0.95f, 0.9f)
        )
        val out = FloatArray(32)
        check("batida fonte usa espectro guardado",
            EnvelopeBeatSource(packed) { 100 }.bands(out) &&
                out[0] > 0.8f && out[31] < 0.5f, true)
        val legacyOut = FloatArray(32)
        check("batida fonte legado sintetiza variado",
            EnvelopeBeatSource(floatArrayOf(0.9f, 0.95f)) { 50 }
                .bands(legacyOut) &&
                legacyOut.max() - legacyOut.min() > 0.3f, true)
        val estimatedOut = FloatArray(32)
        check("batida fonte sem dado pulsa estimado",
            EnvelopeBeatSource(null) { 4000 }.bands(estimatedOut) &&
                estimatedOut.max() > 0.35f &&
                estimatedOut.max() - estimatedOut.min() > 0.2f, true)
    }

    // Decisao FFT ao vivo x reserva.
    check("batida FFT erro repetido cai para reserva",
        listOf(
            BeatOps.fftUsable(0, 0, 0.9f),
            BeatOps.fftUsable(8, 0, 0.9f),
            BeatOps.fftUsable(0, 60, 0.9f),
            BeatOps.fftUsable(0, 60, 0.1f),
            BeatOps.fftUsable(0, 10, 0.9f)
        ), listOf(true, false, false, true, true))

    // Reamostragem e grupos de bandas.
    check("batida reamostra bandas",
        BeatOps.resampleBands(floatArrayOf(0f, 1f), 5)
            .contentEquals(floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f)),
        true)
    check("batida grupos graves agudos",
        BeatOps.bandGroup(
            FloatArray(32) { if (it < 8) 1f else 0f }, 0f, 0.22f
        ) > 0.9f &&
            BeatOps.bandGroup(
                FloatArray(32) { if (it < 8) 1f else 0f }, 0.7f, 1f
            ) == 0f, true)
    check("batida fluxo so na subida",
        BeatOps.energyFlux(0.2f, 0.7f) > 0.9f &&
            BeatOps.energyFlux(0.7f, 0.2f) == 0f, true)
}

fun testsMotion() {
    // ---- Transições: geometria pura do elemento compartilhado ----
    val card = MotionRect(20f, 300f, 220f, 500f)
    val big = MotionRect(40f, 120f, 1040f, 1120f)
    check("motion voo comeca no cartao", card.lerp(big, 0f), card)
    check("motion voo pousa na capa grande", card.lerp(big, 1f), big)
    check("motion voo meio do caminho",
        card.lerp(big, 0.5f), MotionRect(30f, 210f, 630f, 810f))
    check("motion voo fracao limitada",
        card.lerp(big, 2f), big)
    check("motion retangulo quadrado continua quadrado",
        card.lerp(big, 0.37f).let { it.width == it.height }, true)
    check("motion raio interpola",
        MotionMath.radiusLerp(40f, 80f, 0.5f, big), 60f)
    check("motion raio nunca passa metade do lado",
        MotionMath.radiusLerp(0f, 500f, 1f, card), 100f)
    check("motion visivel inteiro",
        card.visibleFraction(1080f, 2400f), 1f)
    check("motion visivel metade",
        MotionRect(-100f, 0f, 100f, 200f)
            .visibleFraction(1080f, 2400f), 0.5f)
    check("motion fora da tela invisivel",
        MotionRect(0f, 3000f, 200f, 3200f)
            .visibleFraction(1080f, 2400f), 0f)

    // ---- Curvas: extremos exatos, monotônicas, entrada rápida ----
    for ((name, curve) in listOf(
        "emphasized" to MotionMath::emphasized,
        "exit" to MotionMath::emphasizedExit,
        "standard" to MotionMath::standard
    )) {
        check("motion curva $name extremos",
            curve(0f) to curve(1f), 0f to 1f)
        var previous = 0f
        var monotonic = true
        for (step in 1..20) {
            val value = curve(step / 20f)
            if (value < previous - 0.0001f) monotonic = false
            previous = value
        }
        check("motion curva $name monotonica", monotonic, true)
    }
    check("motion entrada sai rapido e assenta",
        MotionMath.emphasized(0.25f) > 0.6f &&
            MotionMath.emphasized(0.75f) > 0.95f, true)
    check("motion saida acelera no fim",
        MotionMath.emphasizedExit(0.25f) < 0.1f &&
            MotionMath.emphasizedExit(0.75f) < 0.75f, true)

    // ---- Direção das abas pela ordem da barra ----
    check("motion musicas para baixar direita",
        TopNavLogic.direction(NavDest.MUSICAS, NavDest.BAIXAR), 1)
    check("motion baixar para musicas esquerda",
        TopNavLogic.direction(NavDest.BAIXAR, NavDest.MUSICAS), -1)
    check("motion baixar para playlists direita",
        TopNavLogic.direction(NavDest.BAIXAR, NavDest.PLAYLISTS), 1)
    check("motion artistas para playlists esquerda",
        TopNavLogic.direction(NavDest.ARTISTAS, NavDest.PLAYLISTS), -1)
    check("motion mesma aba sem deslize",
        TopNavLogic.direction(NavDest.PLAYLISTS, NavDest.PLAYLISTS)
            to TopNavLogic.slideDp(NavDest.PLAYLISTS, NavDest.PLAYLISTS),
        0 to 0)
    check("motion aba longe desliza mais",
        TopNavLogic.slideDp(NavDest.MUSICAS, NavDest.ARTISTAS) >
            TopNavLogic.slideDp(NavDest.MUSICAS, NavDest.BAIXAR),
        true)

    // ---- Volta do player: origem visível x mini player ----
    val mini = MotionRect(60f, 2200f, 210f, 2350f)
    check("motion volta para o cartao visivel",
        MotionMath.returnTarget(card, mini, true, true), card)
    check("motion origem fora da tela encolhe pro mini",
        MotionMath.returnTarget(card, mini, false, true), mini)
    check("motion trocou de musica encolhe pro mini",
        MotionMath.returnTarget(card, mini, true, false), mini)
    check("motion sem mini volta pra origem",
        MotionMath.returnTarget(card, null, false, true), card)
    check("motion sem destino nenhum",
        MotionMath.returnTarget(null, null, false, true), null)
    val predicted = MotionMath.predictedMiniCoverRect(
        1080f, 2400f, 2.75f
    )
    check("motion mini previsto quadrado embaixo",
        predicted.width == predicted.height &&
            predicted.bottom < 2400f && predicted.left > 0f, true)

    // ---- Cascata com teto e durações na faixa pedida ----
    check("motion cascata com teto",
        MotionMath.cascadeDelayMs(50, 90L, 38L), 90L + 5 * 38L)
    check("motion player entra 380-450ms",
        Anim.PLAYER_ENTER_MS in 380L..450L, true)
    check("motion interruptor e escala do sistema",
        Anim.shouldAnimate(true, 1f) &&
            !Anim.shouldAnimate(false, 1f) &&
            !Anim.shouldAnimate(true, 0f), true)

    // ---- Estrutura: voo real, folha com véu, sem escala antiga ----
    fun motionSource(name: String): String = fonteDoArquivo(name)
    val anim = motionSource("Anim.kt")
    val main = motionSource("MainActivity.kt")
    val player = motionSource("PlayerActivity.kt")
    val sheets = motionSource("PlayerSheets.kt")
    val download = motionSource("DownloadActivity.kt")
    if (anim.isNotEmpty()) {
        val sheet = motionSource("PlayerSheetMotion.kt")
        check("motion player em gaveta com arraste",
            sheet.contains("class PlayerSheetMotion") &&
                sheet.contains("fun enter") && sheet.contains("fun exit") &&
                sheet.contains("fun attachDrag") &&
                !anim.contains("FlyingCoverView"), true)
        check("motion sem a antiga escala da moldura",
            !anim.contains("fun playerEnter") &&
                !anim.contains("fun playerExit"), true)
        check("motion folha sobe com veu proprio",
            sheets.contains("MotionDialog.Kind.SHEET") &&
                sheets.contains("motionScrim") &&
                !sheets.contains("setDimAmount(0.55f)"), true)
        check("motion tocar cartao toca e abre a gaveta",
            main.contains("openPlayer(preview = tappedCover)") &&
                main.contains("PlayerSheetMotion.remember") &&
                player.contains("sheet.enter"), true)
        check("motion mini nao reinicia",
            main.contains("openPlayer()") &&
                main.contains("não reinicia"), true)
        check("motion baixar secao propria",
            download.contains("Anim.sectionEnter") &&
                download.contains("skipChildren = 2"), true)
    }
}

fun tests2152() {
    // ---- 2.15.2 auditoria dos controles de reprodução ----
    // Lógica pura da intenção no streaming (bug 5) e do ícone.
    check("2.15.2 pausar carregando cancela intencao",
        StreamQueueLogic.toggleIntendedWhileLoading(true), false)
    check("2.15.2 apertar de novo renova intencao",
        StreamQueueLogic.toggleIntendedWhileLoading(false), true)
    check("2.15.2 icone pause tocando",
        StreamQueueLogic.showPauseIcon(true, false, false), true)
    check("2.15.2 icone pause carregando com intencao",
        StreamQueueLogic.showPauseIcon(false, true, true), true)
    check("2.15.2 icone play carregando pausado",
        StreamQueueLogic.showPauseIcon(false, true, false), false)
    check("2.15.2 icone play parado",
        StreamQueueLogic.showPauseIcon(false, false, false), false)
    check("2.15.2 stream proxima no fim sem repetir para",
        StreamQueueLogic.nextIndex(2, 3, false, 0, true), -1)

    // Fiação nos players (JVM nao instancia MediaPlayer/Activity):
    // cada correcao precisa estar no caminho certo do codigo.
    fun source2152(name: String): String = listOf(
        java.io.File("app/src/main/java/com/sol/player/$name"),
        java.io.File("../app/src/main/java/com/sol/player/$name")
    ).firstOrNull { it.exists() }?.readText().orEmpty()
    fun trecho(src: String, inicio: String, fim: String): String {
        val a = src.indexOf(inicio)
        if (a < 0) return ""
        val b = src.indexOf(fim, a + inicio.length)
        return if (b < 0) src.substring(a) else src.substring(a, b)
    }
    val stream = source2152("StreamPlayer.kt")
    val manager = source2152("PlayerManager.kt")
    if (stream.isNotEmpty() && manager.isNotEmpty()) {
        // Bug 1: proxima no fim dos resultados pausa o som.
        val goNext = trecho(stream, "private fun goNext", "private fun goPrev")
        check("2.15.2 stream fim pausa o player de verdade",
            goNext.contains("player?.pause()") &&
                goNext.contains("playIntended = false") &&
                goNext.contains("Fim dos resultados"), true)
        // Bug 5: pausar carregando nao e ignorado; preparado
        // sem intencao nao comeca sozinho.
        val toggle = trecho(
            stream, "private fun togglePlay", "private fun goNext"
        )
        check("2.15.2 stream pausar carregando nao ignora",
            !toggle.contains("if (loading) return") &&
                toggle.contains("toggleIntendedWhileLoading"), true)
        check("2.15.2 stream preparado sem intencao fica pausado",
            stream.contains("if (!playIntended)") &&
                stream.contains("playIntended = true"), true)
        // Bug 2: falha terminal limpa isPreparing (play nao morre).
        val falha = trecho(
            manager, "private fun onPlaybackFailed",
            "private fun onTrackStarted"
        )
        val terminalFalha = trecho(
            falha, "if (nextIndex == null)", "currentIndex = nextIndex"
        )
        check("2.15.2 falha terminal limpa preparo",
            terminalFalha.contains("isPreparing = false") &&
                terminalFalha.contains("isPlaying = false"), true)
        // Bug 3: tocar a seguir e repetir cancelam o crossfade.
        val playNext = trecho(
            manager, "fun playNext(song: Song)", "fun addToQueue"
        )
        check("2.15.2 tocar a seguir cancela crossfade",
            playNext.indexOf("cancelCrossfade()") in
                0 until playNext.indexOf("QueueOps.playNext"), true)
        val cycleRepeat = trecho(
            manager, "fun cycleRepeat()", "val speedOptions"
        )
        check("2.15.2 repetir cancela crossfade",
            cycleRepeat.contains("cancelCrossfade()"), true)
        // Bug 4: fim de fila (pular silencio chama antes do fim)
        // pausa o som de verdade no ramo terminal.
        val completed = trecho(
            manager, "private fun onTrackCompleted()",
            "private fun maybeStartCrossfade"
        )
        check("2.15.2 fim da fila pausa o som de verdade",
            completed.contains("mediaPlayer?.pause()"), true)
    }

    // ---- 2.16.0: Multi Music + auditoria + defeitos relatados ----
    check("2.16 crossfade nao roda apos transicao no tick",
        PlaybackTickOps.mayStartCrossfade(true, false, true), false)
    check("2.16 crossfade nao roda com player antigo",
        PlaybackTickOps.mayStartCrossfade(false, false, false), false)
    check("2.16 crossfade nao roda preparando",
        PlaybackTickOps.mayStartCrossfade(true, true, false), false)
    check("2.16 crossfade roda normal",
        PlaybackTickOps.mayStartCrossfade(true, false, false), true)
    check("2.16 pular silencio curto pula",
        PlaybackTickOps.maySkipSilenceEnd(97_000, 100_000, 96_000), true)
    check("2.16 outro quieto longo nao corta",
        PlaybackTickOps.maySkipSilenceEnd(85_000, 100_000, 84_000), false)
    check("2.16 fim prematuro detectado",
        PlaybackTickOps.isPrematureCompletion(60_000, 100_000), true)
    check("2.16 fim natural nao eh prematuro",
        PlaybackTickOps.isPrematureCompletion(99_500, 100_000), false)
    check("2.16 autobackup candidatos guren multi sol",
        AutoBackupPolicy.CURRENT_CANDIDATES,
        listOf("guren-player-backup.json", "multi-play-backup.json",
            "sol-player-backup.json"))
    check("2.16 ficha remover playlist so dentro dela",
        SongSheetOps.actionKeys(false, false, true, true, inPlaylist = true)
            .contains("remove_playlist"), true)
    check("2.16 ficha sem remover playlist fora dela",
        SongSheetOps.actionKeys(false, false, true, true)
            .contains("remove_playlist"), false)
    run {
        val manager = java.io.File(
            "app/src/main/java/com/sol/player/PlayerManager.kt"
        ).readText()
        check("2.16 tick guarda transicao antes do crossfade",
            manager.contains("val transitioned = maybeSkipSilenceEnd(mp)") &&
                manager.contains("PlaybackTickOps.mayStartCrossfade"), true)
        check("2.16 restauracao nao apaga estado com biblioteca vazia",
            manager.contains("if (library.isNotEmpty())"), true)
        val player = java.io.File(
            "app/src/main/java/com/sol/player/PlayerActivity.kt"
        ).readText()
        check("2.16 player restaura apos morte do processo",
            player.contains("restoreIfProcessDied()"), true)
        val store = java.io.File(
            "app/src/main/java/com/sol/player/DownloadStore.kt"
        ).readText()
        check("2.16 primeiro uso sem canal herdado",
            !store.contains("listOf(ChannelInfo.UNIONZ)"), true)
        val session = java.io.File(
            "app/src/main/java/com/sol/player/MediaSessionManager.kt"
        ).readText()
        check("2.16 fone controla streaming aberto",
            session.contains("StreamControl.active"), true)
        check("2.16.1 falha transitoria tenta sem pular",
            manager.contains("PlaybackFailureOps.shouldRetry") &&
                manager.contains("tentando de ") &&
                manager.contains("playCurrentInternal(resumeMs)"), true)
        check("2.16.1 escolha explicita cancela retry",
            manager.contains("private fun resetFailureState()") &&
                manager.contains("cancelPendingRetry()"), true)
        check("2.16.1 player antigo sem listeners",
            manager.contains("mp.setOnErrorListener(null)"), true)
        val stream = java.io.File(
            "app/src/main/java/com/sol/player/StreamPlayer.kt"
        ).readText()
        check("2.16.1 streaming tenta de novo re-resolvendo",
            stream.contains("scheduleStreamRetryOrFail") &&
                stream.contains("playCurrent(isRetry = true"), true)
        // ---- 2.16.2 auditoria da família da mensagem falsa ----
        check("2.16.2 backup json estranho invalido",
            Backup.parseJson("{\"app\":\"qualquer\"}"), null)
        val receiver = java.io.File(
            "app/src/main/java/com/sol/player/PlayerActionReceiver.kt"
        ).readText()
        check("2.16.2 notificacao roteia streaming",
            receiver.contains("StreamControl.active"), true)
        check("2.16.2 streaming comandos idempotentes",
            stream.contains("externalPlay()") &&
                stream.contains("externalPause()"), true)
        val dlService = java.io.File(
            "app/src/main/java/com/sol/player/DownloadService.kt"
        ).readText()
        check("2.16.2 pausa nao vira cancelamento",
            dlService.contains("consumePauseInterrupt"), true)
        check("2.16.2 retry http transitorio",
            dlService.contains("429") && dlService.contains("503"), true)
        val converter = java.io.File(
            "app/src/main/java/com/sol/player/Converter.kt"
        ).readText()
        check("2.16.2 sem espaco nao e falha de rede",
            converter.contains("isNoSpaceFailure"), true)
        val main = fonteDeMainActivity()
        check("2.16.2 cursor nulo nao apaga referencias",
            main.contains("cursor nulo = desconhecido"), true)
        val updater = java.io.File(
            "app/src/main/java/com/sol/player/UpdateChecker.kt"
        ).readText()
        check("2.16.2 apk ilegivel preserva ready",
            updater.contains("ApkFileCheck.UNREADABLE"), true)
        // ---- 2.16.3 aviso de atualização não interrompe ----
        check("2.16.3 outro app na frente = gaveta silenciosa",
            NoticeIntrusionPolicy.updatePresentation(
                appInForeground = false,
                busyPlayingOrDownloading = false,
                alreadyPromptedThisVersion = false
            ),
            NoticeIntrusionPolicy.Presentation.QUIET_DRAWER)
        check("2.16.3 tocando/baixando = gaveta silenciosa",
            NoticeIntrusionPolicy.updatePresentation(
                appInForeground = true,
                busyPlayingOrDownloading = true,
                alreadyPromptedThisVersion = false
            ),
            NoticeIntrusionPolicy.Presentation.QUIET_DRAWER)
        check("2.16.3 ja avisado nesta versao nao insiste",
            NoticeIntrusionPolicy.updatePresentation(
                appInForeground = true,
                busyPlayingOrDownloading = false,
                alreadyPromptedThisVersion = true
            ),
            NoticeIntrusionPolicy.Presentation.QUIET_DRAWER)
        check("2.16.3 dentro do app ocioso mostra dialogo",
            NoticeIntrusionPolicy.updatePresentation(
                appInForeground = true,
                busyPlayingOrDownloading = false,
                alreadyPromptedThisVersion = false
            ),
            NoticeIntrusionPolicy.Presentation.IN_APP_DIALOG)
        check("2.16.3 confirmacao espera o app abrir",
            NoticeIntrusionPolicy.mayLaunchInstallConfirmation(false),
            false)
        check("2.16.3 confirmacao com app na frente abre",
            NoticeIntrusionPolicy.mayLaunchInstallConfirmation(true),
            true)
        check("2.16.3 importancia silenciosa nao espia",
            NoticeIntrusionPolicy.QUIET_IMPORTANCE <
                NoticeIntrusionPolicy.HEADS_UP_IMPORTANCE, true)
        val notifications = java.io.File(
            "app/src/main/java/com/sol/player/Notifications.kt"
        ).readText()
        check("2.16.3 canal antigo high apagado, novo low",
            notifications.contains("deleteNotificationChannel") &&
                notifications.contains("IMPORTANCE_LOW") &&
                !notifications.contains("PRIORITY_HIGH"), true)
        val newVideos = java.io.File(
            "app/src/main/java/com/sol/player/NewVideoChecker.kt"
        ).readText()
        check("2.16.3 video novo silencioso",
            newVideos.contains("IMPORTANCE_LOW") &&
                !newVideos.contains("IMPORTANCE_DEFAULT"), true)
    }
}

/** MainActivity foi separada por assunto: os testes leem todas as partes. */
fun fonteDeMainActivity(): String = listOf(
    "MainActivity", "MainSongActions", "MainSettings", "MainCleanup", "MainBackup", "MainPlaylists", "MainStorage", "StorageUi", "AboutUi"
).joinToString("\n") {
    java.io.File("app/src/main/java/com/sol/player/$it.kt").readText()
}

/** DownloadActivity foi separada por assunto: os testes leem todas as partes. */
fun fonteDeDownloadActivity(): String = listOf(
    "DownloadActivity", "DownloadLayout", "DownloadQueueUi", "DownloadFilters", "DownloadSearch", "DownloadChannels", "DownloadRefresh", "DownloadPreview", "DownloadLinks", "DownloadDiagnostics"
).joinToString("\n") {
    java.io.File("app/src/main/java/com/sol/player/$it.kt").readText()
}

fun fonteDoArquivo(nome: String): String = when (nome) {
    "MainActivity.kt" -> fonteDeMainActivity()
    "DownloadActivity.kt" -> fonteDeDownloadActivity()
    else -> listOf(
        java.io.File("app/src/main/java/com/sol/player/$nome"),
        java.io.File("../app/src/main/java/com/sol/player/$nome")
    ).firstOrNull { it.exists() }?.readText().orEmpty()
}

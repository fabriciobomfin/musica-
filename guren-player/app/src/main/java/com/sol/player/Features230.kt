package com.sol.player

/**
 * 2.3.0: atualização automática no Wi-Fi; 2.9.4: instalação
 * realmente automática (silenciosa) onde o Android permite.
 *
 * Lógica pura/testável: quem decide rede, reprodução e download de
 * mídia é esta política; o UpdateChecker só executa. Desde o
 * Android 12, um app pode atualizar a si mesmo sem toque usando
 * PackageInstaller com USER_ACTION_NOT_REQUIRED, se tiver a
 * permissão de instalar apps desconhecidos liberada para ele,
 * declarar UPDATE_PACKAGES_WITHOUT_USER_ACTION e o targetSdk
 * atender o piso da versão do Android. Fora dessas condições, o
 * sistema pede uma confirmação — nunca é o app fingindo.
 */
object AutoUpdatePolicy {

    enum class Action {
        /** Opção desligada: nada automático. */
        DISABLED,

        /** Já está na versão publicada (ou mais nova). */
        UP_TO_DATE,

        /** Sem Wi-Fi: não usa dados móveis; espera o Wi-Fi voltar. */
        WAIT_WIFI,

        /** Download de mídia em andamento: atualização espera. */
        WAIT_MEDIA_DOWNLOAD,

        /** Pode consultar o version.json agora. */
        CHECK,

        /** Versão nova conhecida: pode baixar o APK agora. */
        DOWNLOAD,

        /** APK já baixado e conferido: pronto para instalar. */
        READY
    }

    /**
     * Decisão da autoatualização. [remoteCode] null = ainda não
     * consultou; [readyCode] = APK já baixado e validado no
     * aparelho. Versão já instalada nunca baixa de novo, e sem
     * Wi-Fi nada baixa nos dados móveis — nem a consulta.
     */
    fun decide(
        enabled: Boolean,
        onWifi: Boolean,
        mediaDownloading: Boolean,
        installedCode: Int,
        remoteCode: Int?,
        readyCode: Int?
    ): Action = when {
        !enabled -> Action.DISABLED
        readyCode != null && readyCode > installedCode -> Action.READY
        remoteCode != null && remoteCode <= installedCode ->
            Action.UP_TO_DATE
        !onWifi -> Action.WAIT_WIFI
        mediaDownloading -> Action.WAIT_MEDIA_DOWNLOAD
        remoteCode == null -> Action.CHECK
        else -> Action.DOWNLOAD
    }

    /**
     * Apresentar a confirmação de instalação só com o app aberto,
     * sem tocar música e sem baixar mídia — nunca interrompe o
     * que ele está fazendo. Fora disso, fica notificação/sino.
     */
    fun shouldPresentInstaller(
        appForeground: Boolean,
        playing: Boolean,
        mediaDownloading: Boolean,
        ready: Boolean
    ): Boolean = appForeground && ready && !playing && !mediaDownloading

    /**
     * APK só é oferecido se for ZIP de verdade, tiver o tamanho
     * exato esperado e o SHA-256 exato esperado. Sem tamanho/hash
     * publicados, a autoatualização não baixa (o caminho manual
     * ainda confere pacote, versão e assinatura no aparelho).
     */
    fun validApk(
        expectedSize: Long,
        actualSize: Long,
        expectedSha256: String,
        actualSha256: String,
        startsLikeZip: Boolean
    ): Boolean {
        if (!startsLikeZip || actualSize <= 0L) return false
        if (expectedSize > 0L && actualSize != expectedSize) return false
        if (expectedSha256.isNotBlank() &&
            !actualSha256.equals(expectedSha256.trim(), ignoreCase = true)
        ) {
            return false
        }
        return true
    }

    /** Autoatualização exige tamanho e hash publicados p/ conferir. */
    fun canAutoDownload(size: Long, sha256: String): Boolean =
        size > 0L && sha256.trim().length == 64

    /**
     * De onde retomar um download interrompido: parcial menor que
     * o esperado retoma dali; parcial maior/igual ou sem tamanho
     * esperado recomeça do zero (nunca confia em arquivo maior).
     */
    fun resumeOffset(partialSize: Long, expectedSize: Long): Long =
        if (partialSize > 0L && expectedSize > 0L &&
            partialSize < expectedSize
        ) {
            partialSize
        } else {
            0L
        }

    /** Consulta automática no máximo a cada 30 min (Wi-Fi novo força). */
    const val CHECK_INTERVAL_MS = 30L * 60L * 1000L

    fun shouldCheckNow(
        lastCheckMs: Long,
        nowMs: Long,
        force: Boolean
    ): Boolean =
        force || lastCheckMs <= 0L ||
            nowMs - lastCheckMs >= CHECK_INTERVAL_MS

    /** O que fazer com um aviso/APK pendente diante do publicado. */
    enum class PendingAction {
        /** Pendente continua valendo (consulta recente). */
        USE_PENDING,

        /** Consultar o version.json antes de mostrar/instalar. */
        RECHECK_FIRST,

        /** Saiu versão mais nova: descartar o pendente e usar ela. */
        DISCARD_PENDING,

        /** Nada mais novo que o instalado. */
        UP_TO_DATE
    }

    /** Publicado substitui o pendente: nunca instalar intermediária. */
    fun supersedes(
        publishedCode: Int,
        pendingCode: Int,
        installedCode: Int
    ): Boolean =
        publishedCode > pendingCode && publishedCode > installedCode

    fun pendingAction(
        installedCode: Int,
        pendingCode: Int,
        publishedCode: Int?,
        checkDue: Boolean,
        force: Boolean
    ): PendingAction = when {
        pendingCode <= installedCode -> PendingAction.UP_TO_DATE
        publishedCode != null &&
            supersedes(publishedCode, pendingCode, installedCode) ->
            PendingAction.DISCARD_PENDING
        publishedCode != null && publishedCode <= installedCode ->
            PendingAction.UP_TO_DATE
        force || checkDue -> PendingAction.RECHECK_FIRST
        else -> PendingAction.USE_PENDING
    }

    /**
     * Avisar de novo só se for mais nova que a adiada; manual
     * sempre mostra a mais recente publicada.
     */
    fun shouldPrompt(
        installedCode: Int,
        publishedCode: Int,
        postponedCode: Int,
        manual: Boolean
    ): Boolean =
        publishedCode > installedCode &&
            (manual || publishedCode > postponedCode)

    /**
     * 2.9.2: registrar o aviso "atualização disponível" na
     * central (e notificação do celular) uma vez por versão,
     * mesmo fora do Wi-Fi e mesmo com a permissão de
     * notificação negada — a central/selo sempre guarda.
     * Antes, com a autoatualização ligada (padrão), fora do
     * Wi-Fi o app nem consultava: quem só usa dados móveis
     * nunca era avisado de versão nova.
     */
    fun shouldRecordNotice(
        installedCode: Int,
        publishedCode: Int,
        postponedCode: Int,
        alreadyNotifiedCode: Int
    ): Boolean =
        publishedCode > installedCode &&
            publishedCode > postponedCode &&
            publishedCode > alreadyNotifiedCode

    /**
     * 2.9.2: consulta que falhou não queima o intervalo de
     * 30 min; nova tentativa em 5 min (ou na hora, se forçada
     * por Wi-Fi que voltou/job/manual).
     */
    const val FAILURE_RETRY_MS = 5L * 60L * 1000L

    fun failureRetryDue(
        lastFailedMs: Long,
        nowMs: Long,
        force: Boolean
    ): Boolean =
        force || lastFailedMs <= 0L ||
            nowMs - lastFailedMs >= FAILURE_RETRY_MS

    // ------------------------------------- 2.9.4: instalar sozinho

    /** O que fazer com um APK pronto na hora de instalar. */
    enum class InstallDecision {
        /** Instala sem toque (Android 12+ e condições atendidas). */
        SILENT,

        /** Instala pela sessão, mas o Android pede 1 confirmação. */
        CONFIRM,

        /** Música tocando: espera ficar ocioso, nunca interrompe. */
        DEFER_PLAYING,

        /** Download de mídia rodando: espera terminar. */
        DEFER_DOWNLOADING,

        /** Versão adiada por ele: automático não instala. */
        POSTPONED,

        /** Falta liberar "instalar apps desconhecidos" p/ o app. */
        NEED_PERMISSION,

        /** Nada mais novo que o instalado. */
        UP_TO_DATE
    }

    /**
     * Piso de targetSdk para instalação silenciosa conforme a
     * versão do Android do aparelho: Android 15 exige target 33+,
     * Android 16 exige 34+, Android 17 exige 35+. Antes do
     * Android 12 não existe instalação silenciosa para app comum.
     * O Guren Player usa target 34: silencioso até o Android 16.
     */
    fun minTargetSdkForSilent(deviceApi: Int): Int = when {
        deviceApi >= 37 -> 35
        deviceApi == 36 -> 34
        deviceApi == 35 -> 33
        deviceApi >= 31 -> 31
        else -> Int.MAX_VALUE
    }

    /** Condições do sistema para instalar sem toque. */
    fun canInstallSilently(
        deviceApi: Int,
        targetSdk: Int,
        canRequestInstalls: Boolean
    ): Boolean =
        deviceApi >= 31 && canRequestInstalls &&
            targetSdk >= minTargetSdkForSilent(deviceApi)

    /**
     * Decisão de instalação do APK pronto. Automático (manual =
     * false) nunca interrompe música/download e respeita a
     * versão adiada; uma versão mais nova que a adiada instala.
     * Manual (ele tocou em Atualizar/Instalar agora) não adia:
     * foi escolha dele — silencioso se der, senão 1 confirmação.
     * Sem a permissão de instalar liberada, nenhum dos dois
     * instala: explica uma vez e abre a tela do Android.
     */
    fun installDecision(
        deviceApi: Int,
        targetSdk: Int,
        canRequestInstalls: Boolean,
        playing: Boolean,
        mediaDownloading: Boolean,
        installedCode: Int,
        pendingCode: Int,
        postponedCode: Int,
        manual: Boolean
    ): InstallDecision = when {
        pendingCode <= installedCode -> InstallDecision.UP_TO_DATE
        !manual && pendingCode <= postponedCode ->
            InstallDecision.POSTPONED
        !manual && playing -> InstallDecision.DEFER_PLAYING
        !manual && mediaDownloading ->
            InstallDecision.DEFER_DOWNLOADING
        !canRequestInstalls -> InstallDecision.NEED_PERMISSION
        canInstallSilently(deviceApi, targetSdk, true) ->
            InstallDecision.SILENT
        else -> InstallDecision.CONFIRM
    }
}

/** Textos da atualização, em português simples, num lugar só. */
object UpdateTexts {

    const val AUTO_TITLE = "Atualizar automaticamente no Wi-Fi"

    const val AUTO_HELP =
        "Com isso ligado, quando o celular estiver no Wi-Fi o " +
            "Guren Player verifica sozinho se saiu versão nova, baixa " +
            "a atualização em segundo plano, confere o arquivo " +
            "(tamanho e código de verificação) e tenta instalar " +
            "sozinho. Como o Guren Player é instalado fora da Play " +
            "Store, o Google pode pedir um toque em \"Instalar " +
            "assim mesmo\" — nesse caso é só esse toque. Sem Wi-Fi, " +
            "ele só avisa que saiu versão " +
            "nova (consulta pequena, sem baixar o aplicativo nos " +
            "dados móveis) e espera o Wi-Fi para baixar e instalar. " +
            "Se você estiver ouvindo música ou baixando, ele não " +
            "interrompe: espera ficar livre e instala depois. " +
            "Quando termina, avisa que atualizou. Coisas que " +
            "podem pedir um toque seu: a primeira vez, para liberar " +
            "no Android a permissão de o Guren Player instalar as " +
            "próprias atualizações; e celulares com Android antigo " +
            "(antes do 12), onde o sistema sempre pede uma " +
            "confirmação. Versão que você adiou tocando em Depois " +
            "não instala sozinha; uma mais nova, sim."

    const val PLAY_PROTECT_TITLE = "Se aparecer “App nocivo bloqueado”"

    const val PLAY_PROTECT_BODY =
        "Ao instalar, o Google pode mostrar a tela “App nocivo " +
            "bloqueado / Este app pode ser nocivo”. Isso acontece " +
            "porque o Guren Player é instalado fora da Play Store e " +
            "se atualiza pelo Google Drive: o Google não reconhece " +
            "a assinatura dele como reconheceria um app publicado " +
            "na loja, então trata toda atualização como " +
            "desconhecida. Não é o Guren Player detectando vírus " +
            "nele mesmo, e o arquivo já foi conferido aqui antes " +
            "(tamanho e código de verificação). Para continuar, " +
            "toque em “Instalar assim mesmo” na tela do Google."

    /** Linha curta no aviso de atualização (2.8.0). */
    const val PLAY_PROTECT_SHORT =
        "Se o Google mostrar “App nocivo bloqueado”, toque em " +
            "“Instalar assim mesmo”: é porque o Guren Player é " +
            "instalado fora da Play Store."

    const val READY_TITLE = "Atualização pronta"

    fun readyBody(versionName: String): String =
        "Guren Player $versionName já foi baixado no Wi-Fi e " +
            "conferido. Toque em Instalar agora: no Android 12 ou " +
            "mais novo, com a permissão de instalação liberada, " +
            "ele tenta instalar direto; se o Google mostrar \"App " +
            "nocivo bloqueado\", toque em \"Instalar assim mesmo\". " +
            "Suas músicas, " +
            "temas e configurações continuam como estão."

    const val NOTIFICATION_TITLE = "Atualização pronta para instalar"

    fun notificationBody(versionName: String): String =
        "Guren Player $versionName baixado e conferido. " +
            "Toque para instalar."

    /** 2.9.4: instalou sozinho; aviso depois que já atualizou. */
    const val INSTALLED_TITLE = "Guren Player atualizado ✓"

    fun installedBody(versionName: String): String =
        "O Guren Player se atualizou sozinho para a versão " +
            "$versionName. Suas músicas, temas e configurações " +
            "continuam como estavam."

    /** 2.9.4: instalação automática não concluiu. */
    const val INSTALL_FAILED_TITLE = "Atualização não instalou"

    fun installFailedBody(versionName: String): String =
        "Não consegui instalar o Guren Player $versionName " +
            "sozinho. Toque para tentar instalar agora."

    /** 2.9.2: saiu versão nova, ainda não baixada (sem Wi-Fi). */
    const val AVAILABLE_TITLE = "Atualização disponível"

    fun availableBody(versionName: String): String =
        "Guren Player $versionName já saiu. Toque para atualizar " +
            "agora ou conecte no Wi-Fi para baixar sozinho."

    /** Permissão de notificação negada: o aviso fora do app some. */
    const val NOTIFICATION_OFF_HINT =
        "As notificações do Guren Player estão desligadas neste " +
            "celular, então o aviso de atualização só aparece " +
            "dentro do aplicativo (sino/central). Para ser avisado " +
            "fora dele, ative em Configurações do Android → " +
            "Aplicativos → Guren Player → Notificações."
}

/** Rótulos da galeria de temas (ilustração aprovada). */
object ThemeGalleryLabels {
    const val TITLE = "Temas"
    const val SUBTITLE = "Valem para o aplicativo inteiro"
    const val MY_THEMES = "Meus temas"
    const val SAVE_MY_THEME = "Salvar meu tema"
    const val CUSTOM = "Personalizado"
    const val IN_USE = "Em uso"

    /** Todos os rótulos visíveis da galeria, p/ teste de regressão. */
    val ALL: List<String> = listOf(
        TITLE, SUBTITLE, MY_THEMES, SAVE_MY_THEME,
        CUSTOM, IN_USE
    )
}

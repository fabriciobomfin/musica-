package com.sol.player

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.RecoverableSecurityException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.ScrollView
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.GridView
import android.widget.TextView
import android.widget.ProgressBar
import android.widget.Switch
import android.widget.Toast
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentUris
import android.media.MediaMetadataRetriever
import android.text.InputType
import java.io.File
import java.security.MessageDigest
import java.util.Calendar
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import com.sol.player.MainActivity.Companion.EXTRA_MENU_ACTION
import com.sol.player.MainActivity.Tab

/**
 * Menu da engrenagem e tela de Configurações.
 * Parte de [MainActivity], separada por assunto.
 */

/** Configurações gerais, pela engrenagem. */
internal fun MainActivity.showAppMenu() {
    AppMenu.show(this) { action -> handleMenuAction(action) }
}

internal fun MainActivity.handleMenuAction(action: MenuAction) {
    when (action) {
        MenuAction.PERSONALIZACAO -> AppearanceUi.show(this) { dirty ->
            if (dirty) {
                SolWidgetProvider.updateAll(this)
                AppMenu.reopenAfterRecreate()
                recreate()
            }
        }
        MenuAction.CONFIGURACOES -> showSettings()
        MenuAction.NOTIFICACOES -> Anim.startActivityFade(
            this, Intent(this, NotificationsActivity::class.java)
        )
        MenuAction.ARMAZENAMENTO -> showStorage()
        MenuAction.SOBRE -> AboutUi.show(this)
    }
}

/** Acesso vindo do menu de outra tela (Baixar). */
internal fun MainActivity.handleMenuIntent(openIntent: Intent?) {
    val action = openIntent
        ?.getStringExtra(EXTRA_MENU_ACTION) ?: return
    openIntent.removeExtra(EXTRA_MENU_ACTION)
    val parsed = MenuAction.values()
        .firstOrNull { it.name == action } ?: return
    // Espera a tela montar antes de abrir painel/diálogo.
    findViewById<View>(android.R.id.content).post {
        // O menu fica por baixo: voltar cai nele, como sempre.
        showAppMenu()
        handleMenuAction(parsed)
    }
}

internal fun MainActivity.showSettings() {
    if (settingsScreen?.dialog?.isShowing == true) return
    lateinit var screen: SettingsUi.Screen

    fun build() {
        val scrollY = screen.scroll.scrollY
        val content = screen.content
        content.removeAllViews()
        fun refresh() = build()

        val playback = SettingsUi.section(this, content, "Reprodução")
        SettingsUi.row(
            this, playback, "Crossfade",
            if (PlayerManager.crossfadeSeconds == 0) "Desligado"
            else "${PlayerManager.crossfadeSeconds} segundos",
            helpKey = "crossfade"
        ) { showCrossfadeDialog { refresh() } }
        SettingsUi.switchRow(
            this, playback, "Volume nivelado",
            checked = PlayerManager.normalizeVolume,
            helpKey = "volume_nivelado"
        ) { enabled -> PlayerManager.setNormalizeVolume(this, enabled) }
        SettingsUi.switchRow(
            this, playback, "Pular silêncio",
            checked = PlayerManager.skipSilence,
            helpKey = "pular_silencio"
        ) { enabled -> PlayerManager.setSkipSilence(this, enabled) }
        SettingsUi.row(
            this, playback, "Equalizador",
            PlayerManager.eqStateLabel(), helpKey = "equalizador"
        ) { showEqualizerDialog { refresh() } }
        SettingsUi.row(
            this, playback, "Timer de sono",
            if (PlayerManager.sleepTimerActive) {
                "Para em ${PlayerManager.sleepTimerRemainingMinutes()} min"
            } else {
                "Desligado"
            },
            helpKey = "timer_sono"
        ) { showSleepTimerDialog { refresh() } }

        val downloads =
            SettingsUi.section(this, content, "Downloads e canais")
        SettingsUi.switchRow(
            this, downloads, "Avisar vídeos novos",
            checked = NewVideoStore(this).alertsEnabled,
            helpKey = "avisos_videos_novos"
        ) { enabled ->
            NewVideoStore(this).alertsEnabled = enabled
            if (enabled) NewVideoChecker.checkAsync(this)
        }
        SettingsUi.switchRow(
            this, downloads, "Avisar download concluído",
            checked = SolSettings.notifyDownloadDone(this),
            helpKey = "aviso_download"
        ) { enabled -> SolSettings.setNotifyDownloadDone(this, enabled) }
        SettingsUi.switchRow(
            this, downloads, "Baixar só no Wi-Fi",
            checked = SolSettings.wifiOnly(this),
            helpKey = "wifi"
        ) { enabled -> SolSettings.setWifiOnly(this, enabled) }
        SettingsUi.row(
            this, downloads, "Qualidade do áudio",
            DownloadQuality.audioLabel(SolSettings.audioQuality(this)),
            helpKey = "qualidade_audio"
        ) { showAudioQualityDialog { refresh() } }
        SettingsUi.row(
            this, downloads, "Qualidade do vídeo",
            DownloadQuality.videoLabel(SolSettings.videoQuality(this)),
            helpKey = "qualidade_video"
        ) { showVideoQualityDialog { refresh() } }
        SettingsUi.row(
            this, downloads, "Central de notificações",
            helpKey = "aviso_topo_central"
        ) {
            Anim.startActivityFade(
                this,
                Intent(this, NotificationsActivity::class.java)
            )
        }
        SettingsUi.row(
            this, downloads, "Painel dos canais",
            helpKey = "painel_canais"
        ) {
            Anim.startActivityNoTransition(
                this,
                Intent(this, DownloadActivity::class.java)
                    .putExtra(NewVideoChecker.EXTRA_OPEN_PANEL, true)
                    .putExtra(TopNav.EXTRA_MOTION, true)
            )
        }

        val library = SettingsUi.section(this, content, "Biblioteca")
        SettingsUi.row(
            this, library, "Ordenar músicas", sortMode.label,
            helpKey = "ordenar"
        ) { showSortDialog { refresh() } }
        SettingsUi.row(
            this, library, "Armazenamento",
            helpKey = "armazenamento"
        ) { showStorage() }
        SettingsUi.switchRow(
            this, library, "Buscar letra automaticamente",
            checked = SolSettings.lyricsAutoSearch(this),
            helpKey = "letra_automatica"
        ) { enabled -> SolSettings.setLyricsAutoSearch(this, enabled) }
        SettingsUi.row(
            this, library, "Buscar letras que faltam",
            helpKey = "letra_automatica"
        ) { fetchMissingLyrics() }
        SettingsUi.row(
            this, library, "Duplicadas", helpKey = "duplicadas"
        ) { showDuplicates() }
        SettingsUi.row(
            this, library, "Faxina da biblioteca", helpKey = "faxina"
        ) { showCleanup() }
        SettingsUi.row(this, library, "Estatísticas") { showStatistics() }

        val data = SettingsUi.section(this, content, "Dados e backup")
        SettingsUi.row(
            this, data, "Exportar backup", helpKey = "backup"
        ) { exportBackup() }
        SettingsUi.row(
            this, data, "Importar backup", helpKey = "backup"
        ) { importBackup() }
        SettingsUi.row(
            this, data, "Backup automático",
            if (AutoBackupStore(this).enabled) "Ligado" else "Desligado",
            helpKey = "backup_automatico"
        ) { showAutoBackupDialog { refresh() } }

        SettingsUi.restoreScroll(screen, scrollY)
    }

    screen = SettingsUi.fullScreen(
        this, "Configurações avançadas",
        "Toque no ? para entender cada opção"
    ) {
        settingsScreen = null
        settingsRefresh = null
    }
    settingsScreen = screen
    settingsRefresh = { build() }
    build()
}

/** Equalizador a partir das Configurações (mesmo do player). */
internal fun MainActivity.showEqualizerDialog(onDone: () -> Unit = {}) {
    // 2.12.0: tela do equalizador estilo Lark.
    EqualizerUi.show(this) { onDone() }
}

/** Timer de sono a partir das Configurações (mesmo do player). */
internal fun MainActivity.showSleepTimerDialog(onDone: () -> Unit = {}) {
    val labels = listOf(
        getString(R.string.sleep_off), "15 min", "30 min",
        "45 min", "60 min"
    )
    val values = intArrayOf(0, 15, 30, 45, 60)
    val current = if (!PlayerManager.sleepTimerActive) 0
        else PlayerManager.sleepTimerRemainingMinutes()
    // 2.16.0: minutos restantes fora da lista não marcam
    // "Desligado" (mesma correção já feita no player).
    val checked = SongSheetOps.sleepCheckedIndex(
        values, PlayerManager.sleepTimerActive, current
    )
    HelpUi.choiceDialog(
        this, getString(R.string.sleep_timer), "timer_sono",
        labels, checked
    ) { which ->
        val minutes = values[which]
        PlayerManager.setSleepTimer(minutes)
        Toast.makeText(
            this,
            if (minutes == 0) getString(R.string.sleep_off_toast)
            else getString(R.string.sleep_set, minutes),
            Toast.LENGTH_SHORT
        ).show()
        onDone()
    }
}

// ---------- Crossfade (1.5.0) ----------
internal fun MainActivity.showCrossfadeDialog(onDone: () -> Unit = {}) {
    val options = SolSettings.CROSSFADE_OPTIONS
    val labels = options.map {
        if (it == 0) "Desligado" else "$it segundos"
    }
    val checked = options.indexOf(PlayerManager.crossfadeSeconds)
        .coerceAtLeast(0)
    HelpUi.choiceDialog(
        this, "Crossfade", "crossfade", labels, checked
    ) { which ->
        PlayerManager.setCrossfadeSeconds(this, options[which])
        Toast.makeText(
            this,
            if (options[which] == 0) "Crossfade desligado"
            else "Crossfade de ${options[which]}s ligado ☀️",
            Toast.LENGTH_SHORT
        ).show()
        onDone()
    }
}

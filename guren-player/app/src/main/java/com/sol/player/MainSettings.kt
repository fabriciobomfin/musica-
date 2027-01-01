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

/** Menu em tela inteira (2.12.0): Temas em destaque, sem conta. */
internal fun MainActivity.showAppMenu() {
    val current = when (currentTab) {
        Tab.PLAYLISTS -> MenuAction.PLAYLISTS
        Tab.SONGS -> MenuAction.BIBLIOTECA
        else -> null
    }
    AppMenu.show(this, current) { action ->
        handleMenuAction(action)
    }
}

internal fun MainActivity.handleMenuAction(action: MenuAction) {
    when (action) {
        MenuAction.TEMAS -> {
            var themeDirty = false
            ThemesUi.show(
                this,
                onApplied = { themeDirty = true },
                onClose = {
                    if (themeDirty) {
                        SolWidgetProvider.updateAll(this)
                        recreate()
                    }
                }
            )
        }
        MenuAction.PERSONALIZACAO -> {
            AppearanceUi.show(this) { dirty ->
                if (dirty) {
                    SolWidgetProvider.updateAll(this)
                    recreate()
                }
            }
        }
        MenuAction.CONFIGURACOES -> showSettings()
        MenuAction.NOTIFICACOES -> Anim.startActivityFade(
            this, Intent(this, NotificationsActivity::class.java)
        )
        MenuAction.BIBLIOTECA -> selectTab(Tab.SONGS)
        MenuAction.BAIXAR -> TopNav.goDownload(this, currentDest())
        MenuAction.PLAYLISTS -> selectTab(Tab.PLAYLISTS)
        MenuAction.ARMAZENAMENTO -> showStorage()
        MenuAction.SOBRE -> showAboutDialog()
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
        handleMenuAction(parsed)
    }
}

internal fun MainActivity.showAboutDialog() {
    val versionName = try {
        packageManager.getPackageInfo(packageName, 0).versionName
    } catch (ignored: Exception) {
        null
    }
    AlertDialog.Builder(this)
        .setTitle("Guren Player")
        .setMessage(
            "Versão " + (versionName ?: "2.1.0") + "\n\n" +
                "Baixe e escute suas músicas, com opção de " +
                "baixar vídeo. Tudo salvo neste celular."
        )
        .setPositiveButton("Verificar atualização") { _, _ ->
            Toast.makeText(
                this, R.string.update_checking, Toast.LENGTH_SHORT
            ).show()
            checkForUpdates(manual = true)
        }
        .setNegativeButton("Fechar", null)
        .showMotion()
}

internal fun MainActivity.showSettings() {
    if (settingsScreen?.dialog?.isShowing == true) return
    settingsAppearanceDirty = false
    lateinit var screen: SettingsUi.Screen

    fun build() {
        val scrollY = screen.scroll.scrollY
        val content = screen.content
        content.removeAllViews()
        fun refresh() = build()

        val appearance = SettingsUi.section(this, content, "Aparência")
        SettingsUi.row(
            this, appearance, "Temas do aplicativo",
            AppThemeStore.currentLabel(this) +
                " • abrir a área de temas",
            helpKey = "temas_app"
        ) {
            ThemesUi.show(this) {
                settingsAppearanceDirty = true
                refresh()
            }
        }
        SettingsUi.row(
            this, appearance, "Personalização geral",
            AppColors.labelOf(SolTheme.appearance.colorMode) +
                " • cor, cartões, capas e Baixar",
            helpKey = "aparencia"
        ) {
            AppearanceUi.show(this) { dirty ->
                if (dirty) {
                    settingsAppearanceDirty = true
                    refresh()
                }
            }
        }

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

        val about = SettingsUi.section(this, content, "Sobre")
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (ignored: Exception) {
            null
        }
        SettingsUi.row(
            this, about, "Versão do Guren Player",
            versionName ?: "—"
        ) {
            Toast.makeText(this, "Guren Player " +
                (versionName ?: ""), Toast.LENGTH_SHORT).show()
        }
        SettingsUi.switchRow(
            this, about, UpdateTexts.AUTO_TITLE,
            value = "Verifica, baixa e instala sozinho no " +
                "Wi-Fi, sem você tocar em nada",
            checked = SolSettings.autoUpdateWifi(this),
            helpKey = "atualizacao_automatica"
        ) { enabled ->
            SolSettings.setAutoUpdateWifi(this, enabled)
            if (enabled) {
                UpdateChecker.ensureScheduled(this)
                UpdateChecker.autoCheckAsync(this, force = true)
                Toast.makeText(
                    this,
                    "Atualização automática no Wi-Fi ligada ✓",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                // 2.9.2: o job continua para avisar de
                // versão nova; só o download sozinho desliga.
                UpdateChecker.ensureScheduled(this)
                Toast.makeText(
                    this,
                    "Download automático desligado — o app " +
                        "ainda avisa quando sair versão nova.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        SettingsUi.row(this, about, "Verificar atualização") {
            Toast.makeText(
                this, R.string.update_checking, Toast.LENGTH_SHORT
            ).show()
            checkForUpdates(manual = true)
        }
        if (!SolNotify.canPost(this)) {
            SettingsUi.row(
                this, about,
                "Notificações desligadas neste celular",
                "Sem elas, o aviso de atualização só aparece " +
                    "dentro do app. Toque para ativar."
            ) {
                try {
                    startActivity(
                        android.content.Intent(
                            android.provider.Settings
                                .ACTION_APP_NOTIFICATION_SETTINGS
                        ).putExtra(
                            android.provider.Settings
                                .EXTRA_APP_PACKAGE,
                            packageName
                        )
                    )
                } catch (ignored: Exception) {
                    Toast.makeText(
                        this,
                        UpdateTexts.NOTIFICATION_OFF_HINT,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        SettingsUi.restoreScroll(screen, scrollY)
    }

    screen = SettingsUi.fullScreen(
        this, "Configurações",
        "Toque no ? para entender cada opção"
    ) {
        settingsScreen = null
        settingsRefresh = null
        // Aparência mudou: recria a biblioteca já com o visual novo
        // (antes isso acontecia ao fechar o painel de aparência).
        if (settingsAppearanceDirty) {
            settingsAppearanceDirty = false
            SolWidgetProvider.updateAll(this)
            recreate()
        }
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

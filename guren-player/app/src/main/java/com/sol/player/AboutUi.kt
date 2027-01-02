package com.sol.player

import android.text.format.DateUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Toast
import org.json.JSONObject

/** Sobre e atualização: versão, novidades e como ele se atualiza. */
object AboutUi {

    /** Novidades da versão instalada (o mesmo texto da publicação). */
    fun installedNotes(activity: MainActivity): String = try {
        activity.assets.open("version.json").bufferedReader().use {
            JSONObject(it.readText()).optString("notes", "")
        }
    } catch (ignored: Exception) {
        ""
    }

    fun show(activity: MainActivity) {
        fun dp(value: Int) = SolTheme.dp(activity, value)
        val screen = SettingsUi.fullScreen(activity, "Sobre e atualização")
        val content = screen.content

        val hero = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = SolTheme.cardElevated(activity, 24)
            setPadding(dp(18), dp(22), dp(18), dp(18))
        }
        hero.addView(
            AppIcon.build(
                activity, 84, showBadge = false,
                descriptionText = "Ícone do Multiplayer"
            ),
            LinearLayout.LayoutParams(dp(84), dp(84))
        )
        hero.addView(SolTheme.title(activity, "Multiplayer", 24f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        hero.addView(SolTheme.body(
            activity,
            "Versão " + UpdateChecker.currentVersionName(activity),
            15f, true
        ).apply {
            gravity = Gravity.CENTER
            setTextColor(SolTheme.accent)
        })
        val last = UpdateChecker.lastCheckMs(activity)
        hero.addView(SolTheme.caption(
            activity,
            if (last > 0) {
                "Última verificação: " + DateUtils.getRelativeTimeSpanString(
                    last, System.currentTimeMillis(),
                    DateUtils.MINUTE_IN_MILLIS
                )
            } else {
                "Ainda não verificou atualizações"
            },
            13f
        ).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        })
        hero.addView(
            SolTheme.primaryButton(activity, "Verificar atualização") {
                Toast.makeText(
                    activity, R.string.update_checking, Toast.LENGTH_SHORT
                ).show()
                activity.checkForUpdates(manual = true)
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(54)
            ).apply { topMargin = dp(16) }
        )
        content.addView(hero)

        val card = SettingsUi.section(
            activity, content, "Atualização automática"
        )
        SettingsUi.switchRow(
            activity, card, UpdateTexts.AUTO_TITLE,
            value = "Verifica, baixa e instala sozinho no " +
                "Wi-Fi, sem você tocar em nada",
            checked = SolSettings.autoUpdateWifi(activity),
            helpKey = "atualizacao_automatica"
        ) { enabled ->
            SolSettings.setAutoUpdateWifi(activity, enabled)
            if (enabled) {
                UpdateChecker.ensureScheduled(activity)
                UpdateChecker.autoCheckAsync(activity, force = true)
                Toast.makeText(
                    activity,
                    "Atualização automática no Wi-Fi ligada ✓",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                // 2.9.2: o job continua para avisar de
                // versão nova; só o download sozinho desliga.
                UpdateChecker.ensureScheduled(activity)
                Toast.makeText(
                    activity,
                    "Download automático desligado — o app " +
                        "ainda avisa quando sair versão nova.",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
        if (!SolNotify.canPost(activity)) {
            SettingsUi.row(
                activity, card,
                "Notificações desligadas neste celular",
                "Sem elas, o aviso de atualização só aparece " +
                    "dentro do app. Toque para ativar."
            ) {
                try {
                    activity.startActivity(
                        android.content.Intent(
                            android.provider.Settings
                                .ACTION_APP_NOTIFICATION_SETTINGS
                        ).putExtra(
                            android.provider.Settings
                                .EXTRA_APP_PACKAGE,
                            activity.packageName
                        )
                    )
                } catch (ignored: Exception) {
                    Toast.makeText(
                        activity,
                        UpdateTexts.NOTIFICATION_OFF_HINT,
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }


        val notes = installedNotes(activity)
        if (notes.isNotBlank()) {
            val news = SettingsUi.section(
                activity, content, "Novidades desta versão"
            )
            for (line in UpdateNotes.bullets(notes)) {
                news.addView(
                    SolTheme.body(activity, "•  $line", 14.5f).apply {
                        setLineSpacing(0f, 1.25f)
                        setPadding(dp(12), dp(7), dp(12), dp(7))
                    }
                )
            }
        }
    }
}

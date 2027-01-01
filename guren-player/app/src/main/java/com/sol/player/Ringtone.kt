package com.sol.player

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import android.widget.Toast

/** "Definir como toque" da ficha da música. */
object Ringtone {

    fun use(activity: Activity, song: Song) {
        // O Android só deixa trocar o toque com uma liberação que
        // a própria pessoa liga nos ajustes do sistema.
        if (!Settings.System.canWrite(activity)) {
            Toast.makeText(
                activity,
                "Ligue a permissão para o Cloud Player e toque " +
                    "de novo em \"Definir como toque\".",
                Toast.LENGTH_LONG
            ).show()
            try {
                activity.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:" + activity.packageName)
                    )
                )
            } catch (ignored: Exception) {
            }
            return
        }
        val message = try {
            RingtoneManager.setActualDefaultRingtoneUri(
                activity, RingtoneManager.TYPE_RINGTONE, Uri.parse(song.uri)
            )
            "Toque do celular: ${song.title}"
        } catch (error: Exception) {
            "Não consegui definir o toque neste aparelho."
        }
        Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
    }
}

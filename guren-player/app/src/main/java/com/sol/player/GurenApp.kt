package com.sol.player

import android.app.Application

/**
 * 2.16.0: handler de fechamento instalado desde o nascimento do
 * processo (serviço/widget/notificação inclusive), para a causa
 * ficar no Último log mesmo se a primeira tela nunca abrir.
 */
class GurenApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DownloadLog.init(this)
    }
}

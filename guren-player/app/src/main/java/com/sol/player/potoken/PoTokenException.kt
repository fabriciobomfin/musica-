package com.sol.player.potoken

/*
 * Portado do NewPipe (org.schabi.newpipe.util.potoken), GPL-3.0.
 * https://github.com/TeamNewPipe/NewPipe — ver README (créditos/licenças).
 */

class PoTokenException(message: String) : Exception(message)

// Lançada quando a WebView do sistema é quebrada/antiga demais.
class BadWebViewException(message: String) : Exception(message)

fun buildExceptionForJsError(error: String): Exception {
    return if (error.contains("SyntaxError")) {
        BadWebViewException(error)
    } else {
        PoTokenException(error)
    }
}

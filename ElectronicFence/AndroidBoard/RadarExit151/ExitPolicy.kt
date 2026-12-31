package com.sr71.radar

internal object ExitPolicy {
    fun accepts(input: CharSequence, configured: String): Boolean =
        configured.isNotBlank() && configured.contentEquals(input)

    // Do not stop the watchdog if there is no other desktop to receive the user.
    fun leave(
        mark: () -> Boolean, openDesktop: () -> Boolean, undoMark: () -> Unit, close: () -> Unit
    ): Boolean {
        if (!mark()) return false
        if (!openDesktop()) {
            undoMark()
            return false
        }
        close()
        return true
    }
}

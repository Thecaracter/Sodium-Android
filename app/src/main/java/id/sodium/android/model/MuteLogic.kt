package id.sodium.android.model

/**
 * Silent / mute mode, mirroring Sodium desktop (`ui/main.js` muteCfg):
 * a manual mute lasts until a deadline, or until turned off.
 * Stored as a single epoch-millis deadline in DataStore:
 * 0 = off, Long.MAX_VALUE = "sampai dimatikan", otherwise the end time.
 * Pure Kotlin — unit-testable on the JVM.
 */
object MuteLogic {
    const val OFF: Long = 0L
    const val UNTIL_TURNED_OFF: Long = Long.MAX_VALUE

    fun isMuted(muteUntilMs: Long, nowMs: Long): Boolean =
        muteUntilMs == UNTIL_TURNED_OFF || (muteUntilMs > 0L && nowMs < muteUntilMs)

    /** Human label for the topbar / settings, in Indonesian like desktop. */
    fun statusText(muteUntilMs: Long, nowMs: Long): String {
        if (!isMuted(muteUntilMs, nowMs)) return "Mode Senyap mati"
        if (muteUntilMs == UNTIL_TURNED_OFF) return "Senyap sampai dimatikan"
        val minutes = ((muteUntilMs - nowMs) / 60_000L).coerceAtLeast(1L)
        return if (minutes >= 60) {
            "Senyap ${minutes / 60} jam ${minutes % 60} mnt lagi"
        } else {
            "Senyap $minutes mnt lagi"
        }
    }
}

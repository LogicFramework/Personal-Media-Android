package ro.personalmedia.pms.player

/**
 * When the watch position is sent to the server. Another device on the same account resumes from what the server holds, so the gap
 * between two reports while playing stays well under [MAX_GAP_MS] (the web player sends every 10 s). A pause, the end, the app going
 * to the background and closing the player always send at once ([force]).
 */
object ProgressPolicy {
    /** The ticker runs every 500 ms and a "playing" report is due after this long; the real gap is at most this plus one tick. */
    const val INTERVAL_MS = 10_000L
    /** The most the owner accepts between two reports of a playing title. */
    const val MAX_GAP_MS = 15_000L

    fun due(nowMs: Long, lastReportMs: Long, force: Boolean): Boolean = force || nowMs - lastReportMs >= INTERVAL_MS
}

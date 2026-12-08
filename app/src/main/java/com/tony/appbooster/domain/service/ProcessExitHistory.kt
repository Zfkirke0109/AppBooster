package com.tony.appbooster.domain.service

/**
 * Android's record of how OptiDroid's own process last ended.
 *
 * @property timestampMs Wall-clock time at which Android recorded the exit.
 * @property reason Raw `android.app.ApplicationExitInfo` reason code.
 * @property description Android's free-form exit description. Android 17.0 and 17.1
 * identify memory-limiter kills only through this text.
 */
data class ProcessExitRecord(
    val timestampMs: Long,
    val reason: Int,
    val description: String?
)

/** Reads the most recent recorded exit of this app's main process. */
interface ProcessExitHistory {
    /** @return The latest recorded exit, or null when Android keeps no history (API < 30). */
    fun latestExit(): ProcessExitRecord?

    /** Used where no exit history exists, such as JVM unit tests. */
    object Unavailable : ProcessExitHistory {
        override fun latestExit(): ProcessExitRecord? = null
    }
}

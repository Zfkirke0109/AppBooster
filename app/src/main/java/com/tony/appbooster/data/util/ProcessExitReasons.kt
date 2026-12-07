package com.tony.appbooster.data.util

import com.tony.appbooster.domain.service.ProcessExitRecord

/**
 * Explains Android's process exit records in user-facing terms.
 *
 * The reason values mirror `android.app.ApplicationExitInfo` so the mapping stays
 * testable on the JVM. Android 17 applies RAM-based per-app memory limits to every
 * app, whatever its target SDK. Android 17 QPR2 (API 37.2) reports those kills as
 * [REASON_MEMORY_LIMITER]; Android 17.0 and 17.1 report them as [REASON_OTHER] with a
 * description containing `MemoryLimiter` (for example `MemoryLimiter:AnonSwap`).
 */
object ProcessExitReasons {
    const val REASON_LOW_MEMORY = 3
    const val REASON_CRASH = 4
    const val REASON_CRASH_NATIVE = 5
    const val REASON_ANR = 6
    const val REASON_EXCESSIVE_RESOURCE_USAGE = 9
    const val REASON_USER_REQUESTED = 10
    const val REASON_USER_STOPPED = 11
    const val REASON_OTHER = 13
    const val REASON_PACKAGE_UPDATED = 16

    /** `ApplicationExitInfo.REASON_MEMORY_LIMITER`, added in Android 17 QPR2 (API 37.2). */
    const val REASON_MEMORY_LIMITER = 17

    private const val MEMORY_LIMITER_MARKER = "MemoryLimiter"
    private const val MAX_DESCRIPTION_LENGTH = 120

    /** True when Android's per-app memory limiter ended the process. */
    fun isMemoryLimiter(exit: ProcessExitRecord): Boolean =
        exit.reason == REASON_MEMORY_LIMITER ||
            (exit.reason == REASON_OTHER &&
                exit.description?.contains(MEMORY_LIMITER_MARKER, ignoreCase = true) == true)

    /** One sentence naming why Android ended OptiDroid, with Android's own description. */
    fun describe(exit: ProcessExitRecord): String {
        val cause = when {
            isMemoryLimiter(exit) -> "Android's per-app memory limit"
            exit.reason == REASON_LOW_MEMORY -> "low device memory"
            exit.reason == REASON_CRASH || exit.reason == REASON_CRASH_NATIVE -> "an app crash"
            exit.reason == REASON_ANR -> "the app not responding (ANR)"
            exit.reason == REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive resource use"
            exit.reason == REASON_USER_REQUESTED || exit.reason == REASON_USER_STOPPED ->
                "a stop requested from Android's app controls"
            exit.reason == REASON_PACKAGE_UPDATED -> "an app update"
            // Samsung reports its own background kills here, for example "Chimera #0".
            exit.reason == REASON_OTHER -> "a system kill"
            else -> "exit reason ${exit.reason}"
        }
        val detail = exit.description
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.take(MAX_DESCRIPTION_LENGTH)
        return if (detail == null) {
            "Android ended OptiDroid because of $cause."
        } else {
            "Android ended OptiDroid because of $cause ($detail)."
        }
    }
}

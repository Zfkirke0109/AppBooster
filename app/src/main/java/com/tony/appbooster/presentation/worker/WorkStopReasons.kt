package com.tony.appbooster.presentation.worker

import androidx.work.WorkInfo

/**
 * Describes why WorkManager stopped a worker when Android, not the user, stopped it.
 *
 * App/user cancellation (the Stop action or replaced work) and workers that were not
 * stopped return null, so those paths keep their existing cancel semantics.
 */
internal object WorkStopReasons {

    fun describeAndroidStop(stopReason: Int): String? = when (stopReason) {
        WorkInfo.STOP_REASON_NOT_STOPPED,
        WorkInfo.STOP_REASON_CANCELLED_BY_APP -> null

        // Android 15+ limits dataSync foreground services to six hours in 24 hours.
        // Opening the app resets that limit, so Start can resume the paused run.
        WorkInfo.STOP_REASON_FOREGROUND_SERVICE_TIMEOUT ->
            "Android's 6-hour daily limit for background data work was reached"

        WorkInfo.STOP_REASON_TIMEOUT,
        WorkInfo.STOP_REASON_QUOTA -> "Android's background work quota was used up"

        WorkInfo.STOP_REASON_PREEMPT,
        WorkInfo.STOP_REASON_DEVICE_STATE,
        WorkInfo.STOP_REASON_SYSTEM_PROCESSING -> "Android needed the device for other work"

        WorkInfo.STOP_REASON_APP_STANDBY,
        WorkInfo.STOP_REASON_BACKGROUND_RESTRICTION ->
            "Android restricted OptiDroid's background work"

        WorkInfo.STOP_REASON_USER -> "OptiDroid was stopped from Android's app controls"

        else -> "Android stop reason $stopReason"
    }
}

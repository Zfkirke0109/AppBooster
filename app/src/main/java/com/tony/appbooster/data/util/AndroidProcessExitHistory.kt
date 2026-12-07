package com.tony.appbooster.data.util

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import com.tony.appbooster.domain.service.ProcessExitHistory
import com.tony.appbooster.domain.service.ProcessExitRecord
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Reads OptiDroid's own exit records from `ActivityManager` (Android 11+). */
@Singleton
class AndroidProcessExitHistory @Inject constructor(
    @param:ApplicationContext private val context: Context
) : ProcessExitHistory {

    override fun latestExit(): ProcessExitRecord? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val activityManager = context.getSystemService(ActivityManager::class.java) ?: return null
        val exits = runCatching {
            activityManager.getHistoricalProcessExitReasons(context.packageName, 0, MAX_RECORDS)
        }.getOrNull().orEmpty()
        // Records are newest first; prefer the main process over any helper process.
        val exit = exits.firstOrNull { it.processName == context.packageName }
            ?: exits.firstOrNull()
            ?: return null
        return ProcessExitRecord(
            timestampMs = exit.timestamp,
            reason = exit.reason,
            description = exit.description
        )
    }

    private companion object {
        const val MAX_RECORDS = 5
    }
}

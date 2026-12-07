package com.tony.appbooster.presentation.worker

import androidx.work.WorkInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkStopReasonsTest {

    @Test
    fun `user and app cancellation keep cancel semantics`() {
        assertNull(WorkStopReasons.describeAndroidStop(WorkInfo.STOP_REASON_CANCELLED_BY_APP))
        assertNull(WorkStopReasons.describeAndroidStop(WorkInfo.STOP_REASON_NOT_STOPPED))
    }

    @Test
    fun `foreground service timeout names the six-hour dataSync limit`() {
        assertEquals(
            "Android's 6-hour daily limit for background data work was reached",
            WorkStopReasons.describeAndroidStop(WorkInfo.STOP_REASON_FOREGROUND_SERVICE_TIMEOUT)
        )
    }

    @Test
    fun `job quota and timeout stops are reported as Android stops`() {
        val expected = "Android's background work quota was used up"
        assertEquals(expected, WorkStopReasons.describeAndroidStop(WorkInfo.STOP_REASON_QUOTA))
        assertEquals(expected, WorkStopReasons.describeAndroidStop(WorkInfo.STOP_REASON_TIMEOUT))
    }

    @Test
    fun `system app controls stop is reported as an Android stop`() {
        assertEquals(
            "OptiDroid was stopped from Android's app controls",
            WorkStopReasons.describeAndroidStop(WorkInfo.STOP_REASON_USER)
        )
    }

    @Test
    fun `unknown stop reasons keep their code for diagnostics`() {
        assertEquals(
            "Android stop reason ${WorkInfo.STOP_REASON_UNKNOWN}",
            WorkStopReasons.describeAndroidStop(WorkInfo.STOP_REASON_UNKNOWN)
        )
    }
}

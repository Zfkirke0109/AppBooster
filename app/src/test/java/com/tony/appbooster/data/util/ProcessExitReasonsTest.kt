package com.tony.appbooster.data.util

import com.tony.appbooster.domain.service.ProcessExitRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProcessExitReasonsTest {

    @Test
    fun `Android 17 QPR2 memory limiter reason is recognized`() {
        val exit = ProcessExitRecord(timestampMs = 1L, reason = 17, description = null)

        assertTrue(ProcessExitReasons.isMemoryLimiter(exit))
        assertEquals(
            "Android ended OptiDroid because of Android's per-app memory limit.",
            ProcessExitReasons.describe(exit)
        )
    }

    @Test
    fun `Android 17 memory limiter reported as other with description is recognized`() {
        val exit = ProcessExitRecord(
            timestampMs = 1L,
            reason = ProcessExitReasons.REASON_OTHER,
            description = "MemoryLimiter:AnonSwap"
        )

        assertTrue(ProcessExitReasons.isMemoryLimiter(exit))
        assertEquals(
            "Android ended OptiDroid because of Android's per-app memory limit (MemoryLimiter:AnonSwap).",
            ProcessExitReasons.describe(exit)
        )
    }

    @Test
    fun `other exits without the memory limiter description are not memory limiter kills`() {
        val exit = ProcessExitRecord(
            timestampMs = 1L,
            reason = ProcessExitReasons.REASON_OTHER,
            description = "remove task"
        )

        assertFalse(ProcessExitReasons.isMemoryLimiter(exit))
        assertEquals(
            "Android ended OptiDroid because of exit reason 13 (remove task).",
            ProcessExitReasons.describe(exit)
        )
    }

    @Test
    fun `low memory and crash exits are described separately`() {
        assertEquals(
            "Android ended OptiDroid because of low device memory.",
            ProcessExitReasons.describe(
                ProcessExitRecord(1L, ProcessExitReasons.REASON_LOW_MEMORY, " ")
            )
        )
        assertEquals(
            "Android ended OptiDroid because of an app crash.",
            ProcessExitReasons.describe(
                ProcessExitRecord(1L, ProcessExitReasons.REASON_CRASH_NATIVE, null)
            )
        )
    }

    @Test
    fun `long descriptions are bounded`() {
        val exit = ProcessExitRecord(1L, ProcessExitReasons.REASON_ANR, "x".repeat(500))

        val description = ProcessExitReasons.describe(exit)

        assertTrue(description.startsWith("Android ended OptiDroid because of the app not responding (ANR) ("))
        assertTrue(description.length < 220)
    }
}

package com.hrism.stayalive.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchdogPolicyTest {
    @Test
    fun pollIntervalIsClampedToSupportedRange() {
        assertEquals(2_000L, WatchdogPolicy.pollIntervalMillis(1))
        assertEquals(5_000L, WatchdogPolicy.pollIntervalMillis(5))
        assertEquals(300_000L, WatchdogPolicy.pollIntervalMillis(300))
        assertEquals(300_000L, WatchdogPolicy.pollIntervalMillis(301))
    }

    @Test
    fun wakeLockOutlivesPollIntervalWithMinimumFloor() {
        assertEquals(120_000L, WatchdogPolicy.wakeLockTimeoutMillis(5))
        assertEquals(120_000L, WatchdogPolicy.wakeLockTimeoutMillis(90))
        assertEquals(330_000L, WatchdogPolicy.wakeLockTimeoutMillis(300))
    }

    @Test
    fun autoRelaunchRequiresTwoMissesAndPerAppToggle() {
        assertTrue(WatchdogPolicy.shouldCountMiss(autoRelaunch = true, running = false))
        assertFalse(WatchdogPolicy.shouldCountMiss(autoRelaunch = false, running = false))
        assertFalse(WatchdogPolicy.shouldCountMiss(autoRelaunch = true, running = true))
        assertTrue(WatchdogPolicy.shouldLaunch(autoRelaunch = true, running = false, misses = 2))
        assertFalse(WatchdogPolicy.shouldLaunch(autoRelaunch = true, running = false, misses = 1))
        assertFalse(WatchdogPolicy.shouldLaunch(autoRelaunch = false, running = false, misses = 2))
        assertFalse(WatchdogPolicy.shouldLaunch(autoRelaunch = true, running = true, misses = 2))
    }

    @Test
    fun guardHeartbeatFreshnessUsesGuardThreshold() {
        assertTrue(WatchdogPolicy.isGuardHeartbeatFresh(1_000L, 1_000L))
        assertTrue(WatchdogPolicy.isGuardHeartbeatFresh(1_000L, 31_000L))
        assertFalse(WatchdogPolicy.isGuardHeartbeatFresh(1_000L, 31_001L))
        assertFalse(WatchdogPolicy.isGuardHeartbeatFresh(1_000L, 999L))
    }
}

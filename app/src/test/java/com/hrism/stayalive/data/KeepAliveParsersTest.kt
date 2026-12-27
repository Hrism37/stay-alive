package com.hrism.stayalive.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveParsersTest {
    @Test
    fun normalizesKnownAppOpModesOnly() {
        assertEquals("ignore", KeepAliveParsers.normalizeAppOpMode("IGNORE"))
        assertEquals("allow", KeepAliveParsers.normalizeAppOpMode(" allow "))
        assertEquals("default", KeepAliveParsers.normalizeAppOpMode("unknown"))
        assertEquals("default", KeepAliveParsers.normalizeAppOpMode(null))
    }

    @Test
    fun parsesRunAnyInBackgroundModeFromDumpsysOutput() {
        val output = "RUN_ANY_IN_BACKGROUND: ignore; time=+1s2ms\n"
        assertEquals("ignore", KeepAliveParsers.parseAppOp(output))
        assertEquals("allow", KeepAliveParsers.parseAppOp("  RUN_ANY_IN_BACKGROUND: allow "))
        assertNull(KeepAliveParsers.parseAppOp("WAKE_LOCK: allow"))
    }

    @Test
    fun checksDeviceIdleWhitelistTokens() {
        val output = "user,package,uid\ncom.example.game,10200,0\n"
        assertTrue(KeepAliveParsers.isWhitelisted(output, "com.example.game"))
        assertFalse(KeepAliveParsers.isWhitelisted(output, "com.example.game2"))
    }

    @Test
    fun parsesAndGuardsStandbyBuckets() {
        assertEquals(30, KeepAliveParsers.parseStandbyBucket("30\n"))
        assertEquals(5, KeepAliveParsers.parseStandbyBucket(" 5 extra"))
        assertNull(KeepAliveParsers.parseStandbyBucket("unknown"))
        assertTrue(KeepAliveParsers.shouldGuardBucket(20))
        assertTrue(KeepAliveParsers.shouldGuardBucket(45))
        assertFalse(KeepAliveParsers.shouldGuardBucket(10))
        assertFalse(KeepAliveParsers.shouldGuardBucket(5))
        assertFalse(KeepAliveParsers.shouldGuardBucket(null))
        assertEquals("frequent", KeepAliveParsers.standbyBucketArgument(30))
        assertEquals("exempted", KeepAliveParsers.standbyBucketArgument(5))
        assertEquals("77", KeepAliveParsers.standbyBucketArgument(77))
    }
}

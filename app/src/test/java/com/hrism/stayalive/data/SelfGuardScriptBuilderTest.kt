package com.hrism.stayalive.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfGuardScriptBuilderTest {
    private val target = KeepAliveRecord(
        packageName = "com.example.game",
        label = "游戏",
        originalAppOp = "ignore",
        wasWhitelisted = false,
        originalStandbyBucket = 30,
        active = true,
        restorePending = false,
    )
    private val self = KeepAliveRecord(
        packageName = "com.hrism.stayalive",
        label = "常驻",
        originalAppOp = "allow",
        wasWhitelisted = false,
        originalStandbyBucket = -1,
        active = true,
        restorePending = false,
        isSelf = true,
    )

    private fun build(mode: KeepAliveMode): String = SelfGuardScriptBuilder.build(
        mode = mode,
        records = listOf(target, self),
        selfPackage = "com.hrism.stayalive",
        activityName = "com.hrism.stayalive/com.hrism.stayalive.MainActivity",
        enablePath = "/tmp/enable",
        heartbeatPath = "/tmp/heartbeat",
        scriptPidPath = "/tmp/pid",
        donePath = "/tmp/done",
    )

    @Test
    fun temporaryModeRestoresAllRecordedSettingsThenStops() {
        val script = build(KeepAliveMode.TEMPORARY)
        assertTrue(script.contains("cmd appops set com.example.game RUN_ANY_IN_BACKGROUND ignore"))
        assertTrue(script.contains("cmd appops set com.hrism.stayalive RUN_ANY_IN_BACKGROUND allow"))
        assertTrue(script.contains("dumpsys deviceidle whitelist -com.example.game"))
        assertTrue(script.contains("cmd activity set-standby-bucket com.example.game frequent"))
        assertTrue(script.contains("printf 'done\\n' > \"\$DONE\""))
        assertTrue(script.contains("rm -f \"\$ENABLE\" \"\$PIDFILE\""))
        assertFalse(script.contains("am start -n"))
    }

    @Test
    fun persistentModeRelaunchesSelfWithoutCleanup() {
        val script = build(KeepAliveMode.PERSISTENT)
        assertTrue(script.contains("am start -n \"\$ACTIVITY\""))
        assertFalse(script.contains("RUN_ANY_IN_BACKGROUND"))
        assertFalse(script.contains("printf 'done"))
    }

    @Test
    fun signatureChangesWithModeAndRecords() {
        val base = SelfGuardScriptBuilder.signature(KeepAliveMode.TEMPORARY, listOf(target, self))
        assertNotEquals(SelfGuardScriptBuilder.signature(KeepAliveMode.PERSISTENT, listOf(target, self)), base)
        assertNotEquals(SelfGuardScriptBuilder.signature(KeepAliveMode.TEMPORARY, listOf(target)), base)
        assertEquals(base, SelfGuardScriptBuilder.signature(KeepAliveMode.TEMPORARY, listOf(target, self)))
    }

    @Test
    fun alreadyWhitelistedPackagesAreNotRemovedOnRestore() {
        val allowed = target.copy(wasWhitelisted = true)
        val cleanup = SelfGuardScriptBuilder.cleanupCommands(listOf(allowed))
        assertFalse(cleanup.contains("deviceidle whitelist -"))
    }

    @Test
    fun shellQuoteEscapesSingleQuotes() {
        assertEquals("'a'\\''b'", GuardFiles.shellQuote("a'b"))
    }
}

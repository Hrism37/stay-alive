package com.hrism.stayalive.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProcessParserTest {
    @Test
    fun parsesNumericAndUserNameUidsAndSkipsHeader() {
        val output = "UID NAME\nu0_a123 com.example.game\n1000 system\nu10_a45 com.example.work\n"
        assertEquals(setOf(10123, 1000, 1_010_045), ProcessParser.parseUids(output))
    }

    @Test
    fun deduplicatesSameUid() {
        assertEquals(setOf(10123), ProcessParser.parseUids("u0_a123 a\n10123 b\n"))
    }

    @Test
    fun ignoresMalformedTokens() {
        val parsed = ProcessParser.parseUids("garbage\nroot 1\n")
        assertEquals(emptySet<Int>(), parsed)
        assertNull(ProcessParser.parseUidToken("u0_x1"))
    }
}

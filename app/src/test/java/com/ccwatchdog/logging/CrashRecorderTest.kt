package com.ccwatchdog.logging

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class CrashRecorderTest {
    @Test fun takeLastReadsOnceAndDeletes() {
        val f = File.createTempFile("crash", ".txt")
        f.writeText("a\nb\nc")
        val r = CrashRecorder(f)
        assertEquals("a\nb", r.takeLast(maxLines = 2))
        assertFalse(f.exists())
        assertNull(r.takeLast())
    }
}

package io.github.littlemiaoo.passkeyswitch.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FailureTextTest {
    @Test fun stackFramesAreDropped() {
        val text = "CommandFailedException: exit=255: Exception occurred while executing 'put':\n" +
            "java.lang.IllegalArgumentException: Bad value\n" +
            "\tat com.android.providers.settings.SettingsService.run(SettingsService.java:1)\n" +
            "\tat android.os.Binder.execTransact(Binder.java:2)\n" +
            "Caused by: java.lang.IllegalStateException: inner\n\t... 3 more"
        assertEquals(
            "CommandFailedException: exit=255: Exception occurred while executing 'put': " +
                "java.lang.IllegalArgumentException: Bad value",
            shortDiagnostic(text),
        )
    }

    @Test fun causeAfterTheFramesIsKept() = assertEquals(
        "X: a Caused by: Y: b",
        shortDiagnostic("X: a\n\tat p.C.m(C.java:1)\n\t... 3 more\nCaused by: Y: b\n\tat p.D.n(D.java:2)"),
    )

    @Test fun shortMessagesStayAsTheyAre() {
        assertEquals("ChannelLostException: Broken pipe", shortDiagnostic("ChannelLostException: Broken pipe"))
        assertEquals("at least one value is wrong", shortDiagnostic("at least one value is wrong"))
        assertEquals("", shortDiagnostic(""))
    }

    @Test fun longMessagesAreCut() {
        val short = shortDiagnostic("x".repeat(5_000))
        assertTrue("${short.length}", short.length <= 201)
        assertTrue(short.endsWith("…"))
    }
}

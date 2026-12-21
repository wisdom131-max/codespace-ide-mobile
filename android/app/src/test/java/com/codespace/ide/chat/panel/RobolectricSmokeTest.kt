package com.codespace.ide.chat.panel

import android.content.Context
import org.robolectric.RuntimeEnvironment
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** G31: proves the JVM test run has a real Android Context before the simulation leans on it. */
@RunWith(RobolectricTestRunner::class)
class RobolectricSmokeTest {

    @Test
    fun aRealContextCanWriteAndReadAFile() {
        val context = RuntimeEnvironment.getApplication() as Context
        val f = File(context.filesDir, "smoke.txt")
        f.writeText("hello from a real context")
        assertTrue("filesDir should exist: " + context.filesDir, context.filesDir.exists())
        assertTrue("file should be readable back", f.readText().contains("real context"))
        println("SMOKE: context=" + context.javaClass.simpleName + " filesDir=" + context.filesDir)
    }
}

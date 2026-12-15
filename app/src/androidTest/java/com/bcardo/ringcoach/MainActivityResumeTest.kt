package com.bcardo.ringcoach

import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Checks entry-point reuse without reading UI text or changing owner data. */
@RunWith(AndroidJUnit4::class)
class MainActivityResumeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private val ui by lazy {
        instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
    }

    private fun shell(command: String): String = ParcelFileDescriptor.AutoCloseInputStream(
        ui.executeShellCommand(command)
    ).bufferedReader().use { it.readText() }

    private fun foregroundActivityToken(): String {
        Thread.sleep(500)
        repeat(100) {
            // Parse only Activity identity; never print/save the system dump or UI text.
            val dump = shell("dumpsys activity activities")
            val resumed = dump.lineSequence().filter {
                it.contains("resumed", ignoreCase = true)
            }
            resumed.forEach { line ->
                Regex("ActivityRecord\\{(\\S+)[^}]*com\\.bcardo\\.ringcoach/\\.MainActivity")
                    .find(line)?.let { return it.groupValues[1] }
            }
            Thread.sleep(100)
        }
        error("MainActivity did not resume")
    }

    @Test
    fun backgroundReentryReusesExistingActivity() {
        val component = "${instrumentation.targetContext.packageName}/.MainActivity"
        val directEntry = "am start -W -n $component -f 0x10000000"
        shell(directEntry)
        val original = foregroundActivityToken()

        // Match the foreground-service notification's explicit Activity intent.
        shell("input keyevent KEYCODE_HOME")
        Thread.sleep(500)
        shell(directEntry)
        assertTrue("Explicit entry must retain the existing UI instance", original == foregroundActivityToken())

        // Match tapping the launcher icon after backgrounding the app.
        shell("input keyevent KEYCODE_HOME")
        Thread.sleep(500)
        shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n $component -f 0x10200000")
        assertTrue("Launcher entry must retain the existing UI instance", original == foregroundActivityToken())
    }
}

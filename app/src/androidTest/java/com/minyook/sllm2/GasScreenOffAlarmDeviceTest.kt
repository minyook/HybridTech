package com.minyook.sllm2

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.minyook.sllm2.data.SensorTrialInput
import com.minyook.sllm2.gas.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Audible, opt-in synthetic test. Cycle callbacks cannot prove physical sound or vibration;
 * those observations remain a separate human check. Does not dismiss a secure keyguard. */
class GasScreenOffAlarmDeviceTest {
    @Test fun repeatedCyclesWhileNoninteractiveAndTextAfterPowerKeyWake() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("runScreenOffAlarm") == "1")
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val automation = instrumentation.uiAutomation
        val power = context.getSystemService(PowerManager::class.java)
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        val manager = context.getSystemService(NotificationManager::class.java)
        val displays = context.getSystemService(DisplayManager::class.java)
        assumeTrue("Start with the phone awake and unlocked", power.isInteractive && !keyguard.isKeyguardLocked)
        assumeTrue("Configure a secure lock screen for the lock-screen check", keyguard.isDeviceSecure)
        assumeTrue("Allow notifications first", manager.areNotificationsEnabled())
        assumeTrue("Stop actual AP reception first", WifiApHub.state.value.phase !in setOf(ApPhase.STARTING, ApPhase.RUNNING))
        val holdMs = args.getString("screenOffMs")?.toLong() ?: 30_000L
        require(holdMs in 15_000L..90_000L)
        val folder = File(context.filesDir, "validation-screen-off-alarm").apply { mkdirs() }
        val cases = JSONArray()
        val report = JSONObject().put("simulated", true).put("cases", cases)
            .put("physicalSoundAndVibration", "manual-observation-required")
        fun save(status: String) {
            report.put("status", status)
            File(folder, "results.json").writeText(report.toString(2))
        }
        fun shell(command: String) {
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
        }
        fun waitFor(message: String, timeout: Long = 10_000, ready: () -> Boolean) {
            val end = SystemClock.elapsedRealtime() + timeout
            while (!ready() && SystemClock.elapsedRealtime() < end) Thread.sleep(50)
            assertTrue(message, ready())
        }
        fun texts(node: AccessibilityNodeInfo): List<String> = buildList {
            if (!node.isVisibleToUser) return@buildList
            node.text?.let { add(it.toString()) }
            for (i in 0 until node.childCount) node.getChild(i)?.let { addAll(texts(it)) }
        }
        val originalInfo = automation.serviceInfo
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                GasAlarmDemoService.stop(context)
                waitFor("Previous synthetic service stopped") { !GasAlarmDemoHub.state.value.running }
                for ((preset, expected) in listOf("위험" to GasRiskLevel.DANGER, "긴급" to GasRiskLevel.CRITICAL)) {
                    GasAlarmDemoService.send(context, SensorTrialInput.presets.getValue(preset))
                    waitFor("Stage applied") { GasAlarmHub.state.value.active.values.any { a -> a.level == expected } }
                    val row = JSONObject().put("stage", expected.stage)
                    cases.put(row)
                    shell("input keyevent KEYCODE_SLEEP")
                    waitFor("Phone becomes noninteractive") { !power.isInteractive }
                    row.put("displayStateAfterSleep", displays.getDisplay(Display.DEFAULT_DISPLAY)?.state ?: Display.STATE_UNKNOWN)
                    val start = SystemClock.elapsedRealtime()
                    val before = GasAlarmHub.state.value.cycles
                    val cycleOffsets = JSONArray()
                    var previous = before
                    while (SystemClock.elapsedRealtime() - start < holdMs) {
                        assertFalse("Unexpected interactive wake while monitoring", power.isInteractive)
                        val state = GasAlarmHub.state.value
                        if (state.cycles != previous) {
                            previous = state.cycles
                            cycleOffsets.put(SystemClock.elapsedRealtime() - start)
                        }
                        Thread.sleep(100)
                    }
                    row.put("noninteractiveMs", SystemClock.elapsedRealtime() - start)
                        .put("newCyclesWhileNoninteractive", GasAlarmHub.state.value.cycles - before)
                        .put("cycleOffsetsMs", cycleOffsets).put("outputStatus", GasAlarmHub.state.value.outputStatus)
                    save("stage-${expected.stage}-screen-off")
                    assertTrue("At least two repeat attempts while asleep", GasAlarmHub.state.value.cycles - before >= 2)
                    assertTrue("Ongoing urgent notification", manager.activeNotifications.any { n ->
                        n.notification.channelId == GasAlarmAnnouncer.DANGER &&
                            n.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                            n.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.contains(expected.label) == true
                    })
                    // This emulates a power-key press. It does not test app-driven screen wake.
                    shell("input keyevent KEYCODE_WAKEUP")
                    waitFor("Power key wakes the phone") { power.isInteractive }
                    Thread.sleep(800)
                    row.put("keyguardShowing", keyguard.isKeyguardLocked)
                    val lockText = automation.windows.mapNotNull { window -> window.root }
                        .filter { root -> root.packageName?.toString() == "com.android.systemui" }.flatMap(::texts)
                        .filter { text -> expected.label in text || "시연" in text || "대피" in text }.joinToString("\n")
                    row.put("visibleSystemUiText", lockText)
                    val bitmap = requireNotNull(automation.takeScreenshot())
                    File(folder, "stage-${expected.stage}-locked.png").outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
                    bitmap.recycle()
                    save("stage-${expected.stage}-locked")
                    assertTrue("Inspect the actual locked screen before authentication", keyguard.isKeyguardLocked)
                    if (args.getString("requireLockText") == "1") {
                        assertTrue("Lock screen must expose the stage; check privacy/channel settings", lockText.contains("${expected.stage} 단계"))
                    }
                }
                save("automated-checks-passed-human-audio-check-pending")
            } catch (error: Throwable) {
                report.put("failure", error.toString())
                save("failed")
                throw error
            } finally {
                GasAlarmDemoService.stop(context)
                if (!power.isInteractive) shell("input keyevent KEYCODE_WAKEUP")
                automation.serviceInfo = originalInfo
            }
        }
    }
}

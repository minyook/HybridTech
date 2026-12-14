package com.minyook.sllm2

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Notification
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.Bitmap
import android.os.SystemClock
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

/** Opt-in, audible synthetic test. Inspects the real SystemUI notification and launcher widget,
 * rather than substituting an inflated RemoteViews fixture for an installed home widget. */
class GasUrgentAlarmDeviceTest {
    @Test fun urgentNotificationsHomeWidgetAndRepeatedCycles() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("runUrgentAlarm") == "1")
        val context = instrumentation.targetContext
        val automation = instrumentation.uiAutomation
        val manager = context.getSystemService(NotificationManager::class.java)
        assumeTrue("Notifications must be allowed", manager.areNotificationsEnabled())
        assumeTrue("Stop the actual AP first", WifiApHub.state.value.phase !in setOf(ApPhase.STARTING, ApPhase.RUNNING))
        val folder = File(context.filesDir, "validation-urgent-alarm").apply { mkdirs() }
        val cases = JSONArray()
        val report = JSONObject().put("simulated", true).put("cases", cases)
        val provider = AppWidgetManager.getInstance(context).installedProviders.single {
            it.provider == ComponentName(context, GasWidgetProvider::class.java)
        }
        assertTrue("The launcher needs an initial layout even before receiving measurements", provider.initialLayout != 0)
        report.put("initialWidgetLayoutRegistered", true)
        fun save(phase: String) {
            report.put("phase", phase)
            File(folder, "results.json").writeText(report.toString(2))
        }
        fun shell(command: String) { automation.executeShellCommand(command).use { descriptor ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { it.readBytes() }
        } }
        fun screenshot(name: String) {
            val bitmap = requireNotNull(automation.takeScreenshot())
            File(folder, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
        fun waitFor(message: String, timeout: Long = 10_000, predicate: () -> Boolean) {
            val end = SystemClock.elapsedRealtime() + timeout
            while (!predicate() && SystemClock.elapsedRealtime() < end) Thread.sleep(50)
            assertTrue(message, predicate())
        }
        fun demoNotifications() = manager.activeNotifications.filter { n ->
            n.notification.channelId == GasAlarmAnnouncer.DANGER &&
                n.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 &&
                n.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.contains("알림 시연 송신기") == true
        }
        fun visibleTexts(packageMatches: (String) -> Boolean): List<String> {
            fun texts(node: AccessibilityNodeInfo): List<String> = buildList {
                if (!node.isVisibleToUser) return@buildList
                node.text?.let { add(it.toString()) }
                for (i in 0 until node.childCount) node.getChild(i)?.let { addAll(texts(it)) }
            }
            return automation.windows.mapNotNull { it.root }.filter {
                packageMatches(it.packageName?.toString().orEmpty())
            }.flatMap(::texts)
        }
        fun widgetText() = visibleTexts { it.contains("launcher") }
            .filter { it.contains("단계") || it.contains("실제 측정값 아님") }.joinToString("\n")
        fun showInstalledWidget(): String {
            shell("cmd statusbar collapse")
            shell("input keyevent KEYCODE_HOME")
            Thread.sleep(600)
            // Adding a widget does not necessarily put it on the launcher's default home page.
            val screen = context.resources.displayMetrics
            val left = (screen.widthPixels * .18).toInt()
            val right = (screen.widthPixels * .82).toInt()
            val y = (screen.heightPixels * .45).toInt()
            for (direction in listOf("$right $y $left $y", "$left $y $right $y")) {
                repeat(8) {
                    val text = widgetText()
                    if (text.isNotBlank()) return text
                    shell("input swipe $direction 250")
                    Thread.sleep(400)
                }
            }
            return widgetText()
        }
        val savedReading = GasReadingStore.current(context)
        val originalInfo = automation.serviceInfo
        automation.serviceInfo = automation.serviceInfo.apply {
            flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        ActivityScenario.launch(MainActivity::class.java).use {
            try {
                GasAlarmDemoService.stop(context)
                waitFor("Previous simulator stopped") { !GasAlarmDemoHub.state.value.running }
                save("starting")
                GasAlarmDemoService.send(context, SensorTrialInput.presets.getValue("기준 이내"))
                waitFor("Nonurgent simulator started") { GasAlarmDemoHub.state.value.running }
                showInstalledWidget()
                for ((preset, expected) in listOf("위험" to GasRiskLevel.DANGER, "긴급" to GasRiskLevel.CRITICAL)) {
                    // A shade left open by the launcher/user suppresses heads-up presentation.
                    // Establish the same visible home-screen condition before each escalation.
                    shell("cmd statusbar collapse")
                    shell("input keyevent KEYCODE_HOME")
                    Thread.sleep(800)
                    GasAlarmDemoService.send(context, SensorTrialInput.presets.getValue(preset))
                    waitFor("${expected.label} must be active") {
                        GasAlarmHub.state.value.active.values.any { a -> a.level == expected }
                    }
                    waitFor("Urgent notification title must match the stage") {
                        demoNotifications().any { n ->
                            n.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.contains(expected.label) == true }
                    }
                    // Samsung may add a summary notification using this same channel.
                    val notification = demoNotifications().single { n ->
                        n.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.contains(expected.label) == true }
                    val channel = requireNotNull(manager.getNotificationChannel(GasAlarmAnnouncer.DANGER))
                    val row = JSONObject().put("stage", expected.stage).put("title", notification.notification.extras.getCharSequence(Notification.EXTRA_TITLE))
                        .put("channelImportance", channel.importance).put("ongoing", notification.notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
                    cases.put(row)
                    assertTrue("Heads-up requires a high-importance channel", channel.importance >= NotificationManager.IMPORTANCE_HIGH)
                    var popupText = ""
                    val popupDeadline = SystemClock.elapsedRealtime() + 3_500
                    while (!popupText.contains(expected.displayLabel) && SystemClock.elapsedRealtime() < popupDeadline) {
                        popupText = visibleTexts { it == "com.android.systemui" }
                            .filter { text -> "시연" in text || expected.label in text || "대피" in text }.joinToString("\n")
                        if (!popupText.contains(expected.displayLabel)) Thread.sleep(50)
                    }
                    row.put("systemUiPopupText", popupText)
                    screenshot("stage-${expected.stage}-heads-up")
                    save("stage-${expected.stage}-foreground")
                    if (args.getString("requireHeadsUp") == "1") {
                        assertTrue("Visible SystemUI popup must display ${expected.displayLabel}: $popupText",
                            popupText.contains(expected.displayLabel))
                    }
                    val cycleTimes = JSONArray()
                    var previous = -1
                    val started = SystemClock.elapsedRealtime()
                    while (SystemClock.elapsedRealtime() - started < 18_000) {
                        val state = GasAlarmHub.state.value
                        if (state.cycles != previous) {
                            previous = state.cycles
                            cycleTimes.put(JSONObject().put("cycle", previous).put("elapsedMs", SystemClock.elapsedRealtime() - started).put("output", state.outputStatus))
                            row.put("cycles", cycleTimes)
                            save("stage-${expected.stage}-home")
                        }
                        Thread.sleep(50)
                    }
                    val actualWidget = showInstalledWidget()
                    row.put("homeWidgetText", actualWidget)
                    screenshot("stage-${expected.stage}-home-widget")
                    save("stage-${expected.stage}-checked")
                    assertTrue("Multiple cycles must run without waiting for a user question", cycleTimes.length() >= 3)
                    if (args.getString("requireHomeWidget") == "1") {
                        assertTrue("Installed launcher widget must display ${expected.displayLabel}: $actualWidget", actualWidget.contains(expected.displayLabel))
                    }
                    assertTrue("Urgent notification remains active", demoNotifications().isNotEmpty())
                }
                val beforeMissing = GasAlarmHub.state.value.cycles
                GasAlarmDemoService.send(context, SensorTrialInput.presets.getValue("미측정 포함"))
                waitFor("Missing value applied") { GasAlarmDemoHub.state.value.current?.level == GasRiskLevel.UNKNOWN }
                assertTrue(GasAlarmHub.state.value.active.isNotEmpty())
                waitFor("Missing data must not stop the alarm", 15_000) { GasAlarmHub.state.value.cycles > beforeMissing }
                report.put("missingPreservesAlarm", true)
                GasAlarmDemoService.send(context, SensorTrialInput.presets.getValue("기준 이내"))
                waitFor("Five seconds of new nonurgent observations clear the latch", 12_000) { GasAlarmHub.state.value.active.isEmpty() }
                waitFor("Urgent notification removed after recovery") { demoNotifications().isEmpty() }
                val stopped = GasAlarmHub.state.value.cycles
                Thread.sleep(5_000)
                assertEquals("Late callbacks must not restart the alarm", stopped, GasAlarmHub.state.value.cycles)
                assertEquals("Synthetic data must not replace the actual meter store", savedReading, GasReadingStore.current(context))
                report.put("recoveryStopsRepeating", true).put("realMeterStoreUnchanged", true)
                save("passed")
            } catch (error: Throwable) {
                report.put("failure", error.toString())
                save("failed")
                throw error
            } finally {
                GasAlarmDemoService.stop(context)
                automation.serviceInfo = originalInfo
                shell("am start -n ${context.packageName}/.MainActivity")
            }
        }
    }
}

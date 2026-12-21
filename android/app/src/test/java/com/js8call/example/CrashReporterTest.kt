package com.js8call.example

import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.ClipboardManager
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import androidx.appcompat.app.AlertDialog
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import com.google.android.material.button.MaterialButton
import com.js8call.example.dashboard.DashboardController
import com.js8call.example.screenshot.ScreenshotMode
import com.js8call.example.service.JS8EngineService
import com.js8call.example.testing.AppScreens
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
import org.robolectric.shadows.ShadowDialog
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
class CrashReporterTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(app)
    private var savedHandler: Thread.UncaughtExceptionHandler? = null
    private val handedOn = mutableListOf<Throwable>()

    @Before fun setUp() {
        AppScreens.resetSingletons()
        savedHandler = Thread.getDefaultUncaughtExceptionHandler()
        // The handler the reporter wraps: records instead of ending the test run.
        Thread.setDefaultUncaughtExceptionHandler { _, e -> handedOn += e }
        // A Kotlin object outlives the test that installed it; each test gets a new Application.
        ReflectionHelpers.setStaticField(CrashReporter::class.java, "appContext", null)
        CrashReporter.install(app)
    }

    @After fun tearDown() {
        Thread.setDefaultUncaughtExceptionHandler(savedHandler)
        ReflectionHelpers.setStaticField(CrashReporter::class.java, "appContext", null)
    }

    private val pending get() = File(app.filesDir, "crash-report.txt")
    private fun crash(e: Throwable) = Thread.getDefaultUncaughtExceptionHandler()!!.uncaughtException(Thread.currentThread(), e)

    @Test fun anUncaughtCrashIsWrittenDownAndStillHandedOn() {
        val boom = IllegalStateException("boom")
        crash(boom)
        assertSame(boom, handedOn.single())
        val text = pending.readText()
        assertTrue(text, text.startsWith("JS8-Tactical "))
        assertTrue(text, "===== CRASH on thread '${Thread.currentThread().name}'" in text)
        assertTrue(text, "IllegalStateException: boom" in text)
    }

    @Test fun twoCrashesCloseTogetherAreACrashLoopOnce() {
        assertFalse(CrashReporter.takeCrashLoop(app))
        crash(RuntimeException("one"))
        assertFalse("one crash is not a loop", CrashReporter.takeCrashLoop(app))
        crash(RuntimeException("two"))
        assertTrue(CrashReporter.takeCrashLoop(app))
        assertFalse("consumed when read", CrashReporter.takeCrashLoop(app))
    }

    @Test fun crashesLongAgoAreNotALoop() {
        crash(RuntimeException("one"))
        crash(RuntimeException("two"))
        assertFalse(CrashReporter.takeCrashLoop(app, windowMs = -1))
    }

    @Test fun aCaughtErrorIsKeptForTheReport() {
        CrashReporter.recordNonFatal("rollup", IllegalArgumentException("bad frame"))
        val report = CrashReporter.diagnosticReport(app)
        assertTrue(report, "== Pending report" in report)
        assertTrue(report, "Caught error in rollup (app kept running)" in report)
    }

    @Test fun theReportLeavesOutPrivateSettingsAndCutsTheGrid() {
        prefs.edit()
            .putString("callsign", "N0CALL").putString("grid", "FN31pr")
            .putString("team_roster", "secret people").putString("station_info", "home")
            .putBoolean("autoreply_enabled", true).putString("long_value", "x".repeat(300))
            .putString(DashboardController.KEY_PIN, "4821").putBoolean(DashboardController.KEY_PIN_ENABLED, true)
            .putString(ScreenshotMode.PREF_KEY, "q3VfZ2xYb1N0ZXN0S2V5MTIzNDU2Nzg5MGFiY2RlZmc=")
            .putString("some_new_setting", "unlisted")
            .commit()
        val report = CrashReporter.diagnosticReport(app)
        assertTrue(report, "grid (4 characters) = FN31" in report)
        assertTrue(report, "autoreply_enabled = true" in report)
        assertFalse(report, "FN31pr" in report || "N0CALL" in report)
        assertFalse(report, "secret people" in report || "station_info" in report)
        assertFalse("long values left out", "long_value" in report)
        assertTrue(report, "dashboard_pin_enabled = true" in report)
        assertFalse("dashboard PIN left out", "4821" in report || "dashboard_pin =" in report)
        assertFalse("screenshot key left out", "q3VfZ2xYb1N0" in report || "screenshot_mode_key" in report)
        assertFalse("settings not on the allowlist left out", "some_new_setting" in report)
        for (section in listOf("== Past crash/ANR reports", "== Audio and USB devices", "== Radio USB dropouts", "== Recent app log")) {
            assertTrue(section, section in report)
        }
    }

    @Test fun androidsExitRecordsAreAddedOnceEach() {
        val am = shadowOf(app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
        fun exit(
            reason: Int,
            at: Long,
            importance: Int = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND,
            trace: ByteArray? = null,
            detail: String? = null
        ) = am.addApplicationExitInfo(
            ApplicationExitInfoBuilder.newBuilder().setProcessName(app.packageName).setReason(reason).setTimestamp(at)
                .setImportance(importance).setPss(200 * 1024L).setDescription(detail)
                .apply { trace?.let { setTraceInputStream(it.inputStream()) } }
                .build()
        )
        val now = System.currentTimeMillis()
        exit(ApplicationExitInfo.REASON_CRASH, now - 5_000, detail = "crash detail")
        exit(ApplicationExitInfo.REASON_ANR, now - 4_000, trace = "\"main\" prio=5 ANR TRACE LINE".toByteArray())
        exit(ApplicationExitInfo.REASON_CRASH_NATIVE, now - 3_000, trace = byteArrayOf(1, 2, 3))
        // Android trimming an idle app with the receiver off: housekeeping, not a problem.
        exit(ApplicationExitInfo.REASON_LOW_MEMORY, now - 2_000, importance = ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED)
        exit(ApplicationExitInfo.REASON_USER_REQUESTED, now - 1_000)

        val first = CrashReporter.diagnosticReport(app)
        assertTrue(first, "Android exit record: Kotlin/Java crash" in first && "Detail: crash detail" in first)
        assertTrue(first, "Android exit record: App not responding (ANR)" in first && "ANR TRACE LINE" in first)
        assertTrue(first, "Android exit record: Native crash" in first)
        assertTrue(first, "Importance: 100 (on screen), PSS: 200 MB" in first)
        assertFalse(first, "Closed by Android: low memory" in first)
        assertEquals(1, Regex("Kotlin/Java crash").findAll(CrashReporter.diagnosticReport(app)).count())
    }

    @Test fun lowMemoryWithTheReceiverOnIsReported() {
        prefs.edit().putBoolean(JS8EngineService.PREF_RECEIVER_WANTED, true).commit()
        shadowOf(app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).addApplicationExitInfo(
            ApplicationExitInfoBuilder.newBuilder().setProcessName(app.packageName).setReason(ApplicationExitInfo.REASON_LOW_MEMORY)
                .setTimestamp(System.currentTimeMillis()).setImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED).build()
        )
        val report = CrashReporter.diagnosticReport(app)
        assertTrue(report, "Closed by Android: low memory" in report)
        // No state in the record (older build): say the setting is from now, not from the time.
        assertTrue(report, "Receiver at the time: not recorded (older build); switched on when this report was made: yes" in report)
    }

    private fun cachedLowMemoryExit(state: ReceiverStateRecord.State, sinceMs: Long) =
        shadowOf(app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).addApplicationExitInfo(
            ApplicationExitInfoBuilder.newBuilder().setProcessName(app.packageName).setReason(ApplicationExitInfo.REASON_LOW_MEMORY)
                .setTimestamp(System.currentTimeMillis()).setImportance(ActivityManager.RunningAppProcessInfo.IMPORTANCE_CACHED)
                .setProcessStateSummary(ReceiverStateRecord.encode(state, sinceMs)).build()
        )

    @Test fun lowMemoryAfterTheReceiverGaveUpIsHousekeepingEvenIfStillSwitchedOn() {
        // Field report (build 326): the setting stayed on after the receiver had stopped, so a
        // routine trim of the idle app read as the receiver being killed.
        prefs.edit().putBoolean(JS8EngineService.PREF_RECEIVER_WANTED, true).commit()
        cachedLowMemoryExit(ReceiverStateRecord.State.GAVE_UP, System.currentTimeMillis() - 60_000)
        val report = CrashReporter.diagnosticReport(app)
        assertFalse(report, "Closed by Android: low memory" in report)
    }

    @Test fun lowMemoryWhileTheReceiverRanWithNoServiceIsReportedAsSuch() {
        cachedLowMemoryExit(ReceiverStateRecord.State.ON, 0L)
        val report = CrashReporter.diagnosticReport(app)
        assertTrue(report, "Closed by Android: low memory" in report)
        assertTrue(report, "Receiver at the time: running (since 1970-01-01 00:00:00Z)" in report)
        assertTrue(report, "Android saw no receiver service" in report)
    }

    private fun reportDialog(): AlertDialog? = ShadowDialog.getShownDialogs().filterIsInstance<AlertDialog>().lastOrNull { d ->
        d.isShowing && AppScreens.find<MaterialButton>(d.window!!.decorView).any { it.text == "COPY ERROR REPORT" }
    }

    @Test fun aPendingReportIsOfferedOnceAtLaunchScrubbedWithCopyAndShare() {
        prefs.edit().putString("callsign", "N0CALL").commit()
        CrashReporter.recordNonFatal("decoder", RuntimeException("heard N0CALL in text"))
        AppScreens.withApp { s ->
            AppScreens.idle()
            val d = checkNotNull(reportDialog()) { "no report dialog" }
            val body = AppScreens.texts(d.window!!.decorView).joinToString("\n")
            assertTrue(body, "1 problem recorded, newest first." in body)
            assertFalse("own callsign scrubbed", "N0CALL" in body)
            AppScreens.find<MaterialButton>(d.window!!.decorView).first { it.text == "COPY ERROR REPORT" }.performClick()
            val clip = (app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip!!.getItemAt(0).text.toString()
            assertTrue(clip, "Caught error in decoder" in clip && "N0CALL" !in clip)
            AppScreens.press(d, DialogInterface.BUTTON_POSITIVE)
            s.onActivity { a ->
                val chooser = shadowOf(a).nextStartedActivity
                assertEquals(Intent.ACTION_CHOOSER, chooser.action)
                @Suppress("DEPRECATION")
                val send = chooser.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)!!
                assertEquals("text/plain", send.type)
                assertTrue("Caught error in decoder" in send.getStringExtra(Intent.EXTRA_TEXT)!!)
            }
        }
        assertFalse("shown once, then archived", pending.exists())
        assertTrue(File(app.filesDir, "crash-archive.txt").readText().contains("Caught error in decoder"))
    }

    @Test fun settingsCanShowTheLastReportAgain() {
        AppScreens.withApp { s ->
            s.onActivity { a -> assertFalse("nothing yet", CrashReporter.showLast(a)) }
        }
        CrashReporter.recordNonFatal("map", RuntimeException("tile"))
        AppScreens.withApp { s ->
            AppScreens.idle()
            reportDialog()?.dismiss()
            s.onActivity { a -> assertTrue(CrashReporter.showLast(a)) }
            AppScreens.idle()
            val body = AppScreens.texts(reportDialog()!!.window!!.decorView).joinToString("\n")
            assertTrue(body, "Caught error in map" in body)
        }
    }

    @Test fun failureNamesTheErrorAndWhere() {
        val f = CrashReporter.failure(IllegalStateException("nope"))
        assertTrue(f, f.startsWith("IllegalStateException: nope at CrashReporterTest.failureNamesTheErrorAndWhere:"))
    }
}

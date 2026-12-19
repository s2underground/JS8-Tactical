package com.js8call.example

import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import androidx.preference.PreferenceManager
import androidx.test.core.app.ApplicationProvider
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** The optional message log in Downloads/JS8CallLogs, over an in-memory MediaStore. */
@RunWith(RobolectricTestRunner::class)
class MessageLogWriterTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var media: FakeDownloads
    private lateinit var writer: MessageLogWriter

    @Before fun setUp() {
        media = Robolectric.buildContentProvider(FakeDownloads::class.java).create(MediaStore.AUTHORITY).get()
        media.dir = File(app.cacheDir, "downloads").apply { mkdirs() }
        writer = MessageLogWriter(app)
    }

    @After fun tearDown() {
        writer.shutdown()
    }

    private fun waitFor(tries: Int = 200, done: () -> Boolean): Boolean {
        repeat(tries) {
            if (done()) return true
            Thread.sleep(10)
        }
        return done()
    }

    private fun logText(name: String = "js8call-log.txt") = media.rows.firstOrNull {
        it.name == name
    }?.file?.takeIf { it.exists() }?.readText().orEmpty()

    @Test fun offWritesNothing() {
        writer.logRx("KN4XYZ: CQ", -10, 1500f, 0, "KN4XYZ")
        Thread.sleep(200)
        assertTrue(media.rows.isEmpty())
    }

    @Test fun receivedAndSentLinesGoToDownloads() {
        writer.setEnabled(true)
        writer.logRx("KN4XYZ:   CQ \"DX\"\n EM73", -10, 1500.25f, 1, "KN4XYZ")
        writer.logTx("N0CALL SNR?", "N0CALL", 1234.5, 0)
        assertTrue(waitFor { logText().lines().count { it.isNotBlank() } == 2 })
        val (rx, tx) = logText().lines().filter { it.isNotBlank() }
        assertTrue(rx, rx.contains(" RX FROM=KN4XYZ SNR=-10 FREQ=1500.3 MODE=1 TEXT=\"KN4XYZ: CQ \\\"DX\\\" EM73\""))
        assertTrue(tx, tx.contains(" TX TO=N0CALL FREQ=1234.5 MODE=0 TEXT=\"N0CALL SNR?\""))
        assertEquals("Download/JS8CallLogs/", media.rows.single().path)
    }

    @Test fun aBlankSenderOrRecipientIsLeftOut() {
        writer.setEnabled(true)
        writer.logRx("CQ", 0, 1000f, 0, " ")
        writer.logTx("CQ", null, 1000.0, 0)
        assertTrue(waitFor { logText().lines().count { it.isNotBlank() } == 2 })
        assertTrue(logText(), "FROM=" !in logText() && "TO=" !in logText())
    }

    @Test fun anEarlierInstallsFileNameFallsBackToADatedOneRememberedForNextTime() {
        media.refuse += "js8call-log.txt"
        writer.setEnabled(true)
        writer.logRx("CQ", 0, 1000f, 0, null)
        assertTrue(waitFor { media.rows.any { it.name.startsWith("js8call-log-") && it.file.length() > 0 } })
        val dated = PreferenceManager.getDefaultSharedPreferences(app).getString("message_log_file_name", null)
        assertTrue("$dated", dated!!.matches(Regex("js8call-log-\\d{8}-\\d{6}\\.txt")))
    }

    @Test fun noDownloadsAtAllStillLogsInTheAppsOwnFolder() {
        media.refuseAll = true
        writer.setEnabled(true)
        writer.logRx("CQ", 0, 1000f, 0, null)
        val dir = app.getExternalFilesDir(null)?.let { File(it, "JS8CallLogs") } ?: File(app.filesDir, "JS8CallLogs")
        assertTrue(waitFor { File(dir, "js8call-log.txt").let { it.exists() && "TEXT=\"CQ\"" in it.readText() } })
    }

    @Test fun aFullLogIsRenamedAndANewOneStarted() {
        writer.setEnabled(true)
        writer.logRx("first", 0, 1000f, 0, null)
        assertTrue(waitFor { "first" in logText() })
        media.rows.single().reportedSize = 11L * 1024 * 1024
        writer.logRx("second", 0, 1000f, 0, null)
        assertTrue(waitFor { "second" in logText() })
        assertTrue("first" in logText("js8call-log.1.txt"))
        assertTrue("first" !in logText())
    }

    @Test fun afterShutdownNothingMoreIsWritten() {
        writer.setEnabled(true)
        writer.shutdown()
        writer.logRx("late", 0, 1000f, 0, null)
        Thread.sleep(200)
        assertTrue(media.rows.isEmpty())
    }

    @Test fun timestampsReadAsBefore() {
        val zone = ZoneId.of("America/New_York")
        val time = ZonedDateTime.of(2026, 12, 19, 9, 33, 40, 0, zone)
        assertEquals("2026-12-19 09:33:40 -0500", MessageLogWriter.formatTimestamp(time))
        // The same text the old SimpleDateFormat pattern gave, in summer time too.
        val summer = time.withMonth(7)
        val old = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).apply { timeZone = TimeZone.getTimeZone(zone) }
        assertEquals(old.format(Date.from(summer.toInstant())), MessageLogWriter.formatTimestamp(summer))
        assertEquals("2026-07-19 09:33:40 +0000", MessageLogWriter.formatTimestamp(summer.withZoneSameLocal(ZoneId.of("UTC"))))
    }

    /** The engine logs from its own threads; a shared SimpleDateFormat garbled timestamps then. */
    @Test fun linesLoggedFromManyThreadsAtOnceAllHaveWholeTimestamps() {
        writer.setEnabled(true)
        val threads = 8
        val perThread = 50
        val start = CountDownLatch(1)
        val errors = ConcurrentLinkedQueue<Throwable>()
        val workers = (0 until threads).map { t ->
            thread {
                try {
                    start.await()
                    repeat(perThread) { i -> writer.logRx("CQ $t-$i", 0, 1000f, 0, null) }
                } catch (e: Throwable) {
                    errors += e
                }
            }
        }
        start.countDown()
        workers.forEach { it.join(10_000) }
        assertTrue(errors.toString(), errors.isEmpty())
        assertTrue(waitFor(1_000) { logText().lines().count { it.isNotBlank() } == threads * perThread })
        val stamp = Regex("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} [+-]\\d{4} RX SNR=0 FREQ=1000\\.0 MODE=0 TEXT=\"CQ \\d+-\\d+\"")
        val lines = logText().lines().filter { it.isNotBlank() }
        lines.forEach { assertTrue(it, stamp.matches(it)) }
        assertEquals(threads * perThread, lines.toSet().map { it.substringAfter("TEXT=") }.toSet().size)
    }

    /** shutdown() while other threads are still logging must never throw at them. */
    @Test fun shuttingDownWhileOtherThreadsLogThrowsNothingAtThem() {
        writer.setEnabled(true)
        val running = CountDownLatch(4)
        val errors = ConcurrentLinkedQueue<Throwable>()
        val workers = (0 until 4).map { t ->
            thread {
                running.countDown()
                try {
                    repeat(200) { i ->
                        writer.logRx("CQ $t-$i", 0, 1000f, 0, null)
                        if (i % 10 == 0) Thread.yield()
                    }
                } catch (e: Throwable) {
                    errors += e
                }
            }
        }
        assertTrue(running.await(5, TimeUnit.SECONDS))
        writer.shutdown()
        workers.forEach { it.join(5_000) }
        assertTrue(errors.toString(), errors.isEmpty())
    }

    /** Switching the log back on after shutdown() (the setting changed late) neither throws nor writes. */
    @Test fun switchingBackOnAfterShutdownDoesNothing() {
        writer.shutdown()
        writer.setEnabled(true)
        writer.logRx("after", 0, 1000f, 0, null)
        writer.logTx("after", null, 1000.0, 0)
        Thread.sleep(200)
        assertTrue(media.rows.isEmpty())
    }

    /** Downloads as MediaStore shows it to one app: rows with a name and folder, each backed by a file. */
    class FakeDownloads : ContentProvider() {
        lateinit var dir: File
        class Row(val id: Long, var name: String, val path: String, val file: File, var reportedSize: Long? = null)
        val rows = mutableListOf<Row>()
        val refuse = mutableSetOf<String>()
        var refuseAll = false
        private var nextId = 1L

        override fun onCreate() = true
        override fun getType(uri: Uri): String = "text/plain"

        private fun rowFor(uri: Uri) = uri.lastPathSegment?.toLongOrNull()?.let { id -> rows.firstOrNull { it.id == id } }

        override fun insert(uri: Uri, values: ContentValues?): Uri? {
            val name = values?.getAsString(MediaStore.MediaColumns.DISPLAY_NAME) ?: return null
            if (refuseAll || name in refuse) return null
            val row = Row(nextId++, name, values.getAsString(MediaStore.MediaColumns.RELATIVE_PATH).orEmpty(), File(dir, "row-$nextId"))
            rows += row
            val rowUri = Uri.withAppendedPath(MediaStore.Downloads.EXTERNAL_CONTENT_URI, row.id.toString())
            shadowOf(context!!.contentResolver).registerOutputStreamSupplier(rowUri) { FileOutputStream(row.file, true) }
            return rowUri
        }

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
            val c = MatrixCursor(projection ?: arrayOf(MediaStore.MediaColumns._ID))
            val one = rowFor(uri)
            if (one != null) {
                c.addRow(arrayOf<Any>(one.reportedSize ?: one.file.length()))
                return c
            }
            rows.filter { args != null && it.name == args[0] && it.path == args[1] }.forEach { c.addRow(arrayOf<Any>(it.id)) }
            return c
        }

        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int {
            val row = rowFor(uri) ?: return 0
            values?.getAsString(MediaStore.MediaColumns.DISPLAY_NAME)?.let {
                row.name = it
                row.reportedSize = null
            }
            return 1
        }

        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int =
            if (rows.removeIf { it.id == rowFor(uri)?.id }) 1 else 0
    }
}

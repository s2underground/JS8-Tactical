package com.js8call.example.service

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AlertChannelsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val nm get() = app.getSystemService(NotificationManager::class.java)
    private val both get() = listOf(AlertChannels.MESSAGES, AlertChannels.ALERTS).map { nm.getNotificationChannel(it) }

    @Test fun messagesAndAlertsPopUpAndVibrate() {
        AlertChannels.create(app)
        for (c in both) {
            assertEquals(c.id, NotificationManager.IMPORTANCE_HIGH, c.importance)
            assertTrue(c.id, c.shouldVibrate())
        }
    }

    @Test fun anOperatorWhoHadSilencedTheOldChannelStaysSilent() {
        nm.createNotificationChannel(NotificationChannel(AlertChannels.OLD, "Messages", NotificationManager.IMPORTANCE_LOW))
        AlertChannels.create(app)
        assertNull("replaced", nm.getNotificationChannel(AlertChannels.OLD))
        for (c in both) assertEquals(c.id, NotificationManager.IMPORTANCE_LOW, c.importance)
    }
}

package com.js8call.example.service

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import com.js8call.example.R

/**
 * The notification channels the operator hears: [MESSAGES] for stored messages, [ALERTS] for the
 * radio and the receiver (still transmitting, closed by Android, change frequency). They are two
 * so that silencing messages in the phone's settings doesn't also silence the radio warnings.
 *
 * Android fixes a channel's vibration when it is first made, so the single channel earlier
 * versions used ([OLD], which never vibrated) is replaced, not changed. If the operator had turned
 * that one down or off, both new ones start the same way.
 */
object AlertChannels {
    const val MESSAGES = "js8call_messages_v2"
    const val ALERTS = "js8call_alerts"
    internal const val OLD = "js8call_messages"

    /** Safe to call every time: channels that exist keep what the operator chose. */
    fun create(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        val old = nm.getNotificationChannel(OLD)

        fun channel(id: String, name: Int, desc: Int) =
            NotificationChannel(id, context.getString(name), old?.importance ?: NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(desc)
                enableVibration(true)
                if (old != null) setSound(old.sound, old.audioAttributes)
            }

        nm.createNotificationChannels(
            listOf(
                channel(MESSAGES, R.string.notification_message_channel_name, R.string.notification_message_channel_desc),
                channel(ALERTS, R.string.notification_alert_channel_name, R.string.notification_alert_channel_desc)
            )
        )
        if (old != null) nm.deleteNotificationChannel(OLD)
    }
}

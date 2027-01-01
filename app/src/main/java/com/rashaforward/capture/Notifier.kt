package com.rashaforward.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.os.Bundle

/** Posts our own notifications (review carts, failed sends) and sends inline WhatsApp replies. */
object Notifier {
    private const val CH = "review"
    private var seq = 100

    fun post(c: Context, title: String, text: String, id: Int = -1) {
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(CH, "Carts", NotificationManager.IMPORTANCE_HIGH))
            val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val n = Notification.Builder(c, CH)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title).setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true).build()
            nm.notify(if (id >= 0) id else seq++, n)
        } catch (e: Exception) {}
    }

    /** Sends [text] through the WhatsApp notification's inline-reply action. Returns an error text, or null on success. */
    fun reply(c: Context, action: Notification.Action?, text: String): String? {
        if (action == null) return "no reply action"
        val inputs = action.remoteInputs ?: return "no remote input"
        return try {
            val i = Intent()
            val b = Bundle().apply { putCharSequence(inputs[0].resultKey, text) }
            RemoteInput.addResultsToIntent(inputs, i, b)
            action.actionIntent.send(c, 0, i)
            null
        } catch (e: Exception) { e.toString().take(80) }
    }
}

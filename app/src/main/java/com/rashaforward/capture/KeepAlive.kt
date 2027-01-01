package com.rashaforward.capture

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/** Foreground service with a quiet ongoing notification: keeps the process alive so the phone does not freeze the app. */
class KeepAlive : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel("keep", "Running", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, "keep")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Rasha Capture يعمل")
            .setContentText("يراقب واتساب الأعمال")
            .setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(1, n)
        return START_STICKY
    }

    companion object {
        fun start(c: Context) {
            try { c.startForegroundService(Intent(c, KeepAlive::class.java)) } catch (e: Exception) {}
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent?) { KeepAlive.start(c) }
}

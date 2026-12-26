package com.repvitals

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build

/** Holds the app awake while a workout is recorded, with the notice Android asks for. The recording itself stays in the view model. */
class LiveService : Service() {
    override fun onBind(i: Intent?) = null
    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("live", "Workout recording", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 60, Intent(this, MainActivity::class.java).putExtra("tab", 2).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, "live").setSmallIcon(R.drawable.ic_note).setContentTitle("Recording your heart rate").setContentText("Open Rep Vitals to stop.")
            .setUsesChronometer(true).setWhen(System.currentTimeMillis()).setOngoing(true).setContentIntent(open).build()
        try { if (Build.VERSION.SDK_INT >= 29) startForeground(60, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(60, n) }
        catch (e: Exception) { stopSelf() } // recording still works while the app is open
        return START_NOT_STICKY
    }
    companion object {
        fun start(c: Context) { runCatching { c.startForegroundService(Intent(c, LiveService::class.java)) } }
        fun stop(c: Context) { runCatching { c.stopService(Intent(c, LiveService::class.java)) } }
    }
}

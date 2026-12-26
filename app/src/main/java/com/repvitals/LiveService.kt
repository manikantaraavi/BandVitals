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
    private var lock: android.os.PowerManager.WakeLock? = null
    override fun onBind(i: Intent?) = null
    override fun onDestroy() { lock?.takeIf { it.isHeld }?.release(); super.onDestroy() }
    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("live", "Workout recording", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 60, Intent(this, MainActivity::class.java).putExtra("tab", 2).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, "live").setSmallIcon(R.drawable.ic_note).setContentTitle("Recording your heart rate").setContentText("Open BandVitals to stop.")
            .setUsesChronometer(true).setWhen(System.currentTimeMillis()).setOngoing(true).setContentIntent(open).build()
        try { if (Build.VERSION.SDK_INT >= 29) startForeground(60, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE) else startForeground(60, n) }
        catch (e: Exception) { stopSelf() } // recording still works while the app is open
        // The notice alone doesn't keep the clock running with the screen off. Never longer than a recording may last.
        lock = lock ?: getSystemService(android.os.PowerManager::class.java).newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "bandvitals:live").apply { setReferenceCounted(false) }; lock!!.acquire(LONGEST)
        return START_NOT_STICKY
    }
    companion object {
        const val LONGEST = 4 * 3_600_000L
        private val READY = longArrayOf(0, 250, 120, 250)
        /** Without Bluetooth permission Android refuses this kind of service and ends the app. Recording then works while the app is open. */
        fun start(c: Context) { if (blePermissions().any { c.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }) return
            runCatching { c.startForegroundService(Intent(c, LiveService::class.java)) } }
        /** The next set can start. It buzzes, so the phone can stay in a pocket. */
        fun ready(c: Context, set: Int) { if (!Coach.allowed(c)) { Wake.tick(c, READY); return }
            val nm = c.getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(NotificationChannel("gym", "Gym: rest is over", NotificationManager.IMPORTANCE_HIGH).apply { enableVibration(true); vibrationPattern = READY })
            val open = PendingIntent.getActivity(c, 61, Intent(c, MainActivity::class.java).putExtra("tab", 2).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            nm.notify(61, Notification.Builder(c, "gym").setSmallIcon(R.drawable.ic_note).setContentTitle("Ready for set $set").setContentText("Your rest is over.").setContentIntent(open).setAutoCancel(true).setTimeoutAfter(120_000).build()) }
        fun stop(c: Context) { runCatching { c.stopService(Intent(c, LiveService::class.java)) } }
    }
}

package com.repvitals

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** Two reminders in the evening: wind down before your bedtime, and charge the band if it won't last the night. */
object Nudge {
    /** [buzz]: the phone's vibration, so you can tell them apart in a pocket. Milliseconds off, on, off, on. The band itself doesn't vibrate for apps. */
    enum class Kind(val title: String, val about: String, val buzz: LongArray) {
        WIND("Wind down", "45 minutes before the bedtime on your Tonight card", longArrayOf(0, 600)), CHARGE("Charge your band", "In the evening, if the battery may not last until you wake up", longArrayOf(0, 120, 100, 120, 100, 120)) }
    private fun prefs(c: Context) = c.getSharedPreferences("nudges", Context.MODE_PRIVATE)
    fun on(c: Context, k: Kind) = prefs(c).getBoolean(k.name, true)
    fun set(c: Context, k: Kind, on: Boolean) { prefs(c).edit().putBoolean(k.name, on).apply(); if (k == Kind.WIND && !on) cancel(c) }

    /** When to wind down for [bed], hours after the coming midnight. Null when it has gone by, or in the small hours, when tonight isn't tonight yet. */
    fun windAt(bed: Double?, now: LocalDateTime): LocalDateTime? {
        if (bed == null || now.hour < 4) return null
        return now.toLocalDate().plusDays(1).atStartOfDay().plusMinutes(Math.round((bed - .75) * 60)).takeIf { it > now }
    }
    /** True when [percent] may run out before [wake], hours after the coming midnight, with an hour and 5 points to spare. */
    fun mustCharge(percent: Int, perDay: Double?, wake: Double?, now: LocalDateTime): Boolean {
        if (now.hour !in 18..22) return false
        if (percent <= 12) return true
        val hours = Duration.between(now, now.toLocalDate().plusDays(1).atStartOfDay()).toMinutes() / 60.0 + (wake ?: 8.0) + 1
        return perDay != null && percent - perDay * hours / 24 < 5
    }

    private fun intent(c: Context) = PendingIntent.getBroadcast(c, 70, Intent(c, NudgeAlarm::class.java), PendingIntent.FLAG_IMMUTABLE)
    private fun cancel(c: Context) = c.getSystemService(AlarmManager::class.java).cancel(intent(c))
    /** Sets tonight's wind-down alarm again from the newest readings. Asking twice only moves the same alarm. */
    fun plan(c: Context, days: Days, p: Profile, now: LocalDateTime = LocalDateTime.now()) {
        if (!on(c, Kind.WIND) || !Coach.allowed(c)) return
        // After midnight, last evening's reminder can still be ahead for someone who goes to bed late.
        fun <T> kept(k: String, read: (String) -> T) = runCatching { prefs(c).getString(k, null)?.let(read) }.getOrNull()
        if (kept("for", LocalDateTime::parse)?.isAfter(now) == true && kept("night", LocalDate::parse) == now.toLocalDate().minusDays(1)) return
        val bed = Insights.tonight(days, p.sleepNeedH, now.toLocalDate()).bed; val at = windAt(bed, now)
        // Without a time for tonight, one planned from older readings must not ring.
        if (at == null) { if (runCatching { LocalDateTime.parse(prefs(c).getString("for", null)) }.getOrNull()?.isAfter(now) == true) { cancel(c); prefs(c).edit().remove("for").apply() }; return }
        if (sent(c, Kind.WIND) == now.toLocalDate().toString()) return
        prefs(c).edit().putFloat("bed", bed!!.toFloat()).putString("for", at.toString()).putString("night", now.toLocalDate().toString()).apply()
        c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), intent(c))
    }
    /** Android forgets alarms on a restart. The time was worked out before, so it only needs setting again. */
    fun restore(c: Context, now: LocalDateTime = LocalDateTime.now()) { if (!on(c, Kind.WIND)) return
        val at = runCatching { LocalDateTime.parse(prefs(c).getString("for", null)) }.getOrNull()?.takeIf { it > now } ?: return
        c.getSystemService(AlarmManager::class.java).setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), intent(c)) }
    /** The alarm rang. An alarm that Android held back for over half an hour, or that belongs to another day, says nothing. */
    fun wind(c: Context, now: LocalDateTime = LocalDateTime.now()) {
        val at = runCatching { LocalDateTime.parse(prefs(c).getString("for", null)) }.getOrNull() ?: return
        if (!on(c, Kind.WIND) || Duration.between(at, now).toMinutes() !in -2..30) return
        // The night belongs to the evening it was planned in, also when winding down falls after midnight.
        send(c, Kind.WIND, runCatching { LocalDate.parse(prefs(c).getString("night", null)) }.getOrDefault(at.toLocalDate()), "To be asleep by ${clock(prefs(c).getFloat("bed", 0f).toDouble())}, put the screen away and dim the lights.")
    }
    fun charge(c: Context, percent: Int, perDay: Double?, wake: Double?, now: LocalDateTime = LocalDateTime.now()) {
        if (on(c, Kind.CHARGE) && mustCharge(percent, perDay, wake, now)) send(c, Kind.CHARGE, now.toLocalDate(), "It is at $percent% and may not last until you wake up. A short charge now keeps tonight's sleep recorded.")
    }
    fun sent(c: Context, k: Kind): String? = prefs(c).getString("sent_${k.name}", null)
    private fun send(c: Context, k: Kind, day: LocalDate, text: String) {
        if (!Coach.allowed(c) || sent(c, k) == day.toString()) return
        val nm = c.getSystemService(NotificationManager::class.java)
        val channel = "remind_${k.name}"; nm.deleteNotificationChannel("reminders") // the one both shared before
        nm.createNotificationChannel(NotificationChannel(channel, k.title, NotificationManager.IMPORTANCE_DEFAULT).apply { enableVibration(true); vibrationPattern = k.buzz })
        val open = PendingIntent.getActivity(c, 71 + k.ordinal, Intent(c, MainActivity::class.java).putExtra("tab", 0).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(70 + k.ordinal, Notification.Builder(c, channel).setSmallIcon(R.drawable.ic_note).setContentTitle(k.title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PRIVATE).build())
        prefs(c).edit().putString("sent_${k.name}", day.toString()).apply()
    }
    fun clear(c: Context) { cancel(c); prefs(c).edit().clear().apply() }
}

class NudgeAlarm : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) = Nudge.wind(c) }

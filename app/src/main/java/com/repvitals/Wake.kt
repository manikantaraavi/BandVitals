package com.repvitals

import android.app.*
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.os.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** One silent wake-up alarm: the phone buzzes until you stop it. It rings once, at a time you pick. */
object Wake {
    /** Milliseconds on and off, and how hard (1 to 255) on phones that can vary it. */
    enum class Strength(val label: String, val power: Int, val on: Long, val off: Long) { LIGHT("Light", 90, 350, 1300), MEDIUM("Medium", 170, 700, 900), STRONG("Strong", 255, 1100, 400) }
    const val MINUTES = 5L
    private var moved = false
    /** Only the time and the strength: kept where the app can read them after a restart, before the phone is unlocked. */
    private fun prefs(c: Context): android.content.SharedPreferences { val open = c.createDeviceProtectedStorageContext()
        if (!moved && c.getSystemService(UserManager::class.java).isUserUnlocked) { runCatching { if (c.getSharedPreferences("wake", Context.MODE_PRIVATE).all.isNotEmpty()) open.moveSharedPreferencesFrom(c, "wake") }; moved = true }
        return open.getSharedPreferences("wake", Context.MODE_PRIVATE) }
    /** The time it is set for. Kept as wall-clock time, so it stays 7:00 after a flight. */
    var at by mutableStateOf<LocalDateTime?>(null); private set
    var strength by mutableStateOf(Strength.STRONG); private set
    var ringing by mutableStateOf(false); internal set

    fun next(t: LocalTime, now: LocalDateTime = LocalDateTime.now()): LocalDateTime = now.toLocalDate().atTime(t).let { if (it > now) it else it.plusDays(1) }
    fun left(at: LocalDateTime, now: LocalDateTime = LocalDateTime.now()): String = Duration.between(now, at).toMinutes().coerceAtLeast(0).let { if (it < 1) "In less than a minute" else "In " + (if (it >= 60) "${it / 60} h " else "") + "${it % 60} min" }

    private fun ring(c: Context) = PendingIntent.getForegroundService(c, 80, Intent(c, WakeService::class.java).setAction(WakeService.RING), PendingIntent.FLAG_IMMUTABLE)
    internal fun open(c: Context) = PendingIntent.getActivity(c, 81, Intent(c, MainActivity::class.java).putExtra("tab", 0).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
    /** False when Android refuses exact alarms, and then nothing is set. */
    fun set(c: Context, w: LocalDateTime): Boolean {
        val ok = runCatching { c.getSystemService(AlarmManager::class.java).setAlarmClock(AlarmManager.AlarmClockInfo(w.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(), open(c)), ring(c)) }.isSuccess
        if (ok) { prefs(c).edit().putString("at", w.toString()).commit(); at = w }
        return ok
    }
    fun off(c: Context) { c.getSystemService(AlarmManager::class.java).cancel(ring(c)); rang(c) }
    internal fun rang(c: Context) { prefs(c).edit().remove("at").commit(); at = null }
    fun keep(c: Context, s: Strength) { prefs(c).edit().putString("strength", s.name).apply(); strength = s }
    fun pick(c: Context, s: Strength) { keep(c, s); buzz(c, s, false) }
    /** Reads what was set and arms it again, after a restart, an update or a clock change. One that has gone by is dropped, and [tell] says so. */
    fun restore(c: Context, now: LocalDateTime = LocalDateTime.now(), tell: Boolean = true) {
        strength = Strength.entries.find { it.name == prefs(c).getString("strength", null) } ?: Strength.STRONG
        val w = runCatching { LocalDateTime.parse(prefs(c).getString("at", null)) }.getOrNull()
        if (w == null) at = null else if (w > now) set(c, w) else if (!ringing && Duration.between(w, now).toMinutes() >= 1) { off(c); if (tell) missed(c, w) }
    }
    /** The phone was off or restarting at that time, or a flight or a clock change jumped over it. */
    private fun missed(c: Context, w: LocalDateTime) { runCatching { val m = c.getSystemService(NotificationManager::class.java)
        m.createNotificationChannel(NotificationChannel("wake_missed", "Missed alarm", NotificationManager.IMPORTANCE_DEFAULT))
        m.notify(84, Notification.Builder(c, "wake_missed").setSmallIcon(R.drawable.ic_note).setContentTitle("Your ${clock(w.hour + w.minute / 60.0)} alarm didn't buzz").setContentText("The phone was off or its clock changed.").setContentIntent(open(c)).setAutoCancel(true).build()) } }
    fun clear(c: Context) { off(c); if (ringing) c.stopService(Intent(c, WakeService::class.java)); prefs(c).edit().clear().apply(); strength = Strength.STRONG }

    @Suppress("DEPRECATION") private fun motor(c: Context): Vibrator = if (Build.VERSION.SDK_INT >= 31) c.getSystemService(VibratorManager::class.java).defaultVibrator else c.getSystemService(Vibrator::class.java)
    fun canBuzz(c: Context) = motor(c).hasVibrator()
    /** Marked as an alarm, so silent mode lets it through. */
    @Suppress("DEPRECATION") internal fun buzz(c: Context, s: Strength, again: Boolean) { val m = motor(c); val times = longArrayOf(0, s.on, s.off); val r = if (again) 1 else -1
        val e = if (m.hasAmplitudeControl()) VibrationEffect.createWaveform(times, intArrayOf(0, s.power, 0), r) else VibrationEffect.createWaveform(times, r)
        runCatching { if (Build.VERSION.SDK_INT >= 33) m.vibrate(e, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)) else m.vibrate(e, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()) } }
    /** One short pattern, for when a notification can't do it. */
    internal fun tick(c: Context, times: LongArray) { val e = VibrationEffect.createWaveform(times, -1)
        runCatching { if (Build.VERSION.SDK_INT >= 33) motor(c).vibrate(e, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_NOTIFICATION)) else motor(c).vibrate(e) } }
    internal fun quiet(c: Context) = motor(c).cancel()
}

/** Buzzes until stopped, or for five minutes. */
class WakeService : Service() {
    private val hand = Handler(Looper.getMainLooper()); private var lock: PowerManager.WakeLock? = null
    override fun onBind(i: Intent?) = null
    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        when (i?.action) {
            RING -> ring()
            LATER -> { Wake.set(this, LocalDateTime.now().plusMinutes(Wake.MINUTES)); stopSelf() }
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }
    private fun ring() {
        Wake.restore(this, tell = false); Wake.rang(this); Wake.ringing = true
        lock = lock ?: getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "bandvitals:wake").apply { setReferenceCounted(false) }; lock!!.acquire((Wake.MINUTES + 1) * 60_000)
        getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("wake", "Wake-up alarm", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false); setBypassDnd(true); lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
        fun does(a: String, n: Int) = PendingIntent.getService(this, n, Intent(this, WakeService::class.java).setAction(a), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "wake").setSmallIcon(R.drawable.ic_note).setContentTitle("Time to wake up").setContentText("It buzzes for up to ${Wake.MINUTES} minutes.").setCategory(Notification.CATEGORY_ALARM).setVisibility(Notification.VISIBILITY_PUBLIC).setOngoing(true)
            .setContentIntent(Wake.open(this)).setDeleteIntent(does(STOP, 82)).addAction(Notification.Action.Builder(null, "Stop", does(STOP, 82)).build()).addAction(Notification.Action.Builder(null, "${Wake.MINUTES} more minutes", does(LATER, 83)).build()).build()
        // The buzz must not depend on the notice.
        runCatching { if (Build.VERSION.SDK_INT >= 34) startForeground(80, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED) else startForeground(80, n) }
        Wake.buzz(this, Wake.strength, true); hand.removeCallbacksAndMessages(null); hand.postDelayed({ stopSelf() }, Wake.MINUTES * 60_000)
    }
    override fun onDestroy() { hand.removeCallbacksAndMessages(null); Wake.quiet(this); Wake.ringing = false; lock?.takeIf { it.isHeld }?.release() }
    companion object { const val RING = "ring"; const val STOP = "stop"; const val LATER = "later"
        fun send(c: Context, action: String) { runCatching { c.startService(Intent(c, WakeService::class.java).setAction(action)) } } }
}

/** Android forgets alarms when the phone restarts. */
class WakeAgain : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { if (i.action in ACTIONS) { Wake.restore(c); if (i.action != Intent.ACTION_LOCKED_BOOT_COMPLETED) runCatching { Nudge.restore(c) } } }
    companion object { val ACTIONS = setOf(Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_TIME_CHANGED) } }

/** On top of Today while it buzzes. */
@Composable
internal fun RingingCard() { if (Wake.ringing) { val c = LocalContext.current; Panel("Time to wake up") { FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
    MainButton("Stop the alarm") { WakeService.send(c, WakeService.STOP) }; QuietButton("${Wake.MINUTES} more minutes") { WakeService.send(c, WakeService.LATER) } } } } }

/** [usual]: hours after midnight, offered first in the picker. [short]: for Today, without the strength, which the Sleep tab has. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlarmPanel(usual: Double?, short: Boolean = false, say: (String) -> Unit) {
    val c = LocalContext.current; var picking by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }; val at = Wake.at
    val now by produceState(LocalDateTime.now(), at) { while (true) { value = LocalDateTime.now(); kotlinx.coroutines.delay(20_000) } }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (!it) say("The alarm still buzzes, but you can stop it only in the app") }
    Panel("Silent alarm") {
        if (at != null) { Text(colon(clock(at.hour + at.minute / 60.0)), style = display(34), maxLines = 1); Note(Wake.left(at, maxOf(now, LocalDateTime.now())) + ". It rings once.") }
        else Note("Wakes you with a buzz from your phone, without sound. Keep the phone under your pillow or right next to you.")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (at == null) MainButton("Set an alarm") { picking = true } else { QuietButton("Change time") { picking = true }; QuietButton("Turn it off") { Wake.off(c) } } }
        if (short) { Note("Choose how strong it buzzes in the Sleep tab.", Muted); return@Panel }
        Text("How strong", style = body(15, Muted, 500))
        Pills(Wake.Strength.entries, Wake.strength, { it.label }) { Wake.pick(c, it) }
        Note(if (Wake.canBuzz(c)) "Tap one to feel it. The alarm buzzes for up to ${Wake.MINUTES} minutes. It is your phone that buzzes, not the band." else "This phone can't vibrate, so the alarm won't work here.", Muted)
    }
    if (picking) PickTime(at?.toLocalTime() ?: Math.floorMod(Math.round((usual ?: 7.0) * 60).toInt(), 1440).let { LocalTime.of(it / 60, it % 60) }, { picking = false }) { t ->
        picking = false; if (!Wake.set(c, Wake.next(t))) say("Android didn't allow the alarm. Allow \"Alarms & reminders\" for BandVitals in the phone's settings") else if (!Coach.allowed(c) && Build.VERSION.SDK_INT >= 33) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PickTime(first: LocalTime, close: () -> Unit, done: (LocalTime) -> Unit) = Dialog(close) {
    val s = rememberTimePickerState(first.hour, first.minute, android.text.format.DateFormat.is24HourFormat(LocalContext.current))
    Column(Modifier.background(PanelTop, RoundedCornerShape(28.dp)).verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        Text("Wake me at", Modifier.fillMaxWidth().semantics { heading() }, style = display(20, weight = 500))
        TimePicker(s, colors = TimePickerDefaults.colors(clockDialColor = Sunk, clockDialSelectedContentColor = SignalInk, clockDialContentColor = Ink, selectorColor = Signal, containerColor = PanelTop, periodSelectorBorderColor = Muted, periodSelectorSelectedContainerColor = androidx.compose.ui.graphics.lerp(PanelTop, Signal, .3f), periodSelectorContainerColor = PanelTop,
            periodSelectorSelectedContentColor = Ink, periodSelectorContentColor = Ink, timeSelectorSelectedContainerColor = Signal, timeSelectorContainerColor = Sunk, timeSelectorSelectedContentColor = SignalInk, timeSelectorContentColor = Ink))
        FlowRow(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { MainButton("Set alarm") { done(LocalTime.of(s.hour, s.minute)) }; QuietButton("Cancel", click = close) }
    }
}

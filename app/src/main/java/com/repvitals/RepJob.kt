package com.repvitals

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.*

/**
 * Saves the band's raw data about once an hour, because NoiseFit's sync deletes last night's sleep from the band.
 * It only adds raw files; the app turns them into readings when opened, so the two never write the same file.
 */
class RepJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Each job by itself: Android stopping one must not end the other. */
    private val running = java.util.concurrent.ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val alarm = params.jobId != ID
        RepLog.add(this, RepLog.What.JOB, "alarm" to alarm)
        running[params.jobId] = scope.launch {
            val had = !gone()
            runCatching { PhoneSteps(this@RepJob).sample() }
            // Any failure (out of range, busy, permission removed) just waits for the next hour.
            runCatching {
                val saved = Store(this@RepJob).load()
                // While you sleep, every third hour is enough: the band keeps its readings until the morning.
                val quiet = !alarm && java.time.LocalTime.now().hour.let { it == 23 || it < 6 } && (RepRaw(this@RepJob).lastRead() ?: 0L) > System.currentTimeMillis() - 170 * 60_000L
                if (!quiet && saved.profile != null && saved.bandAddress != null)
                    withTimeoutOrNull(if (alarm) 50_000L else 4 * 60_000L) { RepBand(this@RepJob).sync(saved.bandAddress, RepRaw(this@RepJob), search = false, all = false) {} }
            }
            runCatching { PhoneSteps(this@RepJob).sample() }
            // "Delete all data" while this was reading: what it saved goes too.
            if (had && gone()) { RepRaw(this@RepJob).clear(); PhoneSteps(this@RepJob).clear() }
            if (isActive) runCatching { remind() }
            if (isActive) runCatching { note() }
            if (isActive) runCatching { Widgets.refresh(this@RepJob) }
            // Not from the short alarm job: a cloud folder can take a while.
            if (isActive && !alarm && Backup.due(this@RepJob)) runCatching { if (Store(this@RepJob).load().profile != null) { Backup.write(this@RepJob, Backup.file(this@RepJob)!!); RepLog.add(this@RepJob, RepLog.What.BACKUP, "auto" to true) } }.onFailure { RepLog.fault(this@RepJob, RepLog.What.BACKUP_FAILED, it) }
            RepLog.add(this@RepJob, RepLog.What.JOB_END, "alarm" to alarm)
            if (isActive) jobFinished(params, false)
        }
        return true
    }
    private fun gone() = runCatching { Store(this).load().profile == null }.getOrDefault(false)
    /** Tonight's reminders, worked out from the newest readings each evening hour. */
    private fun remind() {
        val now = java.time.LocalDateTime.now(); if (now.hour !in 17..23) return
        val saved = Store(this).load(); val p = saved.profile ?: return
        val raw = RepRaw(this); val from = now.toLocalDate().minusDays(30); val all = raw.load(from.minusDays(1))
        val days = saved.with(Calibrate.days(this, all, saved, from).first, PhoneDays(emptyMap(), emptyMap()), false).merged()
        if (gone()) return
        Nudge.plan(this, days, p, now)
        raw.batteryLog().lastOrNull()?.takeIf { it.second.charge != 1 && it.second.charge != 3 && it.first > System.currentTimeMillis() - 3 * 3_600_000 }?.let { Nudge.charge(this, it.second.percent, Power.of(all, raw).perDay, Insights.tonight(days, p.sleepNeedH, now.toLocalDate()).wake, now) }
    }
    /** The morning note goes out once last night is over and read, whichever read finds it. Nothing is saved here: only the open app writes readings. */
    private fun note() {
        val saved = Store(this).load(); val p = saved.profile ?: return
        Coach.schedule(this) // also after a restart, which clears alarms
        val now = java.time.LocalDateTime.now(); val today = now.toLocalDate()
        val slot = if (now.hour in 20..21) Coach.Slot.EVENING else if (now.hour in 4..13) Coach.Slot.MORNING else return
        val raw = RepRaw(this); val from = today.minusDays(30); val all = raw.load(from.minusDays(1))
        val read = Calibrate.days(this, all, saved, from).first
        // Without the band's own sleep record, a breath in the last hour may mean you're still asleep.
        // Up at 4 may only be a break, and a record read while you still sleep looks finished: wait until you have been up for a while.
        if (slot == Coach.Slot.MORNING && Coach.stillNight(read[today]?.get(Metric.WAKE), now.toLocalTime())) return
        if (slot == Coach.Slot.MORNING && Metric.AWAKE !in read[today].orEmpty() && all.any { s -> s.metric == RepProtocol.M_BREATH && RepProtocol.slots(s).any { it.first > now.minusMinutes(60) } }) return
        var days = saved.with(read, PhoneSteps(this).unworn(emptyList(), all, from, raw.stepsRead()), false).merged()
        // An evening note must not report this morning's steps as today's.
        if (slot == Coach.Slot.EVENING && System.currentTimeMillis() - (raw.lastRead() ?: 0L) > 2 * 3_600_000L) days = days + (today to days[today].orEmpty() - Metric.TRIMP - (if (PhoneSteps(this).allowed()) emptySet<Metric>() else setOf(Metric.STEPS)))
        val cut = Findings.cut(all.lastOrNull { it.metric == RepProtocol.M_HR && it.date == today }?.let(RepProtocol::bins), days[today].orEmpty(), p.sleepNeedH, false)
        if (gone()) return
        Coach.notify(this, days, p, slot, cut = cut,
            battery = raw.batteryLog().lastOrNull()?.takeIf { it.second.charge != 1 && it.first > System.currentTimeMillis() - 6 * 3_600_000 }?.second?.percent)
    }

    override fun onStopJob(params: JobParameters): Boolean { RepLog.add(this, RepLog.What.JOB_END, "stopped" to (if (android.os.Build.VERSION.SDK_INT >= 31) params.stopReason else -1)); running.remove(params.jobId)?.cancel(); return false }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val ID = 1
        fun schedule(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(ID) == null)
                js.schedule(JobInfo.Builder(ID, ComponentName(c, RepJob::class.java)).setPeriodic(60 * 60_000L).setPersisted(true).build())
        }
        fun now(c: Context, evening: Boolean) {
            val b = JobInfo.Builder(ID + 1, ComponentName(c, RepJob::class.java)).setExtras(android.os.PersistableBundle().apply { putInt("evening", if (evening) 1 else 0) })
            if (android.os.Build.VERSION.SDK_INT >= 31) b.setExpedited(true) else b.setOverrideDeadline(0)
            c.getSystemService(JobScheduler::class.java).schedule(b.build())
        }
        fun cancel(c: Context) = c.getSystemService(JobScheduler::class.java).let { it.cancel(ID); it.cancel(ID + 1) }
    }
}

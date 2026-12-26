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

    override fun onStartJob(params: JobParameters): Boolean {
        scope.launch {
            runCatching { PhoneSteps(this@RepJob).sample() }
            // Any failure (out of range, busy, permission removed) just waits for the next hour.
            runCatching {
                val saved = Store(this@RepJob).load()
                if (saved.profile != null && saved.bandAddress != null)
                    withTimeoutOrNull(5 * 60_000L) { RepBand(this@RepJob).sync(saved.bandAddress, RepRaw(this@RepJob), search = false, all = false) {} }
            }
            runCatching { PhoneSteps(this@RepJob).sample() }
            if (isActive) runCatching { note(params.extras.getInt("evening") == 1) }
            if (isActive) runCatching { Widgets.refresh(this@RepJob) }
            if (isActive) jobFinished(params, false)
        }
        return true
    }
    /** The morning note goes out once last night is over and read, whichever read finds it. Nothing is saved here: only the open app writes readings. */
    private fun note(evening: Boolean) {
        val saved = Store(this).load(); val p = saved.profile ?: return
        Coach.schedule(this) // also after a restart, which clears alarms
        val now = java.time.LocalDateTime.now(); val today = now.toLocalDate()
        val slot = if (evening || now.hour == 20) Coach.Slot.EVENING else if (now.hour in 4..11) Coach.Slot.MORNING else return
        val raw = RepRaw(this); val from = today.minusDays(30); val all = raw.load(from)
        val read = Calibrate.days(this, all, saved).first
        // Without the band's own sleep record, a breath in the last hour may mean you're still asleep.
        if (slot == Coach.Slot.MORNING && Metric.AWAKE !in read[today].orEmpty() && all.any { s -> s.metric == RepProtocol.M_BREATH && RepProtocol.slots(s).any { it.first > now.minusMinutes(60) } }) return
        Coach.notify(this, saved.with(read, PhoneSteps(this).unworn(emptyList(), all, from, raw.stepsRead()), false).merged(), p, slot,
            battery = raw.batteryLog().lastOrNull()?.takeIf { it.second.charge != 1 && it.first > System.currentTimeMillis() - 6 * 3_600_000 }?.second?.percent)
    }

    override fun onStopJob(params: JobParameters): Boolean { scope.cancel(); return false }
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

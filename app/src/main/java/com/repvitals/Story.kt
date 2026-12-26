package com.repvitals

import java.time.LocalDate
import kotlin.math.abs

/** The last seven finished days in five pages. Every line states what the numbers did. */
object Story {
    class Page(val title: String, val figure: String, val line: String, val more: String?, val tone: Tone, val bars: List<Double?>, val top: Double)
    private fun day(d: LocalDate) = d.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.ENGLISH)

    /** Null until at least four of the seven days have sleep. [today] itself isn't over, so it is left out. */
    fun of(days: Days, p: Profile, today: LocalDate, effects: List<Journal.Effect> = emptyList()): List<Page>? {
        val week = (7L downTo 1L).map { today.minusDays(it) }; val before = week.map { it.minusDays(7) }
        fun all(m: Metric, w: List<LocalDate>) = w.map { days[it]?.get(m) }
        fun mean(v: List<Double?>) = v.filterNotNull().takeIf { it.size >= 4 }?.average()
        val slept = all(Metric.SLEEP, week); val sleep = mean(slept) ?: return null
        fun change(now: Double?, old: Double?, least: Double, say: (Double) -> String, up: String, down: String) = if (now == null || old == null) null else (now - old).let { if (abs(it) < least) "About the same as the week before." else "${say(abs(it))} ${if (it > 0) up else down} than the week before." }
        fun best(v: List<Double?>) = week.zip(v).filter { it.second != null }.maxByOrNull { it.second!! }
        val pages = mutableListOf<Page>()
        val need = p.sleepNeedH; val full = slept.count { it != null && it >= need - .25 }
        pages += Page("Sleep", hm(sleep), "a night on average. You reached your need of ${hm(need)} on $full of ${slept.count { it != null }} nights.",
            change(sleep, mean(all(Metric.SLEEP, before)), .2, ::hm, "more", "less"), Tone.NIGHT, slept, maxOf(need, slept.filterNotNull().max()))
        val rec = week.map { Scoring.recovery(days, it, need)?.value?.toDouble() }; val r = mean(rec)
        pages += Page("Recovery", r?.f(0) ?: "–", if (r == null) "Not enough scores this week for an average." else "on average. Your best morning was ${best(rec)!!.let { "${day(it.first)}, with ${it.second!!.f(0)}" }}.",
            change(r, mean(before.map { Scoring.recovery(days, it, need)?.value?.toDouble() }), 3.0, { "${it.f(0)} points" }, "higher", "lower"), Tone.RECOVERY, rec, 100.0)
        val walked = all(Metric.STEPS, week); val w = mean(walked)
        pages += Page("Movement", if (walked.all { it == null }) "–" else steps(walked.filterNotNull().sum()), if (walked.all { it == null }) "No steps were recorded this week." else "steps in all. ${best(walked)!!.let { "${day(it.first)} was your biggest day, with ${steps(it.second!!)}" }}.",
            change(w, mean(all(Metric.STEPS, before)), 300.0, { steps(it) }, "more steps a day", "fewer steps a day"), Tone.MOVE, walked, maxOf(Goals.steps.toDouble(), walked.filterNotNull().maxOrNull() ?: 0.0))
        val pulse = all(Metric.RHR, week); val h = mean(pulse)
        pages += Page("Heart", h?.let { "${it.f(0)} bpm" } ?: "–", if (h == null) "Too few nights with a resting heart rate." else "resting on average." + (mean(all(Metric.HRV, week))?.let { " Your HRV was around ${it.f(0)} ms." } ?: ""),
            change(h, mean(all(Metric.RHR, before)), 1.0, { "${it.f(0)} bpm" }, "higher", "lower"), Tone.HEART, pulse, (pulse.filterNotNull().maxOrNull() ?: 60.0))
        pages += next(days, p, today, sleep, w, effects, week)
        return pages
    }
    /** One thing for the week ahead: the one with the most room, by simple rules. */
    private fun next(days: Days, p: Profile, today: LocalDate, sleep: Double, walked: Double?, effects: List<Journal.Effect>, week: List<LocalDate>): Page {
        val swing = Insights.bedtimeSwing(days, today); val tag = effects.firstOrNull { it.clear && it.with < it.without }; val bed = Insights.tonight(days, p.sleepNeedH, today).bed
        val (figure, line, more) = when {
            sleep < p.sleepNeedH - .5 -> Triple("Sleep more", "You are ${hm(p.sleepNeedH - sleep)} a night under your need.", bed?.let { "Tonight that means being asleep by ${clock(it)}." })
            swing != null && swing > 45 -> Triple("Steady bedtime", "Your bedtime moves by about ${swing.f(0)} minutes from night to night.", "Try to keep it within half an hour.")
            tag != null -> Triple(tag.tag.word, "After it, your sleep score was ${Journal.words(tag)}.", "Try a week with less of it. This is a pattern, not proof.")
            walked != null && walked < Goals.steps -> Triple("Walk more", "You were ${steps(Goals.steps - walked)} steps a day short of your goal.", "A ten-minute walk is roughly 1,000 steps.")
            else -> Triple("Keep going", "Sleep, bedtime and steps all look steady.", null)
        }
        return Page("Next week", figure, line, more, Tone.RECOVERY, emptyList(), 1.0)
    }
}

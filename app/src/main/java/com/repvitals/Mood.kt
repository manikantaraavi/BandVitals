package com.repvitals

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.time.LocalTime

/** What kind of day Today shows. The light behind the page follows it, and the words always say it too. */
enum class Mood { STEADY, STRONG, LOW, EVENING }

object DayMood {
    /** The time of day, so a test can choose one. */
    internal var now: () -> LocalTime = { LocalTime.now() }
    fun evening(at: LocalTime = now()) = at.hour >= 18
    /** [easy]: the page already says to take it easier, whatever the number is. */
    fun of(recovery: Int?, easy: Boolean, evening: Boolean) = when { evening -> Mood.EVENING; recovery == null -> Mood.STEADY; easy || recovery < 34 -> Mood.LOW; recovery >= 67 -> Mood.STRONG; else -> Mood.STEADY }
    /** The middle, the foot and the top of the page. */
    fun lights(m: Mood): Triple<Color, Color, Color> { val violet = lerp(Tone.NIGHT.c, Tone.HEART.c, .4f); return when (m) {
        Mood.STEADY -> Triple(Tone.RECOVERY.c, Tone.NIGHT.c, Tone.MOVE.c)
        Mood.STRONG -> Triple(Tone.RECOVERY.c, Tone.NIGHT.c, Tone.RECOVERY.c)
        Mood.LOW -> Triple(Tone.HEART.c, violet, Tone.HEART.c)
        Mood.EVENING -> Triple(violet, Tone.NIGHT.c, Tone.NIGHT.c) } }
    /** One headline and one fact. Null without a score or a night to speak of. */
    fun headline(m: Mood, slept: Double?, need: Double, unwell: Boolean = false): Pair<String, String>? {
        if (unwell && m != Mood.EVENING) return "Take it easy" to "You noted that you don't feel your best today."
        if (slept == null || slept <= 0) return null
        val short = need - slept
        val line = "You slept ${hm(slept)}, " + when { short >= .5 -> "${hm(short)} short of your need."; short > -.5 -> "close to your need."; else -> "more than your need." }
        return when (m) { Mood.STRONG -> "A strong day"; Mood.STEADY -> "A steady day"; Mood.LOW -> "Take it easy"; Mood.EVENING -> return null } to line
    }
    /** Two hours before bed it is time to slow down. Before that it is simply your evening. [bed] counts from midnight, so 11 pm is -1. */
    fun evening(bed: Double?, at: LocalTime = now()) = if (bed != null && bed - (at.hour + at.minute / 60.0 - 24) <= 2) "Time to slow down" else "Your evening"
}

@Composable
internal fun HeadlineCard(words: Pair<String, String>) = Panel { Column(Modifier.semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp)) { Text(words.first, style = display(24, weight = 500)); Text(words.second, style = body(16, Soft)) } }

/** What is left of the day, first on the page from six in the evening. [remind]: when the wind-down reminder comes, if it will. */
@Composable
internal fun EveningCard(bed: Double?, remind: Double?, walked: Double?, goal: Double) = Panel(DayMood.evening(bed)) {
    if (bed != null) Ahead(Sign.MOON, "Be asleep by", if (Insights.tooLate(bed, DayMood.now())) "Now" else clock(bed))
    if (walked != null) Ahead(Sign.STEPS, if (walked < goal) "Steps still to go" else "Step goal", if (walked < goal) steps(goal - walked) else "Reached")
    if (remind != null) Ahead(Sign.BELL, "Wind-down reminder", clock(remind))
    if (bed == null) Note("A bedtime appears after 5 nights with a wake-up time.")
}

private enum class Sign { MOON, STEPS, BELL }

@Composable
private fun Ahead(sign: Sign, name: String, value: String) = Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
    val shape = RoundedCornerShape(13.dp); val ink = Ink
    Canvas(Modifier.size(38.dp).background(Brush.verticalGradient(listOf(Color.White.copy(if (skin.light) .9f else .26f), Color.White.copy(if (skin.light) .4f else .06f))), shape)
        .border(1.dp, Color.White.copy(if (skin.light) .9f else .24f), shape).padding(10.dp)) {
        val s = size.width / 18; val pen = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun line(vararg p: Float) = Path().apply { moveTo(p[0] * s, p[1] * s); for (i in 2 until p.size step 2) lineTo(p[i] * s, p[i + 1] * s) }
        when (sign) {
            Sign.MOON -> drawPath(Path().apply { op(Path().apply { addOval(Rect(Offset(9 * s, 9 * s), 7.5f * s)) }, Path().apply { addOval(Rect(Offset(12.5f * s, 6 * s), 6.5f * s)) }, PathOperation.Difference) }, ink, style = pen)
            Sign.STEPS -> drawPath(line(1f, 14f, 6f, 8f, 10f, 11f, 17f, 3f), ink, style = pen)
            Sign.BELL -> { drawPath(Path().apply { moveTo(4 * s, 13 * s); lineTo(4 * s, 8 * s); cubicTo(4 * s, 1.3f * s, 14 * s, 1.3f * s, 14 * s, 8 * s); lineTo(14 * s, 13 * s); lineTo(15.5f * s, 14 * s); lineTo(2.5f * s, 14 * s); close() }, ink, style = pen); drawPath(line(7.5f, 17f, 10.5f, 17f), ink, style = pen) }
        }
    }
    Text(name, Modifier.weight(1f), style = body(16, Ink)); Text(value, style = body(16, Ink, 600))
}

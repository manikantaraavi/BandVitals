package com.repvitals

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/* The Dots look: black or white, one red, and everything measured is made of round dots, as on a small LED display. */

/** Faint dots over the whole page. */
internal fun DrawScope.ground(color: Color = Rule) {
    val g = 16.dp.toPx(); val at = ArrayList<Offset>(); var y = g / 2
    while (y < size.height) { var x = g / 2; while (x < size.width) { at += Offset(x, y); x += g }; y += g }
    drawPoints(at, PointMode.Points, color, 1.8.dp.toPx(), StrokeCap.Round)
}

/** A block of whole dots that stands on its lower edge. */
internal fun DrawScope.cells(l: Float, t: Float, w: Float, h: Float, color: Color) {
    if (w <= 0f || h <= 0f) return
    val cols = (w / 6.dp.toPx()).roundToInt().coerceAtLeast(1); val p = w / cols; val rows = (h / p).roundToInt().coerceAtLeast(1); val at = ArrayList<Offset>(rows * cols)
    for (r in 0 until rows) for (c in 0 until cols) at += Offset(l + p * (c + .5f), t + h - p * (r + .5f))
    drawPoints(at, PointMode.Points, color, p * .76f, StrokeCap.Round)
}

/** A row of dots across the whole width, lit between [from] and [to]. [aim] is a goal to reach, half lit. */
internal fun DrawScope.track(y: Float, h: Float, from: Float, to: Float, color: Color, aim: ClosedFloatingPointRange<Float>? = null) {
    val rows = if (h >= 12.dp.toPx()) 2 else 1; val cols = (size.width / (h / rows)).roundToInt().coerceAtLeast(1); val p = size.width / cols
    val off = ArrayList<Offset>(); val on = ArrayList<Offset>(); val half = ArrayList<Offset>(); val first = (from / p).toInt()
    for (c in 0 until cols) { val x = p * (c + .5f); val list = if (to > from && (x in from..to || c == first)) on else if (aim != null && x in aim) half else off; for (r in 0 until rows) list += Offset(x, y + (r - (rows - 1) / 2f) * p) }
    for ((list, c) in listOf(off to Rule, half to color.copy(.55f), on to color)) if (list.isNotEmpty()) drawPoints(list, PointMode.Points, c, p * .74f, StrokeCap.Round)
}

/** The red mark of today, cut out of the dots around it. */
internal fun DrawScope.mark(x: Float, y: Float, color: Color, upright: Boolean) {
    val w = (if (upright) 5 else 24).dp.toPx(); val h = (if (upright) 26 else 5).dp.toPx(); val g = 3.dp.toPx()
    drawRoundRect(PanelTop, Offset(x - w / 2 - g, y - h / 2 - g), Size(w + 2 * g, h + 2 * g), androidx.compose.ui.geometry.CornerRadius(w))
    drawRoundRect(color, Offset(x - w / 2, y - h / 2), Size(w, h), androidx.compose.ui.geometry.CornerRadius(w))
}

/** 0 to 100 as a ring of dots, from the top clockwise. The red dot is now, [aim] is half lit, and the small dots outside are the days [past]. */
@Composable
internal fun DotDial(value: Int?, past: List<Int>, aim: IntRange?, spoken: String, modifier: Modifier = Modifier, wide: Dp = 252.dp, rows: Int = 2, inside: @Composable () -> Unit) {
    val grow by reveal(value); val lit = if (value != null && value < 34 && aim == null) Bad else Ink; val now = Tone.HEART.c
    Box(modifier.size(wide).clearAndSetSemantics { contentDescription = spoken }, Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val n = if (rows > 1) 60 else 30; val dot = size.width * (if (rows > 1) .026f else .062f); val out = size.width / 2 - (if (rows > 1) size.width * .075f else dot / 2)
            fun at(k: Float, r: Float): Offset { val a = 2 * Math.PI * k / n - Math.PI / 2; return Offset(center.x + (cos(a) * r).toFloat(), center.y + (sin(a) * r).toFloat()) }
            val last = value?.let { (it / 100f * grow * n).roundToInt().coerceIn(1, n) } ?: 0
            for (k in 0 until n) { val v = (k + .5f) * 100 / n; val c = if (k < last) lit else if (aim != null && v >= aim.first && v <= aim.last) lit.copy(.5f) else Rule
                for (r in 0 until rows) drawCircle(if (k == last - 1) now else c, dot / 2 * (if (k == last - 1) 1.18f else 1f), at(k.toFloat(), out - r * dot * 1.45f)) }
            if (rows > 1) past.groupingBy { (it * n / 100f).roundToInt().coerceAtMost(n - 1) }.eachCount().forEach { (k, many) -> repeat(minOf(many, 3)) { drawCircle(Muted, dot * .2f, at(k.toFloat(), out + dot * (1.05f + it * .62f))) } }
        }
        inside()
    }
}

/** What stands in a dial. Its size follows the dial and not the phone's text size, so it always fits. */
@Composable
internal fun Inside(figure: String, tall: Int, under: String?, color: Color = Ink) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val d = LocalDensity.current
    fun size(n: Float) = with(d) { n.dp.toSp() }
    Text(colon(figure), style = display(tall, color).copy(fontSize = size(tall.toFloat()), lineHeight = size(tall * 1.02f)), maxLines = 1, softWrap = false)
    if (under != null) Text(under, style = label(13).copy(fontSize = size(13f), lineHeight = size(18f)), maxLines = 1)
}

/** One figure on a tile of its own. */
@Composable
internal fun DialTile(name: String, value: Int?, line: String, modifier: Modifier, click: (() -> Unit)?) =
    Column((if (click != null) modifier.press(corner = 28, click = click) else modifier).fillMaxHeight().glass(28.dp).padding(16.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp)) {
        Text(name, style = body(16, Ink, 500))
        Box(Modifier.align(Alignment.CenterHorizontally)) { DotDial(value, emptyList(), 0..-1, "${value ?: "No score"}", wide = 116.dp, rows = 1) { Inside(value?.toString() ?: "–", 42, null) } }
        Text(line, style = body(13, Muted))
    }

/** A figure over its last seven days. The dashed line is the goal. */
@Composable
internal fun WeekTile(name: String, figure: String?, line: String, week: List<Pair<LocalDate, Double?>>, goal: Double, click: (() -> Unit)?) {
    val grow by reveal(name)
    Column((if (click != null) Modifier.press(corner = 28, click = click) else Modifier).fillMaxWidth().glass(28.dp).padding(20.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(4.dp)) {
        Text(name, style = body(16, Ink, 500))
        Text(figure ?: "–", style = display(46), maxLines = 1, softWrap = false)
        Text(line, style = body(14, Muted))
        Canvas(Modifier.padding(top = 10.dp).fillMaxWidth().height(76.dp)) {
            val top = maxOf(week.maxOf { it.second ?: 0.0 }, goal); val slot = size.width / week.size; val w = slot * .66f
            week.forEachIndexed { i, (_, v) -> val h = if (v == null) 0f else (v / top * grow).toFloat() * size.height; cells(slot * i + (slot - w) / 2, size.height - h.coerceAtLeast(w / 5), w, h.coerceAtLeast(w / 5), if (v == null) Rule else if (i == week.lastIndex) Ink else Muted.copy(.6f)) }
            val y = size.height * (1 - goal / top).toFloat(); drawLine(Tone.HEART.c, Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(.01f, 5.dp.toPx())))
        }
        Row { week.forEachIndexed { i, (d, _) -> Text(d.dayOfWeek.name.take(1), Modifier.weight(1f), style = label(12, if (i == week.lastIndex) Ink else Muted), textAlign = TextAlign.Center) } }
    }
}

/** The battery as a row of dots. The words beside it say the same. */
@Composable
internal fun BatteryDots(percent: Int, low: Boolean) { val c = if (low) Bad else Ink; Canvas(Modifier.fillMaxWidth().height(12.dp)) { track(size.height / 2, size.height, 0f, size.width * percent / 100f, c) } }

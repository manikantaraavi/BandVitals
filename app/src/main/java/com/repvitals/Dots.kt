package com.repvitals

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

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

/** The battery as a row of dots. The words beside it say the same. */
@Composable
internal fun BatteryDots(percent: Int, low: Boolean) { val c = if (low) Bad else Ink; Canvas(Modifier.fillMaxWidth().height(12.dp)) { track(size.height / 2, size.height, 0f, size.width * percent / 100f, c) } }

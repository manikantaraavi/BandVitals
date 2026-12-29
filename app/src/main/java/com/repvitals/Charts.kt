package com.repvitals

/* Native charts in the manner of EvilCharts (MIT): soft glow, fading fills, hatching, dotted grounds, a dragged cursor. */

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import kotlinx.coroutines.launch
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

// ---- Drawing tools -----------------------------------------------------------------------

/** 0 to 1 once, when first shown. Android's "remove animations" setting makes it instant. */
@Composable
internal fun reveal(key: Any?): State<Float> {
    val a = remember(key) { Animatable(0f) }
    val seen = LocalSeen.current
    LaunchedEffect(key, seen) { if (seen) a.animateTo(1f, tween(600, easing = CubicBezierEasing(0f, .7f, .5f, 1f))) }
    return a.asState()
}

private fun DrawScope.dots() {
    if (skin.dots) return // the values are dots themselves
    val g = 16.dp.toPx(); var y = g / 2
    while (y < size.height) { var x = g / 2; while (x < size.width) { drawCircle(Rule, .8.dp.toPx(), Offset(x, y)); x += g }; y += g }
}

/** Diagonal stripes inside [area]. */
private fun DrawScope.hatch(area: Path, color: Color, gap: Float = 5.dp.toPx(), w: Float = 1.5.dp.toPx()) = clipPath(area) {
    val b = area.getBounds(); if (skin.dots) { points(b, color, 6.dp.toPx(), 2.6.dp.toPx()); return@clipPath }
    var x = b.left - b.height
    while (x < b.right) { drawLine(color, Offset(x, b.bottom), Offset(x + b.height, b.top), w); x += gap }
}

/** Dots on a grid that all charts share. */
private fun DrawScope.points(b: Rect, color: Color, gap: Float, wide: Float) {
    val at = ArrayList<Offset>(); var y = b.bottom - gap / 2
    while (y > b.top) { var x = (b.left / gap).toInt() * gap + gap / 2; while (x < b.right) { at += Offset(x, y); x += gap }; y -= gap }
    if (at.isNotEmpty()) drawPoints(at, PointMode.Points, color, wide, StrokeCap.Round)
}

private fun DrawScope.glow(path: Path, color: Color, width: Float, radius: Float = 12.dp.toPx()) = if (skin.dots) drawPath(path, color, style = Stroke(width * 1.25f, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(.01f, width * 2.1f)))) else drawIntoCanvas {
    it.nativeCanvas.drawPath(path.asAndroidPath(), android.graphics.Paint().apply {
        isAntiAlias = true; style = android.graphics.Paint.Style.STROKE; strokeWidth = width; this.color = color.toArgb()
        strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
        setShadowLayer(radius, 0f, 0f, color.copy(alpha = if (skin.light) .3f else .85f).toArgb())
    })
}

/** Smooth through every point without inventing peaks between them (monotone cubic). */
private fun curve(p: List<Offset>): Path = Path().apply {
    moveTo(p[0].x, p[0].y); if (p.size == 1) { lineTo(p[0].x + .1f, p[0].y); return@apply }
    val d = p.zipWithNext { a, b -> (b.y - a.y) / (b.x - a.x) }
    val m = p.indices.map { i -> when { i == 0 -> d.first(); i == p.lastIndex -> d.last(); d[i - 1] * d[i] <= 0 -> 0f; else -> 2 * d[i - 1] * d[i] / (d[i - 1] + d[i]) } }
    for (i in 0 until p.lastIndex) { val h = (p[i + 1].x - p[i].x) / 3; cubicTo(p[i].x + h, p[i].y + m[i] * h, p[i + 1].x - h, p[i + 1].y - m[i + 1] * h, p[i + 1].x, p[i + 1].y) }
}

private fun DrawScope.area(pts: List<Offset>, tone: Tone) {
    val under = curve(pts).apply { lineTo(pts.last().x, size.height); lineTo(pts.first().x, size.height); close() }
    if (pts.size > 1) if (skin.dots) hatch(under, tone.c.copy(.26f)) else drawPath(under, Brush.verticalGradient(listOf(tone.c.copy(.34f), tone.c.copy(0f)), pts.minOf { it.y }, size.height))
    glow(curve(pts), tone.c, 2.5.dp.toPx())
}

/** The night as steps: awake on top, deep at the bottom. Touch it to read any moment. */
@Composable
fun NightSteps(stages: List<RepProtocol.Stage>) {
    if (stages.size < 2) return
    val names = listOf("Awake", "Light", "Deep", "REM"); val rows = listOf(0, 3, 1, 2) // kinds from top to bottom
    val from = stages.first().start; val all = java.time.Duration.between(from, stages.last().end).seconds.toFloat()
    val colors = listOf(Tone.HEART.c, Color(skin.stages[2]), Color(skin.stages[0]), Color(skin.stages[1]))
    var pick by remember(stages) { mutableStateOf<Int?>(null) }; val grow by reveal(from)
    fun h(t: java.time.LocalDateTime) = clock(t.hour + t.minute / 60.0)
    fun find(x: Float): Int? { val t = from.plusSeconds((x.coerceIn(0f, 1f) * all).toLong()); return stages.indexOfFirst { t >= it.start && t < it.end }.takeIf { it >= 0 } }
    val s = pick?.let(stages::getOrNull)
    Text(s?.let { "${names[it.kind]}, ${h(it.start)} to ${h(it.end)}, ${hm(it.minutes / 60)}" } ?: "Touch the chart to read any moment.", style = body(15, if (s != null) Ink else Muted, if (s != null) 600 else 400))
    Row(Modifier.height(150.dp)) {
        Column(Modifier.fillMaxHeight().padding(end = 10.dp), Arrangement.SpaceAround) { rows.forEach { Text(names[it], style = body(13, Muted)) } }
        Canvas(Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = "Your night in ${stages.size} stages. " + stages.filter { it.kind == 0 }.joinToString { "Awake ${h(it.start)}, ${it.minutes.f(0)} minutes" } }
            .pointerInput(stages) { detectTapGestures { o -> pick = find(o.x / size.width) } }
            .pointerInput(stages) { detectHorizontalDragGestures { c, _ -> pick = find(c.position.x / size.width) } }
            .stepper(s?.let { "${names[it.kind]}, ${h(it.start)}" } ?: "Whole night") { pick = ((pick ?: -1) + it).coerceIn(stages.indices) }) {
            dots(); val row = size.height / 4; val bar = row * .62f
            fun x(t: java.time.LocalDateTime) = java.time.Duration.between(from, t).seconds / all * size.width
            fun y(k: Int) = row * rows.indexOf(k) + (row - bar) / 2
            clipRect(right = size.width * grow) {
                stages.zipWithNext { a, b -> drawLine(Muted.copy(.5f), Offset(x(b.start), y(a.kind) + bar / 2), Offset(x(b.start), y(b.kind) + bar / 2), 1.dp.toPx()) }
                stages.forEachIndexed { i, st -> block(x(st.start), y(st.kind), (x(st.end) - x(st.start)).coerceAtLeast(2.dp.toPx()), bar, 4.dp.toPx(), colors[st.kind].copy(if (pick == null || pick == i) 1f else .45f)) }
            }
        }
    }
    Ends(h(from), h(stages.last().end))
}

/** One of the band's own 0 to 100 lines through a day. A gap means no reading. */
@Composable
fun DayLine(name: String, pts: List<Pair<java.time.LocalDateTime, Int>>, tone: Tone) {
    var pick by remember(pts) { mutableIntStateOf(pts.lastIndex) }; val grow by reveal(name)
    val p = pts[pick.coerceIn(pts.indices)]; fun mins(t: java.time.LocalDateTime) = t.hour * 60 + t.minute
    fun find(x: Float) = pts.indices.minBy { abs(mins(pts[it].first) - x * 1440) }
    Row(verticalAlignment = Alignment.Bottom) { Text("${p.second}", Modifier.weight(1f), style = display(44)); Text(clock(mins(p.first) / 60.0), Modifier.padding(bottom = 6.dp), style = body(15, Muted)) }
    Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "$name through the day, ${pts.minOf { it.second }} to ${pts.maxOf { it.second }}" }
        .pointerInput(pts) { detectTapGestures { o -> pick = find(o.x / size.width) } }.pointerInput(pts) { detectHorizontalDragGestures { c, _ -> pick = find(c.position.x / size.width) } }
        .stepper("${clock(mins(p.first) / 60.0)}, ${p.second}") { pick = (pick + 4 * it).coerceIn(pts.indices) }) {
        dots(); fun at(q: Pair<java.time.LocalDateTime, Int>) = Offset(mins(q.first) / 1440f * size.width, 6.dp.toPx() + (100 - q.second) / 100f * (size.height - 12.dp.toPx()))
        val runs = mutableListOf<MutableList<Pair<java.time.LocalDateTime, Int>>>()
        pts.forEach { q -> if (runs.isNotEmpty() && mins(q.first) - mins(runs.last().last().first) <= 45) runs.last() += q else runs += mutableListOf(q) }
        clipRect(right = size.width * grow) { runs.forEach { r -> if (r.size == 1) drawCircle(tone.c, 2.dp.toPx(), at(r[0])) else area(r.map(::at), tone) } }
        at(p).let { c -> drawCircle(Paper, 7.dp.toPx(), c); drawCircle(tone.c, 5.dp.toPx(), c) }
    }
    Ends("12 am", "6 am", "12 pm", "6 pm", "12 am")
}

/** Steps in each hour of a day. */
@Composable
fun HourBars(v: List<Int>) {
    var pick by remember(v) { mutableStateOf<Int?>(null) }; val best = v.indices.maxBy { v[it] }; val i = pick ?: best; val grow by reveal(Unit)
    Text((if (pick == null) "Busiest hour: " else "") + "${clock(i.toDouble())} to ${clock((i + 1) % 24.0)}, ${steps(v[i].toDouble())} steps", style = body(15, Ink, 600))
    Canvas(Modifier.fillMaxWidth().height(100.dp).semantics { contentDescription = "Steps by hour. Most at ${clock(best.toDouble())}, ${v[best]}" }
        .pointerInput(v) { detectTapGestures { o -> pick = (o.x / size.width * 24).toInt().coerceIn(0, 23) } }.pointerInput(v) { detectHorizontalDragGestures { c, _ -> pick = (c.position.x / size.width * 24).toInt().coerceIn(0, 23) } }
        .stepper("${clock(i.toDouble())}, ${v[i]} steps") { pick = (i + it).coerceIn(0, 23) }) {
        val slot = size.width / 24; val top = v.max().coerceAtLeast(1)
        v.forEachIndexed { k, n -> val h = (n.toFloat() / top * grow * size.height).coerceAtLeast(2.dp.toPx()); block(slot * k + slot * .16f, size.height - h, slot * .68f, h, 3.dp.toPx(), if (n == 0) Rule else Tone.MOVE.c.copy(if (k == i) 1f else .5f)) }
    }
    Ends("12 am", "6 am", "12 pm", "6 pm", "12 am")
}

/** The band's battery through the last days, 0 to 100. A gap means the band wasn't read. */
@Composable
fun BatteryChart(points: List<Pair<java.time.LocalDateTime, Int>>, days: Long = 3) {
    val to = java.time.LocalDateTime.now(); val from = to.minusDays(days); val pts = points.filter { it.first >= from }
    if (pts.size < 2) return
    val grow by reveal(Unit); val all = days * 1440f
    Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "Battery over the last $days days, from ${pts.first().second} to ${pts.last().second} percent" }) {
        dots()
        fun at(p: Pair<java.time.LocalDateTime, Int>) = Offset(size.width * java.time.Duration.between(from, p.first).toMinutes() / all, 6.dp.toPx() + (100 - p.second) / 100f * (size.height - 12.dp.toPx()))
        val runs = mutableListOf<MutableList<Pair<java.time.LocalDateTime, Int>>>()
        pts.forEach { p -> if (runs.isNotEmpty() && java.time.Duration.between(runs.last().last().first, p.first).toMinutes() <= 180) runs.last() += p else runs += mutableListOf(p) }
        clipRect(right = size.width * grow) { runs.forEach { r -> if (r.size == 1) drawCircle(Tone.RECOVERY.c, 2.dp.toPx(), at(r[0])) else area(r.map(::at), Tone.RECOVERY) } }
    }
    Ends(day(from.toLocalDate()), "Now")
}

private fun round(l: Float, t: Float, w: Float, h: Float, r: Float) = Path().apply { addRoundRect(RoundRect(Rect(Offset(l, t), Size(w, h)), CornerRadius(r))) }

/** A solid bar, or in the Dots look one built of dots. */
private fun DrawScope.block(l: Float, t: Float, w: Float, h: Float, r: Float, color: Color) = if (skin.dots) cells(l, t, w, h, color) else drawPath(round(l, t, w, h, r), color)

/** A polished, lit bar: its own colour glows round it and light lies along its top. */
private fun DrawScope.lit(at: Offset, s: Size, brush: Brush, color: Color) {
    val r = CornerRadius(s.height / 2)
    drawIntoCanvas { it.nativeCanvas.drawRoundRect(at.x, at.y, at.x + s.width, at.y + s.height, r.x, r.x, android.graphics.Paint().apply { isAntiAlias = true; this.color = color.toArgb(); setShadowLayer(9.dp.toPx(), 0f, 0f, color.copy(alpha = if (skin.light) .3f else .7f).toArgb()) }) }
    drawRoundRect(brush, at, s, r); shine(at, s, r)
}
private fun DrawScope.shine(at: Offset, s: Size, r: CornerRadius) = if (skin.dots) Unit else drawRoundRect(Brush.verticalGradient(listOf(Color.White.copy(if (skin.light) .38f else .42f), Color.Transparent), at.y, at.y + s.height * .6f), at, s, r)

/** The metal cap that marks today's value, with a lit index line. */
private fun DrawScope.cap(x: Float, y: Float, color: Color, upright: Boolean = true) {
    if (skin.dots) return mark(x, y, Tone.HEART.c, upright)
    val w = (if (upright) 16 else 30).dp.toPx(); val h = (if (upright) 34 else 14).dp.toPx(); val o = Offset(x - w / 2, y - h / 2)
    drawRoundRect(Color.Black.copy(if (skin.light) .16f else .45f), o + Offset(0f, 3.dp.toPx()), Size(w, h), CornerRadius(5.dp.toPx()))
    drawRoundRect(Brush.verticalGradient(listOf(MetalHi, MetalLo), o.y, o.y + h), o, Size(w, h), CornerRadius(5.dp.toPx()))
    if (skin.light) drawRoundRect(Muted.copy(.55f), o, Size(w, h), CornerRadius(5.dp.toPx()), Stroke(1.dp.toPx()))
    val line = Path().apply { if (upright) { moveTo(x, o.y + 6.dp.toPx()); lineTo(x, o.y + h - 6.dp.toPx()) } else { moveTo(o.x + 6.dp.toPx(), y); lineTo(o.x + w - 6.dp.toPx(), y) } }
    glow(line, color, 2.5.dp.toPx(), 6.dp.toPx())
}

@Composable
private fun Ends(vararg t: String) = Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) { t.forEach { Text(it, style = label()) } }
private fun day(d: LocalDate) = if (d == LocalDate.now()) "Today" else d.format(DAY)

/** Lets a screen reader move through a chart that others drag. */
private fun Modifier.stepper(now: String, move: (Int) -> Unit) = semantics {
    stateDescription = now
    customActions = listOf(CustomAccessibilityAction("Earlier") { move(-1); true }, CustomAccessibilityAction("Later") { move(1); true })
}

/** Scores already poured since the app started: they don't pour again each time you come back. */
private val poured = mutableSetOf<Int>()

/** A score whose digits are the glass: colour rises to the score, sloshes, and comes to rest. Nothing moves after that. */
@Composable
fun LiquidScore(value: Int, size: Int, spoken: String) {
    val color = if (value < 34) Bad else if (value >= 67) Tone.RECOVERY.c else if (skin.dots) Ink else Amber; val empty = if (skin.dots) lerp(Muted, PanelTop, .5f) else Muted
    val pen = rememberTextMeasurer(); val style = display(size); val text = remember(value, size, skin, LocalDensity.current) { pen.measure(value.toString(), style) }
    val t = remember(value) { Animatable(if (value in poured) 1f else 0f) }
    LaunchedEffect(value) { poured += value; t.animateTo(1f, tween(2400, easing = LinearEasing)) }
    val d = LocalDensity.current
    Canvas(Modifier.size(with(d) { text.size.width.toDp() }, with(d) { text.size.height.toDp() }).semantics { contentDescription = spoken }) {
        drawText(text, empty)
        val rise = 1 - Math.pow(1.0 - t.value, 4.0).toFloat(); val calm = (1 - t.value) * (1 - t.value)
        val base = text.firstBaseline; val tall = size.sp.toPx() * .72f // the height of a digit
        val top = base - tall * value / 100f * rise; val swing = 1.5.dp.toPx() + 8.dp.toPx() * calm
        val water = Path().apply {
            moveTo(0f, this@Canvas.size.height); var x = 0f
            while (x <= this@Canvas.size.width) { lineTo(x, top + swing * kotlin.math.sin(x / this@Canvas.size.width * 5f + t.value * 14f)); x += 3f }
            lineTo(this@Canvas.size.width, this@Canvas.size.height); close()
        }
        clipPath(water) { drawText(text, color) }
    }
}

// ---- Instruments -------------------------------------------------------------------------

/** 0 to 100. The thin marks are your own last 30 days, so today is read against you. [target] is hatched. */
@Composable
fun Scale(value: Int?, tone: Tone, past: List<Int> = emptyList(), target: IntRange? = null, spoken: String) {
    val grow by reveal(value)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(64.dp).semantics { contentDescription = spoken }) {
            val inset = 8.dp.toPx(); val y = 42.dp.toPx(); val h = 12.dp.toPx()
            fun x(v: Float) = inset + v / 100 * (size.width - 2 * inset)
            past.groupingBy { it }.eachCount().forEach { (v, n) -> val top = y - h - (4 + 5 * minOf(n, 4)).dp.toPx(); drawLine(Muted.copy(.75f), Offset(x(v.toFloat()), y - h), Offset(x(v.toFloat()), top), 1.5.dp.toPx(), StrokeCap.Round) }
            if (skin.dots) { val to = value?.let { x(it * grow) }; track(y, h, 0f, to ?: 0f, tone.c, target?.let { x(it.first.toFloat())..x(it.last.toFloat()) }); if (to != null) cap(to, y, tone.c); return@Canvas }
            drawRoundRect(Sunk, Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2)); drawRoundRect(Rule, Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2), Stroke(1.dp.toPx()))
            if (target != null) hatch(round(x(target.first.toFloat()), y - h / 2, x(target.last.toFloat()) - x(target.first.toFloat()), h, 3.dp.toPx()), tone.c.copy(.9f))
            if (value != null) {
                val to = x(value * grow)
                lit(Offset(0f, y - h / 2), Size(to, h), Brush.horizontalGradient(listOf(tone.deep, tone.c), 0f, to), tone.c); cap(to, y, tone.c)
            }
        }
        Ends("0", "50", "100")
    }
}

/** Today's value on your usual range: the lit stretch is usual, the cap is today. */
@Composable
fun Fader(m: Metric, v: Double, usual: ClosedFloatingPointRange<Double>?, status: String, modifier: Modifier = Modifier, open: Boolean = false) =
    Column(modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        val turn by animateFloatAsState(if (open) 180f else 0f, tween(OPEN_MS))
        Row(verticalAlignment = Alignment.CenterVertically) { Text(m.short, Modifier.weight(1f), style = body(16, Ink, 500)); Text(colon(m.show(v)), style = display(24)); Icon(Icons.Filled.KeyboardArrowDown, null, Modifier.padding(start = 6.dp).size(22.dp).rotate(turn), tint = Muted) }
        if (usual != null) Canvas(Modifier.fillMaxWidth().height(38.dp)) {
            val half = ((usual.endInclusive - usual.start) / 2).coerceAtLeast(.01); val mid = (usual.start + usual.endInclusive) / 2; val y = size.height / 2; val h = 8.dp.toPx(); val inset = 9.dp.toPx()
            fun x(q: Double) = inset + ((q - mid) / (half * 2.4) + 1).toFloat().coerceIn(0f, 2f) / 2 * (size.width - 2 * inset)
            if (skin.dots) { track(y, h, x(usual.start), x(usual.endInclusive), m.tone.c); mark(x(v), y, if (Insights.side(m, v, usual) != 0) Tone.HEART.c else Ink, true); return@Canvas }
            drawRoundRect(Sunk, Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2)); drawRoundRect(Rule, Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2), Stroke(1.dp.toPx()))
            drawRoundRect(Brush.horizontalGradient(listOf(m.tone.deep, m.tone.c.copy(.8f), m.tone.deep), x(usual.start), x(usual.endInclusive)), Offset(x(usual.start), y - h / 2), Size(x(usual.endInclusive) - x(usual.start), h), CornerRadius(h / 2))
            cap(x(v), y, if (Insights.side(m, v, usual) != 0) Amber else Ink)
        }
        Text(status, style = body(14, Muted))
    }

/** The live pulse as it comes in, newest on the right. A pause in the readings leaves a gap. */
@Composable
fun LiveTrace(trace: List<Pair<Long, Int>>, height: Int = 110) {
    if (trace.size < 2) return
    val lo = trace.minOf { it.second } - 5; val hi = maxOf(trace.maxOf { it.second } + 5, lo + 25)
    // Fills the width from the first minute on, then slides.
    val end = trace.last().first; val span = (end - trace.first().first).coerceIn(60_000, 600_000).toFloat()
    val slide by animateFloatAsState(end.mod(1_000_000_000L).toFloat(), tween(600)); val lag = (end.mod(1_000_000_000L) - slide).coerceIn(0f, 15_000f)
    Canvas(Modifier.fillMaxWidth().height(height.dp).semantics { contentDescription = "Live heart rate, ${trace.minOf { it.second }} to ${trace.maxOf { it.second }} bpm in the last ${((end - trace.first().first) / 60_000).coerceAtLeast(1)} minutes" }) {
        val pad = 12.dp.toPx(); dots()
        fun at(p: Pair<Long, Int>) = Offset(size.width - pad - (end - p.first - lag) / span * (size.width - 2 * pad), pad + (hi - p.second) / (hi - lo).toFloat() * (size.height - 2 * pad))
        val runs = mutableListOf<MutableList<Pair<Long, Int>>>()
        trace.forEach { p -> if (runs.isNotEmpty() && p.first - runs.last().last().first < 45_000) runs.last() += p else runs += mutableListOf(p) }
        clipRect { runs.forEach { r -> if (r.size == 1) drawCircle(Tone.HEART.c, 2.5.dp.toPx(), at(r[0])) else area(r.map(::at), Tone.HEART) }
            val c = at(trace.last()); drawCircle(Tone.HEART.c.copy(.25f), 10.dp.toPx(), c); drawCircle(Tone.HEART.c, 5.dp.toPx(), c) }
    }
}

/** One of the day's three figures: what it is, how much, and the week that led to it. Until there is a week, how far along it is.
 *  [open]: the last day still grows, so the way to it is drawn faint and doesn't look like a fall. */
@Composable
fun Gauge(name: String, figure: String?, line: String, part: Float?, tone: Tone, modifier: Modifier, week: List<Double?> = emptyList(), open: Boolean = false, click: (() -> Unit)?) {
    val grow by reveal(name)
    Column((if (click != null) modifier.press(bleed = 6, click = click) else modifier).padding(vertical = 8.dp).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name, style = body(15, Muted, 500))
        Text(figure ?: "–", style = display(if (!skin.dots) (if ((figure?.length ?: 0) > 5) 25 else 30) else when (figure?.length ?: 0) { in 0..3 -> 30; in 4..5 -> 25; else -> 21 }), maxLines = 1, softWrap = false)
        if (week.count { it != null } >= 3) Canvas(Modifier.fillMaxWidth().height(30.dp)) {
            val known = week.filterNotNull(); val lo = known.min(); val span = known.max() - lo; val pad = 5.dp.toPx()
            fun at(i: Int) = Offset(pad + (size.width - 2 * pad) * i / (week.size - 1), if (span <= 0) size.height / 2 else pad + (1 - (week[i]!! - lo) / span).toFloat() * (size.height - 2 * pad))
            val end = week.lastIndex; val runs = mutableListOf<MutableList<Int>>()
            week.indices.filter { week[it] != null && !(open && it == end) }.forEach { i -> if (runs.isNotEmpty() && runs.last().last() == i - 1) runs.last() += i else runs += mutableListOf(i) }
            clipRect(right = size.width * grow) {
                if (open && week[end] != null && week[end - 1] != null) drawLine(tone.c.copy(.45f), at(end - 1), at(end), 2.dp.toPx(), StrokeCap.Round, PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
                runs.forEach { r -> if (r.size == 1) drawCircle(tone.c, 1.6.dp.toPx(), at(r[0])) else glow(curve(r.map(::at)), tone.c, 2.2.dp.toPx(), 7.dp.toPx()) }
                if (week[end] != null) drawCircle(tone.c, 3.2.dp.toPx(), at(end))
            }
        } else Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            if (skin.dots) { track(size.height / 2, size.height, 0f, size.width * (part ?: 0f).coerceIn(0f, 1f) * grow, tone.c); return@Canvas }
            val r = CornerRadius(size.height / 2); drawRoundRect(Sunk, cornerRadius = r); drawRoundRect(Rule, cornerRadius = r, style = Stroke(1.dp.toPx()))
            if (part != null) (size.width * part.coerceIn(0f, 1f) * grow).coerceAtLeast(size.height).let { w -> drawRoundRect(Brush.horizontalGradient(listOf(tone.weak, tone.c), 0f, w), size = Size(w, size.height), cornerRadius = r) }
        }
        Text(line, style = body(13, Muted))
    }
}

/** Light round the edge of a live card: it swells with each new reading and fades, so nothing runs while nothing arrives. */
@Composable
fun Modifier.beat(reading: Any?, corner: Int = 28): Modifier {
    val b = remember { Animatable(0f) }; val still = remember { Animatable(0f) }
    LaunchedEffect(reading) { if (reading != null) { b.snapTo(1f); still.snapTo(0f); kotlinx.coroutines.coroutineScope { val turn = this; turn.launch { still.animateTo(1f, tween(1600, easing = LinearOutSlowInEasing)) }; b.animateTo(0f, tween(1600, easing = LinearOutSlowInEasing)) } } }
    return drawWithContent {
        drawContent(); val w = 2.dp.toPx(); val k = .45f + .55f * b.value; val r = CornerRadius(corner.dp.toPx()); val turn = still.value * 360f
        val at = Math.toRadians(turn - 135.0); val far = size.maxDimension / 2; val dir = Offset(kotlin.math.cos(at).toFloat(), kotlin.math.sin(at).toFloat()) * far
        val line = Brush.linearGradient(listOf(Tone.HEART.c.copy(k), Tone.NIGHT.c.copy(.25f * k), Tone.MOVE.c.copy(.7f * k)), center + dir, center - dir)
        for ((wide, strength) in listOf(9f to .10f, 5f to .18f, 1f to 1f)) drawRoundRect(line, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), r, alpha = strength, style = Stroke(w * wide))
    }
}

/** The day's shape: each corner is a score out of 100, filled for today over a dashed outline of your last week. */
@Composable
fun Radar(corners: List<Triple<String, Float, Float?>>, tone: Tone) {
    val grow by reveal(Unit); val pen = rememberTextMeasurer(); val name = body(14, Muted, 500); val num = body(16, Ink, 600)
    Canvas(Modifier.fillMaxWidth().height(250.dp).semantics { contentDescription = corners.joinToString { (n, v, w) -> "$n ${v.toInt()}" + if (w != null) ", week ${w.toInt()}" else "" } }) {
        val mid = Offset(size.width / 2, size.height * .56f); val far = minOf(size.width * .29f, size.height * .37f); val n = corners.size
        fun at(i: Int, v: Float) = (Math.PI * 2 * i / n - Math.PI / 2).let { a -> Offset(mid.x + (Math.cos(a) * far * v / 100).toFloat(), mid.y + (Math.sin(a) * far * v / 100).toFloat()) }
        fun web(v: (Int) -> Float) = Path().apply { repeat(n) { i -> at(i, v(i)).let { if (i == 0) moveTo(it.x, it.y) else lineTo(it.x, it.y) } }; close() }
        listOf(25f, 50f, 75f, 100f).forEach { r -> drawPath(web { r }, Rule, style = Stroke(1.dp.toPx())) }
        repeat(n) { drawLine(Rule, mid, at(it, 100f), 1.dp.toPx()) }
        val today = web { corners[it].second.coerceIn(4f, 100f) * grow }
        drawPath(today, Brush.radialGradient(listOf(tone.c.copy(.12f), tone.c.copy(.42f)), mid, far)); hatch(today, tone.c.copy(.16f), 7.dp.toPx(), 1.dp.toPx()); glow(today, tone.c, 2.5.dp.toPx())
        if (corners.all { it.third != null }) drawPath(web { corners[it].third!! }, Soft, style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 5.dp.toPx()))))
        corners.forEachIndexed { i, (label, v, _) ->
            drawCircle(tone.c, 4.dp.toPx(), at(i, v.coerceIn(4f, 100f) * grow))
            val a = pen.measure(label, name); val b = pen.measure(v.toInt().toString(), num); val o = at(i, 100f); val gap = 12.dp.toPx(); val w = maxOf(a.size.width, b.size.width); val h = a.size.height + b.size.height
            val x = if (o.x < mid.x - 4) o.x - gap - w else if (o.x > mid.x + 4) o.x + gap else o.x - w / 2f
            val y = if (o.y < mid.y - far * .9f) o.y - h - 6.dp.toPx() else if (o.y > mid.y + far * .7f) o.y - h * .3f else o.y - h / 2f
            val left = x.coerceIn(0f, size.width - w)
            drawText(b, topLeft = Offset(left + (w - b.size.width) / 2f, y)); drawText(a, topLeft = Offset(left + (w - a.size.width) / 2f, y + b.size.height))
        }
    }
}

/** What each night was made of, stacked from deep at the bottom to light at the top. Tap or drag to read a night. */
@Composable
fun StageNights(days: Days, to: LocalDate, need: Double) {
    val dates = (13L downTo 0L).map { to.minusDays(it) }.filter { d -> days[d].orEmpty().let { Metric.DEEP in it && Metric.REM in it && Metric.SLEEP in it } }
    if (dates.size < 2) return
    var picked by remember(dates) { mutableIntStateOf(dates.lastIndex) }; val grow by reveal(Unit)
    val d = dates[picked]; val v = days.getValue(d)
    fun parts(x: Map<Metric, Double>) = listOf(x.getValue(Metric.DEEP), x.getValue(Metric.REM), (x.getValue(Metric.SLEEP) - x.getValue(Metric.DEEP) - x.getValue(Metric.REM)).coerceAtLeast(0.0))
    val top = maxOf(need, dates.maxOf { days.getValue(it).getValue(Metric.SLEEP) }) * 1.06
    Row(verticalAlignment = Alignment.Bottom) { Text(colon(hm(v.getValue(Metric.SLEEP))), Modifier.weight(1f), style = display(36)); Text(day(d), Modifier.padding(bottom = 5.dp), style = body(15, Muted)) }
    Row(Modifier.fillMaxWidth()) { listOf("Deep", "REM", "Light").zip(parts(v)).forEachIndexed { i, (n, h) -> Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.padding(end = 6.dp).size(10.dp)) { drawRoundRect(Color(skin.stages[i]), cornerRadius = CornerRadius(3.dp.toPx())) }; Column { Text(n, style = body(13, Muted)); Text(hm(h), style = body(15, Ink, 600)) } } } }
    Canvas(Modifier.fillMaxWidth().height(170.dp).semantics { contentDescription = "Sleep stages for ${dates.size} nights" }
        .pointerInput(dates) { detectTapGestures { o -> picked = (o.x / size.width * dates.size).toInt().coerceIn(dates.indices) } }
        .pointerInput(dates) { detectHorizontalDragGestures { c, _ -> c.consume(); picked = (c.position.x / size.width * dates.size).toInt().coerceIn(dates.indices) } }
        .stepper("${day(d)}, ${hm(v.getValue(Metric.SLEEP))}") { picked = (picked + it).coerceIn(dates.indices) }) {
        dots(); val slot = size.width / dates.size; val w = minOf(slot * .62f, 26.dp.toPx()); val gap = 2.dp.toPx()
        dates.forEachIndexed { i, x -> var y = size.height; val fade = if (i == picked) 1f else .5f
            parts(days.getValue(x)).forEachIndexed { k, h -> val tall = (h / top * size.height).toFloat() * grow
                if (tall > gap) block(slot * i + (slot - w) / 2, y - tall, w, tall - gap, 4.dp.toPx(), Color(skin.stages[k]).copy(fade)); y -= tall } }
        val line = size.height - (need / top * size.height).toFloat()
        drawLine(Soft, Offset(0f, line), Offset(size.width, line), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
    }
    Ends(day(dates.first()), day(dates.last()))
}

/** Shares of the way from your resting to your highest pulse. By sports science 40 to 60% is moderate and 60% already vigorous. */
val ZONES = listOf("Easy", "Zone 1, moderate", "Zone 2, vigorous", "Zone 3, hard", "Zone 4, very hard", "Zone 5, near your top")
/** 0 below zone 1, then 1 to 5. */
fun zoneOf(bpm: Double, rest: Double, top: Double): Int { val x = (bpm - rest) / (top - rest) + 1e-9; return if (x < .5) 0 else ((x - .4) * 10).toInt().coerceIn(1, 5) }

/** The pulse while asleep, five minutes at a time. A gap stays a gap. [from] is hours after midnight, negative before. */
@Composable
fun NightPulse(from: Double, v: List<Double?>) {
    val known = v.indices.filter { v[it] != null }; val low = known.minBy { v[it]!! }; var pick by remember(v) { mutableIntStateOf(low) }; val grow by reveal(v)
    val lo = v[low]!! - 3; val hi = known.maxOf { v[it]!! } + 3; val end = (v.size - 1).coerceAtLeast(1).toFloat()
    fun near(x: Float) = (x * end).toInt().coerceIn(v.indices).let { i -> known.minBy { abs(it - i) } }
    fun at(i: Int) = clock(from + i / 12.0)
    Row(verticalAlignment = Alignment.Bottom) { Text(colon("${v[pick]!!.f(0)} bpm"), Modifier.weight(1f), style = display(44)); Text(if (pick == low) "Lowest, ${at(pick)}" else at(pick), Modifier.padding(bottom = 6.dp), style = body(15, Muted)) }
    Canvas(Modifier.fillMaxWidth().height(150.dp).semantics { contentDescription = "Heart rate while asleep, lowest ${v[low]!!.f(0)} beats per minute at ${at(low)}" }
        .pointerInput(v) { detectTapGestures { o -> pick = near(o.x / size.width) } }
        .pointerInput(v) { detectHorizontalDragGestures { c, _ -> pick = near(c.position.x / size.width) } }
        .stepper("${at(pick)}, ${v[pick]!!.f(0)} beats per minute") { pick = known[(known.indexOf(pick) + 3 * it).coerceIn(known.indices)] }) {
        val e = 8.dp.toPx(); fun p(i: Int) = Offset(e + (size.width - 2 * e) * i / end, e + ((hi - v[i]!!) / (hi - lo)).toFloat() * (size.height - 2 * e))
        dots()
        val runs = mutableListOf<MutableList<Int>>(); known.forEach { i -> if (runs.isNotEmpty() && i - runs.last().last() <= 2) runs.last() += i else runs += mutableListOf(i) }
        clipRect(right = size.width * grow) { runs.forEach { r -> if (r.size == 1) drawCircle(Tone.NIGHT.c, 2.dp.toPx(), p(r[0])) else area(r.map(::p), Tone.NIGHT) } }
        if (pick != low) drawCircle(Tone.NIGHT.c, 4.dp.toPx(), p(low), style = Stroke(2.dp.toPx()))
        p(pick).let { c -> drawCircle(Paper, 7.dp.toPx(), c); drawCircle(Tone.NIGHT.c, 5.dp.toPx(), c) }
    }
    Ends(clock(from), clock(from + v.size / 12.0))
}

/** Time in each heart-rate zone, longest bar first to read against the rest. */
@Composable
fun ZoneBars(minutes: List<Int>) {
    val grow by reveal(Unit); val most = minutes.max().coerceAtLeast(1)
    ZONES.zip(minutes).forEachIndexed { i, (name, m) ->
        Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row { Text(name, Modifier.weight(1f), style = body(15, if (m > 0) Ink else Muted)); Text(if (m == 0) "–" else hm(m / 60.0), style = body(15, Ink, 600)) }
            Canvas(Modifier.fillMaxWidth().height(10.dp)) {
                if (skin.dots) { track(size.height / 2, size.height * .8f, 0f, size.width * m / most * grow, lerp(Tone.HEART.weak, Tone.HEART.c, i / 5f)); return@Canvas }
                val r = CornerRadius(size.height / 2); drawRoundRect(Sunk, cornerRadius = r); drawRoundRect(Rule, cornerRadius = r, style = Stroke(1.dp.toPx()))
                if (m > 0) { val w = (size.width * m / most * grow).coerceAtLeast(size.height); val c = lerp(Tone.HEART.weak, Tone.HEART.c, i / 5f)
                    drawRoundRect(Brush.horizontalGradient(listOf(c.copy(.55f), c), 0f, w), size = Size(w, size.height), cornerRadius = r); hatch(round(0f, 0f, w, size.height, size.height / 2), Paper.copy(.12f), 6.dp.toPx(), 1.5.dp.toPx()) }
            }
        }
    }
}

/** Percent of battery used on each day. */
@Composable
fun UseBars(days: List<Pair<String, Double>>) {
    val grow by reveal(Unit); val most = days.maxOf { it.second }.coerceAtLeast(1.0)
    days.forEach { (name, v) -> Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Text(name, Modifier.widthIn(min = 44.dp), style = body(15, Muted, 500))
        Canvas(Modifier.weight(1f).height(10.dp)) { if (skin.dots) { track(size.height / 2, size.height * .8f, 0f, if (v >= .5) size.width * (v / most).toFloat() * grow else 0f, Tone.RECOVERY.c); return@Canvas }
            val r = CornerRadius(size.height / 2); drawRoundRect(Sunk, cornerRadius = r); drawRoundRect(Rule, cornerRadius = r, style = Stroke(1.dp.toPx()))
            if (v >= .5) { val w = (size.width * (v / most).toFloat() * grow).coerceAtLeast(size.height); drawRoundRect(Brush.horizontalGradient(listOf(Tone.RECOVERY.c.copy(.55f), Tone.RECOVERY.c), 0f, w), size = Size(w, size.height), cornerRadius = r) } }
        Text("${v.f(0)}%", Modifier.widthIn(min = 40.dp), style = body(15, Ink, 600)) } }
}

/** Seven upright faders, one per day. */
@Composable
fun WeekFaders(week: List<Pair<LocalDate, Int?>>, selected: LocalDate, tone: Tone, pick: (LocalDate) -> Unit) {
    val grow by reveal(Unit)
    Row { week.forEach { (d, v) ->
        Column(Modifier.weight(1f).press { pick(d) }.padding(vertical = 6.dp).semantics(mergeDescendants = true) { contentDescription = "${d.format(DAY)}, recovery ${v ?: "not available"}" },
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(v?.toString() ?: "–", style = body(15, if (d == selected) Ink else Muted, 600))
            Canvas(Modifier.size(34.dp, 120.dp)) {
                val w = 6.dp.toPx(); val x = size.width / 2; val pad = 8.dp.toPx(); val span = size.height - 2 * pad
                if (skin.dots) { cells(x - w, 0f, 2 * w, size.height, Rule); if (v != null) cells(x - w, size.height * (1 - v / 100f * grow), 2 * w, size.height * v / 100f * grow, if (d == selected) (if (v < 34) Bad else tone.c) else tone.c.copy(.45f)); return@Canvas }
                drawRoundRect(Sunk, Offset(x - w / 2, 0f), Size(w, size.height), CornerRadius(w)); drawRoundRect(Rule, Offset(x - w / 2, 0f), Size(w, size.height), CornerRadius(w), Stroke(1.dp.toPx()))
                if (v != null) { val y = pad + (1 - v / 100f * grow) * span; val on = d == selected
                    drawRoundRect(tone.c.copy(if (on) 1f else .4f), Offset(x - w / 2, y), Size(w, size.height - y), CornerRadius(w)); cap(x, y, if (on) tone.c else tone.c.copy(.6f), false) }
            }
            Text(d.format(DateTimeFormatter.ofPattern("EEE")), style = body(13, if (d == selected) Ink else Muted, if (d == selected) 600 else 400))
        }
    } }
}

// ---- Charts ------------------------------------------------------------------------------

/** One line, one axis. A missing day leaves a gap. Drag, or use the arrow keys, to read any day; the hatched band is your usual range.
 *  [inPlace] is for a chart opened under its own figure: the value rides above the cursor instead of repeating the big number. */
@Composable
fun TrendChart(name: String, tone: Tone, pts: List<Pair<LocalDate, Double>>, from: LocalDate, to: LocalDate, usual: ClosedFloatingPointRange<Double>?, show: (Double) -> String, inPlace: Boolean = false, grows: Boolean = false) {
    var picked by remember(pts) { mutableIntStateOf(pts.lastIndex) }
    val grow by reveal(name to from)
    val sel = pts[picked.coerceIn(pts.indices)]
    val span = (to.toEpochDay() - from.toEpochDay()).coerceAtLeast(1).toFloat()
    val lo = minOf(pts.minOf { it.second }, usual?.start ?: Double.MAX_VALUE); val hi = maxOf(pts.maxOf { it.second }, usual?.endInclusive ?: -Double.MAX_VALUE)
    fun x(d: LocalDate) = (d.toEpochDay() - from.toEpochDay()) / span
    val touch = remember { MutableInteractionSource() }; val feel = LocalHapticFeedback.current
    fun go(i: Int) { val to = i.coerceIn(pts.indices); if (to != picked) { picked = to; feel.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }
    // The cursor snaps from day to day without overshooting.
    val along by animateFloatAsState(x(sel.first), spring(Spring.DampingRatioNoBouncy, Spring.StiffnessHigh)); val high by animateFloatAsState(sel.second.toFloat(), spring(Spring.DampingRatioNoBouncy, Spring.StiffnessHigh))
    if (inPlace) Row(Modifier.fillMaxWidth().layout { m, c ->
        val p = m.measure(c.copy(minWidth = 0)); val e = 14.dp.toPx()
        layout(c.maxWidth, p.height) { p.place((e + along * (c.maxWidth - 2 * e) - p.width / 2).toInt().coerceIn(0, maxOf(0, c.maxWidth - p.width)), 0) }
    }.background(Sunk, RoundedCornerShape(10.dp)).border(1.dp, Rule, RoundedCornerShape(10.dp)).padding(horizontal = 12.dp, vertical = 5.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(show(sel.second), style = body(16, Ink, 600)); Text(day(sel.first), style = body(14, Muted)) }
    else Row(verticalAlignment = Alignment.Bottom) { Text(colon(show(sel.second)), Modifier.weight(1f), style = display(44)); Text(day(sel.first), Modifier.padding(bottom = 6.dp), style = body(15, Muted)) }
    Canvas(Modifier.fillMaxWidth().height(if (inPlace) 150.dp else 210.dp).ring(touch).onKeyEvent { k ->
        val to = when (k.key) { Key.DirectionLeft -> picked - 1; Key.DirectionRight -> picked + 1; Key.MoveHome -> 0; Key.MoveEnd -> pts.lastIndex; else -> return@onKeyEvent false }
        if (k.type == KeyEventType.KeyDown) go(to); true
    }.focusable(interactionSource = touch).semantics { contentDescription = "$name from ${show(pts.minOf { it.second })} to ${show(pts.maxOf { it.second })}, latest ${show(pts.last().second)}" }
        .pointerInput(pts, from, to) { val e = 14.dp.toPx(); detectTapGestures { o -> go(pts.indices.minBy { abs(e + x(pts[it].first) * (size.width - 2 * e) - o.x) }) } }
        .pointerInput(pts, from, to) { val e = 14.dp.toPx(); detectHorizontalDragGestures { c, _ -> c.consume(); go(pts.indices.minBy { abs(e + x(pts[it].first) * (size.width - 2 * e) - c.position.x) }) } }
        .stepper("${day(sel.first)}, ${show(sel.second)}") { go(picked + it) }) {
        val pad = 14.dp.toPx()
        fun y(v: Double) = if (hi == lo) size.height / 2 else pad + ((hi - v) / (hi - lo)).toFloat() * (size.height - 2.4f * pad)
        fun at(p: Pair<LocalDate, Double>) = Offset(pad + x(p.first) * (size.width - 2 * pad), y(p.second))
        dots()
        if (usual != null) round(0f, y(usual.endInclusive), size.width, y(usual.start) - y(usual.endInclusive), 6.dp.toPx()).let { drawPath(it, tone.c.copy(.06f)); hatch(it, tone.c.copy(.16f), 8.dp.toPx(), 1.dp.toPx()) }
        val runs = mutableListOf<MutableList<Pair<LocalDate, Double>>>()
        pts.forEach { p -> if (runs.isNotEmpty() && p.first.toEpochDay() - runs.last().last().first.toEpochDay() == 1L) runs.last() += p else runs += mutableListOf(p) }
        clipRect(right = size.width * grow) { runs.forEach { r -> if (r.size == 1) drawCircle(tone.c, 2.5.dp.toPx(), at(r[0])) else area(r.map(::at), tone) } }
        val c = Offset(pad + along * (size.width - 2 * pad), y(high.toDouble()))
        drawLine(Muted.copy(.7f), Offset(c.x, 0f), Offset(c.x, size.height), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        drawCircle(tone.c.copy(.25f), 11.dp.toPx(), c); drawCircle(Paper, 7.dp.toPx(), c); drawCircle(tone.c, 5.dp.toPx(), c)
    }
    Ends(from.format(DAY), day(to))
    // Steps and effort still grow today, so an unfinished day would pull the average down.
    val whole = if (grows && pts.size > 1 && pts.last().first == LocalDate.now()) pts.dropLast(1) else pts
    Row(Modifier.fillMaxWidth()) { listOf("Low" to whole.minOf { it.second }, "Average" to whole.map { it.second }.average(), "High" to whole.maxOf { it.second }).forEach { (k, v) -> Column(Modifier.weight(1f)) { Text(k, style = body(14, Muted)); Text(show(v), style = body(16, Ink, 600)) } } }
    if (usual != null) Note(if (skin.dots) "Dotted band: your usual range" else "Striped band: your usual range", Muted)
}

/** Steps per day. Tap a bar to read it. Hatched: added by the phone while the band was off. */
@Composable
fun StepsChart(days: Days, phone: (LocalDate) -> Double, to: LocalDate, goal: Double) {
    val dates = (13L downTo 0L).map { to.minusDays(it) }
    var chosen by remember(to) { mutableStateOf<LocalDate?>(null) }
    val sel = chosen ?: dates.last { days[it]?.containsKey(Metric.STEPS) == true || it == dates.first() }
    val top = maxOf(dates.maxOf { days[it]?.get(Metric.STEPS) ?: 0.0 }, goal) * 1.08; val grow by reveal(Unit)
    Row(verticalAlignment = Alignment.Bottom) { Text(days[sel]?.get(Metric.STEPS)?.let(::steps) ?: "–", Modifier.weight(1f), style = display(44)); Text(day(sel), Modifier.padding(bottom = 6.dp), style = body(15, Muted)) }
    Canvas(Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = "Steps for the last 14 days. " + dates.joinToString { d -> "${d.format(DAY)}: ${days[d]?.get(Metric.STEPS)?.let(::steps) ?: "no data"}" } }
        .pointerInput(to) { detectTapGestures { o -> chosen = dates[(o.x / size.width * 14).toInt().coerceIn(0, 13)] } }
        .pointerInput(to) { detectHorizontalDragGestures { c, _ -> chosen = dates[(c.position.x / size.width * 14).toInt().coerceIn(0, 13)] } }
        .stepper("${day(sel)}, ${days[sel]?.get(Metric.STEPS)?.let(::steps) ?: "no data"}") { chosen = dates[(dates.indexOf(sel) + it).coerceIn(0, 13)] }) {
        dots()
        val slot = size.width / 14; val w = minOf(slot * .66f, 22.dp.toPx()); val r = 4.dp.toPx()
        dates.forEachIndexed { i, d ->
            val v = days[d]?.get(Metric.STEPS); val x = slot * i + (slot - w) / 2
            if (v == null) { drawLine(Rule, Offset(x, size.height - 1.dp.toPx()), Offset(x + w, size.height - 1.dp.toPx()), 2.dp.toPx()); return@forEachIndexed }
            val h = (v / top * grow).toFloat() * size.height; val on = d == sel; val body = round(x, size.height - h, w, h, r); val a = if (on) 1f else .5f
            if (skin.dots) { val more = (phone(d).coerceIn(0.0, v) / top * grow).toFloat() * size.height; cells(x, size.height - h, w, h, Tone.MOVE.c.copy(a * .45f)); if (h - more > 1f) clipRect(top = size.height - h + more) { cells(x, size.height - h, w, h, Tone.MOVE.c.copy(a)) }; return@forEachIndexed }
            if (on) glow(body, Tone.MOVE.c.copy(.5f), 1.dp.toPx())
            val extra = (phone(d).coerceIn(0.0, v) / top * grow).toFloat() * size.height
            clipRect(top = size.height - h + extra) { drawPath(body, Brush.verticalGradient(listOf(Tone.MOVE.c.copy(a), Tone.MOVE.deep.copy(a * .7f)), size.height - h, size.height)) }
            if (extra > 0) clipRect(bottom = size.height - h + extra) { drawPath(body, Tone.MOVE.c.copy(a * .25f)); hatch(body, Tone.MOVE.c.copy(a)) }
        }
        val g = size.height - (goal / top).toFloat() * size.height
        drawLine(Soft.copy(.8f), Offset(0f, g), Offset(size.width, g), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
    }
    Ends(dates.first().format(DAY), day(to))
}

/** Each night from falling asleep to waking, on a 6 pm to noon axis. */
@Composable
fun SleepSchedule(days: Days, to: LocalDate) {
    val dates = (13L downTo 0L).map { to.minusDays(it) }; val grow by reveal(Unit); val feel = LocalHapticFeedback.current
    var pick by remember(to) { mutableIntStateOf(13) }; fun go(i: Int) { val n = i.coerceIn(0, 13); if (n != pick) { pick = n; feel.performHapticFeedback(HapticFeedbackType.TextHandleMove) } }
    val lit by animateFloatAsState(pick.toFloat(), tween(200)); val got = days[dates[pick]].orEmpty()
    Column { Text(if (Metric.BED in got && Metric.WAKE in got) "${clock(got.getValue(Metric.BED))} to ${clock(got.getValue(Metric.WAKE))}" else "No sleep times", style = display(26, weight = 500, dots = false)); Text(day(dates[pick]), style = body(15, Muted)) }
    Row(Modifier.height(200.dp)) {
        Column(Modifier.fillMaxHeight().padding(end = 10.dp), Arrangement.SpaceBetween) { listOf("6 pm", "12 am", "6 am", "12 pm").forEach { Text(it, style = body(13, Muted)) } }
        Canvas(Modifier.weight(1f).fillMaxHeight().padding(vertical = 9.dp).semantics { contentDescription = "Sleep times for 14 nights. " + dates.joinToString { d ->
            val n = days[d].orEmpty(); if (Metric.BED in n && Metric.WAKE in n) "${d.format(DAY)}: ${clock(n.getValue(Metric.BED))} to ${clock(n.getValue(Metric.WAKE))}" else "${d.format(DAY)}: no times" } }
            .pointerInput(to) { detectTapGestures { go((it.x / size.width * 14).toInt()) } }
            .pointerInput(to) { detectHorizontalDragGestures { c, _ -> go((c.position.x / size.width * 14).toInt()) } }
            .stepper(day(dates[pick])) { go(pick + it) }) {
            dots()
            val slot = size.width / 14; val w = slot * .5f
            fun y(h: Double) = ((h + 6) / 18).toFloat().coerceIn(0f, 1f) * size.height
            dates.forEachIndexed { i, d ->
                val b = days[d]?.get(Metric.BED); val k = days[d]?.get(Metric.WAKE); val x = slot * i + (slot - w) / 2
                if (b == null || k == null) { drawLine(Rule, Offset(x, y(3.0)), Offset(x + w, y(3.0)), 2.dp.toPx()); return@forEachIndexed }
                val bar = round(x, y(b), w, ((y(k) - y(b)) * grow).coerceAtLeast(w), w / 2); val last = abs(i - lit) < .5f
                if (skin.dots) { cells(x, y(b), w, ((y(k) - y(b)) * grow).coerceAtLeast(w), if (last) Ink else Tone.NIGHT.c.copy(.7f)); return@forEachIndexed }
                if (last) glow(bar, Tone.NIGHT.c.copy(.5f), 1.dp.toPx())
                drawPath(bar, Brush.verticalGradient(listOf(Tone.NIGHT.c.copy(if (last) 1f else .6f), Tone.NIGHT.deep.copy(if (last) 1f else .6f)), y(b), y(k)))
            }
        }
    }
    Ends(dates.first().format(DAY), day(to))
}

/** Tonight's planned sleep between 6 pm and noon. The thin marks are when you fell asleep and woke on the last 14 days. */
@Composable
fun SleepWindow(days: Days, date: LocalDate, bed: Double, wake: Double, move: (Double) -> Unit) {
    if (bed < -6 || wake > 12 || wake <= bed) return
    val feel = LocalHapticFeedback.current; val at by rememberUpdatedState(wake); val send by rememberUpdatedState(move); val long by rememberUpdatedState(wake - bed)
    fun go(v: Double) { val to = (Math.round(v * 12) / 12.0).coerceIn(maxOf(3.0, long - 6), 12.0); if (abs(to - at) > .01) { feel.performHapticFeedback(HapticFeedbackType.TextHandleMove); send(to) } }
    val grow by reveal(Unit); val near = (0L..13L).mapNotNull { days[date.minusDays(it)] }; val past = near.mapNotNull { it[Metric.BED] } + near.mapNotNull { it[Metric.WAKE] }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(Modifier.fillMaxWidth().height(58.dp).semantics { contentDescription = "Planned sleep, ${clock(bed)} to ${clock(wake)}" }
            .pointerInput(Unit) { var from = 0.0; var run = 0f; detectHorizontalDragGestures(onDragStart = { from = at; run = 0f }) { c, d -> c.consume(); run += d; go(from + run / size.width * 18) } }
            .stepper("Wake at ${clock(wake)}") { go(at + it * .25) }) {
            val inset = 8.dp.toPx(); val y = 40.dp.toPx(); val h = 16.dp.toPx()
            fun x(v: Double) = inset + ((v + 6) / 18).toFloat().coerceIn(0f, 1f) * (size.width - 2 * inset)
            past.filter { it in -6.0..12.0 }.forEach { drawLine(Muted.copy(.6f), Offset(x(it), y - h), Offset(x(it), y - h - 10.dp.toPx()), 1.5.dp.toPx(), StrokeCap.Round) }
            if (skin.dots) { val end = x(bed) + (x(wake) - x(bed)) * grow; track(y, h, x(bed), end, Ink); cap(end, y, Ink); return@Canvas }
            drawRoundRect(Sunk, Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2)); drawRoundRect(Rule, Offset(0f, y - h / 2), Size(size.width, h), CornerRadius(h / 2), Stroke(1.dp.toPx()))
            val w = (x(wake) - x(bed)) * grow
            drawRoundRect(Brush.horizontalGradient(listOf(Tone.NIGHT.deep, Tone.NIGHT.c), x(bed), x(wake)), Offset(x(bed), y - h / 2), Size(w, h), CornerRadius(h / 2))
            cap(x(bed) + w, y, Tone.NIGHT.c)
        }
        Ends("6 pm", "3 am", "12 pm")
    }
}

/** Last night's stages as one bar. Awake is hatched, so it never depends on colour alone. */
@Composable
fun StageBar(parts: List<Triple<String, Double, Color>>) {
    val grow by reveal(parts)
    Canvas(Modifier.fillMaxWidth().height(44.dp).semantics { contentDescription = parts.joinToString { "${it.first} ${hm(it.second)}" } }) {
        val gap = 3.dp.toPx(); val sum = parts.sumOf { it.second }; val room = size.width - gap * (parts.size - 1); var x = 0f
        clipRect(right = size.width * grow) { parts.forEach { (n, v, c) -> val w = (v / sum).toFloat() * room; val s = round(x, 0f, w, size.height, 5.dp.toPx())
            if (skin.dots) cells(x, 0f, w, size.height, c) else if (n == "Awake") { drawPath(s, c.copy(.2f)); hatch(s, c) } else { drawPath(s, c); shine(Offset(x, 0f), Size(w, size.height), CornerRadius(5.dp.toPx())) }; x += w + gap } }
    }
}

/** Blood oxygen from falling asleep to waking. Every dot is one reading; a line joins those close together. */
@Composable
fun OxygenChart(o: RepProtocol.Oxygen) {
    val pts = o.points; val tone = Metric.SPO2.tone; val lo = minOf(90, pts.minOf { it.second } - 1); val grow by reveal(o.from)
    var pick by remember(o) { mutableIntStateOf(pts.indexOf(o.lowest)) }; val p = pts[pick.coerceIn(pts.indices)]
    val all = java.time.Duration.between(o.from, o.to).seconds.coerceAtLeast(1).toFloat(); fun part(t: java.time.LocalDateTime) = java.time.Duration.between(o.from, t).seconds / all
    fun h(t: java.time.LocalDateTime) = clock(t.hour + t.minute / 60.0)
    fun find(x: Float) = pts.indices.minBy { abs(part(pts[it].first) - x) }
    Row(verticalAlignment = Alignment.Bottom) { Text(colon("${p.second}%"), Modifier.weight(1f), style = display(44)); Text(h(p.first), Modifier.padding(bottom = 6.dp), style = body(15, Muted)) }
    Canvas(Modifier.fillMaxWidth().height(130.dp).semantics { contentDescription = "Blood oxygen through the night, ${pts.minOf { it.second }} to ${pts.maxOf { it.second }} percent" }
        .pointerInput(o) { detectTapGestures { q -> pick = find(q.x / size.width) } }.pointerInput(o) { detectHorizontalDragGestures { c, _ -> pick = find(c.position.x / size.width) } }
        .stepper("${h(p.first)}, ${p.second} percent") { pick = (pick + it).coerceIn(pts.indices) }) {
        val pad = 8.dp.toPx(); fun y(v: Double) = pad + ((100 - v) / (100 - lo)).toFloat() * (size.height - 2 * pad)
        fun at(q: Pair<java.time.LocalDateTime, Int>) = Offset(pad + part(q.first) * (size.width - 2 * pad), y(q.second.toDouble()))
        dots(); val runs = mutableListOf<MutableList<Pair<java.time.LocalDateTime, Int>>>()
        pts.forEach { q -> if (runs.isNotEmpty() && java.time.Duration.between(runs.last().last().first, q.first).toMinutes() <= 30) runs.last() += q else runs += mutableListOf(q) }
        clipRect(right = size.width * grow) { runs.forEach { r -> if (r.size > 1) area(r.map(::at), tone) }; pts.forEach { drawCircle(tone.c, 2.dp.toPx(), at(it)) } }
        if (o.enough) drawLine(Muted.copy(.7f), Offset(0f, y(o.average)), Offset(size.width, y(o.average)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        at(p).let { c -> drawCircle(Paper, 7.dp.toPx(), c); drawCircle(tone.c, 5.dp.toPx(), c) }
    }
    Ends(h(o.from), h(o.to))
}

/** Heart rate through one day, every five minutes. Gaps mean no reading. */
@Composable
fun PulseChart(v: List<Double?>) {
    val real = v.filterNotNull(); val lo = minOf(45.0, real.min()); val hi = maxOf(120.0, real.max()); val grow by reveal(Unit)
    var pick by remember(v) { mutableIntStateOf(v.indexOfLast { it != null }) }
    val known = v.indices.filter { v[it] != null }
    // Over a gap it says so, instead of jumping to a reading from another time.
    fun near(x: Float) = (x * 287f).toInt().coerceIn(0, 287).let { i -> known.minBy { abs(it - i) }.takeIf { abs(it - i) <= 2 } ?: i }
    Row(verticalAlignment = Alignment.Bottom) { Text(colon(v[pick]?.let { "${it.f(0)} bpm" } ?: "No reading"), Modifier.weight(1f), style = display(44)); Text(clock(pick / 12.0), Modifier.padding(bottom = 6.dp), style = body(15, Muted)) }
    Canvas(Modifier.fillMaxWidth().height(170.dp).semantics { contentDescription = "Heart rate through the day, ${real.min().f(0)} to ${real.max().f(0)} beats per minute" }
        .pointerInput(v) { detectTapGestures { o -> pick = near(o.x / size.width) } }
        .pointerInput(v) { detectHorizontalDragGestures { c, _ -> pick = near(c.position.x / size.width) } }
        .stepper("${clock(pick / 12.0)}, ${v[pick]?.let { "${it.f(0)} beats per minute" } ?: "no reading"}") { pick = known[(known.indexOfLast { k -> k <= pick } + 6 * it).coerceIn(known.indices)] }) {
        fun at(i: Int) = Offset(size.width * i / 287f, 10.dp.toPx() + ((hi - v[i]!!) / (hi - lo)).toFloat() * (size.height - 20.dp.toPx()))
        dots()
        val runs = mutableListOf<MutableList<Int>>()
        known.forEach { i -> if (runs.isNotEmpty() && i - runs.last().last() <= 2) runs.last() += i else runs += mutableListOf(i) }
        clipRect(right = size.width * grow) { runs.forEach { r -> if (r.size == 1) drawCircle(Tone.HEART.c, 2.dp.toPx(), at(r[0])) else area(r.map(::at), Tone.HEART) } }
        val x = size.width * pick / 287f
        drawLine(Muted.copy(.7f), Offset(x, 0f), Offset(x, size.height), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())))
        if (v[pick] != null) at(pick).let { c -> drawCircle(Paper, 7.dp.toPx(), c); drawCircle(Tone.HEART.c, 5.dp.toPx(), c) }
    }
    Ends("12 am", "6 am", "12 pm", "6 pm", "12 am")
}

/** Years each habit adds (right, amber) or takes off (left, green). */
@Composable
fun YearsBar(years: Double, most: Double) = Canvas(Modifier.fillMaxWidth().height(14.dp)) {
    val mid = size.width / 2; val w = (abs(years) / most.coerceAtLeast(.5)).toFloat().coerceAtMost(1f) * mid; val c = if (years > 0) Tone.MOVE else Tone.RECOVERY; val y = size.height / 2
    drawLine(Rule, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
    val bar = round(if (years > 0) mid else mid - w, 1.dp.toPx(), w.coerceAtLeast(1f), size.height - 2.dp.toPx(), 3.dp.toPx())
    if (skin.dots) cells(if (years > 0) mid else mid - w, 1.dp.toPx(), w.coerceAtLeast(1f), size.height - 2.dp.toPx(), if (years > 0) Tone.HEART.c else Ink) else if (years > 0) { drawPath(bar, c.c.copy(.3f)); hatch(bar, c.c) } else drawPath(bar, c.c)
    drawLine(Muted, Offset(mid, 0f), Offset(mid, size.height), 1.5.dp.toPx())
}

/** One day on the calendar, coloured by the same three steps as the words on Today. An outline means no score. */
@Composable
fun DayCell(top: String, score: Int?, selected: Boolean, modifier: Modifier, spoken: String, click: () -> Unit) =
    Column(modifier.padding(2.dp).press(corner = 8, click = click).semantics(mergeDescendants = true) { contentDescription = spoken }) {
        Box(Modifier.fillMaxWidth().heightIn(min = 52.dp), Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val r = CornerRadius(8.dp.toPx())
                if (score != null) drawRoundRect(if (score >= 67) Tone.RECOVERY.c.copy(if (skin.dots) .26f else .5f) else if (score >= 34) Amber.copy(if (skin.dots) .08f else .24f) else Bad.copy(.34f), cornerRadius = r) else drawRoundRect(Rule, cornerRadius = r, style = Stroke(1.dp.toPx()))
                if (selected) drawRoundRect(Signal, cornerRadius = r, style = Stroke(2.dp.toPx()))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { Text(score?.toString() ?: "–", style = body(15, Ink, 600)); Text(top, style = body(12, Soft), textAlign = TextAlign.Center) }
        }
    }

/** The strap: your day woven from your own heart rate, one thread per five minutes, 6 pm to midnight the next day. Blue is asleep. */
@Composable
fun DayStrap(date: LocalDate, before: List<Double?>?, today: List<Double?>?, bed: Double?, wake: Double?, maxHr: Double, nowHour: Double?) {
    val v = (before?.subList(216, 288) ?: List(72) { null }) + (today ?: List(288) { null })
    // In the morning the rest of the day is still empty, so show the night wide.
    val n = if (nowHour != null) (((nowHour + 6) * 12).toInt() + 6).coerceIn(150, 360) else 360
    val known = (0 until n).filter { v[it] != null }
    if (known.size < 12) return
    var pick by remember(date) { mutableStateOf<Int?>(null) }
    val nowAt = nowHour?.let { ((it + 6) * 12).toInt() }
    val grow by reveal(date)
    fun hour(i: Int) = i / 12.0 - 6
    fun near(x: Float) = (x * n).toInt().coerceIn(0, n - 1).let { i -> known.minBy { abs(it - i) }.takeIf { abs(it - i) <= 2 } ?: i }
    val lowest = known.minBy { v[it]!! }
    fun said(i: Int?) = if (i != null) "${clock(hour(i))}, " + (v[i]?.let { "${it.f(0)} bpm" } ?: "no reading") else (if (bed != null && wake != null) "${if (skin.dots) "Grey" else "Blue"} is your sleep, ${clock(bed)} to ${clock(wake)}. " else "") + "Lowest ${v[lowest]!!.f(0)} bpm at ${clock(hour(lowest))}."
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Canvas(Modifier.fillMaxWidth().height(132.dp).semantics { contentDescription = "Your heart rate since 6 pm, ${known.minOf { v[it]!! }.f(0)} to ${known.maxOf { v[it]!! }.f(0)} beats per minute" }
            .stepper(said(pick)) { s -> pick = pick?.let { p -> known[(known.indexOfLast { k -> k <= p } + 6 * s).coerceIn(known.indices)] } ?: lowest }
            .pointerInput(v, n) { detectTapGestures { o -> pick = near(o.x / size.width) } }
            .pointerInput(v, n) { detectHorizontalDragGestures { c, _ -> pick = near(c.position.x / size.width) } }) {
            val shape = round(0f, 0f, size.width, size.height, 14.dp.toPx()); val step = size.width / n
            drawPath(shape, Sunk)
            clipPath(shape) {
                clipRect(right = size.width * grow) {
                    known.forEach { i ->
                        val t = ((v[i]!! - 45) / (maxHr - 45)).toFloat().coerceIn(.02f, 1f).let { Math.sqrt(it.toDouble()).toFloat() }
                        val asleep = bed != null && wake != null && hour(i) >= bed && hour(i) < wake; val tone = if (asleep) Tone.NIGHT else Tone.MOVE
                        val h = size.height * (.3f + .7f * t); val c = lerp(tone.weak, tone.strong, (t * 1.25f).coerceAtMost(1f))
                        drawRect(c, Offset(i * step, (size.height - h) / 2), Size((step - .6f).coerceAtLeast(1.4f), h))
                    }
                }
                pick?.let { drawRect(Ink, Offset(it * step, 0f), Size(2.dp.toPx(), size.height)) }
            }
            drawPath(shape, Rule, style = Stroke(1.dp.toPx()))
        }
        Ends("6 pm", clock(hour(n / 2)), if (nowAt == null) "12 am" else if (n - nowAt < 8) "Now" else clock(hour(n)))
        val i = pick
        Text(said(i), style = body(15, if (i != null) Ink else Soft, if (i != null) 600 else 400))
    }
}

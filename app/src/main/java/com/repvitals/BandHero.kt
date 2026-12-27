package com.repvitals

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** The band on the open page, lit from behind, with its battery beside it. [bpm] is only given while the heart rate is live. */
@Composable
internal fun BandHero(percent: Int, left: String?, read: String?, bpm: Int?, low: Boolean, light: Color, open: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 4.dp).press(bleed = 10, label = "Open the Band tab", click = open), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text("Band battery", style = body(16, Soft, 500))
            Text("$percent%", style = display(44, if (low) Bad else Ink))
            left?.let { Text(it, style = body(15, Soft)) }
            read?.let { Text(it, style = body(14, Soft)) }
        }
        BandPicture(bpm, low, Modifier.width(204.dp).height(150.dp).drawBehind {
            val c = Offset(size.width / 2, size.height * .5f); val r = size.width * .62f
            drawCircle(Brush.radialGradient(listOf((if (skin.light) Color.White else light).copy(if (skin.light) .85f else .42f), Color.Transparent), c, r), r, c) })
    }
}

/** 0 at rest, 1 at the beat. Nothing moves unless the heart rate is live. */
@Composable
private fun glow(bpm: Int?): State<Float> {
    if (bpm == null || bpm !in 30..230) return remember { mutableFloatStateOf(.35f) }
    val turn = 60_000 / (bpm / 5 * 5).coerceAtLeast(30) // steps of five, so the light doesn't start again with every reading
    return key(turn) { rememberInfiniteTransition().animateFloat(.25f, .25f, infiniteRepeatable(keyframes { durationMillis = turn; .25f at 0; 1f at turn / 7 using FastOutSlowInEasing; .5f at turn / 3; .25f at turn })) }
}

/** A plain woven band seen from a little above, with the sensor's green light on the inside. Drawn here, so it is no brand's picture. */
@Composable
internal fun BandPicture(bpm: Int?, low: Boolean, modifier: Modifier = Modifier) {
    val light = glow(bpm); val lamp = if (low) Bad else Color(0xFF35E39A)
    Canvas(modifier) {
        val c = Offset(size.width / 2, size.height * .34f); val rx = size.width * .44f; val ry = size.height * .22f; val h = size.height * .36f; val g = light.value
        fun at(deg: Double, down: Float) = Offset(c.x + rx * cos(deg * PI / 180).toFloat(), c.y + ry * sin(deg * PI / 180).toFloat() + down)
        val oval = Rect(c.x - rx, c.y - ry, c.x + rx, c.y + ry); val lower = oval.translate(0f, h)
        // Shadow on the ground
        drawOval(Brush.radialGradient(listOf(Color.Black.copy(alpha = .35f), Color.Transparent), Offset(c.x, c.y + ry + h), rx), Offset(c.x - rx, c.y + h + ry * .35f), Size(rx * 2, ry * 1.5f))
        // The inside at the back
        val back = Path().apply { arcTo(oval, 180f, 180f, true); arcTo(lower, 0f, -180f, false); close() }
        drawPath(back, Brush.horizontalGradient(listOf(Color(0xFF11151C), Color(0xFF2A313C), Color(0xFF11151C)), c.x - rx, c.x + rx))
        clipPath(back) { drawCircle(Brush.radialGradient(listOf(lamp.copy(alpha = .75f * g), lamp.copy(alpha = .22f * g), Color.Transparent), Offset(c.x, c.y + h * .3f), rx * .85f), rx * .85f, Offset(c.x, c.y + h * .3f)) }
        drawArc(Color(0xFF55606F), 180f, 180f, false, oval.topLeft, oval.size, style = Stroke(1.2.dp.toPx()))
        // The front
        val front = Path().apply { arcTo(oval, 180f, -180f, true); arcTo(lower, 0f, 180f, false); close() }
        drawPath(front, Brush.horizontalGradient(0f to Color(0xFF0C0F15), .18f to Color(0xFF2B323E), .42f to Color(0xFF4A5464), .6f to Color(0xFF39424F), .85f to Color(0xFF1B2029), 1f to Color(0xFF0A0D12), startX = c.x - rx, endX = c.x + rx))
        clipPath(front) {
            val thin = .7.dp.toPx()
            for (d in 3..177 step 3) drawLine(Color.Black.copy(alpha = .26f), at(d.toDouble(), 0f), at(d.toDouble(), h), thin)
            for (k in 1..11) drawArc(Color.White.copy(alpha = .06f), 0f, 180f, false, Offset(oval.left, oval.top + h * k / 12), oval.size, style = Stroke(thin))
        }
        drawArc(Color(0xFF8C98A8), 8f, 164f, false, oval.topLeft, oval.size, style = Stroke(1.1.dp.toPx()))
        drawArc(Color.Black.copy(alpha = .5f), 0f, 180f, false, lower.topLeft, lower.size, style = Stroke(1.2.dp.toPx()))
        // The metal case, bent with the band
        val a = 62.0; val z = 118.0; val pad = h * .1f
        val case = Path().apply { val p = at(a, pad); moveTo(p.x, p.y); for (d in 63..118) at(d.toDouble(), pad).let { lineTo(it.x, it.y) }; for (d in 118 downTo 62) at(d.toDouble(), h - pad).let { lineTo(it.x, it.y) }; close() }
        val round = Stroke(7.dp.toPx(), join = StrokeJoin.Round); val metal = Brush.horizontalGradient(0f to Color(0xFF6F7885), .3f to Color(0xFFD9DEE6), .55f to Color(0xFFA2ABB8), 1f to Color(0xFF515A67), startX = at(z, 0f).x, endX = at(a, 0f).x)
        drawPath(case, metal, style = round); drawPath(case, metal)
        drawPath(Path().apply { val p = at(z, pad); moveTo(p.x, p.y); for (d in 117 downTo 62) at(d.toDouble(), pad).let { lineTo(it.x, it.y) } }, Color.White.copy(alpha = .55f), style = Stroke(1.dp.toPx(), cap = StrokeCap.Round))
        // A little light on the lower edge of the case
        val dot = at(90.0, h - pad * 1.6f); drawCircle(Brush.radialGradient(listOf(lamp.copy(alpha = .8f * g), Color.Transparent), dot, 9.dp.toPx()), 9.dp.toPx(), dot); drawCircle(lamp.copy(alpha = .45f + .55f * g), 1.8.dp.toPx(), dot)
    }
}

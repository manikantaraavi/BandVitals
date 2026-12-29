package com.repvitals

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/** The band on the open page, lit from behind, with its battery beside it. [bpm] is only given while the heart rate is live. */
@Composable
internal fun BandHero(percent: Int, left: String?, read: String?, bpm: Int?, low: Boolean, light: Color, colour: BandColour = BandColour.BLACK, open: () -> Unit) {
    if (skin.dots) { Column(Modifier.fillMaxWidth().press(bleed = 6, label = "Open the Band tab", click = open), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        BandPicture(bpm, low, colour, Modifier.align(Alignment.CenterHorizontally).size(228.dp).drawBehind { val c = Offset(size.width / 2, size.height * .5f); val r = size.width * .6f; drawCircle(Brush.radialGradient(listOf(Color.White.copy(if (skin.light) .9f else .17f), Color.Transparent), c, r), r, c) })
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.Bottom) {
            Column(Modifier.weight(1f)) { Text("Band battery", style = body(15, Soft, 500)); Text(colon("$percent%"), style = display(48, if (low) Bad else Ink)) }
            Column(Modifier.padding(bottom = 6.dp), horizontalAlignment = Alignment.End) { left?.let { Text(it, style = body(15, Ink, 500)) }; read?.let { Text(it, style = body(14, Soft)) } } }
        BatteryDots(percent, low) }; return }
    Row(Modifier.fillMaxWidth().padding(start = 4.dp).press(bleed = 10, label = "Open the Band tab", click = open), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text("Band battery", style = body(16, Soft, 500))
            Text("$percent%", style = display(44, if (low) Bad else Ink))
            left?.let { Text(it, style = body(15, Soft)) }
            read?.let { Text(it, style = body(14, Soft)) }
        }
        BandPicture(bpm, low, colour, Modifier.size(192.dp).drawBehind {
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

/** The colours the band is sold in. */
enum class BandColour(val word: String) { BLACK("Black"), ORANGE("Orange"), NAVY("Navy"), BEIGE("Beige") }

/** The band from 48 sides, drawn from our own model in tools/band. One picture is unpacked at a time and the last few are kept. */
internal object BandSides {
    const val COUNT = 48
    private val kept = android.util.LruCache<String, ImageBitmap>(14)
    fun side(turn: Float) = Math.floorMod(Math.round(turn), COUNT)
    fun file(colour: BandColour, side: Int) = "band/${colour.name.lowercase()}/${side.toString().padStart(2, '0')}.webp"
    fun picture(c: android.content.Context, colour: BandColour, side: Int): ImageBitmap? { val f = file(colour, side)
        return kept.get(f) ?: runCatching { c.assets.open(f).use { android.graphics.BitmapFactory.decodeStream(it) }!!.asImageBitmap() }.getOrNull()?.also { kept.put(f, it) } }
    @Volatile private var lamps: List<Offset?>? = null
    /** Where the band's light is in that picture, from 0 to 1. Null when it is on the far side. */
    fun lamp(c: android.content.Context, side: Int): Offset? = (lamps ?: runCatching { c.assets.open("band/lamp.csv").bufferedReader().readLines().filter { it.isNotBlank() }.map { l -> val (x, y, seen) = l.split(","); if (seen.trim() == "1") Offset(x.toFloat(), y.toFloat()) else null } }.getOrDefault(emptyList()).also { lamps = it }).getOrNull(side)
}

/** The band. Drag it sideways and it turns; up and down still scrolls the page. Its light follows the live pulse, and is red when the battery is low. */
@Composable
internal fun BandPicture(bpm: Int?, low: Boolean, colour: BandColour, modifier: Modifier = Modifier) {
    val c = LocalContext.current; val light = glow(bpm); val move = rememberCoroutineScope()
    var kept by rememberSaveable { mutableFloatStateOf(0f) }; val turn = remember { Animatable(kept) }
    val side = BandSides.side(turn.value); val picture = remember(side, colour) { BandSides.picture(c, colour, side) }; val lamp = remember(side) { BandSides.lamp(c, side) }
    val step = with(LocalDensity.current) { 7.dp.toPx() }
    fun by(n: Int) { move.launch { turn.animateTo(turn.value + n, tween(500)); kept = turn.value % BandSides.COUNT } }
    Canvas(modifier.draggable(rememberDraggableState { d -> move.launch { turn.snapTo(turn.value + d / step) } }, Orientation.Horizontal,
        onDragStopped = { v -> turn.animateDecay(v / step, exponentialDecay(1.6f)); kept = turn.value % BandSides.COUNT })
        .semantics { customActions = listOf(CustomAccessibilityAction("Turn the band left") { by(-12); true }, CustomAccessibilityAction("Turn the band right") { by(12); true }) }) {
        val s = size.minDimension; val at = Offset((size.width - s) / 2, (size.height - s) / 2)
        val foot = Offset(at.x + s / 2, at.y + s * .93f); scale(1f, .16f, foot) { drawCircle(Brush.radialGradient(listOf(Color.Black.copy(alpha = .34f), Color.Transparent), foot, s * .38f), s * .38f, foot) }
        picture?.let { drawImage(it, dstOffset = IntOffset(at.x.toInt(), at.y.toInt()), dstSize = IntSize(s.toInt(), s.toInt()), filterQuality = FilterQuality.High) }
        lamp?.let { l -> val o = at + l * s; val g = light.value; val tint = if (low) Bad else Color(0xFF35E39A)
            drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = .75f * g), Color.Transparent), o, s * .085f), s * .085f, o)
            if (low) drawCircle(tint, s * .014f, o) }
    }
}

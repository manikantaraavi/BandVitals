package com.repvitals

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** What lies behind the panels (the ribbons), and behind what floats over the page (ribbons and page together). */
val LocalWall = staticCompositionLocalOf<GraphicsLayer?> { null }
val LocalScene = staticCompositionLocalOf<GraphicsLayer?> { null }

/** Draws this and keeps the picture, for glass to look through. */
fun Modifier.seenBy(layer: GraphicsLayer): Modifier = drawWithContent {
    layer.record { this@drawWithContent.drawContent() }
    drawLayer(layer)
}

/** How much of the glass is tint, and how strong the light behind it is. LookTest checks that the smallest words stay readable with these. */
internal fun tintOf(light: Boolean, floating: Boolean) = if (light) (if (floating) .74f else .58f) else (if (floating) .66f else .50f)
internal const val WASH = .30f
internal const val RIBBON = .38f
internal const val VIVID = 1.5f
/** The same for the Dots look: how strong its lines are, and how solid its flat cards. */
internal const val DOT_LINES = .42f
internal const val DOT_CARD = .80f
private fun glassTint(floating: Boolean) = (if (skin.light) Color.White else PanelLow).copy(tintOf(skin.light, floating))
private val vivid = android.graphics.ColorMatrixColorFilter(android.graphics.ColorMatrix().apply { setSaturation(VIVID) })

/**
 * Clear glass: what is behind it, softened and bent at the rim, a tint that keeps words readable, and light along the edge.
 * Android 13 and newer bend, 12 only softens, older ones get a nearly solid panel. Nothing made of glass goes inside it.
 */
@Composable
fun Modifier.glass(corner: Dp, floating: Boolean = false): Modifier {
    if (skin.dots) { val flat = RoundedCornerShape(corner); return clip(flat).drawBehind { drawRect(if (floating) PanelTop else PanelTop.copy(DOT_CARD)) }.border(1.dp, if (floating) Rule else Rule.copy(.6f), flat) }
    val behind = (if (floating) LocalScene else LocalWall).current
    val pane = rememberGraphicsLayer(); var at by remember { mutableStateOf(Offset.Zero) }
    val shape = RoundedCornerShape(corner); val px = with(LocalDensity.current) { corner.toPx() }
    val lens = remember { if (Build.VERSION.SDK_INT >= 33) Lens() else null }
    val tint = glassTint(floating); val clear = behind != null && Build.VERSION.SDK_INT >= 31
    val soft = if (floating) 12f else 5f
    val rim = if (skin.light) listOf(Color.White, Color.White.copy(.35f), Color(0x33171411)) else listOf(Color.White.copy(.58f), Color.White.copy(.10f), Color.White.copy(.30f))
    return onGloballyPositioned { at = it.positionInRoot() }.clip(shape).drawBehind {
        val real = clear && drawContext.canvas.nativeCanvas.isHardwareAccelerated
        // Panels scrolled off the screen cost nothing.
        if (real && Build.VERSION.SDK_INT >= 31 && behind != null && at.y < behind.size.height && at.y + size.height > 0) {
            pane.renderEffect = RenderEffect.createColorFilterEffect(vivid, if (lens != null && Build.VERSION.SDK_INT >= 33) lens.effect(size, px, density, soft)
                else RenderEffect.createBlurEffect(soft * density, soft * density, Shader.TileMode.CLAMP)).asComposeRenderEffect()
            pane.record { translate(-at.x, -at.y) { drawLayer(behind) } }
            drawLayer(pane)
        }
        // Without a blur a panel still lets the ribbons through; what floats over words must not.
        drawRect(if (real) tint else tint.copy(alpha = if (floating || behind == null) .94f else .80f))
        // Gloss: light falls on the top of the pane, and a little comes back from its foot.
        val day = skin.light; val top = minOf(size.height, 76.dp.toPx()); val foot = minOf(size.height / 2, 34.dp.toPx())
        drawRect(Brush.verticalGradient(0f to Color.White.copy(if (day) .60f else .17f), .35f to Color.White.copy(if (day) .28f else .06f), 1f to Color.Transparent, endY = top), size = Size(size.width, top))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(if (day) .35f else .06f)), size.height - foot, size.height), Offset(0f, size.height - foot), Size(size.width, foot))
    }.border(1.2.dp, Brush.linearGradient(rim), shape)
}

/** The rim of a thick pane: near the edge you see further inwards, a little further for red than for blue. */
@RequiresApi(33)
private class Lens {
    private val shader = RuntimeShader(RIM); private var key: Any? = null; private var made: RenderEffect? = null
    fun effect(size: Size, corner: Float, density: Float, soft: Float): RenderEffect {
        val k = listOf(size, corner, soft); made?.takeIf { key == k }?.let { return it }
        shader.setFloatUniform("half_", size.width / 2, size.height / 2)
        shader.setFloatUniform("corner", minOf(corner, size.minDimension / 2)); shader.setFloatUniform("rim", 20f * density)
        val blur = RenderEffect.createBlurEffect(soft * density, soft * density, Shader.TileMode.CLAMP)
        return RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(shader, "scene"), blur).also { made = it; key = k }
    }
    private companion object {
        const val RIM = """
            uniform shader scene;
            uniform float2 half_;
            uniform float corner;
            uniform float rim;
            half4 main(float2 at) {
                float2 p = at - half_;
                float2 q = abs(p) - (half_ - corner);
                float inside = -(length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - corner);
                if (inside >= rim) return scene.eval(at);
                float2 s = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);
                float2 out_ = (q.x > 0.0 && q.y > 0.0) ? normalize(q) * s : (q.x > q.y ? float2(s.x, 0.0) : float2(0.0, s.y));
                float k = 1.0 - clamp(inside / rim, 0.0, 1.0);
                float2 pull = -out_ * k * k * rim * 1.7;
                half4 c = scene.eval(at + pull);
                c.r = scene.eval(at + pull * 1.14).r;
                c.b = scene.eval(at + pull * 0.86).b;
                float lit = k * k * k * max(dot(out_, float2(-0.55, -0.83)), 0.0) * 0.28;
                return half4(c.rgb + half3(lit), 1.0);
            }
        """
    }
}

/**
 * Ribbons of light in the colours of the open tab, and on Today of the day itself. They stand still. With these strengths the
 * smallest words on glass keep a contrast of at least 4.5 to 1. [top] is weaker, as words lie on it without glass.
 */
@Composable
fun Wall(one: Color, two: Color, top: Color, modifier: Modifier = Modifier) {
    val a by animateColorAsState(one, tween(420)); val b by animateColorAsState(two, tween(420)); val u by animateColorAsState(top, tween(420)); val paper = Paper
    Canvas(modifier.fillMaxSize()) {
        drawRect(paper); val dots = skin.dots; val line = if (dots) DOT_LINES else RIBBON
        val w = size.width; val h = size.height
        fun wash(c: Color, x: Float, y: Float, r: Float, k: Float) = drawCircle(Brush.radialGradient(listOf(c.copy(k), c.copy(0f)), Offset(w * x, h * y), w * r), w * r, Offset(w * x, h * y))
        if (!dots) { wash(u, 1f, .08f, .85f, WASH * .85f); wash(a, 1f, .58f, 1f, WASH); wash(b, 0f, .94f, 1f, WASH) }
        ribbon(u, line * .7f) { t, s -> Offset(w * (-.1f + 1.2f * t), h * (.33f - .29f * t + .035f * kotlin.math.sin(t * 5f + s * .8f) + s * .10f * (.12f + t))) }
        ribbon(a, line) { t, s -> Offset(w * (-.1f + 1.2f * t), h * (.60f + .11f * kotlin.math.sin(t * 5.2f + s * 1.1f) + s * .10f * (.35f + t))) }
        ribbon(b, line) { t, s -> Offset(w * (-.1f + 1.2f * t), h * (.86f - .10f * kotlin.math.sin(t * 4.1f + .8f + s * .9f) + s * .09f * (1.25f - t))) }
    }
}

private inline fun DrawScope.ribbon(c: Color, strength: Float, at: (Float, Float) -> Offset) {
    val strands = 26; val path = Path()
    for (i in 0 until strands) {
        val s = i / (strands - 1f); path.rewind()
        for (k in 0..36) at(k / 36f, s).let { if (k == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) }
        val shade = lerp(c, Color.White, .30f * (1 - s))
        drawPath(path, shade.copy(strength * (.25f + .75f * (1 - s) * (1 - s))), style = Stroke((if (i % 5 == 0) 3.4.dp else 1.6.dp).toPx(), cap = StrokeCap.Round))
    }
}

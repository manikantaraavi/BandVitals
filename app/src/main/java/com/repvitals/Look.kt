package com.repvitals

/* Hallmark design, Ribbon material in its dawn and two-in-the-morning colourways, app screen, full redesign.
 * One colour per part of life: green recovery, blue night, amber movement, coral heart. Words stay in ink. */

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import java.time.format.DateTimeFormatter

// ---- Tokens ------------------------------------------------------------------------------

/** Every colour the app uses, once per mode: "dawn" on warm paper and "two in the morning" on blue-black. */
class Skin(val light: Boolean, val paper: Long, val panelTop: Long, val panelLow: Long, val sunk: Long, val rule: Long, val ink: Long, val soft: Long, val muted: Long,
    val signal: Long, val signalInk: Long, val signalDown: Long, val amber: Long, val bad: Long, val metalHi: Long, val metalLo: Long, val edgeHi: Long, val edgeLo: Long, val stages: List<Long>, val dots: Boolean = false)
val Night = Skin(false, 0xFF070B13, 0xFF151C29, 0xFF0E141F, 0xFF04070C, 0xFF242C3A, 0xFFF3EDE3, 0xFFC3C8D2, 0xFF9CA4B3,
    0xFFF2B872, 0xFF211505, 0xFFD99C55, 0xFFF2B872, 0xFFFF9A8F, 0xFF6B7280, 0xFF2A303A, 0xFF364052, 0xFF1A212D, listOf(0xFF4A66BF, 0xFF7F9CF0, 0xFFB9C9F7))
val Dawn = Skin(true, 0xFFFCF9F4, 0xFFFFFFFF, 0xFFF7F3EC, 0xFFECE7DE, 0xFFDDD7CC, 0xFF171411, 0xFF3D3934, 0xFF615C55,
    0xFF0B5F5C, 0xFFFDFAF5, 0xFF084B49, 0xFFB9750F, 0xFFB3261E, 0xFFFFFFFF, 0xFFCFCAC1, 0xFFEAE5DC, 0xFFD3CCC0, listOf(0xFF2F469E, 0xFF5B78D6, 0xFF9AAEEA))
/** The same two modes at sunset: plum and gold, and peach and wine. */
val Dusk = Skin(false, 0xFF150A1B, 0xFF2A1634, 0xFF1E0F27, 0xFF0C0510, 0xFF43294F, 0xFFFBEFE6, 0xFFDCC9D6, 0xFFB8A3B9,
    0xFFFFB35C, 0xFF2A1205, 0xFFE0944A, 0xFFFFB35C, 0xFFFF9A9A, 0xFF8A7390, 0xFF382541, 0xFF573A63, 0xFF241330, listOf(0xFF7461D0, 0xFFA595F2, 0xFFD3CBFA))
val Peach = Skin(true, 0xFFFFF6F0, 0xFFFFFFFF, 0xFFFBEEE6, 0xFFF1DFD6, 0xFFE6CFC5, 0xFF2A1020, 0xFF4E3342, 0xFF71566A,
    0xFF9C2F4A, 0xFFFFFAF6, 0xFF7D2139, 0xFFB0620A, 0xFFB3261E, 0xFFFFFFFF, 0xFFD8C2BA, 0xFFEEDCD3, 0xFFD9C2B8, listOf(0xFF4A3AA0, 0xFF7A68D0, 0xFFB3A6EA))
/** Black, white and one red. */
val Lamp = Skin(false, 0xFF000000, 0xFF161616, 0xFF161616, 0xFF0A0A0A, 0xFF333333, 0xFFFFFFFF, 0xFFCFCFCF, 0xFFA3A3A3,
    0xFFFFFFFF, 0xFF000000, 0xFFC8C8C8, 0xFFD6D6D6, 0xFFFF6B66, 0xFF8A8A8A, 0xFF3A3A3A, 0xFF2C2C2C, 0xFF2C2C2C, listOf(0xFF6C6C6C, 0xFFA8A8A8, 0xFFE8E8E8), true)
val Sheet = Skin(true, 0xFFF1F1F1, 0xFFFFFFFF, 0xFFFFFFFF, 0xFFF3F3F3, 0xFFD0D0D0, 0xFF0A0A0A, 0xFF3A3A3A, 0xFF5E5E5E,
    0xFF0A0A0A, 0xFFFFFFFF, 0xFF3A3A3A, 0xFF4A4A4A, 0xFFB8141B, 0xFFFFFFFF, 0xFFC8C8C8, 0xFFDCDCDC, 0xFFDCDCDC, listOf(0xFF1A1A1A, 0xFF6E6E6E, 0xFFB0B0B0), true)
enum class Colours(val word: String, val dark: Skin, val day: Skin) { DOTS("Dots", Lamp, Sheet), CLASSIC("Classic", Night, Dawn), SUNSET("Sunset", Dusk, Peach); fun skin(light: Boolean) = if (light) day else dark }
/** Changing this repaints everything that uses the colours below. */
var skin by mutableStateOf(Night)

val Paper get() = Color(skin.paper); val PanelTop get() = Color(skin.panelTop); val PanelLow get() = Color(skin.panelLow); val Sunk get() = Color(skin.sunk)
val Rule get() = Color(skin.rule); val Ink get() = Color(skin.ink); val Soft get() = Color(skin.soft); val Muted get() = Color(skin.muted)
/** What you can press or have chosen. */
val Signal get() = Color(skin.signal); val SignalInk get() = Color(skin.signalInk)
/** A middling or out-of-range value, and a poor one. */
val Amber get() = Color(skin.amber); val Bad get() = Color(skin.bad)
val MetalHi get() = Color(skin.metalHi); val MetalLo get() = Color(skin.metalLo)

/** The colour of a domain. Marks wear it, text doesn't. Each mode has its own steps, checked against its own background. */
enum class Tone(private val night: Long, private val nightDeep: Long, private val day: Long, private val dayDeep: Long) {
    RECOVERY(0xFF2BAA78, 0xFF0F6B52, 0xFF178259, 0xFF0E5A3E),
    NIGHT(0xFF6B8AE6, 0xFF3A55AE, 0xFF3F5FCB, 0xFF2F469E),
    MOVE(0xFFC98526, 0xFF8F5313, 0xFFA8640A, 0xFF7A4505),
    HEART(0xFFE85A8C, 0xFF8E2B40, 0xFFCB376E, 0xFF8F2049);
    val c get() = Color(shade(skin.light, skin.dots))
    fun shade(light: Boolean, dots: Boolean = false) = if (dots) plain(light) else if (light) day else night
    val deep get() = if (skin.dots) lerp(c, PanelTop, .45f) else Color(if (skin.light) dayDeep else nightDeep)
    /** In the Dots look only the heart is red; sleep is grey, so it can be told from the day. */
    private fun plain(light: Boolean) = when (this) { HEART -> if (light) 0xFFD71921 else 0xFFFF3B3B; NIGHT -> if (light) 0xFF747474 else 0xFF9C9C9C; else -> if (light) 0xFF0A0A0A else 0xFFFFFFFF }
    /** The quiet and strong ends of a ramp: strong is brighter at night and darker by day, so it always stands out. */
    val weak get() = if (skin.light) lerp(c, Sunk, .5f) else deep
    val strong get() = if (skin.light) deep else lerp(c, Color.White, .35f)
}
val Metric.tone get() = when (this) {
    Metric.RHR, Metric.HRV -> Tone.HEART
    Metric.STEPS, Metric.VO2MAX, Metric.EXERCISE, Metric.TRIMP -> Tone.MOVE
    else -> Tone.NIGHT
}

@OptIn(ExperimentalTextApi::class)
private fun face(res: Int, vararg w: Int) = FontFamily(w.map { Font(res, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) })
val DisplayFace = face(R.font.instrument_sans, 400, 500)
/** Round dots, for large figures and titles. Its lightest cuts are too thin to read, so it is always set heavy. */
@OptIn(ExperimentalTextApi::class)
val DotFace = FontFamily(listOf(400 to 850, 500 to 900).map { (w, real) -> Font(R.font.doto, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(real), FontVariation.Setting("ROND", 100f))) })
val BodyFace = face(R.font.figtree, 400, 500, 600)
/** The Dots look mixes three: dots for what is measured, a clean sans for words, a typewriter face for small labels. */
val PlainFace = face(R.font.space_grotesk, 400, 500, 600)
val LabelFace = FontFamily(Font(R.font.space_mono))
fun label(size: Int = 12, color: Color = Muted) = if (skin.dots) body(size, color).copy(fontFamily = LabelFace, letterSpacing = (-.02).em) else body(13, color)

/** Headings and figures. In the Dots look figures and page titles are dotted when large; headings, which are heavier, stay plain. */
fun display(size: Int, color: Color = Ink, weight: Int = 400, dots: Boolean = size >= 20 && weight == 400) = TextStyle(color = color, fontFamily = if (!skin.dots) DisplayFace else if (dots) DotFace else PlainFace, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = (size * 1.08).sp,
    letterSpacing = (if (dots && skin.dots) -.02 else if (size > 30) -.035 else -.015).em, fontFeatureSettings = "tnum")
/** Everything that is read. */
fun body(size: Int = 16, color: Color = Soft, weight: Int = 400) = TextStyle(color = color, fontFamily = if (skin.dots) PlainFace else BodyFace, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = (size * 1.45).sp, fontFeatureSettings = "tnum")

@Composable
fun Look(light: Boolean = false, colours: Colours = Colours.CLASSIC, content: @Composable () -> Unit) {
    val want = colours.skin(light)
    if (skin !== want) skin = want
    val base = Typography()
    val colors = (if (light) lightColorScheme() else darkColorScheme()).copy(primary = Signal, onPrimary = SignalInk, background = Paper, surface = PanelTop, surfaceContainerHigh = PanelTop, onSurface = Ink, onBackground = Ink,
        onSurfaceVariant = Soft, outline = Muted, error = Bad, inverseSurface = Ink, inverseOnSurface = Paper)
    MaterialTheme(colors, typography = base.copy(bodyLarge = body(16, Ink), bodyMedium = body(15), bodySmall = body(13), labelLarge = body(15, Ink, 500), headlineSmall = display(22), titleMedium = display(18)), content = content)
}

// ---- Words -------------------------------------------------------------------------------

val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE d MMM")
fun hm(h: Double): String { val m = Math.round(h * 60).toInt(); return if (m < 60) "$m min" else "${m / 60} h ${"%02d".format(java.util.Locale.US, m % 60)}" }
fun clock(h: Double): String { val m = Math.floorMod(Math.round(h * 60).toInt(), 1440); return "%d:%02d %s".format(java.util.Locale.US, (m / 60 + 11) % 12 + 1, m % 60, if (m < 720) "am" else "pm") }
fun steps(v: Double): String = "%,d".format(java.util.Locale.US, Math.round(v))
fun Metric.show(v: Double) = when (this) {
    Metric.SLEEP, Metric.DEEP, Metric.REM, Metric.AWAKE -> hm(v)
    Metric.BED, Metric.WAKE -> clock(v)
    Metric.STEPS -> steps(v)
    else -> v.f(decimals) + if (unit.isEmpty()) "" else if (unit == "%") "%" else " $unit"
}
val Metric.short get() = label.substringBefore(" (")

// ---- Pieces ------------------------------------------------------------------------------

@Composable fun Title(t: String) = Text(t, Modifier.semantics { heading() }, style = display(34))
@Composable fun Note(t: String, color: Color = Soft) = Text(t, style = body(15, color))
@Composable fun Figure(t: String, size: Int = 44) = Text(colon(t), style = display(size))
/** A figure: digits stay dotted, while units, % and am or pm are small and plain beside them. The dotted face draws a colon as two crosses, so that is borrowed too. */
fun colon(t: String) = androidx.compose.ui.text.buildAnnotatedString {
    if (!skin.dots || t.none { it.isDigit() }) { append(t); return@buildAnnotatedString }
    val unit = androidx.compose.ui.text.SpanStyle(fontFamily = PlainFace, fontSize = .46.em, fontWeight = FontWeight(500), letterSpacing = 0.em); val dots = androidx.compose.ui.text.SpanStyle(fontFamily = LabelFace)
    t.forEachIndexed { i, c -> val s = when { c == ' ' && t.getOrNull(i - 1)?.isLetter() == true -> unit.copy(fontSize = .95.em) // the dots leave less room after a unit than before it
        c.isDigit() || c in ",.–−+" -> null; c == ':' -> dots; else -> unit }; if (s == null) append(c) else { pushStyle(s); append(c); pop() } } }
@Composable fun Tag(t: String) = Text(t, style = if (skin.dots) label() else body(13, Muted, 500))

/** A part made of words and rows: the same pane of glass as an instrument. */
@Composable
fun Section(title: String? = null, tag: String? = null, content: @Composable ColumnScope.() -> Unit) =
    Panel(title, tag, content = content)

/** A pane of clear glass over the ribbons. What lies in it is flat. */
@Composable
fun Panel(title: String? = null, tag: String? = null, edge: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    // The page is built in one go, so a card waits until it is scrolled to before it and its chart move.
    var seen by rememberSaveable { mutableStateOf(false) }; val rise = remember { androidx.compose.animation.core.Animatable(if (seen) 1f else 0f) }
    val tall = androidx.compose.ui.platform.LocalView.current
    LaunchedEffect(seen) { if (seen) rise.animateTo(1f, tween(420, easing = LinearOutSlowInEasing)) }
    val watch = if (seen) Modifier else Modifier.onGloballyPositioned { if (it.positionInWindow().y < tall.rootView.height * .94f) seen = true }
    Column(watch.graphicsLayer { translationY = (1 - rise.value) * 28.dp.toPx(); alpha = .35f + .65f * rise.value }.fillMaxWidth().glass(28.dp).then(edge).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Head(title, tag); CompositionLocalProvider(LocalSeen provides seen) { content() }
    }
}
/** Whether the card a chart lies in has been on screen. */
val LocalSeen = compositionLocalOf { true }

@Composable
private fun Head(title: String?, tag: String?) {
    if (title != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(title, Modifier.weight(1f).semantics { heading() }, style = display(20, weight = 500)); if (tag != null) Tag(tag)
    }
}

/** Lit from above. */
fun Modifier.machined(shape: Shape) = clip(shape).background(Brush.verticalGradient(listOf(PanelTop, PanelLow))).border(1.dp, Brush.verticalGradient(listOf(Color(skin.edgeHi), Color(skin.edgeLo))), shape)

@Composable
fun Line(left: String, right: String, sub: String? = null, mark: Color? = null) =
    Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        if (mark != null) { Box(Modifier.size(10.dp).background(mark, RoundedCornerShape(3.dp))); Spacer(Modifier.width(10.dp)) }
        Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(left, style = body(16, Ink)); if (sub != null) Text(sub, style = body(14, Muted)) }
        Text(right, style = body(16, Ink, 600))
    }

@Composable
private fun Pill(text: String, enabled: Boolean, lit: Boolean, click: () -> Unit) {
    val touch = remember { MutableInteractionSource() }; val down by touch.collectIsPressedAsState()
    val skin = when { !enabled -> Modifier.clip(CircleShape).background(PanelLow).border(1.dp, Rule, CircleShape); lit -> Modifier.clip(CircleShape).background(if (down) Color(skin.signalDown) else Signal).gloss(if (skin.light) .20f else .45f); else -> Modifier.clip(CircleShape).background(Ink.copy(if (down) .16f else .10f)).gloss(if (skin.light) .35f else .12f) }
    Box(skin.heightIn(min = 52.dp).clickable(touch, LocalIndication.current, enabled, role = Role.Button, onClick = click).padding(horizontal = 24.dp, vertical = 13.dp), Alignment.Center) {
        Text(text, style = body(16, if (!enabled) Muted else if (lit) SignalInk else Ink, 600))
    }
}
/** Light on the upper half and along the edge, as on something polished. The words sit below it. */
private fun Modifier.gloss(k: Float) = if (skin.dots) this else drawBehind {
    drawRect(Brush.verticalGradient(listOf(Color.White.copy(k), Color.Transparent), 0f, size.height * .5f), size = Size(size.width, size.height * .5f))
}.border(1.dp, Brush.verticalGradient(listOf(Color.White.copy((k * 1.6f).coerceAtMost(1f)), Color.White.copy(k * .2f))), CircleShape)
@Composable fun MainButton(text: String, enabled: Boolean = true, click: () -> Unit) = Pill(text, enabled, true, click)
@Composable fun QuietButton(text: String, enabled: Boolean = true, click: () -> Unit) = Pill(text, enabled, false, click)

/** How long a part takes to open. Android's "remove animations" setting makes every one of these instant. */
const val OPEN_MS = 260

/** Opens under whatever was tapped: that stays still, only what is below moves, and the content fades in once there is room. */
@Composable
fun Unfold(open: Boolean, content: @Composable ColumnScope.() -> Unit) =
    AnimatedVisibility(open, Modifier.fillMaxWidth(),
        enter = expandVertically(tween(OPEN_MS, easing = LinearOutSlowInEasing), Alignment.Top) + fadeIn(tween(180, 90)),
        exit = shrinkVertically(tween(200, easing = LinearOutSlowInEasing), Alignment.Top) + fadeOut(tween(90))) {
        Column(Modifier.fillMaxWidth().padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }

/** The one feel of a press: the part gives a little under the finger and a soft rounded shade shows, reaching [bleed] past the text. */
@Composable
fun Modifier.press(shade: Boolean = true, bleed: Int = 0, corner: Int = 14, label: String? = null, role: Role? = Role.Button, touch: MutableInteractionSource = remember { MutableInteractionSource() }, click: () -> Unit): Modifier {
    val down by touch.collectIsPressedAsState()
    val give by animateFloatAsState(if (down) 1f else 0f, if (down) tween(70) else spring(1f, 500f))
    return ring(touch, RoundedCornerShape(corner.dp)).clickable(touch, null, onClickLabel = label, role = role, onClick = click)
        .graphicsLayer { val s = 1 - .025f * give; scaleX = s; scaleY = s }
        .drawBehind { if (shade && give > 0f) { val b = bleed.dp.toPx(); drawRoundRect(Ink.copy(.07f * give), Offset(-b, 0f), Size(size.width + 2 * b, size.height), CornerRadius(corner.dp.toPx())) } }
}

/** The keyboard's place on the screen. Appears at once. */
@Composable
fun Modifier.ring(touch: InteractionSource, shape: Shape = RoundedCornerShape(10.dp)): Modifier {
    val on by touch.collectIsFocusedAsState()
    return if (on) border(2.dp, Signal, shape) else this
}

/** One choice out of a few. */
@Composable
fun <T> Pills(items: List<T>, picked: T?, name: (T) -> String, pick: (T) -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) { PillItems(items, picked, name, pick) }
@Composable
internal fun <T> PillItems(items: List<T>, picked: T?, name: (T) -> String, pick: (T) -> Unit) {
        items.forEach { i -> val on = i == picked
            Box(Modifier.heightIn(min = 48.dp).then(if (on) Modifier.clip(CircleShape).background(Ink) else Modifier.clip(CircleShape).border(1.dp, Rule, CircleShape))
                .selectable(on, role = Role.RadioButton) { pick(i) }.padding(horizontal = 18.dp, vertical = 12.dp), Alignment.Center) { Text(name(i), style = body(15, if (on) Paper else Soft, 500)) } }
    }

/** One of several that can be on together. It looks like a pill in [Pills], and says "checkbox" to a screen reader. */
@Composable
fun Choice(text: String, on: Boolean, change: () -> Unit) =
    Box(Modifier.heightIn(min = 48.dp).then(if (on) Modifier.clip(CircleShape).background(Ink) else Modifier.clip(CircleShape).border(1.dp, Rule, CircleShape))
        .toggleable(on, role = Role.Checkbox) { change() }.padding(horizontal = 18.dp, vertical = 12.dp), Alignment.Center) { Text(text, style = body(15, if (on) Paper else Soft, 500)) }

// ---- The small parts, in the same material -------------------------------------------------

/** Short news, floating over the page: a machined strip with a lit edge. */
@Composable
fun News(text: String) =
    Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxWidth().glass(24.dp, floating = true).heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 12.dp),
        Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Box(Modifier.size(4.dp, 28.dp).background(Signal, CircleShape)); Text(text, style = body(16, Ink, 500))
    }

/** Something is being read. With [progress] (0 to 1) the bar fills and shows its percentage. */
@Composable
fun Syncing(text: String, progress: Float?) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    val shown by animateFloatAsState(progress ?: 0f, tween(300))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = body(15, Muted)); if (progress != null) Text("${(progress * 100).toInt()}%", style = body(15, Ink, 600)) }
    if (progress == null) Busy() else Canvas(Modifier.fillMaxWidth().height(6.dp).semantics { contentDescription = "${(progress * 100).toInt()} percent read" }) {
        if (skin.dots) { track(size.height / 2, size.height, 0f, size.width * shown, Signal); return@Canvas }
        val r = CornerRadius(size.height / 2); drawRoundRect(Sunk, cornerRadius = r); drawRoundRect(Rule, cornerRadius = r, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        if (shown > 0f) drawRoundRect(Signal, size = Size((size.width * shown).coerceAtLeast(size.height), size.height), cornerRadius = r)
    }
}

/** Something is being read: a drop runs along a groove, longest in the middle of its way. */
@Composable
fun Busy() {
    val t by rememberInfiniteTransition().animateFloat(0f, 1f, infiniteRepeatable(tween(1500, easing = LinearEasing)))
    Canvas(Modifier.fillMaxWidth().height(6.dp).semantics { contentDescription = "Working" }) {
        val w = size.width * (.08f + .3f * kotlin.math.sin(t * Math.PI).toFloat()); val x = (size.width + w) * t - w
        if (skin.dots) { track(size.height / 2, size.height, x.coerceAtLeast(0f), x + w, Signal); return@Canvas }
        val r = CornerRadius(size.height / 2); drawRoundRect(Sunk, cornerRadius = r); drawRoundRect(Rule, cornerRadius = r, style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()))
        clipRect { drawRoundRect(Signal, Offset(x, 0f), Size(w, size.height), r) }
    }
}

/** Words you can press. */
@Composable
fun Link(text: String, color: Color = Signal, click: () -> Unit) =
    Box(Modifier.heightIn(min = 48.dp).press(bleed = 10, click = click), Alignment.CenterStart) { Text(text, style = body(16, color, 600).let { if (skin.dots) it.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline) else it }) }

/** A field to type in, sunk into the page. */
@Composable
fun Entry(label: String, value: String, wrong: String? = null, hint: String? = null, type: KeyboardType = KeyboardType.Decimal, change: (String) -> Unit) =
    OutlinedTextField(value, change, Modifier.fillMaxWidth(), label = { Text(label, style = body(14, if (wrong != null) Bad else Muted)) }, placeholder = hint?.let { { Text(it, style = body(17, Muted)) } }, singleLine = true, isError = wrong != null,
        supportingText = wrong?.takeIf { it.isNotEmpty() }?.let { { Text(it, style = body(13, Bad)) } }, textStyle = body(17, Ink, 500), shape = RoundedCornerShape(14.dp), keyboardOptions = KeyboardOptions(keyboardType = type),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Sunk, unfocusedContainerColor = Sunk, errorContainerColor = Sunk, focusedBorderColor = Signal, unfocusedBorderColor = Rule, errorBorderColor = Bad, cursorColor = Signal))

/** Digits of any script as 0 to 9, so a number typed on an Arabic or Hindi keyboard is understood. */
fun plain(s: String) = s.map { if (it.isDigit()) '0' + Character.digit(it, 10) else if (it == '٫') '.' else it }.joinToString("")

/** A typed number. "8,500" steps are eight and a half thousand, but "7,5" hours are seven and a half. */
fun typed(s: String, m: Metric) = plain(s).trim().let { if (m.decimals == 0) it.replace(Regex("[.,](?=\\d{3}(\\D|$))"), "") else it }.replace(',', '.').toDoubleOrNull()

/** A question that needs an answer before anything happens. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Question(title: String, text: String, yes: String, no: String, cancel: () -> Unit, go: () -> Unit) = androidx.compose.ui.window.Dialog(cancel) {
    Column(Modifier.fillMaxWidth().machined(RoundedCornerShape(24.dp)).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(title, Modifier.semantics { heading() }, style = display(24, weight = 500)); Note(text)
        FlowRow(Modifier.padding(top = 6.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
            Box(Modifier.clip(CircleShape).background(Bad).heightIn(min = 52.dp).press(shade = false, corner = 26, click = go).padding(horizontal = 24.dp, vertical = 13.dp), Alignment.Center) { Text(yes, style = body(16, Paper, 600)) }
            QuietButton(no, click = cancel)
        }
    }
}

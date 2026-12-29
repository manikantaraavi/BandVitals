package com.repvitals

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.*
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.sin

/** The home screen widgets. [tab] is the screen a tap opens. */
enum class Face(val title: String, val receiver: Class<out AppWidgetProvider>, val tab: Int, val w: Int, val h: Int) {
    DAY("Today", DayWidget::class.java, 0, 330, 160), RECOVERY("Recovery", RecoveryWidget::class.java, 0, 160, 160), STEPS("Steps", StepsWidget::class.java, 2, 160, 160),
    SLEEP("Sleep", SleepWidget::class.java, 1, 330, 160), HEART("Heart rate", HeartWidget::class.java, 2, 330, 160),
}
class DayWidget : FaceWidget(Face.DAY)
class RecoveryWidget : FaceWidget(Face.RECOVERY)
class StepsWidget : FaceWidget(Face.STEPS)
class SleepWidget : FaceWidget(Face.SLEEP)
class HeartWidget : FaceWidget(Face.HEART)

abstract class FaceWidget(private val face: Face) : AppWidgetProvider() {
    override fun onUpdate(c: Context, m: AppWidgetManager, ids: IntArray) = later(c, m, ids)
    override fun onAppWidgetOptionsChanged(c: Context, m: AppWidgetManager, id: Int, o: Bundle) = later(c, m, intArrayOf(id))
    private fun later(c: Context, m: AppWidgetManager, ids: IntArray) { val hold = goAsync(); CoroutineScope(Dispatchers.Default).launch { try { Widgets.show(c, m, face, ids, Glance.read(c)) } catch (_: Exception) {} finally { hold?.finish() } } }
}

/** What the widgets show, worked out the same way as the app does. */
class Glance(val days: Days, val profile: Profile?, val today: LocalDate, val fromPhone: Double, val pulse: List<Double?>, val pulseAt: String?, val read: String?) {
    val day = days[today].orEmpty(); val need = profile?.sleepNeedH ?: 8.0
    val recovery = Scoring.recovery(days, today, need); val sleep = Scoring.sleep(days, today, need); val effort = Scoring.effort(day); val steps = day[Metric.STEPS]
    val easy = recovery != null && (Findings.together(days, today) != null || Insights.shortNight(day, need))
    companion object {
        fun read(c: Context): Glance {
            val today = LocalDate.now(); val saved = Store(c).load(); val raw = RepRaw(c); val from = today.minusDays(30); val all = raw.load(from.minusDays(1)); Goals.load(c)
            // Readings the hourly job collected count too, although only the open app stores them.
            val s = if (saved.profile == null) saved else saved.with(Calibrate.days(c, all, saved, from).first, PhoneSteps(c).unworn(emptyList(), all, from, raw.stepsRead()), false)
            val beats = all.lastOrNull { it.metric == RepProtocol.M_HR && it.date == today }?.let { x -> RepProtocol.slots(x).filter { it.second in 25..240 } }.orEmpty()
            val bins = beats.groupBy({ (it.first.hour * 60 + it.first.minute) / 10 }, { it.second })
            return Glance(s.merged(), s.profile, today, s.fromPhone(today), List(144) { bins[it]?.average() }, beats.lastOrNull()?.let { clock(it.first.hour + it.first.minute / 60.0) },
                raw.lastRead()?.let { t -> Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).let { if (it.toLocalDate() == today) it.format(java.time.format.DateTimeFormatter.ofPattern("EEE")) + " " + clock(it.hour + it.minute / 60.0) else if (it.toLocalDate() == today.minusDays(1)) "yesterday" else it.format(java.time.format.DateTimeFormatter.ofPattern("d MMM")) } })
        }
    }
}

object Widgets {
    fun refresh(c: Context) {
        val m = AppWidgetManager.getInstance(c) ?: return
        val used = Face.entries.map { it to m.getAppWidgetIds(ComponentName(c, it.receiver)) }.filter { it.second.isNotEmpty() }
        if (used.isEmpty()) return
        val g = Glance.read(c); used.forEach { (f, ids) -> show(c, m, f, ids, g) }
    }
    /** Asks the home screen to place one. False when that home screen can't. */
    fun add(c: Context, f: Face): Boolean = AppWidgetManager.getInstance(c).let { it.isRequestPinAppWidgetSupported && it.requestPinAppWidget(ComponentName(c, f.receiver), null, null) }

    fun show(c: Context, m: AppWidgetManager, f: Face, ids: IntArray, g: Glance) = ids.forEach { id ->
        val o = m.getAppWidgetOptions(id)
        val w = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH).takeIf { it > 60 }?.coerceAtMost(480) ?: f.w; val h = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).takeIf { it > 60 }?.coerceAtMost(260) ?: f.h
        val mode = c.getSharedPreferences("look", Context.MODE_PRIVATE).getString("mode", null); val look = c.getSharedPreferences("look", Context.MODE_PRIVATE).getString("colours", null).let { k -> Colours.entries.firstOrNull { it.name == k } ?: Colours.DOTS }
        val v = RemoteViews(c.packageName, R.layout.widget)
        fun pic(light: Boolean) = draw(c, f, g, w, h, look.skin(light))
        if (mode == Mode.LIGHT.name || mode == Mode.DARK.name) v.setImageViewBitmap(R.id.face, pic(mode == Mode.LIGHT.name))
        else if (Build.VERSION.SDK_INT >= 31) v.setIcon(R.id.face, "setImageIcon", Icon.createWithBitmap(pic(true)), Icon.createWithBitmap(pic(false)))
        else v.setImageViewBitmap(R.id.face, pic(c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES))
        v.setContentDescription(R.id.face, spoken(f, g))
        v.setOnClickPendingIntent(R.id.face, PendingIntent.getActivity(c, 40 + f.ordinal, Intent(c, MainActivity::class.java).putExtra("tab", f.tab).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        m.updateAppWidget(id, v)
    }

    /** Beside the title, where there is room. */
    private fun Pen.age(g: Glance, w: Int) { if (w >= 200 && g.read != null) text("Band ${g.read}", w - 18f, 32f, 12f, muted, 400, right = true) }
    /** A widget that stopped updating must not pass for today, so a small one names its day. */
    private fun titled(s: String, g: Glance, w: Int) = if (w >= 200) s else "$s, ${g.today.format(java.time.format.DateTimeFormatter.ofPattern("EEE"))}"
    private fun word(g: Glance): String = if (g.easy) "Take it easier" else word(g.recovery?.value)
    private fun word(v: Int?) = when { v == null -> "No score yet"; v >= 67 -> "Ready"; v >= 34 -> "Normal for you"; else -> "Take it easier" }
    fun spoken(f: Face, g: Glance): String = when (f) {
        Face.DAY -> "Recovery ${g.recovery?.value ?: "no score"}, sleep ${g.sleep?.value ?: "no score"}, effort ${g.effort?.value ?: "no score"}, ${g.steps?.let(::steps) ?: "no"} steps"
        Face.RECOVERY -> "Recovery ${g.recovery?.value ?: ""}, ${word(g)}"
        Face.STEPS -> "${g.steps?.let(::steps) ?: "No"} steps today"
        Face.SLEEP -> g.day[Metric.SLEEP]?.let { it + (g.day[Metric.NAP] ?: 0.0) }?.let { "Slept ${hm(it)}, sleep score ${g.sleep?.value ?: "not available"}" } ?: "No sleep recorded last night"
        Face.HEART -> g.pulse.lastOrNull { it != null }?.let { "Heart rate ${it.f(0)} at ${g.pulseAt}" } ?: "No heart rate today"
    }

    fun draw(c: Context, f: Face, g: Glance, w: Int, h: Int, s: Skin): Bitmap {
        val d = c.resources.displayMetrics.density.coerceAtMost(3f)
        val b = Bitmap.createBitmap((w * d).toInt(), (h * d).toInt(), Bitmap.Config.ARGB_8888)
        Pen(c, Canvas(b).apply { scale(d, d) }, w.toFloat(), h.toFloat(), s).run {
            val main = when (f) { Face.DAY, Face.RECOVERY -> Tone.RECOVERY; Face.SLEEP -> Tone.NIGHT; Face.STEPS -> Tone.MOVE; Face.HEART -> Tone.HEART }
            pane(main)
            val r = w - 18f; val low = h - 18f
            when (f) {
                Face.DAY -> {
                    val mid = w * .40f
                    text("Recovery", 18f, 32f, 13f, muted, 500)
                    val size = if (s.dots && h < 135) h * .36f else (h * .42f).coerceIn(40f, 72f); figure(g.recovery?.value?.toString() ?: "–", 18f, 32f + size * .95f, size, if (g.recovery == null) muted else main.of(s.light), room = mid - 28f)
                    fit(word(g), 18f, low - (if (h > 130 && g.read != null) 18f else 0f), 16f, ink, 600, mid - 26f)
                    if (h > 130 && g.read != null) text("Band ${g.read}", 18f, low, 12f, muted, 400)
                    val rows = listOf(Triple("Sleep", g.sleep?.value?.toString(), (g.sleep?.value ?: 0) / 100f to Tone.NIGHT), Triple("Effort", g.effort?.value?.toString(), (g.effort?.value ?: 0) / 100f to Tone.MOVE),
                        Triple("Steps", g.steps?.let(::steps), ((g.steps ?: 0.0) / Goals.steps).toFloat() to Tone.MOVE))
                    val gap = (h - 28f) / 3
                    rows.forEachIndexed { i, (n, v, p) -> val y = 14f + gap * i + gap * .52f; text(n, mid, y, 14f, muted, 500); figure(v ?: "–", r, y, 20f, ink, right = true, room = r - mid - 54f); bar(mid, y + gap * .16f, r - mid, 6f, p.first, p.second) }
                }
                Face.RECOVERY -> if (s.dots && minOf(w, h) >= 125) dial(g.recovery?.value, titled("Recovery", g, w), word(g)) else {
                    text(titled("Recovery", g, w), 18f, 32f, 13f, muted, 500); age(g, w)
                    val size = if (h < 135) h * (if (s.dots) .29f else .34f) else (h * .46f).coerceAtMost(80f); figure(g.recovery?.value?.toString() ?: "–", 18f, 34f + size * .9f, size, if (g.recovery == null) muted else main.of(s.light))
                    fit(word(g), 18f, low - 12f, 15f, ink, 600, w - 36f); bar(18f, low - 4f, w - 36f, 6f, (g.recovery?.value ?: 0) / 100f, main)
                }
                Face.STEPS -> {
                    text(titled("Steps", g, w), 18f, 32f, 13f, muted, 500); age(g, w); figure(g.steps?.let(::steps) ?: "–", 18f, 66f, if (w < 150) 28f else 34f, ink)
                    val extra = g.fromPhone >= 1; if (extra) fit("${steps(g.fromPhone)} from phone", 18f, 84f, 12f, muted, 400, w - 36f)
                    val vals = (6L downTo 0L).map { g.days[g.today.minusDays(it)]?.get(Metric.STEPS) ?: 0.0 }; val top = maxOf(vals.max(), Goals.steps.toDouble()); val y0 = if (extra) 94f else 80f; val room = low - y0; val step = (w - 36f) / 7
                    if (room > 16) vals.forEachIndexed { i, v -> val bh = (room * v / top).toFloat().coerceAtLeast(3f); column(18f + step * i + 2f, low - bh, step - 4f, bh, main, i == 6) }
                }
                Face.SLEEP -> {
                    val slept = g.day[Metric.SLEEP]?.let { it + (g.day[Metric.NAP] ?: 0.0) }; text(if (Metric.NAP in g.day) "Sleep, with nap" else "Last night", 18f, 32f, 13f, muted, 500)
                    val score = g.sleep?.value?.toString() ?: "–"; val left = w - 50f - width(score, 38f)
                    if (slept == null) fit("No sleep yet", 18f, 70f, 22f, ink, 600, left) else figure(hm(slept), 18f, 72f, 38f, ink, room = left)
                    text("Score", r, 32f, 13f, muted, 500, right = true); figure(score, r, 72f, 38f, main.of(s.light), right = true)
                    val deep = g.day[Metric.DEEP]; val rem = g.day[Metric.REM]; val y = maxOf(h * .56f, 84f)
                    val night = g.day[Metric.SLEEP]
                    if (night != null && deep != null && rem != null && night > deep + rem) stages(listOf(deep, rem, night - deep - rem), 18f, y, w - 36f, if (h < 135) 10f else 16f) else bar(18f, y + 4f, w - 36f, 8f, ((slept ?: 0.0) / g.need).toFloat(), main)
                    if (h >= 135) Insights.tonight(g.days, g.need, g.today).bed?.let { fit(if (Insights.tooLate(it)) "Time to sleep" else "Be asleep by ${clock(it)}", 18f, low - 2f, 15f, ink, 600, w - 36f) }
                }
                Face.HEART -> {
                    val last = g.pulse.lastOrNull { it != null }; text("Heart rate" + (g.pulseAt?.let { " at $it" } ?: ""), 18f, 32f, 13f, muted, 500)
                    figure(last?.f(0) ?: "–", 18f, 70f, 38f, ink); if (last != null) text("bpm", 24f + width(last.f(0), 38f), 70f, 14f, muted, 500)
                    val have = g.pulse.filterNotNull(); if (have.size > 1) { text("Lowest ${have.min().f(0)}", r, 32f, 13f, muted, 500, right = true); text("Highest ${have.max().f(0)}", r, 52f, 13f, muted, 500, right = true); line(g.pulse, 18f, 84f, w - 36f, low - 84f, main) }
                    else text("Read your band to see today", 18f, low, 13f, muted, 400)
                }
            }
        }
        return b
    }

    /** Draws in dp with the app's own faces and colours. */
    private class Pen(c: Context, val cv: Canvas, val w: Float, val h: Float, val s: Skin) {
        val ink = s.ink.toInt(); val muted = (if (s.light) s.muted else s.soft).toInt()
        private val display = c.resources.getFont(if (s.dots) R.font.doto else R.font.instrument_sans); private val body = c.resources.getFont(if (s.dots) R.font.space_grotesk else R.font.figtree)
        private fun tint(color: Int, a: Float) = (color and 0xFFFFFF) or ((255 * a).toInt() shl 24)
        fun Tone.of(light: Boolean) = shade(light, s.dots).toInt()
        private fun brush(size: Float, color: Int, face: Typeface, weight: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = face; fontVariationSettings = "'wght' $weight"; textSize = size; this.color = color; fontFeatureSettings = "tnum" }
        fun text(t: String, x: Float, y: Float, size: Float, color: Int, weight: Int, right: Boolean = false) = cv.drawText(t, x, y, brush(size, color, body, weight).apply { if (right) textAlign = Paint.Align.RIGHT })
        /** Smaller rather than cut off. */
        fun fit(t: String, x: Float, y: Float, size: Float, color: Int, weight: Int, room: Float) { val p = brush(size, color, body, weight); val n = p.measureText(t); if (n > room) p.textSize = size * room / n; cv.drawText(t, x, y, p) }
        private fun dots(size: Float, color: Int) = if (s.dots) brush(size, color, display, 850).apply { fontVariationSettings = "'wght' 850, 'ROND' 100" } else brush(size, color, display, 450).apply { letterSpacing = -.035f }
        /** A number, in round dots in the Dots look. Smaller rather than cut off or run into its neighbour. */
        fun figure(t: String, x: Float, y: Float, size: Float, color: Int, right: Boolean = false, room: Float = w - 36f) {
            // Units stand small and plain beside the dotted digits.
            val parts = if (s.dots && t.any { it.isDigit() }) Regex("[0-9,.–−]+|[^0-9,.–−]+").findAll(t).map { it.value }.toList() else listOf(t)
            fun pen(q: String, z: Float) = if (parts.size > 1 && q.none { it.isDigit() }) brush(z * .46f, color, body, 500) else dots(z, color)
            val gap = size * .12f; val n = parts.sumOf { pen(it, size).measureText(it).toDouble() + if (it.length > 1 && it.first() == ' ' && it.last() == ' ') gap.toDouble() else 0.0 }.toFloat(); val z = if (n > room) size * room / n else size; var at = if (right) x - n * z / size else x
            parts.forEach { q -> val p = pen(q, z); cv.drawText(q, at, y, p); at += p.measureText(q) + if (q.length > 1 && q.first() == ' ' && q.last() == ' ') gap * z / size else 0f } }
        /** A ring of dots with the score in it, for a square widget. */
        fun dial(v: Int?, title: String, word: String) {
            val x = w / 2; val y = h / 2; val r = minOf(w, h) / 2 - 15f; val n = 40; val last = if (v == null) 0 else Math.round(v * n / 100f).coerceAtLeast(1); val lit = if (v != null && v < 34) s.bad.toInt() else ink
            for (k in 0 until n) { val a = 2 * Math.PI * k / n - Math.PI / 2; val now = k == last - 1; cv.drawCircle(x + (Math.cos(a) * r).toFloat(), y + (sin(a) * r).toFloat(), if (now) 4.6f else 3.5f, fill(color = if (now) Tone.HEART.of(s.light) else if (k < last) lit else s.rule.toInt())) }
            fun mid(t: String, at: Float, p: Paint, room: Float) { val m = p.measureText(t); if (m > room) p.textSize *= room / m; p.textAlign = Paint.Align.CENTER; cv.drawText(t, x, at, p) }
            mid(title, y - r * .42f, brush(12f, muted, body, 500), r * 1.4f); mid(v?.toString() ?: "–", y + r * .24f, dots(r * .82f, lit), r * 1.5f); mid(word, y + r * .56f, brush(13f, ink, body, 600), r * 1.35f)
        }
        fun width(t: String, size: Float) = dots(size, ink).measureText(t)
        private fun fill(shader: Shader? = null, color: Int = ink) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; this.shader = shader }

        /** Glass a home screen can show: the wallpaper comes through a little, a faint ribbon lies in it, light on the rim. Android doesn't let a widget blur what is behind it. */
        fun pane(t: Tone) {
            val box = RectF(.75f, .75f, w - .75f, h - .75f)
            if (s.dots) { cv.drawRoundRect(box, 26f, 26f, fill(color = s.panelTop.toInt())); cv.drawRoundRect(box, 26f, 26f, fill(color = s.rule.toInt()).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f }); return }
             val top = s.panelTop.toInt(); val low = s.panelLow.toInt(); val c = t.of(s.light)
            val clip = Path().apply { addRoundRect(box, 26f, 26f, Path.Direction.CW) }
            cv.drawPath(clip, fill(LinearGradient(0f, 0f, 0f, h, tint(top, .90f), tint(low, .94f), Shader.TileMode.CLAMP)))
            cv.save(); cv.clipPath(clip)
            for (i in 0 until 16) { val p = Path(); val k = i / 15f
                for (j in 0..24) { val u = j / 24f; val x = w * (-.05f + 1.1f * u); val y = h * (.80f + .16f * sin(u * 5f + k * 1.1f) + k * .16f * (.4f + u)); if (j == 0) p.moveTo(x, y) else p.lineTo(x, y) }
                cv.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.1f; color = tint(c, .16f * (1 - k * .7f)) }) }
            cv.restore()
            val rim = if (s.light) intArrayOf(tint(-1, 1f), tint(-1, .4f), tint(0x171411, .16f)) else intArrayOf(tint(-1, .40f), tint(-1, .06f), tint(-1, .18f))
            cv.drawRoundRect(box, 26f, 26f, fill(LinearGradient(0f, 0f, w, h, rim, null, Shader.TileMode.CLAMP)).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f })
        }
        /** A block of whole dots standing on its lower edge. */
        private fun cells(x: Float, y: Float, w: Float, h: Float, color: Int) { val cols = Math.round(w / 5f).coerceAtLeast(1); val p = w / cols; val rows = Math.round(h / p).coerceAtLeast(1); val f = fill(color = color)
            for (r in 0 until rows) for (c in 0 until cols) cv.drawCircle(x + p * (c + .5f), y + h - p * (r + .5f), p * .38f, f) }
        fun bar(x: Float, y: Float, w: Float, h: Float, k: Float, t: Tone) {
            if (s.dots) { val n = Math.round(w / (h + .5f)).coerceAtLeast(1); val p = w / n; val on = if (k > 0) Math.round(n * k.coerceAtMost(1f)).coerceAtLeast(1) else 0
                for (i in 0 until n) cv.drawCircle(x + p * (i + .5f), y + h / 2, p * .38f, fill(color = if (i < on) t.of(s.light) else s.rule.toInt())); return }
            cv.drawRoundRect(RectF(x, y, x + w, y + h), h / 2, h / 2, fill(color = s.sunk.toInt()))
            if (k > 0) { val e = x + maxOf(h, w * k.coerceAtMost(1f)); val c = t.of(s.light); cv.drawRoundRect(RectF(x, y, e, y + h), h / 2, h / 2, fill(LinearGradient(x, 0f, e, 0f, tint(c, .6f), c, Shader.TileMode.CLAMP))) }
        }
        fun column(x: Float, y: Float, w: Float, h: Float, t: Tone, now: Boolean) = if (s.dots) cells(x, y, w, h, if (now) t.of(s.light) else tint(t.of(s.light), .42f)) else cv.drawRoundRect(RectF(x, y, x + w, y + h), 3.5f, 3.5f, fill(color = tint(t.of(s.light), if (now) 1f else .5f)))
        fun stages(v: List<Double>, x: Float, y: Float, w: Float, h: Float) { var at = x; val room = w - 2f * (v.size - 1); val sum = v.sum(); v.forEachIndexed { i, n -> val l = (room * n / sum).toFloat(); if (s.dots) cells(at, y, l, h, s.stages[i].toInt()) else cv.drawRoundRect(RectF(at, y, at + l, y + h), 4f, 4f, fill(color = s.stages[i].toInt())); at += l + 2 } }
        /** A gap in the readings stays a gap. */
        fun line(v: List<Double?>, x: Float, y: Float, w: Float, h: Float, t: Tone) {
            val have = v.filterNotNull(); val lo = have.min(); val span = maxOf(have.max() - lo, 20.0); val c = t.of(s.light); val p = Path(); var pen = false; var end: PointF? = null
            v.forEachIndexed { i, n -> if (n == null) pen = false else { val q = PointF(x + w * i / (v.size - 1), (y + h - h * (n - lo) / span).toFloat()); if (pen) p.lineTo(q.x, q.y) else p.moveTo(q.x, q.y); pen = true; end = q } }
            cv.drawPath(p, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2.2f; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND; color = c; if (s.dots) { strokeWidth = 2.8f; pathEffect = DashPathEffect(floatArrayOf(.01f, 4.6f), 0f) } })
            end?.let { cv.drawCircle(it.x, it.y, 6.5f, fill(color = s.panelLow.toInt())); cv.drawCircle(it.x, it.y, 4.2f, fill(color = c)) }
        }
    }
}

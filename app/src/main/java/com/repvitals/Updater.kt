package com.repvitals

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext

/** Updates the app from its own GitHub releases. This is the only code that uses the internet, and it sends nothing about you. */
object Updater {
    data class Release(val version: String, val url: String, val bytes: Long, val sha256: String, /** What changed, one line each; a line starting with # is a heading. */ val news: List<String> = emptyList())
    sealed interface State {
        data object Idle : State; data object Checking : State; data object Newest : State
        data class Ready(val r: Release) : State; data class Loading(val r: Release, val part: Float) : State
        /** Downloaded and checked. [allow]: Android first wants a yes to installs from this app. */
        data class Install(val r: Release, val allow: Boolean) : State
        /** [late]: while downloading or installing, so Today shows it too. */
        data class Failed(val why: String, val late: Boolean = false) : State
    }
    var state by mutableStateOf<State>(State.Idle); internal set
    const val LATEST = "https://api.github.com/repos/manikantaraavi/BandVitals/releases/latest"
    private const val MOST = 200_000_000L
    private class Stop(why: String) : Exception(why)

    private fun prefs(c: Context) = c.getSharedPreferences("update", Context.MODE_PRIVATE)
    fun auto(c: Context) = prefs(c).getBoolean("auto", true)
    fun setAuto(c: Context, on: Boolean) = prefs(c).edit().putBoolean("auto", on).apply()
    fun due(c: Context, now: Long = System.currentTimeMillis()) = auto(c) && now - prefs(c).getLong("last", 0) !in 0 until 6 * 3_600_000L
    /** A newer version that was found stays known until it is installed, so Today keeps showing it. */
    fun found(c: Context, mine: String = version(c)): Release? = kept(c, "found")?.takeIf { newer(it.version, mine) }
    private fun kept(c: Context, key: String) = prefs(c).getString(key, null)?.split("\n")?.takeIf { it.size >= 4 }?.let { l -> Release(l[0], l[1], l[2].toLongOrNull() ?: 0, l[3], l.drop(4)) }
    private fun keep(c: Context, key: String, r: Release?) = prefs(c).edit().apply { if (r == null) remove(key) else putString(key, (listOf(r.version, r.url, r.bytes, r.sha256) + r.news).joinToString("\n")) }.apply()
    fun version(c: Context): String = runCatching { c.packageManager.getPackageInfo(c.packageName, 0).versionName }.getOrNull().orEmpty()

    private fun parts(s: String) = if (Regex("v?\\d+(\\.\\d+)*").matches(s)) s.removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 } else null
    fun newer(a: String, b: String): Boolean { val x = parts(a) ?: return false; val y = parts(b) ?: return true; for (i in 0 until maxOf(x.size, y.size)) { val d = (x.getOrNull(i) ?: 0) - (y.getOrNull(i) ?: 0); if (d != 0) return d > 0 }; return false }
    fun allowed(u: URL) = u.protocol == "https" && (u.host == "api.github.com" || u.host == "github.com" || u.host.endsWith(".githubusercontent.com"))
    /** The headings and list lines of the release's notes, as plain text. Everything else is left out. */
    fun news(body: String): List<String> = body.lines().map { it.trim() }.mapNotNull { l ->
        val head = Regex("\\*\\*([^*]+)\\*\\*|#+ (.+)").matchEntire(l)
        if (head != null) "#" + head.groupValues.drop(1).first { it.isNotEmpty() }
        else if (l.startsWith("- ") || l.startsWith("* ")) l.drop(2).replace(Regex("\\[([^]]*)]\\([^)]*\\)"), "$1").replace(Regex("[*`]"), "").trim().trimStart('#').let { if (it.length > 200) it.take(199) + "…" else it }.ifEmpty { null }
        else null
    }.take(30).let { l -> l.filterIndexed { i, x -> !x.startsWith("#") || l.getOrNull(i + 1)?.startsWith("#") == false } }
    /** Null when the release doesn't hold the file for this phone, or not its fingerprint. */
    fun read(json: String, file: String): Release? = runCatching { val o = JSONObject(json); val a = o.getJSONArray("assets"); val x = (0 until a.length()).map { a.getJSONObject(it) }.first { it.getString("name") == file }
        val sum = x.getString("digest").removePrefix("sha256:").lowercase(); val r = Release(o.getString("tag_name").removePrefix("v"), x.getString("browser_download_url"), x.getLong("size"), sum, news(o.optString("body")))
        r.takeIf { sum.length == 64 && parts(it.version) != null && it.bytes in 1..MOST && allowed(URL(it.url)) } }.getOrNull()

    /** Follows redirects by hand, so it never leaves GitHub. */
    internal var open: (String) -> InputStream = { first ->
        var at = URL(first); var hops = 0; var found: InputStream? = null
        while (found == null) {
            if (!allowed(at) || hops++ > 5) throw Stop("The download pointed somewhere other than GitHub, so it was stopped")
            val h = at.openConnection() as HttpURLConnection; h.instanceFollowRedirects = false; h.connectTimeout = 15_000; h.readTimeout = 20_000; h.setRequestProperty("User-Agent", "BandVitals")
            when (val code = h.responseCode) { 200 -> found = h.inputStream; in 300..399 -> { val to = h.getHeaderField("Location"); h.disconnect(); at = URL(at, to ?: throw Stop("GitHub gave no address")) }
                403, 429 -> { h.disconnect(); throw Stop("GitHub is busy. Try again in an hour") }; else -> { h.disconnect(); throw Stop("GitHub answered with error $code") } }
        }
        found
    }
    private fun words(e: Exception) = if (e is Stop) e.message!! else if (e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.SocketTimeoutException) "No connection to GitHub. Check your internet and try again" else "That didn't work. Try again"

    /** [quiet]: the daily check, which says nothing unless there is something new. */
    suspend fun check(c: Context, quiet: Boolean = false, mine: String = version(c), file: String = Update.file(Build.SUPPORTED_ABIS.toList())) {
        if (state is State.Checking || state is State.Loading || quiet && state is State.Failed && (state as State.Failed).late) return
        val before = state
        if (!quiet) state = State.Checking
        val left = state // a download you started meanwhile must not be undone by a late answer
        val next = try {
            val r = withContext(Dispatchers.IO) { read(open(LATEST).use { it.readBytes().decodeToString() }, file) } ?: throw Stop("The newest release has no file for this phone")
            prefs(c).edit().putLong("last", System.currentTimeMillis()).apply()
            keep(c, "found", r.takeIf { newer(it.version, mine) })
            // One that is downloaded waits for you, unless there is a newer one by now.
            if (before is State.Install && !newer(r.version, before.r.version)) before else if (newer(r.version, mine)) { if (before is State.Install) keep(c, "waiting", null); State.Ready(r) } else if (quiet) State.Idle else State.Newest
        } catch (e: CancellationException) { if (state === left) state = if (quiet) before else found(c, mine)?.let { State.Ready(it) } ?: State.Idle; throw e } catch (e: Exception) { if (quiet) before else State.Failed(words(e), found(c, mine) != null) }
        if (state === left) state = next
    }

    private fun apk(c: Context) = File(c.cacheDir, "update/BandVitals.apk")
    /** Downloads into the app's own cache and keeps the file only if it is exactly the one GitHub lists. */
    suspend fun download(c: Context, r: Release, right: (File) -> Boolean = { ours(c, it) }) {
        if (state is State.Loading) return
        state = State.Loading(r, 0f); val f = apk(c)
        state = try {
            withContext(Dispatchers.IO) {
                f.parentFile!!.mkdirs(); f.delete(); if (f.parentFile!!.usableSpace.let { it > 0 && it < r.bytes * 3 }) throw Stop("Not enough free space on the phone")
                val sum = MessageDigest.getInstance("SHA-256"); var n = 0L; var told = 0
                open(r.url).use { i -> f.outputStream().use { o -> val b = ByteArray(65_536); while (true) { coroutineContext.ensureActive(); val k = i.read(b); if (k < 0) break; n += k; if (n > r.bytes) break; o.write(b, 0, k); sum.update(b, 0, k)
                    val p = (100 * n / r.bytes).toInt(); if (p != told) { told = p; withContext(Dispatchers.Main) { state = State.Loading(r, p / 100f) } } } } }
                if (n != r.bytes || sum.digest().joinToString("") { "%02x".format(it) } != r.sha256 || !right(f)) throw Stop("The file wasn't complete or wasn't ours, so it was deleted. Try again")
            }
            // Android can end the app when you allow installs, so the finished download is remembered.
            keep(c, "waiting", r)
            State.Install(r, !c.packageManager.canRequestPackageInstalls())
        } catch (e: CancellationException) { f.delete(); state = State.Ready(r); throw e } catch (e: Exception) { f.delete(); State.Failed(words(e), true) }
    }
    /** The same app, a newer version, signed with the same key. Android checks the key again. */
    @Suppress("DEPRECATION") private fun ours(c: Context, f: File): Boolean { val pm = c.packageManager; val flag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val new = pm.getPackageArchiveInfo(f.path, flag) ?: return false; val old = pm.getPackageInfo(c.packageName, flag)
        fun keys(p: android.content.pm.PackageInfo) = (if (Build.VERSION.SDK_INT >= 28) p.signingInfo?.apkContentsSigners else p.signatures)?.toSet().orEmpty()
        return new.packageName == c.packageName && new.versionCode > old.versionCode && keys(new).let { it.isEmpty() || it == keys(old) } }

    fun askToAllow(c: Context) = runCatching { c.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${c.packageName}"))) }.isSuccess
    /** Hands the file to Android, which asks you to confirm. */
    suspend fun install(c: Context) {
        val s = state as? State.Install ?: return
        if (!c.packageManager.canRequestPackageInstalls()) { state = s.copy(allow = true); askToAllow(c); return }
        state = s.copy(allow = false)
        try { withContext(Dispatchers.IO) {
            val p = c.packageManager.packageInstaller; p.mySessions.forEach { runCatching { p.abandonSession(it.sessionId) } }
            val id = p.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(c.packageName); setSize(apk(c).length()) })
            p.openSession(id).use { w -> w.openWrite("app", 0, apk(c).length()).use { o -> apk(c).inputStream().use { it.copyTo(o) }; w.fsync(o) }
                w.commit(PendingIntent.getBroadcast(c, 90, Intent(c, UpdateAnswer::class.java), PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0).intentSender) }
        } } catch (e: CancellationException) { throw e } catch (e: Exception) { state = State.Failed("Android didn't accept the update. Try again", true) }
    }
    /** On start: a finished download goes on where it was, if it is still exactly that file and newer than the app. Anything else is only in the way. */
    suspend fun resume(c: Context, mine: String = version(c), right: (File) -> Boolean = { ours(c, it) }) {
        if (state !is State.Idle) return
        val r = kept(c, "waiting"); val f = apk(c)
        val good = r != null && newer(r.version, mine) && withContext(Dispatchers.IO) { runCatching { f.length() == r.bytes && sum(f) == r.sha256 && right(f) }.getOrDefault(false) }
        if (state !is State.Idle) return
        if (good) state = State.Install(r!!, !c.packageManager.canRequestPackageInstalls()) else { keep(c, "waiting", null); tidy(c); found(c, mine)?.let { state = State.Ready(it) } }
    }
    private fun sum(f: File) = MessageDigest.getInstance("SHA-256").let { m -> f.inputStream().use { i -> val b = ByteArray(65_536); while (true) { val k = i.read(b); if (k < 0) break; m.update(b, 0, k) } }; m.digest().joinToString("") { "%02x".format(it) } }
    fun tidy(c: Context) { if (state is State.Idle) runCatching { File(c.cacheDir, "update").deleteRecursively() } }
    fun clear(c: Context) { state = State.Idle; tidy(c); prefs(c).edit().clear().apply() }
}

/** What Android says about the install. */
class UpdateAnswer : BroadcastReceiver() {
    @Suppress("DEPRECATION") override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> (i.getParcelableExtra(Intent.EXTRA_INTENT) as? Intent)?.let { runCatching { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            PackageInstaller.STATUS_SUCCESS -> Updater.state = Updater.State.Idle
            PackageInstaller.STATUS_FAILURE_ABORTED -> {} // you said no: the Install button stays
            PackageInstaller.STATUS_FAILURE_STORAGE -> Updater.state = Updater.State.Failed("Not enough free space on the phone", true)
            PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> Updater.state = Updater.State.Failed("This update doesn't fit the app on this phone", true)
            else -> Updater.state = Updater.State.Failed("Android didn't install the update. Try again", true)
        }
    }
}

/** What the new version brings: the first few lines, the rest on a tap. */
@Composable
private fun News(r: Updater.Release) {
    if (r.news.isEmpty()) return
    var all by remember(r.version) { mutableStateOf(false) }
    val few = r.news.take(5)
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("What's new", style = body(16, Ink, 600))
        (if (all) r.news else few.dropLastWhile { it.startsWith("#") }).forEach { l ->
            if (l.startsWith("#")) Text(l.drop(1), style = body(14, Muted, 600))
            else Row { Text("•", Modifier.padding(end = 8.dp), style = body(15, Muted)); Text(l, Modifier.weight(1f), style = body(15, Soft)) }
        }
    }
    if (r.news.size > few.size) Link(if (all) "Show less" else "Show everything new") { all = !all }
}

/** The steps of an update, in the Band tab and, when one is found, on Today. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UpdateSteps(vm: MainViewModel) {
    val c = LocalContext.current
    when (val s = Updater.state) {
        Updater.State.Idle -> MainButton("Check for updates") { vm.update { Updater.check(c) } }
        Updater.State.Checking -> Note("Asking GitHub for the newest version.")
        Updater.State.Newest -> { Text("You have the newest version", style = body(17, Ink, 600)); QuietButton("Check again") { vm.update { Updater.check(c) } } }
        is Updater.State.Ready -> { Text("Version ${s.r.version} is ready", style = body(17, Ink, 600)); Note("It is ${(s.r.bytes / 1e6).f(0)} MB. Your data stays."); News(s.r); MainButton("Download update") { vm.update { Updater.download(c, s.r); Updater.install(c) } } }
        is Updater.State.Loading -> { Text("Downloading ${s.r.version}: ${(s.part * 100).toInt()}%", style = body(17, Ink, 600))
            Canvas(Modifier.fillMaxWidth().height(10.dp).semantics { contentDescription = "${(s.part * 100).toInt()} percent downloaded" }) { val r = CornerRadius(size.height / 2); drawRoundRect(Sunk, cornerRadius = r); if (s.part > 0) drawRoundRect(Signal, size = Size((size.width * s.part).coerceAtLeast(size.height), size.height), cornerRadius = r) }
            QuietButton("Cancel") { vm.stopUpdate() } }
        is Updater.State.Install -> { Text("Version ${s.r.version} is downloaded", style = body(17, Ink, 600)); Note(if (s.allow) "Android needs your yes once: switch on \"Allow from this source\" for BandVitals, come back here and tap Install." else "Tap Install when Android asks.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { MainButton("Install") { vm.update { Updater.install(c) } }; if (s.allow) QuietButton("Open the setting") { if (!Updater.askToAllow(c)) vm.message = "Open your phone's settings and search for \"Install unknown apps\"" } } }
        is Updater.State.Failed -> { Note(s.why + "."); QuietButton("Try again") { vm.update { Updater.check(c) } } }
    }
}

@Composable
internal fun UpdateCard(vm: MainViewModel) {
    val c = LocalContext.current; var auto by remember { mutableStateOf(Updater.auto(c)) }
    Section("Update") {
        Line("Your version", Updater.version(c)); UpdateSteps(vm)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 12.dp)) { Text("Check by itself", style = body(16, Ink, 500)); Text("When you open the app, every 6 hours at most. A new version stays on Today until you install it", style = body(14, Muted)) }
            Toggle("Check by itself", auto) { auto = !auto; Updater.setAuto(c, auto) } }
        Note("This is the only thing the app uses the internet for. It asks GitHub for the newest version and sends nothing about you or your readings.", Muted)
    }
}

/** On top of Today, whichever day is open, from when a newer version is found until it is installed. */
@Composable
internal fun UpdateNews(vm: MainViewModel) { val c = LocalContext.current; val s = Updater.state; if (s is Updater.State.Checking && remember(s) { Updater.found(c) != null } || s is Updater.State.Ready || s is Updater.State.Loading || s is Updater.State.Install || s is Updater.State.Failed && s.late) Panel("Update") { UpdateSteps(vm) } }

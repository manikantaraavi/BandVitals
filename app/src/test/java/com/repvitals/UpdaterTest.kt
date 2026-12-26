package com.repvitals

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import androidx.compose.ui.test.*
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.net.URL
import java.security.MessageDigest

private const val HOME = "https://github.com/manikantaraavi/BandVitals/releases/download/v9.0.1/"
private fun sum(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
private fun answer(b: ByteArray, tag: String = "v9.0.1", url: String = HOME, sha: String = sum(b)) = """{"tag_name":"$tag","body":"**New**\r\n- Your pulse through the night\r\n- Active minutes over 7 days\r\n\r\n**Fixed**\r\n- Saved readings show when the app opens\r\n- A broken record never replaces a good night\r\n\r\n**Which file?** Most phones: arm64.","assets":[{"name":"SHA256.txt","size":3,"digest":"sha256:00","browser_download_url":"${HOME}SHA256.txt"},{"name":"BandVitals-arm64.apk","size":${b.size},"digest":"sha256:$sha","browser_download_url":"${url}BandVitals-arm64.apk"}]}"""

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UpdaterTest {
    @Test fun aNewerVersionReplacesOneThatWaitsToBeInstalled() {
        val r = Updater.read(answer(apk), file)!!; Updater.open = { answer(apk).toByteArray().inputStream() }; Updater.state = Updater.State.Install(r, false)
        work { Updater.check(c, quiet = true, mine = "2.0.2", file = file) }; assertTrue("the same one keeps waiting", Updater.state is Updater.State.Install)
        Updater.open = { answer(apk, tag = "v9.0.5").toByteArray().inputStream() }; work { Updater.check(c, quiet = true, mine = "2.0.2", file = file) }; assertEquals("9.0.5", (Updater.state as? Updater.State.Ready)?.r?.version)
    }
    @Test fun aLateCheckDoesNotUndoADownload() {
        val asked = java.util.concurrent.CountDownLatch(1); val gate = java.util.concurrent.CountDownLatch(1); val r = Updater.read(answer(apk), file)!!; Updater.state = Updater.State.Ready(r)
        Updater.open = { u -> if (u == Updater.LATEST) { asked.countDown(); gate.await(); answer(apk).toByteArray().inputStream() } else apk.inputStream() }
        val j = CoroutineScope(Dispatchers.Default).launch { Updater.check(c, quiet = true, mine = "1.0", file = file) }; asked.await(); j.cancel()
        work { Updater.download(c, r) { true } }; assertTrue(Updater.state is Updater.State.Install); gate.countDown(); work { j.join() }; assertTrue("${Updater.state}", Updater.state is Updater.State.Install)
    }
    private val c = ApplicationProvider.getApplicationContext<Context>(); private val apk = ByteArray(300_000) { (it * 7).toByte() }; private val file = "BandVitals-arm64.apk"; private val real = Updater.open
    private fun kept() = File(c.cacheDir, "update/BandVitals.apk")
    /** Progress is told on the main thread, so that must keep turning while the work runs elsewhere. */
    private fun work(w: suspend () -> Unit) { val j = CoroutineScope(Dispatchers.Default).launch { w() }; val stop = System.currentTimeMillis() + 60_000
        while (!j.isCompleted && System.currentTimeMillis() < stop) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); Thread.sleep(5) }; assertTrue(j.isCompleted) }
    @org.junit.After fun back() { Updater.open = real; Updater.clear(c) }

    @Test fun onlyGitHubAndOnlyNewer() {
        assertTrue(Updater.newer("1.1.21", "1.1.9")); assertFalse(Updater.newer("1.1.16", "1.1.21")); assertFalse(Updater.newer("v1.1.21", "1.1.21")); assertTrue(Updater.newer("2", "1.9.9")); assertFalse(Updater.newer("latest", "1.1.1"))
        for (u in listOf("https://api.github.com/x", "https://github.com/x", "https://release-assets.githubusercontent.com/x")) assertTrue(u, Updater.allowed(URL(u)))
        for (u in listOf("http://github.com/x", "https://github.com.evil.example/x", "https://evilgithub.com/x", "https://evilgithubusercontent.com/x", "https://example.com/github.com")) assertFalse(u, Updater.allowed(URL(u)))
        assertEquals("9.0.1", Updater.read(answer(apk), file)!!.version); assertNull(Updater.read(answer(apk, url = "https://example.com/"), file)); assertNull(Updater.read(answer(apk, sha = "12"), file)); assertNull(Updater.read(answer(apk), "other.apk")); assertNull(Updater.read("{}", file)); assertNull(Updater.read("<html>", file))
    }
    @Test fun anUpdateIsFoundDownloadedAndChecked() {
        Updater.open = { u -> (if (u == Updater.LATEST) answer(apk).toByteArray() else apk).inputStream() }
        work { Updater.check(c, mine = "9.0.1", file = file) }; assertEquals(Updater.State.Newest, Updater.state); work { Updater.check(c, mine = "9.1", file = file) }; assertEquals("a newer app isn't sent back", Updater.State.Newest, Updater.state)
        work { Updater.check(c, mine = "1.1.21", file = file) }; val r = (Updater.state as Updater.State.Ready).r
        work { Updater.download(c, r) { true } }; assertTrue(Updater.state.toString(), Updater.state is Updater.State.Install); assertArrayEquals(apk, kept().readBytes())
        // Android ended the app while installs were being allowed: the download is still there, unless it changed or is no longer newer.
        Updater.state = Updater.State.Idle; work { Updater.resume(c, mine = "1.1.21") { true } }; assertEquals(r, (Updater.state as Updater.State.Install).r)
        Updater.state = Updater.State.Idle; kept().writeBytes(apk.copyOf().also { it[5] = 99 }); work { Updater.resume(c, mine = "1.1.21") { true } }; assertEquals("the bad file goes, the update is still offered", Updater.State.Ready(r), Updater.state); assertFalse(kept().exists())
        work { Updater.download(c, r) { true } }; Updater.state = Updater.State.Idle; work { Updater.resume(c, mine = r.version) { true } }; assertEquals("already installed", Updater.State.Idle, Updater.state); assertFalse(kept().exists())
        work { Updater.download(c, r) }; assertTrue("not an app of ours", Updater.state is Updater.State.Failed); assertFalse(kept().exists())
        for (bad in listOf(apk.copyOf(apk.size - 1), apk + 1, apk.copyOf().also { it[5] = 99 })) { Updater.open = { bad.inputStream() }; work { Updater.download(c, r) { true } }; assertTrue(Updater.state is Updater.State.Failed); assertFalse(kept().exists()) }
        Updater.open = { throw java.net.UnknownHostException() }; work { Updater.check(c) }; assertTrue((Updater.state as Updater.State.Failed).why.startsWith("No connection"))
        Updater.clear(c); work { Updater.check(c, quiet = true) }; assertEquals("the daily check keeps quiet", Updater.State.Idle, Updater.state)
    }
    @Test fun aFoundUpdateIsNeverForgotten() {
        val apk = ByteArray(9_000) { 5 }; val file = "BandVitals-arm64.apk"
        Updater.open = { answer(apk).toByteArray().inputStream() }; work { Updater.check(c, quiet = true, mine = "2.0.1", file = file) }; assertEquals("9.0.1", Updater.found(c, "2.0.1")!!.version)
        // The app was closed and opened again.
        Updater.state = Updater.State.Idle; work { Updater.resume(c, "2.0.1") { true } }; assertEquals("9.0.1", (Updater.state as Updater.State.Ready).r.version)
        // No internet: the quiet check leaves it, and a check you ask for says why and stays on Today.
        Updater.open = { throw java.net.UnknownHostException() }; work { Updater.check(c, quiet = true, mine = "2.0.1", file = file) }; assertTrue(Updater.state is Updater.State.Ready)
        work { Updater.check(c, mine = "2.0.1", file = file) }; assertTrue((Updater.state as Updater.State.Failed).late)
        // Installed: it is gone.
        assertEquals(null, Updater.found(c, "9.0.1")); Updater.state = Updater.State.Idle; work { Updater.resume(c, "9.0.1") { true } }; assertEquals(Updater.State.Idle, Updater.state)
    }
    @Test fun dailyCheckIsYourChoice() {
        val now = 1_800_000_000_000L; assertTrue("on unless you switch it off", Updater.due(c, now)); Updater.setAuto(c, false); assertFalse(Updater.due(c, now)); Updater.setAuto(c, true); assertTrue(Updater.due(c, now)); c.getSharedPreferences("update", 0).edit().putLong("last", now - 3_600_000).commit(); assertFalse(Updater.due(c, now)); assertTrue(Updater.due(c, now + 86_400_000))
        val told = Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE_STORAGE); UpdateAnswer().onReceive(c, told); assertTrue(Updater.state is Updater.State.Failed)
    }
    /** Asks the real GitHub. Only with LIVE=1, as a test shouldn't fail because a site is down. */
    @Test fun theRealReleaseComesThrough() {
        org.junit.Assume.assumeTrue(System.getenv("LIVE") == "1"); work { Updater.check(c, mine = "1.1.1", file = file) }; val r = (Updater.state as? Updater.State.Ready)?.r ?: error(Updater.state)
        work { Updater.download(c, r) { true } }; assertTrue(Updater.state.toString(), Updater.state is Updater.State.Install); assertEquals(r.bytes, kept().length()); println("live: ${r.version}, ${r.bytes} bytes")
    }
}

/** The whole way through the card, in the app. */
class UpdateScreenTest : ScreenTest() {
    @Test fun nothingOpensOutsideTheApp() {
        val c = ApplicationProvider.getApplicationContext<android.app.Application>(); c.getSharedPreferences("look", 0).edit().putString("mode", "DARK").putBoolean("toured", true).commit(); fillDays(c); val apk = ByteArray(90_000) { 3 }; val real = Updater.open; lateinit var vm: MainViewModel
        fun SemanticsNodeInteraction.tap() { performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick); rule.waitForIdle() }
        fun until(what: () -> Boolean) = rule.waitUntil(20_000) { org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle(); what() }
        try { androidx.test.core.app.ActivityScenario.launch(MainActivity::class.java).use { s ->
            s.onActivity { vm = androidx.lifecycle.ViewModelProvider(it)[MainViewModel::class.java]; vm.goTo = 4; vm.page = BandPage.UPDATE }; rule.waitForIdle()
            Updater.open = { answer(apk, tag = "v1.0").toByteArray().replace(c).inputStream() }; rule.onNodeWithText("Check for updates").tap(); until { Updater.state == Updater.State.Newest }; rule.onNodeWithText("You have the newest version").assertExists()
            Updater.open = { answer(apk).toByteArray().replace(c).inputStream() }; rule.onNodeWithText("Check again").tap(); until { Updater.state is Updater.State.Ready }; rule.onNodeWithText("Version 9.0.1 is ready").performScrollTo(); rule.onNodeWithText("What's new").assertExists(); rule.onNodeWithText("Show everything new").performScrollTo(); s.shot("u1-ready")
            s.onActivity { vm.goTo = 0 }; rule.waitForIdle(); rule.onNodeWithText("Download update").assertExists(); s.shot("u2-today"); assertNull("no browser", org.robolectric.Shadows.shadowOf(c).nextStartedActivity)
        } } finally { Updater.open = real; Updater.clear(c) }
    }
    /** The test phone may count as another kind, so offer it the file it asks for. */
    private fun ByteArray.replace(c: Context) = decodeToString().replace("\"BandVitals-arm64.apk\"", "\"${Update.file(android.os.Build.SUPPORTED_ABIS.toList())}\"").toByteArray()
}

/** What the app shows of a release's notes. */
class NewsTest {
    @org.junit.Test fun onlyHeadingsAndLinesInPlainWords() {
        assertEquals(listOf("#New", "Night pulse, see here", "#Fixed", "Steps"), Updater.news("Hello\r\n**New**\r\n- Night **pulse**, [see here](https://x.y)\r\n\r\n## Fixed\n* Steps\n**Which file?** Most phones: arm64\n**Full Changelog**: https://x"))
        assertEquals(emptyList<String>(), Updater.news("")); assertEquals(emptyList<String>(), Updater.news("**Fixed**\n**New**")); assertEquals(200, Updater.news("- " + "a".repeat(900)).single().length)
    }
}

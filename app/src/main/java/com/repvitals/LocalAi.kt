package com.repvitals

import android.app.ActivityManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** What decides which model a phone can run. [ram] is what Android reports, which is a little less than on the box. */
data class Phone(val ram: Int, val free: Long, val wide: Boolean, val low: Boolean, val chip: String, val android: String) {
    companion object {
        fun of(c: Context): Phone {
            val am = c.getSystemService(ActivityManager::class.java); val m = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
            val chip = if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL.takeIf { it != Build.UNKNOWN } else null
            return Phone((m.totalMem / 1_000_000).toInt(), c.filesDir.usableSpace / 1_000_000, android.os.Process.is64Bit() && Build.SUPPORTED_64_BIT_ABIS.any { it == "arm64-v8a" || it == "x86_64" }, am.isLowRamDevice, chip ?: Build.HARDWARE, Build.VERSION.RELEASE)
        }
    }
}

/**
 * Models tried with this app's notes on a PC, best first. Neither needs an account. [ram] is an estimate: the model's published peak use (about
 * 1.7 and 2 GB) with room left for the rest of the phone. Smaller ones got the facts wrong too often to be worth a download.
 */
enum class Model(val title: String, val mb: Int, val ram: Int, val about: String, val page: String, val file: String) {
    LARGE("Gemma 4 E2B", 2482, 7000, "Writes good notes.", "gemma-4-E2B-it-litert-lm", "gemma-4-E2B-it.litertlm"),
    SMALL("Qwen3 0.6B", 343, 5000, "Often gets facts wrong. The app then keeps its own note.", "Qwen3-0.6B", "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm");
    val url get() = "https://huggingface.co/litert-community/$page"
    /** Why this phone can't run it, or null when it can. */
    fun why(p: Phone) = if (!p.wide) "Needs a 64-bit phone" else if (p.low || p.ram < ram) "Needs about ${if (ram >= 7000) 8 else 6} GB of memory" else null
    companion object {
        /** Models this phone has the memory for. Empty: the written rules do the work, which they can on every phone. */
        fun fitting(p: Phone) = entries.filter { it.why(p) == null }
    }
}

/**
 * An optional text model on phones without Gemini Nano. The app can't download anything, so you fetch the file with your browser and
 * pick it here. It runs in a process of its own: if a phone can't cope with it, only that process ends and the app carries on.
 */
object LocalAi {
    private const val FAILS = 2
    /** Who writes the daily note. Whatever is picked, the app's own rules step in when a model has no good answer. */
    enum class Writer(val word: String) { BEST("Best for this phone"), NANO("Gemini Nano"), FILE("My model"), RULES("No AI") }
    fun writer(c: Context) = c.getSharedPreferences("ai", Context.MODE_PRIVATE).getString("writer", null)?.let { n -> Writer.entries.firstOrNull { it.name == n } } ?: Writer.BEST
    fun pick(c: Context, w: Writer) = c.getSharedPreferences("ai", Context.MODE_PRIVATE).edit().putString("writer", w.name).apply()
    /** Which models to ask, in order. */
    fun order(w: Writer) = when (w) { Writer.BEST -> listOf(Writer.NANO, Writer.FILE); Writer.RULES -> emptyList(); else -> listOf(w) }
    private fun prefs(c: Context) = c.getSharedPreferences("model", Context.MODE_PRIVATE)
    fun file(c: Context) = File(c.filesDir, "model/model.litertlm")
    fun name(c: Context): String? = prefs(c).getString("name", null)?.takeIf { file(c).exists() }
    fun failed(c: Context) = prefs(c).getInt("fails", 0) >= FAILS
    fun seconds(c: Context) = prefs(c).getInt("seconds", 0).takeIf { it > 0 }
    fun clear(c: Context) { file(c).parentFile!!.deleteRecursively(); File(c.cacheDir, "model").deleteRecursively(); prefs(c).edit().clear().apply(); if (writer(c) == Writer.FILE) pick(c, Writer.BEST) }
    fun retry(c: Context) = prefs(c).edit().remove("fails").apply()

    /** Copies the picked file in, after checking that it is a model and that there is room. Throws with words for the user. */
    fun take(c: Context, u: Uri, name: String, size: Long, progress: (Float) -> Unit) {
        fun no(s: String): Nothing = throw IllegalArgumentException(s)
        val f = file(c); f.parentFile!!.mkdirs(); val tmp = File(f.path + ".tmp"); tmp.delete()
        // A browser can leave a stopped download under its full name.
        Model.entries.firstOrNull { name.startsWith(it.file.removeSuffix(".litertlm")) }?.let { if (size in 1 until it.mb * 950_000L) no("This download isn't finished. Download it again.") }
        if (size > 0 && size + 300_000_000 > c.filesDir.usableSpace) no("There isn't enough free storage for this model")
        try {
            (c.contentResolver.openInputStream(u) ?: no("Couldn't open that file")).use { i ->
                val head = ByteArray(8); var n = 0; while (n < 8) { val r = i.read(head, n, 8 - n); if (r < 0) break; n += r }
                if (n < 8 || String(head, Charsets.US_ASCII) != "LITERTLM") no("That isn't a model this app can use. Its name should end in .litertlm")
                tmp.outputStream().use { o -> o.write(head); val b = ByteArray(1 shl 20); var done = 8L; while (true) { val r = i.read(b); if (r < 0) break; o.write(b, 0, r); done += r; if (size > 0) progress(done.toFloat() / size) }
                    if (size > 0 && done != size) no("The file didn't copy completely. Try again.") }
            }
            File(c.cacheDir, "model").deleteRecursively()
            java.nio.file.Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
            prefs(c).edit().clear().putString("name", name).apply()
        } finally { tmp.delete() }
    }

    /** Removes a copy that was cut off, which can be gigabytes. For when the app starts. */
    fun sweep(c: Context) { File(file(c).path + ".tmp").delete() }
    /** Counts how often the app left the screen. Android may stop a model then, which says nothing about the phone. */
    @Volatile var left = 0
    fun short(c: Context) = ActivityManager.MemoryInfo().also(c.getSystemService(ActivityManager::class.java)::getMemoryInfo).lowMemory

    /** Some models think aloud first; only the answer counts. */
    fun tidy(s: String) = s.substringAfterLast("</think>").replace("<think>", "").replace("**", "").trim().removeSurrounding("\"").trim()

    /** The model's answer, or null when there is none, it takes over [wait] milliseconds, or its process ends. */
    suspend fun ask(c: Context, prompt: String, wait: Long = 180_000): String? {
        if (name(c) == null || failed(c)) return null
        if (short(c)) return null
        val gone = left
        val answer = CompletableDeferred<String?>(); val from = System.currentTimeMillis()
        val back = Messenger(Handler(Looper.getMainLooper()) { answer.complete(it.data.getString("text")); true })
        val link = object : ServiceConnection {
            override fun onServiceConnected(n: ComponentName?, b: IBinder?) { runCatching { Messenger(b).send(Message.obtain().apply { data = Bundle().apply { putString("prompt", prompt) }; replyTo = back }) }.onFailure { answer.complete(null) } }
            override fun onServiceDisconnected(n: ComponentName?) { answer.complete(null) }
            override fun onBindingDied(n: ComponentName?) { answer.complete(null) }
        }
        var closed = false
        try {
            if (!c.bindService(Intent(c, ModelService::class.java), link, Context.BIND_AUTO_CREATE)) return null
            val text = withTimeoutOrNull(wait) { answer.await() }?.let(::tidy)?.ifEmpty { null }; closed = true
            prefs(c).edit().apply { if (text == null) { if (left == gone) putInt("fails", prefs(c).getInt("fails", 0) + 1) } else { putInt("fails", 0); putInt("seconds", ((System.currentTimeMillis() - from) / 1000).toInt().coerceAtLeast(1)) } }.apply()
            return text
        } finally { runCatching { c.unbindService(link) }; if (!closed) answer.cancel() }
    }
}

/** Runs the model once and goes, so its memory is free again. */
class ModelService : Service() {
    private val thread = HandlerThread("model").apply { start() }
    private val box by lazy { Messenger(Handler(thread.looper) { m -> val to = m.replyTo; val text = runCatching { write(m.data.getString("prompt")!!) }.getOrNull()
        runCatching { to?.send(Message.obtain().apply { data = Bundle().apply { putString("text", text) } }) }; true }) }
    override fun onBind(i: Intent?): IBinder = box.binder
    private fun write(prompt: String): String {
        val cache = File(cacheDir, "model").apply { mkdirs() }
        return Engine(EngineConfig(modelPath = LocalAi.file(this).absolutePath, backend = Backend.CPU(), maxNumTokens = 1024, cacheDir = cache.path)).use { e ->
            e.initialize()
            e.createConversation().use { it.sendMessage(prompt, mapOf("enable_thinking" to false)).contents.contents.filterIsInstance<Content.Text>().joinToString("") { t -> t.text } }
        }
    }
    override fun onDestroy() { super.onDestroy(); android.os.Process.killProcess(android.os.Process.myPid()) }
}

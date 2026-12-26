package com.repvitals

import android.content.Context
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * What the app did and when, so a fault can be found afterwards. It stays on the phone. Only fixed words and counts can get in:
 * never a reading, the band's address or an error's own text.
 */
object RepLog {
    enum class What { READ, READ_END, LINK, NO_LIST, SILENT, FAILED, JOB, JOB_END, DECODE_FAILED, FILE_SET_ASIDE, SAVE_FAILED, BACKUP, BACKUP_FAILED, RESTORED, CRASH }
    enum class Why { DONE, BUSY, FAILED, STOPPED }
    private const val LIMIT = 256 * 1024
    private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
    private fun dir(c: Context) = File(c.filesDir, "log")

    fun add(c: Context, what: What, vararg n: Pair<String, Any>) = write(c, what.name.lowercase() + n.joinToString("") { (k, v) -> " $k=" + when (v) { is Number, is Boolean -> "$v"; is Enum<*> -> v.name.lowercase(); else -> "?" } })
    /** The kind of error and where in this app, without its message. */
    fun fault(c: Context, what: What, e: Throwable) = write(c, what.name.lowercase() + " " + e.javaClass.simpleName + (e.stackTrace.firstOrNull { it.className.startsWith("com.repvitals") }?.let { " ${it.fileName}:${it.lineNumber}" } ?: ""))

    /** Logging must never break what it watches. */
    @Synchronized private fun write(c: Context, line: String) { runCatching {
        val f = File(dir(c).apply { mkdirs() }, "log.txt")
        if (f.length() > LIMIT) f.renameTo(File(dir(c), "log.1.txt").also { it.delete() })
        f.appendText("${LocalDateTime.now().format(TIME)} $line\n")
    } }
    @Synchronized fun lines(c: Context): List<String> = listOf("log.1.txt", "log.txt").flatMap { n -> File(dir(c), n).takeIf { it.exists() }?.readLines().orEmpty() }
    @Synchronized fun clear(c: Context) { dir(c).deleteRecursively() }

    /** Notes a crash before Android closes the app. */
    fun watch(c: Context) {
        val app = c.applicationContext; val next = Thread.getDefaultUncaughtExceptionHandler()
        if (next is Watcher) return
        Thread.setDefaultUncaughtExceptionHandler(Watcher(app, next))
    }
    private class Watcher(val c: Context, val next: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) { fault(c, What.CRASH, e); next?.uncaughtException(t, e) }
    }
}

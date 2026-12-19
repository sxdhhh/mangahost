package dev.mangahost.app.core

import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 应用内日志收集器（内存环形 + 文件落盘）。
 *
 * UI 日志框读 [snapshot]，丝滑滚动按 itemCount 驱动。
 * 与 cn.apixiaoyuan.app 的 AppLogger 同思路（有界队列 + 后台写盘），
 * 但本应用只需要「看队列 + 滚动」，不做过滤/折叠。
 */
object AppLog {
    private const val TAG = "MangaHostLog"
    private const val MAX_ENTRIES = 2000

    /** 单条日志。id 单调递增，用作 LazyColumn key 与「淡入只播一次」的判据。 */
    data class Entry(
        val time: String,
        val level: String,
        val tag: String,
        val message: String,
        val id: Long = 0L,
    ) {
        /** 单行文本（UI 直接用）。 */
        val line: String get() = "$time $level/$tag: $message"
    }

    private val queue = ArrayDeque<Entry>()
    private val lock = Any()

    @Volatile
    var logFile: File? = null

    /** 监听器，UI 用它感知新日志（不依赖 Flow，简单回调）。 */
    @Volatile
    var onNewEntry: ((Entry) -> Unit)? = null

    private val timeFmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val seq = java.util.concurrent.atomic.AtomicLong(0L)

    fun init(fileDir: File) {
        logFile = File(fileDir, "mangahost.log")
    }

    fun i(tag: String, message: String) = add("I", tag, message)
    fun w(tag: String, message: String) = add("W", tag, message)
    fun e(tag: String, message: String, t: Throwable? = null) =
        add("E", tag, if (t != null) "$message: ${t.message}" else message)
    fun d(tag: String, message: String) = add("D", tag, message)

    private fun add(level: String, tag: String, message: String) {
        val entry = Entry(timeFmt.format(Date()), level, tag, message, seq.incrementAndGet())
        synchronized(lock) {
            queue.addLast(entry)
            while (queue.size > MAX_ENTRIES) queue.removeFirst()
        }
        runCatching { onNewEntry?.invoke(entry) }
        // 文件落盘（简单追加，失败静默）
        runCatching {
            logFile?.appendText("${entry.time} $level/$tag: ${entry.message}\n")
        }
    }

    /** UI 取快照（拷贝，避免并发问题）。 */
    fun snapshot(): List<Entry> = synchronized(lock) { queue.toList() }

    fun clear() = synchronized(lock) { queue.clear() }
}
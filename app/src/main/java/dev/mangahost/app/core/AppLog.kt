package dev.mangahost.app.core

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 应用内日志收集器（内存环形 + 文件落盘 + **分类**）。
 *
 * UI 日志框读 [snapshot]，丝滑滚动按 itemCount 驱动。
 *
 * ## 分类（设置 → 日志 的 4 个下拉项）
 *
 * | 分类 | 语义 | 来源 tag |
 * |---|---|---|
 * | [Category.SERVER] | 主机编排 / Node / Python / 隧道 / 转发 | Host、NodeRuntime、PythonRuntime、Tunnel、Forwarder、Workspace、RepoFetcher、RepoStore、Update |
 * | [Category.SYNC] | 与手表「腕上漫画」的同步通道 | WearableBridge、WatchSync |
 * | [Category.ASTROBOX] | AstroBox 本地 API（配对 / 设备 / 上传 / 安装） | AstroBoxApi |
 * | [Category.APPCALL] | App 启动 / UI 交互调用 | App、UI |
 *
 * 未显式传 `category` 的调用按 tag 归入 [categoryForTag]。
 */
object AppLog {
    private const val TAG = "MangaHostLog"
    private const val MAX_ENTRIES = 2000

    /** 日志分类（设置 → 日志 的 4 档）。 */
    enum class Category(val label: String, val hint: String) {
        SERVER("server", "主机编排 / Node / Python / 隧道 / 转发"),
        SYNC("同步", "腕上漫画通道 / 握手 / 源下发 / 书架 / 封面 / 删除"),
        ASTROBOX("astrabox", "AstroBox 本地 API：配对 / 设备 / 上传 / 安装"),
        APPCALL("appcall", "App 启动与 UI 交互调用"),
        POST("post", "上传 / 下载 / 手表投递"),
        COMIC_PREVIEW("preview", "漫画搜索 / 详情 / 封面 / 章节图缓存"),
    }

    /** 按 tag 的默认归属（未显式传 category 时用）。 */
    fun categoryForTag(tag: String): Category = when (tag) {
        "WearableBridge", "WatchSync" -> Category.SYNC
        "Download", "Upload" -> Category.POST
        "MangaRepo", "ImageCache" -> Category.COMIC_PREVIEW
        "AstroBoxApi", "AstroBox" -> Category.ASTROBOX
        "App", "UI" -> Category.APPCALL
        "Host", "NodeRuntime", "PythonRuntime", "Tunnel", "Forwarder",
        "Workspace", "RepoFetcher", "RepoStore", "Update" -> Category.SERVER
        else -> Category.SERVER
    }

    /** 单条日志。id 单调递增，用作 LazyColumn key 与「淡入只播一次」的判据。 */
    data class Entry(
        val time: String,
        val level: String,
        val tag: String,
        val message: String,
        val id: Long = 0L,
        val category: Category = Category.SERVER,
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

    fun i(tag: String, message: String, category: Category? = null) = add("I", tag, message, category)
    fun w(tag: String, message: String, category: Category? = null) = add("W", tag, message, category)
    fun e(tag: String, message: String, t: Throwable? = null, category: Category? = null) =
        add("E", tag, if (t != null) "$message: ${t.message}" else message, category)
    fun d(tag: String, message: String, category: Category? = null) = add("D", tag, message, category)

    private fun add(level: String, tag: String, message: String, category: Category?) {
        val cat = category ?: categoryForTag(tag)
        val entry = Entry(timeFmt.format(Date()), level, tag, message, seq.incrementAndGet(), cat)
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

    /** UI 取快照（拷贝，避免并发问题）；可按分类过滤。 */
    fun snapshot(category: Category? = null): List<Entry> = synchronized(lock) {
        if (category == null) queue.toList() else queue.filter { it.category == category }
    }

    fun clear(category: Category? = null) {
        synchronized(lock) {
            if (category == null) queue.clear()
            else queue.removeAll { it.category == category }
        }
    }
}

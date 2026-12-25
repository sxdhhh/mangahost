package dev.mangahost.app.core

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 漫画下载器：内存队列 + 持久化任务 + 断点续传。
 *
 * ## 并发
 * - 整本：同时最多 2 本（[MAX_BOOKS]）
 * - 章：每本同时抓 2 章（[MAX_CHAPTERS]）
 * - 章节内图片：最多 4 并发（[MAX_PAGES]）
 * - 单页重试 3 次，指数退避 400 / 800 / 1600ms
 *
 * ## 落盘
 * ```
 * filesDir/comics/<sourceKey>/<comicId>/
 *   cover.jpg
 *   chapters/<n>/001.jpg …
 *   .tmp/<chapter>/<page>.part → rename 到 chapters/<n>/001.jpg
 * ```
 *
 * ## 断点续传
 * 已存在且 `length() > 0` 的图片直接跳过；`.tmp` 下的 `.part` 残留重试时覆盖。
 *
 * ## 重启续跑
 * [resumePending] 在 App.onCreate 调：把 [DownloadTask.State.RUNNING] 写回 QUEUED 重新入队。
 */
object MangaDownloader {
    private const val TAG = "Download"
    private const val MAX_BOOKS = 2
    private const val MAX_CHAPTERS = 2
    private const val MAX_PAGES = 4
    private const val MAX_RETRY = 3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val semaphore = Semaphore(MAX_BOOKS)

    /** 当前进程内正在跑的任务（comicId|sourceKey → Job）。 */
    private val running = java.util.concurrent.ConcurrentHashMap<String, Job>()

    /** 速度统计：最近窗口内入账字节与上次结算时间。 */
    private val bytesWindow = java.util.concurrent.atomic.AtomicLong(0L)
    private val windowStart = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
    private val speedKbpsRef = java.util.concurrent.atomic.AtomicInteger(0)

    /**
     * 对外可观察的“重复点击不重复入队”判断：
     * [isActive] 为 true 表示该本已有任务在队列/跑。
     */
    fun isActive(ctx: Context, comicId: String, sourceKey: String): Boolean {
        if (running.containsKey(keyOf(comicId, sourceKey))) return true
        val t = DownloadStore.find(comicId, sourceKey)
        return t != null && (t.state == DownloadTask.State.QUEUED || t.state == DownloadTask.State.RUNNING)
    }

    /** 入队下载整本（若已存在且处于 QUEUED/RUNNING 则不重复）。 */
    fun enqueue(ctx: Context, src: MangaSource, comicId: String, name: String, coverUrl: String) {
        val existing = DownloadStore.find(comicId, src.key)
        if (existing != null && (existing.state == DownloadTask.State.QUEUED || existing.state == DownloadTask.State.RUNNING)) return
        val task = DownloadTask(
            comicId = comicId,
            sourceKey = src.key,
            name = name,
            coverUrl = coverUrl,
            totalChapters = existing?.totalChapters ?: 0,
            state = DownloadTask.State.QUEUED,
            savedAt = System.currentTimeMillis(),
        )
        DownloadStore.upsert(task)
        AppLog.i(TAG, "入队：$name（$comicId）")
        launchTask(ctx.applicationContext, src, task)
    }

    /** 入队单话/多话下载（[chapters] 为空 → 整本）。 */
    fun enqueueChapters(
        ctx: Context,
        src: MangaSource,
        comicId: String,
        name: String,
        coverUrl: String,
        chapters: List<Int>,
    ) {
        val task = DownloadStore.find(comicId, src.key)
        val total = task?.totalChapters ?: 0
        if (task == null) {
            DownloadStore.upsert(
                DownloadTask(
                    comicId = comicId, sourceKey = src.key, name = name,
                    coverUrl = coverUrl, totalChapters = total,
                    state = DownloadTask.State.QUEUED,
                    savedAt = System.currentTimeMillis(),
                ),
            )
        }
        AppLog.i(TAG, "入队章节：$name 第 $chapters 话")
        val k = keyOf(comicId, src.key)
        if (running.containsKey(k)) return
        val job = scope.launch {
            semaphore.withPermit {
                try {
                    val t = DownloadStore.find(comicId, src.key) ?: return@withPermit
                    runTask(ctx.applicationContext, src, t, onlyChapters = chapters.ifEmpty { null })
                } finally {
                    running.remove(k)
                }
            }
        }
        running[k] = job
    }

    /** 内部：起一个任务协程（占 [MAX_BOOKS] 信号量，不在队列时等）。 */
    private fun launchTask(app: Context, src: MangaSource, task: DownloadTask) {
        val k = keyOf(task.comicId, task.sourceKey)
        if (running.containsKey(k)) return
        val job = scope.launch {
            semaphore.withPermit {
                try {
                    runTask(app, src, task)
                } finally {
                    running.remove(k)
                }
            }
        }
        running[k] = job
    }

    /** 任务主体：拉详情 → 获取总章节数/页数 → 逐章下。 */
    private suspend fun runTask(
        app: Context, src: MangaSource, task: DownloadTask, onlyChapters: List<Int>? = null,
    ) {
        val cur = DownloadStore.find(task.comicId, task.sourceKey) ?: task
        if (cur.state == DownloadTask.State.PAUSED) return
        updateState(task, DownloadTask.State.RUNNING, error = null)
        val detail = MangaRepository.detail(src, task.comicId).getOrNull()
        if (detail == null) {
            updateState(task, DownloadTask.State.FAILED, error = "拉取详情失败")
            AppLog.w(TAG, "详情失败：${task.name}")
            return
        }
        if (detail.totalChapters <= 0) {
            updateState(task, DownloadTask.State.FAILED, error = "该漫画没有可下载章节")
            AppLog.w(TAG, "没有章节可下载：${task.name}（${task.comicId}）")
            return
        }
        val all = (1..detail.totalChapters).toList()
        val chapters = (onlyChapters?.filter { it in all } ?: all).ifEmpty { all }
        updateState(task, DownloadTask.State.RUNNING, totalChapters = all.size)
        var totalPages = 0
        var donePages = 0
        var doneChapters = 0
        var anyFailed = false
        // 封面（可选，失败不阻塞）
        if (task.coverUrl.isNotEmpty()) {
            runCatching { downloadCover(app, task, task.coverUrl) }
        }
        val chapterSem = Semaphore(MAX_CHAPTERS)
        val progressLock = Mutex()
        // ── 阶段一：先拿齐所有章节的图片列表 → 汇总总页数（进度条以页为单位，开场即有分母）
        val pageLists = java.util.concurrent.ConcurrentHashMap<Int, List<String>>()
        val chapterTitles = java.util.concurrent.ConcurrentHashMap<Int, String>()
        coroutineScope {
            chapters.map { ch ->
                async {
                    chapterSem.withPermit {
                        if (isCancelled(task)) return@withPermit
                        val images = MangaRepository.chapterImages(src, task.comicId, ch).getOrNull()
                        if (images == null) {
                            progressLock.withLock { anyFailed = true }
                            AppLog.w(TAG, "章节列表失败：${task.name} 第 $ch 话")
                        } else {
                            pageLists[ch] = images.urls
                            if (images.title.isNotBlank()) chapterTitles[ch] = images.title.trim()
                        }
                    }
                }
            }.awaitAll()
        }
        if (isCancelled(task)) return
        // 元数据落盘：完整保存（标签/作者/简介/评分/章节标题…），供本地阅读与上传手表用
        runCatching { saveMeta(app, task, detail, chapterTitles) }
        totalPages = pageLists.values.sumOf { it.size }
        // 续传：以磁盘实际已存在的页数为起点（不闪 0，也不重复计数）
        donePages = pageLists.entries.sumOf { (ch, urls) ->
            var c = 0
            for (i in urls.indices) {
                if (DownloadStore.localPage(app, task.sourceKey, task.comicId, ch, i) != null) c++
            }
            c
        }
        doneChapters = pageLists.entries.count { (ch, urls) ->
            urls.isNotEmpty() && DownloadStore.localPage(app, task.sourceKey, task.comicId, ch, urls.lastIndex) != null
        }
        updateState(
            task, DownloadTask.State.RUNNING,
            doneChapters = doneChapters, totalChapters = all.size,
            totalPages = totalPages, donePages = donePages,
        )
        // ── 阶段二：逐页下载，每页完成即回调刷新（页级进度）
        var lastWrite = 0L
        coroutineScope {
            pageLists.entries.map { (ch, urls) ->
                async {
                    chapterSem.withPermit {
                        if (isCancelled(task)) return@withPermit
                        val ok = downloadChapterPages(app, task, ch, urls) {
                            progressLock.withLock {
                                donePages++
                                val now = System.currentTimeMillis()
                                if (now - lastWrite >= 200L || donePages >= totalPages) {
                                    lastWrite = now
                                    updateProgress(task, doneChapters, totalPages, donePages)
                                }
                            }
                        }
                        progressLock.withLock {
                            if (ok > 0) doneChapters++ else anyFailed = true
                            updateProgress(task, doneChapters, totalPages, donePages)
                        }
                    }
                }
            }.awaitAll()
        }
        if (isCancelled(task)) return
        val finalState = when {
            anyFailed && doneChapters == 0 -> DownloadTask.State.FAILED
            anyFailed -> DownloadTask.State.PARTIAL
            else -> DownloadTask.State.DONE
        }
        updateState(task, finalState, doneChapters = doneChapters, totalChapters = all.size, totalPages = totalPages, donePages = donePages)
        speedKbpsRef.set(0)
        AppLog.i(TAG, "下载结束：${task.name} → ${finalState.label}")
    }

    /** 把完整漫画元数据写到 <comicDir>/meta.json（供本地阅读 / 上传手表还原）。 */
    private fun saveMeta(app: Context, task: DownloadTask, detail: ComicDetail, chapterTitles: Map<Int, String>) {
        val dir = DownloadStore.comicDir(app, task.sourceKey, task.comicId)
        dir.mkdirs()
        val o = org.json.JSONObject()
        // 先铺源返回的原始 detail（未知字段也不丢），再用已知字段覆盖
        runCatching { org.json.JSONObject(detail.rawJson) }.getOrNull()?.let { raw ->
            raw.keys().forEach { k -> o.put(k, raw.opt(k)) }
        }
        o.put("comicId", detail.comicId)
        o.put("sourceKey", task.sourceKey)
        o.put("name", detail.name)
        o.put("cover", detail.coverUrl)
        o.put("coverUrl", detail.coverUrl)
        o.put("page_count", detail.pageCount)
        o.put("total_chapters", detail.totalChapters)
        o.put("views", detail.views)
        o.put("author", detail.author)
        o.put("description", detail.description)
        o.put("status", detail.status)
        o.put("rate", detail.rate)
        o.put("region", detail.region)
        o.put("language", detail.language)
        o.put("time", detail.updateTime)
        o.put("tags", org.json.JSONArray(detail.tags))
        val titles = org.json.JSONObject()
        chapterTitles.forEach { (k, v) -> titles.put(k.toString(), v) }
        o.put("chapterTitles", titles)
        o.put("savedAt", System.currentTimeMillis())
        File(dir, "meta.json").writeText(o.toString())
    }

    private suspend fun downloadCover(app: Context, task: DownloadTask, url: String) {
        val dir = DownloadStore.comicDir(app, task.sourceKey, task.comicId)
        val out = File(dir, "cover.jpg")
        if (out.isFile && out.length() > 0L) return
        val bytes = fetchBytes(url) ?: return
        out.parentFile?.mkdirs()
        out.writeBytes(bytes)
    }

    /** 下载一章的全部页面（最多 3 并发）。返回成功页数；每成功一页回调 [onPageDone]。 */
    private suspend fun downloadChapterPages(
        app: Context, task: DownloadTask, chapter: Int, urls: List<String>,
        onPageDone: suspend () -> Unit = {},
    ): Int {
        if (urls.isEmpty()) return 0
        val dir = DownloadStore.chapterDir(app, task.sourceKey, task.comicId, chapter)
        dir.mkdirs()
        val pageSem = Semaphore(MAX_PAGES)
        val results = coroutineScope {
            urls.mapIndexed { idx, url ->
                async {
                    pageSem.withPermit {
                        if (isCancelled(task)) return@withPermit 0
                        val existed = DownloadStore.localPage(app, task.sourceKey, task.comicId, chapter, idx) != null
                        val ok = downloadPage(app, task, chapter, idx + 1, url)
                        // 已存在页在 donePages 初始化时已计入，这里不再重复回调
                        if (ok && !existed) onPageDone()
                        if (ok) 1 else 0
                    }
                }
            }.awaitAll()
        }
        return results.sum()
    }

    /** 下一页：.tmp 重试 → rename。 */
    private suspend fun downloadPage(
        app: Context, task: DownloadTask, chapter: Int, pageNo: Int, url: String,
    ): Boolean {
        val dir = DownloadStore.chapterDir(app, task.sourceKey, task.comicId, chapter)
        val name = pageNo.toString().padStart(3, '0') + ".jpg"
        val out = File(dir, name)
        if (out.isFile && out.length() > 0L) return true  // 断点：跳过
        val tmp = File(DownloadStore.tmpDir(app, task.sourceKey, task.comicId), "$chapter/$name.part")
        var lastErr: Throwable? = null
        val bytes = fetchBytes(url) ?: return false
        if (bytes.isEmpty()) return false
        runCatching {
            tmp.parentFile?.mkdirs()
            tmp.writeBytes(bytes)
            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) {
                out.writeBytes(bytes)
                tmp.delete()
            }
        }.onFailure { lastErr = it }
        if (lastErr != null) {
            AppLog.w(TAG, "写入失败 ${task.name} 第${chapter}话 第${pageNo}页：${lastErr?.message}")
            return false
        }
        return true
    }

    /** HTTP 获取字节（含重试 3 次指数退避）。 */
    private suspend fun fetchBytes(url: String): ByteArray? {
        var last: Throwable? = null
        for (attempt in 0..MAX_RETRY) {
            if (attempt > 0) delay(400L * (1L shl (attempt - 1)))
            try {
                val bytes = fetchOnce(url)
                if (bytes != null) return bytes
            } catch (t: Throwable) {
                last = t
            }
        }
        if (last != null) AppLog.w(TAG, "HTTP 失败（重试）$url：${last?.message}")
        return null
    }

    private fun fetchOnce(url: String): ByteArray? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 30000
        conn.setRequestProperty("Accept-Encoding", "identity")
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 mangahost")
        try {
            if (conn.responseCode != 200) return null
            val bytes = conn.inputStream.use { it.readBytes() }
            bytesWindow.addAndGet(bytes.size.toLong())
            val now = System.currentTimeMillis()
            val start = windowStart.get()
            if (now - start >= 1000L && windowStart.compareAndSet(start, now)) {
                val taken = bytesWindow.getAndSet(0L)
                speedKbpsRef.set((taken / 1024.0 * 1000.0 / (now - start).toDouble()).toInt())
            }
            return bytes
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    // ── 状态更新 ──
    private fun updateState(
        base: DownloadTask,
        state: DownloadTask.State,
        doneChapters: Int = base.doneChapters,
        totalChapters: Int = base.totalChapters,
        totalPages: Int = base.totalPages,
        donePages: Int = base.donePages,
        error: String? = null,
    ) {
        val latest = DownloadStore.find(base.comicId, base.sourceKey) ?: base
        DownloadStore.upsert(
            latest.copy(
                state = state,
                doneChapters = doneChapters,
                totalChapters = totalChapters,
                totalPages = totalPages,
                donePages = donePages,
                error = error,
            ),
        )
    }

    private fun updateProgress(base: DownloadTask, doneChapters: Int, totalPages: Int, donePages: Int) {
        val latest = DownloadStore.find(base.comicId, base.sourceKey) ?: base
        // 不覆盖 PAUSED：暂停后进度写入不能把状态改回 RUNNING
        val state = if (latest.state == DownloadTask.State.PAUSED) latest.state else DownloadTask.State.RUNNING
        DownloadStore.upsert(
            latest.copy(
                doneChapters = doneChapters,
                totalPages = totalPages,
                donePages = donePages,
                state = state,
                speedKbps = speedKbpsRef.get(),
            ),
        )
    }

    /** 暂停：把状态写 PAUSED，任务协程靠 [isCancelled] 退出。 */
    fun pause(comicId: String, sourceKey: String) {
        val t = DownloadStore.find(comicId, sourceKey) ?: return
        DownloadStore.upsert(t.copy(state = DownloadTask.State.PAUSED))
        running.remove(keyOf(comicId, sourceKey))?.cancel()
        AppLog.i(TAG, "暂停：${t.name}")
    }

    private fun isCancelled(task: DownloadTask): Boolean {
        val t = DownloadStore.find(task.comicId, task.sourceKey) ?: return true
        return t.state == DownloadTask.State.PAUSED || t.state == DownloadTask.State.FAILED
    }

    /** 重启续跑：App.onCreate 调（把 RUNNING 写回 QUEUED）。 */
    fun resumePending(ctx: Context) {
        DownloadStore.init(ctx)
        val list = DownloadStore.tasks()
        val fixed = list.map { t ->
            if (t.state == DownloadTask.State.RUNNING || t.state == DownloadTask.State.QUEUED) {
                t.copy(state = DownloadTask.State.QUEUED)
            } else t
        }
        DownloadStore.save(fixed)
    }

    private fun keyOf(comicId: String, sourceKey: String) = "$sourceKey|$comicId"
}

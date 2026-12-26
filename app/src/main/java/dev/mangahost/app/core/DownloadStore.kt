package dev.mangahost.app.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 下载任务（一本漫画一条）。
 *
 * 状态机：[State.QUEUED] → [State.RUNNING] → [State.DONE] / [State.PARTIAL] / [State.FAILED]；
 * 用户暂停 → [State.PAUSED]；App 重启时 [State.RUNNING] 会回到 [State.QUEUED] 续跑。
 */
data class DownloadTask(
    val comicId: String,
    val sourceKey: String,
    val name: String,
    val coverUrl: String,
    val totalChapters: Int,
    val state: State = State.QUEUED,
    val doneChapters: Int = 0,
    val totalPages: Int = 0,
    val donePages: Int = 0,
    val error: String? = null,
    val savedAt: Long = 0L,
    val speedKbps: Int = 0,
) {
    enum class State(val label: String) {
        QUEUED("排队中"),
        RUNNING("下载中"),
        DONE("已完成"),
        PARTIAL("部分完成"),
        FAILED("失败"),
        PAUSED("已暂停"),
    }
}

/**
 * 下载记录持久化（SharedPreferences JSON 数组）+ 本地文件布局。
 *
 * 文件落盘（[comicDir]）：
 * ```
 * filesDir/comics/<sourceKey>/<comicId>/
 *   cover.jpg
 *   meta.json
 *   chapters/<n>/001.jpg …
 *   .tmp/…
 * ```
 */
object DownloadStore {
    private const val PREFS = "mangahost_downloads"
    private const val KEY_TASKS = "tasks"

    private var prefs: SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefs != null) return
        prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /** 所有任务（新 → 旧，按 savedAt 降序）。 */
    fun tasks(): List<DownloadTask> {
        val raw = prefs?.getString(KEY_TASKS, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<DownloadTask>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out.add(
                    DownloadTask(
                        comicId = o.optString("comicId", ""),
                        sourceKey = o.optString("sourceKey", ""),
                        name = o.optString("name", ""),
                        coverUrl = o.optString("coverUrl", ""),
                        totalChapters = o.optInt("totalChapters", 0),
                        state = runCatching { DownloadTask.State.valueOf(o.optString("state", "QUEUED")) }
                            .getOrDefault(DownloadTask.State.QUEUED),
                        doneChapters = o.optInt("doneChapters", 0),
                        totalPages = o.optInt("totalPages", 0),
                        donePages = o.optInt("donePages", 0),
                        error = o.optString("error", "").ifEmpty { null },
                        savedAt = o.optLong("savedAt", 0L),
                        speedKbps = o.optInt("speedKbps", 0),
                    ),
                )
            }
            out
        }.getOrDefault(emptyList())
    }

    fun save(tasks: List<DownloadTask>) {
        val arr = JSONArray()
        tasks.forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("comicId", t.comicId)
                    put("sourceKey", t.sourceKey)
                    put("name", t.name)
                    put("coverUrl", t.coverUrl)
                    put("totalChapters", t.totalChapters)
                    put("state", t.state.name)
                    put("doneChapters", t.doneChapters)
                    put("totalPages", t.totalPages)
                    put("donePages", t.donePages)
                    if (t.error != null) put("error", t.error)
                    put("savedAt", t.savedAt)
                    put("speedKbps", t.speedKbps)
                },
            )
        }
        prefs?.edit()?.putString(KEY_TASKS, arr.toString())?.apply()
    }

    /** 按 key 查任务。 */
    fun find(comicId: String, sourceKey: String): DownloadTask? =
        tasks().firstOrNull { it.comicId == comicId && it.sourceKey == sourceKey }

    /** 写入或替换一条任务。 */
    fun upsert(task: DownloadTask) {
        val list = tasks().filterNot { it.comicId == task.comicId && it.sourceKey == task.sourceKey }
        save(listOf(task) + list)
    }

    /** 删除一条任务（不删文件）。 */
    fun remove(comicId: String, sourceKey: String) {
        save(tasks().filterNot { it.comicId == comicId && it.sourceKey == sourceKey })
    }

    /** 根目录：filesDir/comics。 */
    fun comicsRoot(ctx: Context): File = File(ctx.filesDir, "comics")

    /** 某本漫画的目录：filesDir/comics/<sourceKey>/<comicId>。 */
    fun comicDir(ctx: Context, sourceKey: String, comicId: String): File =
        File(File(comicsRoot(ctx), safeName(sourceKey)), safeName(comicId))

    /** 正文章节目录：<comicDir>/chapters/<n>。 */
    fun chapterDir(ctx: Context, sourceKey: String, comicId: String, chapter: Int): File =
        File(File(comicDir(ctx, sourceKey, comicId), "chapters"), chapter.toString())

    /** 临时目录（下载中）。 */
    fun tmpDir(ctx: Context, sourceKey: String, comicId: String): File =
        File(comicDir(ctx, sourceKey, comicId), ".tmp")

    /**
     * 本地已下载的图片路径（给阅读页本地优先用）：不存在/空文件返回 null。
     * 文件名从 001.jpg 起，按页序查 001..− 出现即返回。
     */
    fun localPage(ctx: Context, sourceKey: String, comicId: String, chapter: Int, pageIndex: Int): File? {
        val dir = chapterDir(ctx, sourceKey, comicId, chapter)
        val n = (pageIndex + 1).toString().padStart(3, '0')
        for (ext in listOf("jpg", "png", "webp", "jpeg")) {
            val f = File(dir, "$n.$ext")
            if (f.isFile && f.length() > 0L) return f
        }
        return null
    }

    /** 本地已下载的章节页数（0 = 未下）。 */
    fun localPageCount(ctx: Context, sourceKey: String, comicId: String, chapter: Int): Int {
        val dir = chapterDir(ctx, sourceKey, comicId, chapter)
        if (!dir.isDirectory) return 0
        return dir.listFiles()?.count { it.isFile && it.length() > 0L } ?: 0
    }

    /** 本地封面文件。 */
    fun localCover(ctx: Context, sourceKey: String, comicId: String): File =
        File(comicDir(ctx, sourceKey, comicId), "cover.jpg")

    /** 本地封面（存在且非空才返回，否则 null）。 */
    fun localCoverOrNull(ctx: Context, sourceKey: String, comicId: String): File? {
        val f = localCover(ctx, sourceKey, comicId)
        return if (f.isFile && f.length() > 0L) f else null
    }

    /** 本地已下载的章节号（升序）。 */
    fun localChapters(ctx: Context, sourceKey: String, comicId: String): List<Int> {
        val dir = File(comicDir(ctx, sourceKey, comicId), "chapters")
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()
            ?.filter { it.isDirectory }
            ?.mapNotNull { it.name.toIntOrNull() }
            ?.filter { localPageCount(ctx, sourceKey, comicId, it) > 0 }
            ?.sorted()
            ?: emptyList()
    }

    /**
     * 从本地 meta.json 还原 [ComicDetail]（离线看详情用）。
     *
     * 下载时 [MangaDownloader.saveMeta] 把源返回的 detail 全量落盘（含 chapterTitles），
     * 所以没网 / 没源时也能把详情页铺出来。
     */
    fun localDetail(ctx: Context, sourceKey: String, comicId: String): ComicDetail? = runCatching {
        val f = File(comicDir(ctx, sourceKey, comicId), "meta.json")
        if (!f.isFile || f.length() <= 0L) return@runCatching null
        val o = JSONObject(f.readText())
        val tags = ArrayList<String>()
        o.optJSONArray("tags")?.let { a ->
            for (i in 0 until a.length()) {
                val v = a.optString(i, "").trim()
                if (v.isNotEmpty()) tags.add(v)
            }
        }
        val titles = HashMap<Int, String>()
        o.optJSONObject("chapterTitles")?.let { t ->
            val k = t.keys()
            while (k.hasNext()) {
                val key = k.next()
                key.toIntOrNull()?.let { titles[it] = t.optString(key, "") }
            }
        }
        val localCh = localChapters(ctx, sourceKey, comicId)
        val total = maxOf(o.optInt("total_chapters", 0), localCh.maxOrNull() ?: 0)
        ComicDetail(
            comicId = o.optString("comicId", comicId).ifEmpty { comicId },
            name = o.optString("name", "").ifEmpty { comicId },
            coverUrl = o.optString("coverUrl", "").ifEmpty { o.optString("cover", "") },
            pageCount = o.optInt("page_count", 0),
            totalChapters = total,
            views = o.optString("views", ""),
            tags = tags,
            author = o.optString("author", ""),
            description = o.optString("description", ""),
            status = o.optString("status", ""),
            rate = o.optString("rate", ""),
            region = o.optString("region", ""),
            language = o.optString("language", ""),
            updateTime = o.optString("time", ""),
            rawJson = o.toString(),
            chapterTitles = titles,
        )
    }.getOrNull()

    /** 清空下载记录（不删文件）。 */
    fun clearAll() { save(emptyList()) }

    /** 文件名安全化（去掉路径分隔符等）。 */
    private fun safeName(s: String): String =
        s.replace('/', '_').replace('\\', '_').trim().ifEmpty { "_" }
}

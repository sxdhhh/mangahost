package dev.mangahost.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** 搜索结果条目。 */
data class ComicItem(
    val comicId: String,
    val title: String,
    val coverUrl: String,
    val pages: Int = 0,
)

/** 搜索结果（分页）。 */
data class SearchResult(
    val page: Int,
    val hasMore: Boolean,
    val items: List<ComicItem>,
)

/** 漫画详情。 */
data class ComicDetail(
    val comicId: String,
    val name: String,
    val coverUrl: String,
    val pageCount: Int,
    val totalChapters: Int,
    val views: String,
    val tags: List<String>,
    // 2026-12-22：本地下载要保存完整内容，不再只留 7 个字段。
    val author: String = "",
    val description: String = "",
    val status: String = "",
    val rate: String = "",
    val region: String = "",
    val language: String = "",
    val updateTime: String = "",
    /** 原样保留源返回的 detail JSON（未知字段也不丢）。 */
    val rawJson: String = "",
    /** 源在 detail 里直接给的章节目录（章节号 → 标题），用于详情页直接显示真实章节名。 */
    val chapterTitles: Map<Int, String> = emptyMap(),
)

/** 章节图片列表。 */
data class ChapterImages(
    val title: String,
    val urls: List<String>,
)

/** 漫画源接口（bandcomic 标准协议）。 */
object MangaRepository {
    private const val TAG = "MangaRepo"

    /** 搜索。`page` 从 1 开始。 */
    suspend fun search(src: MangaSource, text: String, page: Int = 1): Result<SearchResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = buildUrl(src, src.searchPath, mapOf(
                    "text" to enc(text),
                    "page" to page.toString(),
                ))
                val obj = JSONObject(httpGetJson(url))
                val arr: JSONArray = obj.optJSONArray("results") ?: JSONArray()
                val items = ArrayList<ComicItem>(arr.length())
                for (i in 0 until arr.length()) {
                    val it = arr.optJSONObject(i) ?: continue
                    val id = it.optString("comic_id", "").ifEmpty { it.optString("item_id", "") }
                    if (id.isEmpty()) continue
                    items.add(ComicItem(
                        comicId = id,
                        title = it.optString("title", ""),
                        coverUrl = it.optString("cover_url", it.optString("cover", "")),
                        pages = it.optInt("pages", 0),
                    ))
                }
                SearchResult(
                    page = obj.optInt("page", page),
                    hasMore = obj.optBoolean("has_more", false),
                    items = items,
                )
            }.onFailure { AppLog.w(TAG, "搜索失败（${src.key} · $text）：${it.message}") }
        }

    /** 详情。 */
    suspend fun detail(src: MangaSource, comicId: String): Result<ComicDetail> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = buildUrl(src, src.detailPath, mapOf(
                    "id" to enc(comicId),
                ))
                val obj = JSONObject(httpGetJson(url))
                val tags = ArrayList<String>()
                obj.optJSONArray("tags")?.let { t ->
                    for (i in 0 until t.length()) {
                        val v = t.optString(i, "").trim()
                        if (v.isNotEmpty()) tags.add(v)
                    }
                }
                // 字段缺失 → 1（老源可能不返回该字段，按单章处理）；
                // 字段明确是 0 → 就按 0 处理，绝不改写成 1。
                // 否则详情页会凭空多出一个「第 1 话」，点进去必然 404。
                // （日志：章节图失败（BZManga · yirenzhixiayirenzhixiayuanzhumanhua-michengzi））
                val chapterTitles = HashMap<Int, String>()
                obj.optJSONArray("chapters")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val c = arr.optJSONObject(i) ?: continue
                        val num = c.optInt("num", i + 1)
                        val t = c.optString("title", "").trim()
                        if (num > 0 && t.isNotEmpty()) chapterTitles[num] = t
                    }
                }
                val totalChapters = if (obj.has("total_chapters")) {
                    obj.optInt("total_chapters", 0).coerceAtLeast(0)
                } else 1
                ComicDetail(
                    comicId = obj.optString("item_id", comicId).ifEmpty { comicId },
                    name = obj.optString("name", "").ifEmpty { "未命名" },
                    coverUrl = obj.optString("cover", ""),
                    pageCount = obj.optInt("page_count", 0),
                    totalChapters = totalChapters,
                    views = obj.optString("views", ""),
                    tags = tags,
                    author = obj.optString("author", ""),
                    description = obj.optString("description", "").ifEmpty { obj.optString("desc", "") },
                    status = obj.optString("status", ""),
                    rate = obj.optString("rate", ""),
                    region = obj.optString("region", ""),
                    language = obj.optString("language", ""),
                    updateTime = obj.optString("time", "").ifEmpty { obj.optString("update_time", "") },
                    rawJson = obj.toString(),
                    chapterTitles = chapterTitles,
                )
            }.onFailure { AppLog.w(TAG, "详情失败（${src.key} · $comicId）：${it.message}") }
        }

    /** 章节图片。`chapter` 从 1 开始。 */
    suspend fun chapterImages(src: MangaSource, comicId: String, chapter: Int): Result<ChapterImages> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = buildUrl(src, src.photoPath, mapOf(
                    "id" to enc(comicId),
                    "chapter" to chapter.toString(),
                ))
                val obj = JSONObject(httpGetJson(url))
                val arr: JSONArray = obj.optJSONArray("images") ?: JSONArray()
                val urls = ArrayList<String>(arr.length())
                for (i in 0 until arr.length()) {
                    val it = arr.optJSONObject(i) ?: continue
                    // 兼容：images[] 既可能是 {url} 对象，也可能直接是字符串
                    val u = it.optString("url", "")
                    if (u.startsWith("http://") || u.startsWith("https://")) urls.add(u)
                }
                if (urls.isEmpty()) {
                    for (i in 0 until arr.length()) {
                        val s = arr.optString(i, "")
                        if (s.startsWith("http://") || s.startsWith("https://")) urls.add(s)
                    }
                }
                // 相对 URL → 拼 apiUrl
                val fixed = urls.map { u -> if (u.startsWith("http")) u else src.apiUrl + u }
                ChapterImages(
                    title = obj.optString("title", ""),
                    urls = fixed,
                )
            }.onFailure { AppLog.w(TAG, "章节图失败（${src.key} · $comicId · 第${chapter}话）：${it.message}") }
        }


    /**
     * 路径段编码：等价于 JS `encodeURIComponent`。
     *
     * 不能用 [java.net.URLEncoder]：它把空格编成 `+`，而 URL path 里 Flask/Werkzeug
     * 不会把 `+` 还原成空格（只有 query 会），且它会把 `~` 编成 `%7E`。
     * bandcomic 手表端用 `encodeURIComponent`，手机端要 1:1 对齐。
     */
    private fun enc(value: String): String {
        val sb = StringBuilder(value.length + 16)
        for (b in value.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch.isLetterOrDigit() && c < 128 || ch in "-_.!~*'()") {
                sb.append(ch)
            } else {
                sb.append('%')
                sb.append("0123456789ABCDEF"[c shr 4])
                sb.append("0123456789ABCDEF"[c and 15])
            }
        }
        return sb.toString()
    }

    /**
     * 拼 URL：把模板中的 `<key>` 全部替换成 value，再拼到 `src.apiUrl` 后面。
     * （bandcomic `buildSourceUrl` 同口径：仅替换模板占位，不另加 query 参数。）
     */
    private fun buildUrl(src: MangaSource, template: String, values: Map<String, String>): String {
        var path = template
        for ((k, v) in values) path = path.replace("<$k>", v)
        return src.apiUrl.trimEnd('/') + path
    }

    private fun httpGetJson(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 20000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "Mozilla/5.0 mangahost")
        }
        try {
            val code = conn.responseCode
            if (code != 200) throw RuntimeException("HTTP $code")
            return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            conn.disconnect()
        }
    }
}

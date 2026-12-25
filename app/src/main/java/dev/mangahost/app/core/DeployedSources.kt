package dev.mangahost.app.core

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object DeployedSources {
    private const val TAG = "MangaRepo"
    private const val PREFS = "mangahost_deployed"
    private const val KEY = "urls"
    private const val MAX = 8

    private var prefs: SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefs == null) {
            prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        }
    }

    fun list(): List<String> {
        val raw = prefs?.getString(KEY, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) out.add(s)
            }
            out
        }.getOrDefault(emptyList())
    }

    fun add(raw: String): Boolean {
        val url = normalize(raw)
        if (url == null) return false
        val cur = list().toMutableList()
        if (cur.contains(url)) return true
        cur.add(url)
        save(cur.take(MAX))
        invalidate()
        return true
    }

    fun remove(url: String) {
        save(list().filter { it != url })
        invalidate()
    }

    private fun save(list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs?.edit()?.putString(KEY, arr.toString())?.apply()
    }

    private fun normalize(raw: String): String? {
        var s = raw.trim()
        if (s.isEmpty()) return null
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "https://$s"
        return runCatching {
            val u = URL(s)
            val host = u.host ?: return null
            if (host.isBlank()) return null
            val port = if (u.port > 0) ":${u.port}" else ""
            val path = u.path.trimEnd('/')
            "${u.protocol}://$host$port$path"
        }.getOrNull()
    }

    /**
     * 2026-12-22：加内存缓存，避免 /config 被轮询时每次都重新拉部署源（日志刷屏）。
     * 缓存 TTL 60s；上次全部失败后 30s 内不再重试（避免 8s 超时 × N 个 URL 卡 UI）。
     */
    private var cache: List<MangaSource>? = null
    private var cacheAt = 0L
    private var cacheUrls: List<String> = emptyList()
    private const val CACHE_TTL_MS = 60_000L

    suspend fun load(): List<MangaSource> = withContext(Dispatchers.IO) {
        val urls = list()
        val now = System.currentTimeMillis()
        if (cache != null && cacheUrls == urls && now - cacheAt < CACHE_TTL_MS) {
            return@withContext cache!!
        }
        val out = ArrayList<MangaSource>()
        for (url in urls) {
            val got = runCatching { fetchConfig(url) }.getOrNull() ?: continue
            val tag = urlTag(url)
            for (src in got) {
                out.add(src.copy(key = "d${tag}_${src.key}"))
            }
        }
        if (out.isEmpty() && urls.isNotEmpty()) {
            AppLog.w(TAG, "已部署源暂不可用（全部读取失败）")
        } else if (out.isNotEmpty()) {
            AppLog.i(TAG, "已部署源就绪：${out.size} 个")
        }
        cache = out
        cacheAt = now
        cacheUrls = urls
        out
    }

    /** 添加/删除后清缓存。 */
    private fun invalidate() { cache = null }

    private fun urlTag(url: String): String = runCatching {
        java.security.MessageDigest.getInstance("SHA-1")
            .digest(url.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(8)
    }.getOrDefault(url.hashCode().toUInt().toString(16))

    private fun fetchConfig(base: String): List<MangaSource> {
        val text = httpGetText("$base/config") ?: return emptyList()
        val obj = runCatching { JSONObject(text) }.getOrNull() ?: return emptyList()
        val out = ArrayList<MangaSource>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val raw = obj.optJSONObject(key) ?: continue
            val name = raw.optString("name", "").trim().ifEmpty { key }
            val detail = raw.optString("detailPath", "")
            val photo = raw.optString("photoPath", "")
            val search = raw.optString("searchPath", "")
            if (!valid(detail, "id") || !valid(photo, "id")) continue
            if (!search.startsWith("/") || search.contains('<')) {
                if (!valid(search, "text") || !valid(search, "page")) continue
            }
            out.add(
                MangaSource(
                    key = key,
                    name = name,
                    apiUrl = resolveApi(raw.optString("apiUrl", ""), base),
                    detailPath = detail,
                    photoPath = photo,
                    searchPath = search,
                    type = raw.optString("type", "").ifEmpty { null },
                    idType = raw.optString("idType", "").ifEmpty { null },
                )
            )
        }
        return out
    }

    /** 保留 /config 里 apiUrl 的路径前缀（聚合器 /s/<key>），主机统一用 base。 */
    private fun resolveApi(apiRaw: String, base: String): String {
        val raw = apiRaw.trim().trimEnd('/')
        val baseNoSlash = base.trimEnd('/')
        if (raw.isEmpty()) return baseNoSlash
        if (!raw.startsWith("http://") && !raw.startsWith("https://")) return baseNoSlash
        return runCatching {
            val u = java.net.URL(raw)
            val b = java.net.URL(baseNoSlash)
            val path = u.path?.trimEnd('/') ?: ""
            "${b.protocol}://${b.authority}$path"
        }.getOrDefault(baseNoSlash)
    }

    private fun valid(path: String, placeholder: String): Boolean {
        if (path.isEmpty() || !path.startsWith("/") || path.startsWith("//")) return false
        if (path.contains('\\') || path.any { it.isWhitespace() }) return false
        return path.contains("<$placeholder>")
    }

    private fun httpGetText(url: String): String? {
        return runCatching {
            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 12000
                requestMethod = "GET"
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Accept-Encoding", "identity")
                setRequestProperty("User-Agent", "mangahost")
            }
            try {
                if (conn.responseCode != 200) null
                else conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            } finally {
                runCatching { conn.disconnect() }
            }
        }.getOrNull()
    }
}

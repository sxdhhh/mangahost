package dev.mangahost.app.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 漫画源配置（从当前运行中源的 `/config` 解析而来）。
 *
 * `/config` 是 bandcomic 标准协议：`{ "<key>": {name, apiUrl, detailPath,
 * photoPath, searchPath, type, idType} }`。
 *
 * - `apiUrl` 始终以 `HostOrchestrator.Ready.localUrl`（手机本机地址）为基准，
 *   不用给手表的 `apiUrl`（那可能是 127.0.0.1 / LAN）。
 * - `detailPath` / `photoPath` / `searchPath` 是含 `<id>` / `<chapter>` /
 *   `<text>` / `<page>` 占位符的模板，见 [MangaRepository]。
 */
data class MangaSource(
    val key: String,
    val name: String,
    val apiUrl: String,
    val detailPath: String,
    val photoPath: String,
    val searchPath: String,
    val type: String?,
    val idType: String?,
) {
    /** 人读的标签（UI 下拉/源按钮用）。 */
    val label: String get() = name
}

/** 拉 `/config` 并解析出可用源列表。 */
object MangaSourceLoader {
    private const val TAG = "MangaRepo"

    private val RESERVED = setOf("using", "type", "__proto__", "constructor", "prototype")

    /**
     * @param baseUrl `HostOrchestrator.State.Ready.localUrl`（形如 http://127.0.0.1:8890）
     * @return 过滤后的源列表（顺序同 /config 的 keys）；网络/解析失败返回 null
     */
    suspend fun load(baseUrl: String): List<MangaSource>? = withContext(Dispatchers.IO) {
        val base = baseUrl.trimEnd('/')
        val out = ArrayList<MangaSource>()
        val text = runCatching { httpGetText("$base/config") }.getOrNull()
        if (text == null) {
            AppLog.w(TAG, "读取 /config 失败（继续用已部署源）")
        } else {
            runCatching {
                val obj = JSONObject(text)
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val raw = obj.optJSONObject(key) ?: continue
                    val src = parseOne(key, raw, base) ?: continue
                    out.add(src)
                }
            }.onFailure { AppLog.w(TAG, "解析 /config 失败：${it.message}") }
        }
        out.addAll(DeployedSources.load())
        if (out.isEmpty()) null else out
    }

    /** 单条解析 + 校验；不合法返回 null（静默过滤）。 */
    private fun parseOne(key: String, raw: JSONObject, base: String): MangaSource? {
        if (key.isBlank() || key.trim() != key || key.length > 80 || key in RESERVED) return null
        if (key.contains('/') || key.contains('\\')) return null
        val name = raw.optString("name", "").trim()
        if (name.isEmpty()) return null
        val apiRaw = raw.optString("apiUrl", "").trim()
        // /config 的 apiUrl 可以带路径前缀（聚合源就是 <base>/s/<key>），必须保留；
        // 之前这里把 apiUrl 直接丢掉写死 base，结果所有请求打到聚合器根路径 → 404
        // （日志：GET /search/一人之下/1 404，应为 GET /s/bzmanga/search/一人之下/1）。
        val api = resolveApi(apiRaw, base)
        val detail = raw.optString("detailPath", "")
        val photo = raw.optString("photoPath", "")
        val search = raw.optString("searchPath", "")
        if (!validPath(detail, listOf("id"))) return null
        if (!validPath(photo, listOf("id"))) return null
        if (!validPath(search, listOf("text", "page"))) return null
        return MangaSource(
            key = key,
            name = name,
            apiUrl = api,
            detailPath = detail,
            photoPath = photo,
            searchPath = search,
            type = raw.optString("type", "").ifEmpty { null },
            idType = raw.optString("idType", "").ifEmpty { null },
        )
    }

    /**
     * 归一化 apiUrl：保留 /config 里返回的**路径前缀**（聚合器是 `/s/<key>`），
     * 但把 scheme+host+port 统一换成当前访问到的 [base]（避免 /config 里写死回环地址
     * 在局域网访问时不可达）。
     */
    private fun resolveApi(apiRaw: String, base: String): String {
        val raw = apiRaw.trimEnd('/')
        if (raw.isEmpty()) return base
        if (!raw.startsWith("http://") && !raw.startsWith("https://")) return base
        val baseNoSlash = base.trimEnd('/')
        return runCatching {
            val u = java.net.URL(raw)
            val b = java.net.URL(baseNoSlash)
            val path = u.path?.trimEnd('/') ?: ""
            "${b.protocol}://${b.authority}$path"
        }.getOrDefault(baseNoSlash)
    }

    /** 路径必须 `/` 开头、非 `//`，且包含必需的占位符（bandcomic `validateSourceConfig` 同口径）。 */
    private fun validPath(path: String, required: List<String>): Boolean {
        if (path.isEmpty() || !path.startsWith("/") || path.startsWith("//")) return false
        if (path.contains('\\') || path.any { it.isWhitespace() }) return false
        return required.all { path.contains("<$it>") }
    }

    private fun httpGetText(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 15000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "mangahost")
        }
        try {
            if (conn.responseCode != 200) throw RuntimeException("HTTP ${conn.responseCode}")
            return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            conn.disconnect()
        }
    }
}

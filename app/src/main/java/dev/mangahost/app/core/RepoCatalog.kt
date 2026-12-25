package dev.mangahost.app.core

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 仓库清单（catalog）—— 从阿里云 / GitHub 的 JSON 拉取，支持本地增改。
 *
 * ## 为什么要有它
 *
 * 之前 [Repositories.ALL] 是硬编码的 8 个 bandcomic 仓库。现在改成：
 *  - 远端 JSON 声明仓库列表（可随时增删改，不用发版）；
 *  - 拉取顺序：**阿里云优先，其次 GitHub**（国内直连稳定）；
 *  - 本地可覆盖/新增/修改（[upsertLocal] / [removeLocal]），与远端合并后生效；
 *  - 拉不到远端时用上次缓存，再不行用内置默认（[Repositories.ALL]）。
 *
 * ## JSON 结构（catalog.json）
 *
 * ```json
 * {
 *   "version": 1,
 *   "updated": "2026-12-25",
 *   "sources": [
 *     { "id": "mangahost-sources", "title": "聚合源（4 源）", "language": "python",
 *       "owner": "sxdhhh", "repo": "mangahost-sources", "branch": "main",
 *       "sourceKey": null, "desc": "…", "enabled": true }
 *   ]
 * }
 * ```
 *
 * 字段与 [RepoInfo] 一一对应；`owner`/`repo` 缺省时用 `id` 当仓库名、owner 用默认。
 */
object RepoCatalog {
    private const val TAG = "RepoCatalog"
    private const val PREFS = "mangahost_catalog"
    private const val K_CACHE = "cache_json"
    private const val K_LOCAL = "local_json"
    private const val K_FETCHED_AT = "fetched_at"

    /** 远端清单地址：阿里云优先，GitHub 兜底（与软件更新同一套策略）。 */
    private val REMOTE_URLS = listOf(
        "http://8.163.55.49:8808/mangahost/catalog.json",
        "https://raw.githubusercontent.com/sxdhhh/mangahost/main/catalog.json",
        "https://ghproxy.io/https://raw.githubusercontent.com/sxdhhh/mangahost/main/catalog.json",
        "https://gh-proxy.com/https://raw.githubusercontent.com/sxdhhh/mangahost/main/catalog.json",
    )

    private var prefs: SharedPreferences? = null

    /** 当前生效的仓库列表（远端 + 本地覆盖合并）。 */
    var repos: List<RepoInfo> by mutableStateOf(Repositories.ALL)
        private set

    /** 最近一次拉取状态（UI 显示）。 */
    var status: String by mutableStateOf("未拉取")
        private set
    var lastFetchAt: Long by mutableStateOf(0L)
        private set
    /** 远端是否成功拉到过（false = 用的缓存/内置）。 */
    var fromRemote: Boolean by mutableStateOf(false)
        private set

    fun init(ctx: Context) {
        if (prefs != null) return
        prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        lastFetchAt = prefs?.getLong(K_FETCHED_AT, 0L) ?: 0L
        // 先用缓存（离线也能用）
        val cached = prefs?.getString(K_CACHE, null)
        val local = prefs?.getString(K_LOCAL, null)
        repos = merge(parse(cached), parse(local)) ?: Repositories.ALL
        status = if (cached != null) "已加载缓存（${repos.size} 个仓库）" else "内置默认（${repos.size} 个仓库）"
    }

    /** 拉远端清单（阻塞，放 IO 线程）。成功返回 true。 */
    fun refresh(): Boolean {
        val text = fetchFirst(REMOTE_URLS)
        if (text == null) {
            status = "拉取失败（用缓存）"
            AppLog.w(TAG, "仓库清单拉取失败（全部地址不可达）")
            return false
        }
        val remote = parse(text)
        if (remote == null || remote.isEmpty()) {
            status = "远端清单为空/格式错误（用缓存）"
            AppLog.w(TAG, "仓库清单解析失败")
            return false
        }
        prefs?.edit()?.putString(K_CACHE, text)
            ?.putLong(K_FETCHED_AT, System.currentTimeMillis())?.apply()
        lastFetchAt = System.currentTimeMillis()
        fromRemote = true
        val local = parse(prefs?.getString(K_LOCAL, null))
        repos = merge(remote, local) ?: remote
        status = "已更新（${repos.size} 个仓库）"
        AppLog.i(TAG, "仓库清单已更新：${repos.size} 个")
        return true
    }

    /** 本地新增/修改一个仓库（覆盖远端同名项）。 */
    fun upsertLocal(info: RepoInfo) {
        val cur = parse(prefs?.getString(K_LOCAL, null))?.toMutableList() ?: mutableListOf()
        cur.removeAll { it.id == info.id }
        cur.add(info)
        prefs?.edit()?.putString(K_LOCAL, toJson(cur))?.apply()
        val remote = parse(prefs?.getString(K_CACHE, null))
        repos = merge(remote, cur) ?: cur
        AppLog.i(TAG, "本地仓库已保存：${info.id}")
    }

    /** 删除本地覆盖项（远端项仍在时恢复远端定义）。 */
    fun removeLocal(id: String) {
        val cur = parse(prefs?.getString(K_LOCAL, null))?.toMutableList() ?: return
        if (cur.removeAll { it.id == id }) {
            prefs?.edit()?.putString(K_LOCAL, toJson(cur))?.apply()
            val remote = parse(prefs?.getString(K_CACHE, null))
            repos = merge(remote, cur) ?: Repositories.ALL
            AppLog.i(TAG, "本地仓库已删除：$id")
        }
    }

    /** 本地覆盖项（设置页展示「本地」标记用）。 */
    fun localIds(): Set<String> = parse(prefs?.getString(K_LOCAL, null))?.map { it.id }?.toSet() ?: emptySet()

    fun byId(id: String): RepoInfo? = repos.firstOrNull { it.id == id }

    // ── 内部 ──────────────────────────────────────────────
    private fun merge(remote: List<RepoInfo>?, local: List<RepoInfo>?): List<RepoInfo>? {
        if (remote == null && local == null) return null
        val out = LinkedHashMap<String, RepoInfo>()
        remote?.forEach { out[it.id] = it }
        local?.forEach { out[it.id] = it }   // 本地覆盖远端
        return out.values.toList().ifEmpty { null }
    }

    private fun parse(text: String?): List<RepoInfo>? {
        if (text.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(text)
            val arr = root.optJSONArray("sources") ?: JSONArray()
            val out = ArrayList<RepoInfo>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "").trim()
                if (id.isEmpty()) continue
                out.add(
                    RepoInfo(
                        id = id,
                        title = o.optString("title", id).ifBlank { id },
                        language = o.optString("language", "python").ifBlank { "python" },
                        runnable = o.optBoolean("runnable", true),
                        sourceKey = o.optString("sourceKey", "").ifEmpty { null },
                        desc = o.optString("desc", ""),
                        branch = o.optString("branch", "main").ifBlank { "main" },
                        owner = o.optString("owner", Repositories.DEFAULT_OWNER).ifBlank { Repositories.DEFAULT_OWNER },
                        repo = o.optString("repo", id).ifBlank { id },
                        enabled = o.optBoolean("enabled", true),
                    )
                )
            }
            out
        }.getOrNull()
    }

    private fun toJson(list: List<RepoInfo>): String {
        val arr = JSONArray()
        list.forEach { r ->
            arr.put(JSONObject().apply {
                put("id", r.id)
                put("title", r.title)
                put("language", r.language)
                put("runnable", r.runnable)
                if (r.sourceKey != null) put("sourceKey", r.sourceKey)
                put("desc", r.desc)
                put("branch", r.branch)
                put("owner", r.owner)
                put("repo", r.repo)
                put("enabled", r.enabled)
            })
        }
        return JSONObject().apply { put("version", 1); put("sources", arr) }.toString()
    }

    private fun fetchFirst(urls: List<String>): String? {
        for (u in urls) {
            val body = runCatching { httpGet(u) }.getOrNull()
            if (!body.isNullOrBlank()) {
                AppLog.i(TAG, "仓库清单拉取成功：$u")
                return body
            }
        }
        return null
    }

    private fun httpGet(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 12000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/json")
            setRequestProperty("Accept-Encoding", "identity")
            setRequestProperty("User-Agent", "mangahost")
        }
        try {
            if (conn.responseCode != 200) return null
            return conn.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally {
            runCatching { conn.disconnect() }
        }
    }
}
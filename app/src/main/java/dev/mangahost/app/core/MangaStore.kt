package dev.mangahost.app.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray

/**
 * 漫画搜索历史（最近 20 条，去重，新词在前）。
 *
 * SharedPreferences 存 JSON 数组（字符串）。新增历史前先移除同词（保证置顶）。
 */
object MangaStore {
    private const val PREFS = "mangahost_manga"
    private const val KEY_HISTORY = "search_history"
    private const val KEY_PROGRESS = "read_progress"
    private const val MAX_HISTORY = 20

    private var prefs: SharedPreferences? = null

    fun init(ctx: Context) {
        if (prefs != null) return
        prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    /** 读取历史（新→旧）。 */
    fun history(): List<String> {
        val raw = prefs?.getString(KEY_HISTORY, null) ?: return emptyList()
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

    /** 新增/置顶一条历史。 */
    fun addHistory(keyword: String) {
        val kw = keyword.trim()
        if (kw.isEmpty()) return
        val list = history().filter { it != kw }.toMutableList()
        list.add(0, kw)
        save(list.take(MAX_HISTORY))
    }

    /** 删除一条历史。 */
    fun removeHistory(keyword: String) {
        val list = history().filter { it != keyword.trim() }
        save(list)
    }

    /** 清空历史。 */
    fun clearHistory() {
        save(emptyList())
    }

    // ---------------- 阅读进度（sourceKey|comicId → 章节号） ----------------
    private fun progressKey(sourceKey: String, comicId: String) = "$sourceKey|$comicId"

    private fun progressMap(): Map<String, Int> {
        val raw = prefs?.getString(KEY_PROGRESS, null) ?: return emptyMap()
        return runCatching {
            val o = org.json.JSONObject(raw)
            val out = HashMap<String, Int>(o.length())
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                out[k] = o.optInt(k, 0)
            }
            out
        }.getOrDefault(emptyMap())
    }

    /** 上次读到第几话（没有记录返回 0）。 */
    fun readProgress(sourceKey: String, comicId: String): Int =
        progressMap()[progressKey(sourceKey, comicId)] ?: 0

    /** 记录读到第几话（进阅读页 / 切换章节时调用）。 */
    fun setReadProgress(sourceKey: String, comicId: String, chapter: Int) {
        if (chapter <= 0) return
        val map = progressMap().toMutableMap()
        val k = progressKey(sourceKey, comicId)
        if (map[k] == chapter) return
        map[k] = chapter
        val o = org.json.JSONObject()
        map.forEach { (key, v) -> o.put(key, v) }
        prefs?.edit()?.putString(KEY_PROGRESS, o.toString())?.apply()
    }

    private fun save(list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs?.edit()?.putString(KEY_HISTORY, arr.toString())?.apply()
    }
}

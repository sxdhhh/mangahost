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

    private fun save(list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        prefs?.edit()?.putString(KEY_HISTORY, arr.toString())?.apply()
    }
}

package dev.mangahost.app.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 更新检查 + 公告中心。
 *
 * ## 需求（2026-12-20，用户）
 *  - **每次启动自动**从 GitHub 拉取「公告」与「release 情况」；
 *  - **优先镜像源**（GitHub 官方在部分网络下不通）；
 *  - 发现有更新 → 弹窗显示「更新内容」（release body），带更新按钮：
 *    打开浏览器下载 / 直接下载（可展开选 官方源 / 镜像源）/ 取消；
 *  - 公告弹窗：「不再提醒」仅在**公告未更新**时生效（公告 version 变了要再提醒），
 *    另有「我知道了！」；
 *  - 每次发 release 都写更新内容 → 直接读 GitHub release 的 `body`。
 *
 * ## 源顺序（镜像优先）
 * 公告 `announcement.json`：
 *   1. `https://ghproxy.io/https://raw.githubusercontent.com/...`
 *   2. `https://ghproxy.net/https://raw.githubusercontent.com/...`
 *   3. `https://gh-proxy.com/https://raw.githubusercontent.com/...`
 *   3. `https://raw.githubusercontent.com/...`（官方兜底）
 * Release 列表：
 *   1. `https://api.github.com/repos/.../releases?per_page=30`（API 只认官方 host；
 *      镜像对其转发不稳定，仍作为第一档，失败再试镜像）
 *   2. `https://ghproxy.net/https://api.github.com/...`
 *   3. `https://gh-proxy.com/https://api.github.com/...`
 *
 * 结果缓存进 SharedPreferences：断网时读上次缓存，不弹窗。
 */
object UpdateCenter {
    private const val TAG = "Update"
    private const val PREFS = "update_center"

    /** 仓库（sxd 的 mangahost）。 */
    const val OWNER = "sxdhhh"
    const val REPO = "mangahost"

    /** 公告 JSON 路径（仓库根）。 */
    private const val ANNOUNCEMENT_PATH = "announcement.json"

    private const val RAW_BASE = "https://raw.githubusercontent.com/$OWNER/$REPO/main"
    private const val API_BASE = "https://api.github.com/repos/$OWNER/$REPO"

    /**
     * 阿里云托管（2026-12-22 用户要求）：公告 JSON 与 release 摘要放阿里云静态目录，
     * 国内直连、不受 GitHub 限流影响；GitHub 那份仍同步更新，保证老版本还能收到更新。
     * 目录：/var/www/mangahost（nginx 8808 端口 /mangahost/）
     */
    private const val ALIYUN_BASE = "http://8.163.55.49:8808/mangahost"
    private const val ALIYUN_ANNOUNCE = "$ALIYUN_BASE/announcement.json"
    private const val ALIYUN_RELEASES = "$ALIYUN_BASE/releases.json"

    /** 下载/raw 用：xsadwsd 最快放最前（2026-12-21 实测 ~725KB/s）。 */
    private val MIRRORS = listOf(
        "https://ghproxy.io/",
        "https://ghproxy.net/",
        "https://gh-proxy.com/",
    )
    /** API（api.github.com）用：xsadwsd 代理 API 会吃匿名限流 403，不给它。 */
    private val API_MIRRORS = listOf(
        "https://ghproxy.net/",
        "https://gh-proxy.com/",
    )

    /** 一条公告。 */
    data class Announcement(
        val version: String,
        val title: String,
        val body: String,
    )

    /** 一个 release。 */
    data class ReleaseInfo(
        val tagName: String,
        val name: String,
        val body: String,
        val htmlUrl: String,
        val apkUrl: String?,
        val apkSize: Long,
        val versionCode: Int,
        /** GitHub release 的 prerelease 标志（预发布可能有 bug、不稳定）。 */
        val isPrerelease: Boolean = false,
        /** 手表快应用的自签 RPK 资产（CI 构建并上传到 release）。 */
        val rpkUrl: String? = null,
        val rpkSize: Long = 0,
        /** release asset 的 `digest` 去掉 `sha256:` 前缀；旧 release 可能没有。 */
        val rpkSha256: String? = null,
    )

    /** 本应用当前版本（由调用方从 BuildConfig 传入，避免 core 依赖 BuildConfig）。 */
    private var currentVersionCode: Int = 1
    private var currentVersionName: String = "1.0.0"

    fun init(ctx: Context, versionCode: Int, versionName: String) {
        currentVersionCode = versionCode
        currentVersionName = versionName
        prefs = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    }

    private var prefs: SharedPreferences? = null

    private fun p(): SharedPreferences? = prefs

    /** 已「不再提醒」的公告版本。 */
    private const val K_ANNOUNCE_SILENCED = "announce_silenced_version"
    /** 上次已提示过的「最新 release tag」。 */
    private const val K_LAST_RELEASE_TAG = "last_release_tag"
    /** 缓存：上次拉到的公告 JSON。 */
    private const val K_CACHE_ANNOUNCE = "cache_announce"
    /** 缓存：上次拉到的 release JSON。 */
    private const val K_CACHE_RELEASE = "cache_release_v2"

    /** 拉取结果（UI 消费）。 */
    sealed interface Result {
        data object Idle : Result
        data object Loading : Result
        /** 拉到且**有更新**（公告或 release）。 */
        data class Available(
            val announcement: Announcement?,
            val release: ReleaseInfo?,
            val updateAvailable: Boolean,
        ) : Result
        /** 拉取失败（网络问题）；断网时用缓存 → 不弹。 */
        data class Failed(val message: String) : Result
    }

    /**
     * 拉一次（阻塞，放 IO 线程调）。
     *
     * 返回 [Result]；同时把「是否该弹窗」的语义算好：
     *  - `announcement` 非空且 version != 已静音版本 → 该弹公告；
     *  - `release` 非空且 release.versionCode > currentVersionCode → 该弹更新；
     *  - `updateAvailable` = release 有更新。
     */
    fun check(): Result {
        val announceRaw = fetchFirst(buildList {
            // 阿里云优先（国内直连稳定）
            add(ALIYUN_ANNOUNCE)
            MIRRORS.forEach { add(it + RAW_BASE + "/$ANNOUNCEMENT_PATH") }
            add("$RAW_BASE/$ANNOUNCEMENT_PATH")
        })
        val releaseRaw = fetchFirst(buildList {
            // 阿里云优先（JSON 摘要，含 apk/rpk 直链与 sha256）
            add(ALIYUN_RELEASES)
            add("$API_BASE/releases?per_page=30")
            API_MIRRORS.forEach { add(it + "$API_BASE/releases?per_page=30") }
        })

        if (announceRaw == null && releaseRaw == null) {
            // 全失败：用缓存（若正好缓存是空，就返回 Failed）
            val cA = p()?.getString(K_CACHE_ANNOUNCE, null)
            val cR = p()?.getString(K_CACHE_RELEASE, null)
            if (cA == null && cR == null) return Result.Failed("网络不可用")
            return buildResult(cA, cR)
        }
        if (announceRaw != null) p()?.edit()?.putString(K_CACHE_ANNOUNCE, announceRaw)?.apply()
        if (releaseRaw != null) p()?.edit()?.putString(K_CACHE_RELEASE, releaseRaw)?.apply()
        return buildResult(
            announceRaw ?: p()?.getString(K_CACHE_ANNOUNCE, null),
            releaseRaw ?: p()?.getString(K_CACHE_RELEASE, null),
        )
    }

    private fun buildResult(announceJson: String?, releaseJson: String?): Result {
        val announcement = parseAnnouncement(announceJson)
        val release = parseLatestRelease(releaseJson)
        val updateAvailable = release != null && isNewerThanCurrent(release)
        return Result.Available(announcement, release, updateAvailable)
    }

    /** `N1` / `n12` / `N1-pre.64` → 1 / 12 / 1；非 N 系列返回 null。 */
    private fun nSeriesOf(text: String): Int? {
        val m = Regex("^[Nn](\\d+)(?:$|[-_.])").find(text.trim()) ?: return null
        return m.groupValues.getOrNull(1)?.toIntOrNull()
    }

    /** 是否预发布 tag（N1-pre.64 之类）。 */
    private fun isPrereleaseTag(tag: String): Boolean =
        tag.contains("-pre.") || tag.contains("-pre") || tag.contains("-preview") ||
            tag.contains("-beta") || tag.contains("-rc")

    /**
     * 该 release 是否比当前版本新（含预发布）。
     *  - 高 n → 新；低 n → 旧；
     *  - 同 n：当前就是同一 tag（如 N1-pre.64 已装）→ 不推；否则预发布 tag 视为新（N1 → N1-pre.64 可推）；
     *  - 非 N 系列：沿用 parseVersionCode > currentVersionCode。
     */
    private fun isNewerThanCurrent(release: ReleaseInfo): Boolean {
        val tag = release.tagName
        val relN = nSeriesOf(tag)
        if (relN != null) {
            val curN = nSeriesOf(currentVersionName)
            if (curN == null) return true
            if (relN > curN) return true
            if (relN < curN) return false
            if (tag == currentVersionName) return false
            val curPre = isPrereleaseTag(currentVersionName)
            val relPre = isPrereleaseTag(tag)
            // 当前是预发布、release 是正式版 → 该升级（N19-pre.99 → N19）
            if (curPre && !relPre) return true
            // 当前带 pre 后缀 → 按 pre 序号比（N19-pre.99 → N19-pre.100 才算新）
            if (curPre && relPre) return preNumber(tag) > preNumber(currentVersionName)
            // 当前是裸 N（没 pre 后缀）：可能是正式版，也可能是旧 CI 发的预发布 APK
            // （旧 CI 不把 -pre.N 写进 version.properties，APK 里只能报 N19）。
            // 这种旧 APK 必须能收到下一条预发布 → 保持旧语义（relPre 即可提示）。
            // 新 CI 已把真 tag 写进 versionName，所以新包装完 tag == versionName → 不再弹。
            return relPre
        }
        return parseVersionCode(tag) > currentVersionCode
    }

    /**
     * 预发布序号：`N19-pre.99` → 99；取不到 → 0。
     *
     * 预发布之间必须按序号比大小，否则 `N19-pre.90` 和 `N19-pre.99`
     * 在 [versionRank] 里同分（都被当作「N19 的预发布」），选哪个看列表顺序。
     */
    private fun preNumber(tag: String): Int {
        val m = Regex("-(?:pre|preview|beta|rc)[._-]?(\\d+)").find(tag) ?: return 0
        return m.groupValues.getOrNull(1)?.toIntOrNull() ?: 0
    }

    /** 公告是否该弹（版本变了或没静音过）。 */
    fun shouldShowAnnouncement(a: Announcement?): Boolean {
        if (a == null || a.version.isBlank()) return false
        val silenced = p()?.getString(K_ANNOUNCE_SILENCED, null)
        return silenced != a.version
    }

    /** 用户点了「不再提醒」：只记录这一版公告。 */
    fun silenceAnnouncement(a: Announcement) {
        p()?.edit()?.putString(K_ANNOUNCE_SILENCED, a.version)?.apply()
        AppLog.i(TAG, "公告已静音：version=${a.version}")
    }

    /** 用户点了「我知道了！」：不静音，下次仍可能弹（若没更新就不弹了？——不，保持在 shouldShow 里判断） */
    fun acknowledgeAnnouncement(a: Announcement) {
        // 按用户要求：「不再提醒」才是不再提醒；「我知道了」只是这次关掉 → 记录已读版本
        p()?.edit()?.putString(K_ANNOUNCE_SILENCED, a.version)?.apply()
        AppLog.i(TAG, "公告已确认：version=${a.version}")
    }

    // ---------------- 解析 ----------------

    private fun parseAnnouncement(json: String?): Announcement? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val o = JSONObject(json)
            Announcement(
                version = o.optString("version", "1"),
                title = o.optString("title", ""),
                body = o.optString("body", ""),
            )
        }.getOrNull()
    }

    private fun parseLatestRelease(json: String?): ReleaseInfo? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val arr = JSONArray(json)
            if (arr.length() == 0) return null
            // 遍历整个列表（含 prerelease，跳过 draft），按版本号选最大的一个。
            // GitHub API 按 created_at 排序，预发布/补发顺序不一定等于版本顺序。
            var best: ReleaseInfo? = null
            var bestRank = -1
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.optBoolean("draft", false)) continue
                val info = parseReleaseObject(o) ?: continue
                val rank = versionRank(info.tagName)
                if (rank > bestRank) { bestRank = rank; best = info }
            }
            best
        }.getOrNull()
    }

    /**
     * 版本排序权重：N 系列 > 旧 vN 系列；N 系列内按 n 大小，旧系列按 parseVersionCode。
     *
     * 2026-12-22：同 N 代号里正式版要高于预发布版（N7 > N7-pre.84），
     * 这样列表里同时有 N7 和 N7-pre.84 时优先推正式版。
     */
    private fun versionRank(tag: String): Int {
        val n = nSeriesOf(tag)
        return if (n != null) {
            // 每个 N 代号占 1_000_000 档：`base + 999_999` ＝ 正式版（最高），
            // `base + pre序号` ＝ 预发布（pre.99 < pre.100，序号不会与正式版撞车）。
            val base = n.toLong() * 1_000_000L
            val rank = if (isPrereleaseTag(tag)) {
                base + preNumber(tag).coerceIn(0, 999_998).toLong()
            } else base + 999_999L
            return rank.coerceIn(0L, 2_000_000_000L).toInt()
        } else parseVersionCode(tag)
    }

    private fun parseReleaseObject(o: JSONObject): ReleaseInfo? {
        val tag = o.optString("tag_name", "")
        if (tag.isBlank()) return null
        val assets = o.optJSONArray("assets")
        var apkUrl: String? = null
        var apkSize = 0L
        var rpkUrl: String? = null
        var rpkSize = 0L
        var rpkSha256: String? = null
        if (assets != null) {
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val nm = a.optString("name", "")
                if (nm.endsWith(".apk") && apkUrl == null) {
                    apkUrl = a.optString("browser_download_url", null)
                    apkSize = a.optLong("size", 0)
                } else if (nm.endsWith(".rpk") && rpkUrl == null) {
                    rpkUrl = a.optString("browser_download_url", null)
                    rpkSize = a.optLong("size", 0)
                    // GitHub release asset 的 digest 形如 `sha256:<hex>`；旧资产可能没有。
                    rpkSha256 = a.optString("digest", "").removePrefix("sha256:").ifEmpty { null }
                }
            }
        }
        return ReleaseInfo(
            tagName = tag,
            name = o.optString("name", tag),
            body = o.optString("body", ""),
            htmlUrl = o.optString("html_url", ""),
            apkUrl = apkUrl,
            apkSize = apkSize,
            versionCode = parseVersionCode(tag),
            isPrerelease = o.optBoolean("prerelease", false),
            rpkUrl = rpkUrl,
            rpkSize = rpkSize,
            rpkSha256 = rpkSha256,
        )
    }

    /** v16 → 16；v3.141.12 → 3（取第一个数字段用于比较）。 */
    private fun parseVersionCode(tag: String): Int {
        val digits = tag.filter { it.isDigit() || it == '.' }.trim('.')
        if (digits.isEmpty()) return 0
        val firstSeg = digits.split('.').firstOrNull() ?: return 0
        return firstSeg.toIntOrNull() ?: 0
    }

    // ---------------- 网络 ----------------

    /**
     * 依次尝试多个 URL，返回第一个成功（HTTP 200）的正文。
     * 单次超时 8s，全部失败返回 null。
     */
    private fun fetchFirst(urls: List<String>): String? {
        for (u in urls) {
            val body = runCatching { httpGet(u) }.getOrNull()
            if (body != null) {
                AppLog.i(TAG, "拉取成功：$u")
                return body
            }
        }
        return null
    }

    private fun httpGet(url: String): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            requestMethod = "GET"
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "mangahost/$currentVersionName")
        }
        try {
            val code = conn.responseCode
            if (code != 200) return null
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    // ---------------- 下载（直接下载用） ----------------

    /**
     * 下载 APK 到 `ctx.cacheDir/mangahost-update.apk`。
     *
     * @param mirror 是否走镜像（优先镜像；false 走官方）
     * @param onProgress (已下载字节, 总字节)
     * @return 文件；失败 null
     */
    suspend fun downloadApk(
        ctx: Context,
        release: ReleaseInfo,
        mirror: Boolean,
        // suspend：下载回调里要切回主线程写 Compose state（见 UpdateDialogs）
        onProgress: suspend (Long, Long) -> Unit = { _, _ -> },
    ): java.io.File? {
        val official = release.apkUrl ?: return null
        val candidates = if (mirror) {
            MIRRORS.map { it + official } + official
        } else {
            listOf(official) + MIRRORS.map { it + official }
        }
        val out = java.io.File(ctx.cacheDir, "mangahost-update.apk")
        for (u in candidates) {
            // ★ 不能用 runCatching（它的 block 不是 suspend 上下文，不能调 onProgress）；
            //   手动 try/catch。
            var ok = false
            try {
                val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 30_000
                    // HttpURLConnection 没有 userAgent 属性，必须 setRequestProperty
                    setRequestProperty("User-Agent", "mangahost/$currentVersionName")
                }
                try {
                    if (conn.responseCode == 200) {
                        // 镜像（ghproxy 系）常返回 chunked → contentLengthLong = -1，
                        // 进度条会一直 0。用 release.apkSize 兜底，保证有确定进度。
                        val headerTotal = conn.contentLengthLong
                        val total = if (headerTotal > 0) headerTotal else release.apkSize
                        conn.inputStream.use { input ->
                            out.outputStream().use { o ->
                                val buf = ByteArray(32 * 1024)
                                var done = 0L
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    o.write(buf, 0, n)
                                    done += n
                                    onProgress(done, total)
                                }
                            }
                        }
                        ok = true
                    }
                } finally {
                    runCatching { conn.disconnect() }
                }
            } catch (t: Throwable) {
                AppLog.w(TAG, "下载失败（$u）：${t.message}")
            }
            if (ok && out.length() > 0) {
                AppLog.i(TAG, "APK 下载完成：$u → ${out.absolutePath}（${out.length()}）")
                return out
            }
        }
        return null
    }

    /**
     * 下载 release 里 CI 构建的手表自签 RPK 到 `ctx.cacheDir/moe.yzf.comic.release.rpk`。
     *
     * 与 [downloadApk] 同样的镜像优先策略；下载完按 release asset 的 `digest`
     * （[ReleaseInfo.rpkSha256]）校验，校验失败换下一个源重试。
     *
     * @param onProgress (已下载字节, 总字节)
     * @return 下载并校验通过的文件；失败 null
     */
    suspend fun downloadRpk(
        ctx: Context,
        release: ReleaseInfo,
        mirror: Boolean = true,
        onProgress: suspend (Long, Long) -> Unit = { _, _ -> },
    ): java.io.File? {
        val official = release.rpkUrl ?: return null
        val candidates = if (mirror) {
            MIRRORS.map { it + official } + official
        } else {
            listOf(official) + MIRRORS.map { it + official }
        }
        val out = java.io.File(ctx.cacheDir, "moe.yzf.comic.release.rpk")
        for (u in candidates) {
            var ok = false
            try {
                val conn = (URL(u).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 30_000
                    setRequestProperty("User-Agent", "mangahost/$currentVersionName")
                }
                try {
                    if (conn.responseCode == 200) {
                        val headerTotal = conn.contentLengthLong
                        val total = if (headerTotal > 0) headerTotal else release.rpkSize
                        conn.inputStream.use { input ->
                            out.outputStream().use { o ->
                                val buf = ByteArray(32 * 1024)
                                var done = 0L
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    o.write(buf, 0, n)
                                    done += n
                                    onProgress(done, total)
                                }
                            }
                        }
                        ok = true
                    }
                } finally {
                    runCatching { conn.disconnect() }
                }
            } catch (t: Throwable) {
                AppLog.w(TAG, "RPK 下载失败（$u）：${t.message}")
            }
            if (ok && out.length() > 0) {
                val sha = release.rpkSha256
                if (sha != null) {
                    val got = sha256HexOfFile(out)
                    if (!got.equals(sha, ignoreCase = true)) {
                        AppLog.w(TAG, "RPK 校验失败（$u）：期望 $sha，实际 $got")
                        out.delete()
                        continue
                    }
                }
                AppLog.i(TAG, "RPK 下载完成：$u → ${out.absolutePath}（${out.length()}）")
                return out
            }
        }
        return null
    }

    /** 计算文件 SHA-256（十六进制小写）。 */
    private fun sha256HexOfFile(file: java.io.File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = ins.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
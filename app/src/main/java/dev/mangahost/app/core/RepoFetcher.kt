package dev.mangahost.app.core

import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * 仓库拉取器 —— 支持 bandcomic 组织下全部 8 个仓库（见 [Repositories]）。
 *
 * 用户要求：
 *  - 「能拉的源不止限于一个仓库，作者的每个仓库应该都可以」
 *  - 「检测是否已经拉取，拉取了就不重复拉，直接启动服务」
 *  - 「选哪个仓库就启动那个」
 *
 * 拉取流程（幂等）：
 *  1. 若 [RepoStore.isFetched] 为 true → 直接返回本地目录（不联网）；
 *  2. 否则按「分支 × 源」组合依次尝试下载 zip → 解压到 `filesDir/repos/<repoId>/`；
 *  3. 成功后写标记 [RepoStore.markFetched]。
 *
 * 两个必须处理的坑（2026-12-19 实测）：
 *  - **默认分支不统一**：`RESTful-mangadex-api` 是 `master`，其余 7 个是 `main`。
 *    所以分支用 [RepoInfo.branch]，并额外做 main/master 互兜底。
 *  - **镜像会挂**：ghfast.top 实测 connection closed（返回 000），
 *    已改为 ghproxy.io（最快，2026-12-21 实测）/ ghproxy.net / gh-proxy.com + codeload 直连。
 */
object RepoFetcher {
    private const val TAG = "RepoFetcher"
    /** 默认 owner（bandcomic）；具体仓库用 [RepoInfo.owner] 覆盖。 */
    private const val ORG = "bandcomic"
    /** `.fetched` 里 release 版本的记号前缀（`rel:v1.2.3`）。 */
    private const val RELEASE_PREFIX = "rel:"

    private fun ownerOf(repoId: String): String =
        RepoCatalog.byId(repoId)?.owner?.ifBlank { ORG } ?: ORG

    private fun repoNameOf(repoId: String): String =
        RepoCatalog.byId(repoId)?.repo?.ifBlank { repoId } ?: repoId

    /** 查 sha 失败的 repo 冷却（key=repoId|o|m → 失败时刻），5 分钟内不再重试。 */
    private val shaFailAt = java.util.concurrent.ConcurrentHashMap<String, Long>()

    /** 直连 codeload。 */
    private fun directUrl(repoId: String, branch: String): String =
        "https://codeload.github.com/${ownerOf(repoId)}/${repoNameOf(repoId)}/zip/refs/heads/$branch"

    /** 镜像（返回 200 的两个）。 */
    private val MIRRORS = listOf(
        "https://ghproxy.io/https://github.com",   // 实测最快（2026-12-21 ~725KB/s）
        "https://ghproxy.net/https://github.com",
        "https://gh-proxy.com/https://github.com",
    )
    /**
     * API（api.github.com）用：镜像根（不是 github.com 根）。
     * 之前误写成 gh-proxy.com/https://github.com，再拼 /https://api.github.com/repos
     * 变成 gh-proxy.com/https://github.com/https://api.github.com/... → 404（日志已见）。
     */
    private val API_MIRRORS = listOf(
        "https://gh-proxy.com/",
    )

    private fun mirrorUrl(mirrorBase: String, repoId: String, branch: String): String =
        "$mirrorBase/${ownerOf(repoId)}/${repoNameOf(repoId)}/archive/refs/heads/$branch.zip"

    /** 该仓库要试的分支：配置的分支在前，另一分支兜底。 */
    private fun branchesOf(repoId: String): List<String> {
        val primary = RepoCatalog.byId(repoId)?.branch ?: "main"
        val other = if (primary == "main") "master" else "main"
        return listOf(primary, other)
    }

    /**
     * 确保仓库已就绪（已拉取则直接返回缓存目录，不重复拉）。
     *
     * @param mirror true = 镜像源模式（先镜像后直连），false = 官方源模式（先直连后镜像）
     * @return 仓库目录（成功），或 null（失败）
     */
    fun ensure(ctx: Context, repoId: String, mirror: Boolean = false): File? {
        val dir = RepoStore.repoDir(ctx, repoId)

        // ① 已拉取 → 直接用，不再联网
        if (RepoStore.isFetched(ctx, repoId)) {
            AppLog.i(TAG, "仓库已拉取，直接用本地：$repoId")
            return dir
        }

        // ② 候选 URL：分支 × (直连/镜像)
        val branches = branchesOf(repoId)
        val candidates = mutableListOf<String>()
        for (b in branches) {
            if (mirror) {
                MIRRORS.forEach { candidates.add(mirrorUrl(it, repoId, b)) }
                candidates.add(directUrl(repoId, b))
            } else {
                // 官方源：只用 GitHub 直连；镜像只在「直连全部失败」时才作为兜底。
                // 2026-12-22 用户反馈：选了官方源却走镜像拉包 → 直连成功绝不碰镜像。
                candidates.add(directUrl(repoId, b))
            }
        }


        for (u in candidates) {
            if (fetchOne(ctx, repoId, dir, u)) {
                RepoStore.markFetched(ctx, repoId, fetchRemoteSha(repoId, mirror))
                AppLog.i(TAG, "✓ 仓库拉取成功：$repoId（${dir.absolutePath}）")
                return dir
            }
        }
        AppLog.e(TAG, "✗ 仓库拉取失败：$repoId（已试 ${candidates.size} 个地址）")
        return null
    }

    /**
     * 启动服务前：检查上游仓库是否更新，有更新就自动拉取。
     *
     * 判据：本地 `.fetched` 里记的 commit sha 与远端最新 sha 对比：
     *  - 未拉取 → 走常规 [ensure]；
     *  - 远端不可达（断网/限流）→ 直接用本地副本（[ensure] 的幂等分支）；
     *  - 本地没记过 sha（旧标记）→ 补记当前远端 sha，不重拉；
     *  - sha 变了 → 删目录重新拉（[ensure] 会走下载），成功后记录新 sha。
     */
    /**
     * release 通道（用户要求 2026-12-25）：
     * 「软件自动检测我漫画源仓库的 release 包，有更新就拉取，没更新就不拉」。
     *
     * 判据：release 的 `tag_name` 与本地记录的版本号对比（本地存成 `rel:<tag>`）。
     *  - 仓库有 release 且带 zip 资产 → 走 release（优先）；
     *  - 没 release / 没资产 → 回退到原来的「git 分支 sha」通道。
     *
     * @return true 表示走了 release 通道（无论有没有更新）；false 表示该仓库没有 release，交给旧逻辑
     */
    private fun ensureByRelease(ctx: Context, repoId: String, mirror: Boolean): Boolean? {
        val rel = fetchLatestRelease(repoId, mirror) ?: return null
        val dir = RepoStore.repoDir(ctx, repoId)
        val localTag = RepoStore.localSha(ctx, repoId)?.takeIf { it.startsWith(RELEASE_PREFIX) }
            ?.removePrefix(RELEASE_PREFIX)
        if (RepoStore.isFetched(ctx, repoId) && localTag == rel.tag) {
            AppLog.i(TAG, "release 无更新（$repoId @${rel.tag}），不拉取")
            return true
        }
        AppLog.i(
            TAG,
            "release 有更新：$repoId（${localTag ?: "未拉取"} → ${rel.tag}），开始拉取…",
        )
        val backup = File(dir.absolutePath + ".old")
        if (backup.exists()) backup.deleteRecursively()
        if (dir.exists()) dir.renameTo(backup)
        val urls = buildList {
            rel.assetUrl?.let { add(it) }
            // 镜像兜底（release 资产走 github.com/releases/download）
            if (mirror) MIRRORS.forEach { m -> rel.assetUrl?.let { add(m + "/" + it.substringAfter("github.com/")) } }
            else MIRRORS.forEach { m -> rel.assetUrl?.let { add(m + "/" + it.substringAfter("github.com/")) } }
        }
        for (u in urls) {
            if (fetchOne(ctx, repoId, dir, u)) {
                RepoStore.markFetched(ctx, repoId, RELEASE_PREFIX + rel.tag)
                AppLog.i(TAG, "✓ release 拉取成功：$repoId @${rel.tag}")
                backup.deleteRecursively()
                return true
            }
        }
        // 失败回滚
        if (backup.exists()) {
            if (dir.exists()) dir.deleteRecursively()
            backup.renameTo(dir)
            AppLog.w(TAG, "release 拉取失败，已恢复旧副本：$repoId")
        }
        return RepoStore.isFetched(ctx, repoId)
    }

    /** release 元信息。 */
    private data class ReleaseMeta(val tag: String, val assetUrl: String?, val assetName: String?)

    /** 查最新 release（GitHub API；失败返回 null，不抛）。 */
    private fun fetchLatestRelease(repoId: String, mirror: Boolean): ReleaseMeta? {
        val owner = ownerOf(repoId)
        val repo = repoNameOf(repoId)
        val bases = if (mirror) {
            API_MIRRORS.map { it + "https://api.github.com/repos" } + "https://api.github.com/repos"
        } else listOf("https://api.github.com/repos")
        for (base in bases) {
            val url = "$base/$owner/$repo/releases/latest"
            val text = runCatching { String(download(url, 15_000)) }.getOrNull() ?: continue
            val obj = runCatching { org.json.JSONObject(text) }.getOrNull() ?: continue
            val tag = obj.optString("tag_name", "").trim()
            if (tag.isEmpty()) continue
            var assetUrl: String? = null
            var assetName: String? = null
            val arr = obj.optJSONArray("assets")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val a = arr.optJSONObject(i) ?: continue
                    val nm = a.optString("name", "")
                    if (nm.endsWith(".zip")) {
                        assetUrl = a.optString("browser_download_url", "").ifEmpty { null }
                        assetName = nm
                        break
                    }
                }
            }
            return ReleaseMeta(tag, assetUrl, assetName)
        }
        return null
    }

    fun ensureWithUpdateCheck(ctx: Context, repoId: String, mirror: Boolean = false): File? {
        val dir = RepoStore.repoDir(ctx, repoId)
        // ① 先看有没有 release（有就按 release 版本判断，没更新就不拉）
        runCatching { ensureByRelease(ctx, repoId, mirror) }.getOrNull()?.let { handled ->
            if (handled) return if (RepoStore.isFetched(ctx, repoId)) dir else null
        }
        if (!RepoStore.isFetched(ctx, repoId)) {
            // 首次：常规范拉取
            return ensure(ctx, repoId, mirror)
        }
        val remote = fetchRemoteSha(repoId, mirror)
        val local = RepoStore.localSha(ctx, repoId)
        if (remote == null) {
            AppLog.w(TAG, "上游更新检查失败（远端不可达），用本地副本：$repoId")
            return dir
        }
        if (local == null) {
            // 旧标记没记 sha：补记，不重拉
            RepoStore.updateSha(ctx, repoId, remote)
            AppLog.i(TAG, "补记上游 sha：$repoId @${remote.take(7)}")
            return dir
        }
        if (local == remote) {
            AppLog.i(TAG, "上游无更新（${remote.take(7)}），直接用本地：$repoId")
            return dir
        }
        AppLog.i(TAG, "检测到上游更新（${local.take(7)} → ${remote.take(7)}），自动拉取：$repoId")
        // 删旧目录让 ensure 进入下载分支；失败则保留旧副本（重拉失败回滚）。
        val backup = File(dir.absolutePath + ".old")
        if (backup.exists()) backup.deleteRecursively()
        if (dir.exists()) dir.renameTo(backup)
        val fetched = ensure(ctx, repoId, mirror)
        if (fetched != null) {
            backup.deleteRecursively()
            RepoStore.updateSha(ctx, repoId, remote)
            return fetched
        }
        // 重拉失败：恢复旧副本
        if (backup.exists()) {
            if (dir.exists()) dir.deleteRecursively()
            backup.renameTo(dir)
            AppLog.w(TAG, "重拉失败，已恢复旧副本：$repoId")
        }
        return if (RepoStore.isFetched(ctx, repoId)) dir else null
    }

    /** 查询上游分支最新 commit sha（GitHub API；失败返回 null，不抛）。 */
    /**
     * 对外：查上游最新版本标识（供全源检查 / UI 显示）。
     *
     * 优先 release（返回 `rel:<tag>`，与 [ensureByRelease] 写入的本地记号同格式），
     * 没有 release 再回落到 git 分支 sha（旧通道）。
     */
    fun remoteSha(repoId: String, mirror: Boolean = false): String? {
        val rel = runCatching { fetchLatestRelease(repoId, mirror) }.getOrNull()
        if (rel != null && rel.assetUrl != null) return RELEASE_PREFIX + rel.tag
        return fetchRemoteSha(repoId, mirror)
    }

    /** 上游是否有更新：本地无记录 / 记录不同 → true；远端不可达 → null（未知）。 */
    fun hasUpdate(ctx: Context, repoId: String, mirror: Boolean = false): Boolean? {
        if (!RepoStore.isFetched(ctx, repoId)) return true
        val remote = fetchRemoteSha(repoId, mirror) ?: return null
        val local = RepoStore.localSha(ctx, repoId) ?: return null
        return local != remote
    }

    private fun fetchRemoteSha(repoId: String, mirror: Boolean): String? {
        val branches = branchesOf(repoId)
        val apiBases = buildList {
            if (mirror) {
                API_MIRRORS.forEach { add("$it" + "https://api.github.com/repos") }
                add("https://api.github.com/repos")
            } else {
                // 官方源：只用 api.github.com，不走镜像（用户明确要求：源更新的拉取是否走镜像
                // 由主页面「源」选择控制，官方就是官方）
                add("https://api.github.com/repos")
            }
        }
        // 2026-12-22：一次查不到就记住该 repo 失败 5 分钟，避免启动/轮询时反复打
        // api.github.com（匿名 403）+ 镜像 404，日志刷屏且拖慢启动。
        val now = System.currentTimeMillis()
        val failKey = repoId + "|" + (if (mirror) "m" else "o")
        if (now - (shaFailAt[failKey] ?: 0L) < 5 * 60_000L) return null
        for (b in branches) {
            for (base in apiBases) {
                val url = "$base/${ownerOf(repoId)}/${repoNameOf(repoId)}/commits/$b"
                val sha = runCatching {
                    val text = String(download(url, 20_000))
                    Regex("[0-9a-f]{40}").find(text)?.value
                }.onFailure {
                    AppLog.w(TAG, "查上游 sha 失败（$url）：${it.message}")
                }.getOrNull()
                if (!sha.isNullOrEmpty()) {
                    shaFailAt.remove(failKey)
                    return sha
                }
            }
        }
        shaFailAt[failKey] = now
        return null
    }

    private fun fetchOne(ctx: Context, repoId: String, dir: File, url: String): Boolean =
        runCatching {
            AppLog.i(TAG, "拉取 $repoId ← $url")
            val bytes = download(url, 90_000)
            if (bytes.size < 200) throw IllegalStateException("下载内容过小（${bytes.size}B）")
            // 先解压到 staging，再替换旧目录。
            // 不能「删旧目录 → 直接解压到 dir」：旧目录若有非本应用属主的残留文件
            // （Android 上终端 root 跑过一次就会留下 uid 0 的文件），deleteRecursively
            // 会静默失败，随后覆盖同名文件报 EACCES（日志：README.md: open failed: EACCES）。
            val staging = File(dir.absolutePath + ".new")
            if (staging.exists()) staging.deleteRecursively()
            staging.mkdirs()
            unzip(bytes, staging)
            val entries = staging.listFiles()?.map { it.name } ?: emptyList()
            AppLog.i(TAG, "解压完成：${entries.size} 项")
            if (entries.isEmpty()) throw IllegalStateException("解压后为空")
            installDir(staging, dir)
            true
        }.getOrElse {
            AppLog.w(TAG, "拉取失败（$url）：${it.message}")
            false
        }

    /**
     * 拉取官方 venera 源（33 个 js）到指定源目录。
     * 这是 venera-source 运行时的源文件（不是仓库代码本身）。
     */
    fun fetchSources(ctx: Context, sourcesDir: File, mirror: Boolean = false): Boolean {
        val base = "https://cdn.jsdelivr.net/gh/venera-app/venera-configs@main/"
        val alt = "https://fastly.jsdelivr.net/gh/venera-app/venera-configs@main/"
        return runCatching {
            sourcesDir.mkdirs()
            val idxText = runCatching {
                String(download(base + "index.json", 30_000))
            }.getOrElse {
                String(download(alt + "index.json", 30_000))
            }
            val files = Regex("\"fileName\"\\s*:\\s*\"([^\"]+\\.js)\"").findAll(idxText)
                .map { it.groupValues[1] }.distinct().toList()
            var ok = 0
            for (f in files) {
                // 已有同文件就跳过（不重复下载）
                if (File(sourcesDir, f).exists() && File(sourcesDir, f).length() > 100) {
                    ok++; continue
                }
                runCatching {
                    val u = (if (mirror) alt else base) + f
                    File(sourcesDir, f).writeBytes(download(u, 50_000))
                    ok++
                }
            }
            AppLog.i(TAG, "venera 源拉取：$ok/${files.size}")
            ok > 0
        }.getOrElse {
            AppLog.e(TAG, "venera 源拉取失败：${it.message}", it)
            false
        }
    }

    private fun download(url: String, timeoutMs: Int): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "MangaHost/1.0")
        // 非 200 直接抛（避免把 404 页面当成 zip 解压）
        if (conn.responseCode != 200) {
            val code = conn.responseCode
            conn.disconnect()
            throw IllegalStateException("HTTP $code")
        }
        return conn.inputStream.use { it.readBytes() }
    }

    /**
     * 用 staging 替换目标目录。
     *
     * 正常路径：旧目录能整体删掉 → 直接 rename staging → dir（原子、干净）。
     * 异常路径：旧目录删不干净（残留了非本应用属主的文件）→ 逐文件覆盖，
     * 并把「哪个文件写不进去」明说在日志里，而不是丢一个看不出所以然的 EACCES。
     */
    private fun installDir(staging: File, dir: File) {
        if (dir.exists() && dir.deleteRecursively()) {
            if (!staging.renameTo(dir)) {
                dir.mkdirs()
                val failed = mergeInto(staging, dir)
                staging.deleteRecursively()
                if (failed > 0) throw IllegalStateException(
                    "替换仓库目录失败（$failed 个文件写不进去）；请删除 ${dir.absolutePath} 后重试"
                )
            }
            return
        }
        // 旧目录删不干净
        val failed = mergeInto(staging, dir)
        staging.deleteRecursively()
        if (failed > 0) throw IllegalStateException(
            "仓库目录内有非本应用属主的文件（$failed 个）写不进去；请删除 ${dir.absolutePath} 后重试"
        )
        AppLog.w(TAG, "旧仓库目录未能整体删除（残留属主异常），已逐文件覆盖：${dir.name}")
    }

    /** 把 src 内容覆盖进 dest，返回写失败的文件数。 */
    private fun mergeInto(src: File, dest: File): Int {
        var failed = 0
        src.listFiles()?.forEach { f ->
            val target = File(dest, f.name)
            if (f.isDirectory) {
                if (!target.exists()) target.mkdirs()
                failed += mergeInto(f, target)
            } else {
                runCatching {
                    if (target.exists() && !target.canWrite()) target.delete()
                    f.inputStream().use { i -> target.outputStream().use { o -> i.copyTo(o) } }
                }.onFailure {
                    failed++
                    AppLog.w(TAG, "覆盖失败（${target.absolutePath}）：${it.message}")
                }
            }
        }
        return failed
    }

    /** 解压 zip，去掉 GitHub zip 的顶层目录（repo-main/）。 */
    private fun unzip(bytes: ByteArray, dest: File) {
        ZipInputStream(bytes.inputStream()).use { zin ->
            var e = zin.nextEntry
            val root = dest.canonicalPath
            while (e != null) {
                val name = e.name.substringAfter('/', e.name)
                if (name.isNotEmpty()) {
                    val out = File(dest, name)
                    if (out.canonicalPath.startsWith(root)) {
                        if (e.isDirectory) out.mkdirs()
                        else {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { zin.copyTo(it) }
                        }
                    }
                }
                e = zin.nextEntry
            }
        }
    }
}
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
 *    已改为 ghproxy.net / gh-proxy.com 两个可用镜像 + codeload 直连。
 */
object RepoFetcher {
    private const val TAG = "RepoFetcher"
    private const val ORG = "bandcomic"

    /** 直连 codeload。 */
    private fun directUrl(repoId: String, branch: String): String =
        "https://codeload.github.com/$ORG/$repoId/zip/refs/heads/$branch"

    /** 镜像（返回 200 的两个）。 */
    private val MIRRORS = listOf(
        "https://ghproxy.net/https://github.com",
        "https://gh-proxy.com/https://github.com",
    )

    private fun mirrorUrl(mirrorBase: String, repoId: String, branch: String): String =
        "$mirrorBase/$ORG/$repoId/archive/refs/heads/$branch.zip"

    /** 该仓库要试的分支：配置的分支在前，另一分支兜底。 */
    private fun branchesOf(repoId: String): List<String> {
        val primary = Repositories.byId(repoId)?.branch ?: "main"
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
                candidates.add(directUrl(repoId, b))
                MIRRORS.forEach { candidates.add(mirrorUrl(it, repoId, b)) }
            }
        }

        for (u in candidates) {
            if (fetchOne(ctx, repoId, dir, u)) {
                RepoStore.markFetched(ctx, repoId)
                AppLog.i(TAG, "✓ 仓库拉取成功：$repoId（${dir.absolutePath}）")
                return dir
            }
        }
        AppLog.e(TAG, "✗ 仓库拉取失败：$repoId（已试 ${candidates.size} 个地址）")
        return null
    }

    private fun fetchOne(ctx: Context, repoId: String, dir: File, url: String): Boolean =
        runCatching {
            AppLog.i(TAG, "拉取 $repoId ← $url")
            val bytes = download(url, 90_000)
            if (bytes.size < 200) throw IllegalStateException("下载内容过小（${bytes.size}B）")
            if (dir.exists()) dir.deleteRecursively()
            dir.mkdirs()
            unzip(bytes, dir)
            // 拉取后校验：至少有入口文件
            val entries = dir.listFiles()?.map { it.name } ?: emptyList()
            AppLog.i(TAG, "解压完成：${entries.size} 项")
            if (entries.isEmpty()) throw IllegalStateException("解压后为空")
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
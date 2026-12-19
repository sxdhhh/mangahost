package dev.mangahost.app.core

import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

/**
 * 作者仓库拉取：bandcomic 的 RESTful-venera-source（多源聚合器）。
 *
 * 用户要求「可以选择仓库拉取作者的代码」：
 *  - 拉取的是 GitHub 上的 zip 包（codeload），解压到工作区；
 *  - 拉取失败则继续用 APK 内置的构建产物（assets/vhost.zip）兜底。
 *
 * 仓库：https://github.com/bandcomic/RESTful-venera-source
 */
object RepoFetcher {
    private const val TAG = "Repo"

    /** 官方仓库（bandcomic 组织）。 */
    const val REPO_BANDCOMIC = "bandcomic/RESTful-venera-source"

    /** 可选的源仓库（官方 venera-configs，33 源）。 */
    const val OFFICIAL_SOURCES_ZIP =
        "https://codeload.github.com/venera-app/venera-configs/zip/refs/heads/main"

    /** 镜像 GH 加速（用户可选）。 */
    const val MIRROR_PREFIX = "https://ghp.ci/"

    /**
     * 拉取作者仓库（zip）并解压到工作区。
     * @param mirror true 走镜像站
     * @return 是否成功
     */
    fun fetchRepo(dest: File, repo: String = REPO_BANDCOMIC, mirror: Boolean = false): Boolean {
        val base = "https://codeload.github.com/$repo/zip/refs/heads/main"
        val url = if (mirror) MIRROR_PREFIX + base else base
        return runCatching {
            AppLog.i(TAG, "拉取仓库：$url")
            val bytes = download(url, timeoutMs = 60_000)
            unzip(bytes, dest)
            AppLog.i(TAG, "仓库已解压到 ${dest.absolutePath}")
            true
        }.getOrElse {
            AppLog.e(TAG, "拉取仓库失败：${it.message}", it)
            false
        }
    }

    /**
     * 拉取官方源列表（33 个 js）到 sources 目录。
     */
    fun fetchSources(sourcesDir: File, mirror: Boolean = false): Boolean {
        val base = "https://cdn.jsdelivr.net/gh/venera-app/venera-configs@main/"
        return runCatching {
            sourcesDir.mkdirs()
            val idxUrl = if (mirror) "https://fastly.jsdelivr.net/gh/venera-app/venera-configs@main/index.json"
            else base + "index.json"
            val idx = String(download(idxUrl, 30_000))
            // 简化：正则抓 fileName
            val files = Regex("\"fileName\"\\s*:\\s*\"([^\"]+\\.js)\"").findAll(idx)
                .map { it.groupValues[1] }.distinct().toList()
            var ok = 0
            for (f in files) {
                val u = (if (mirror) "https://fastly.jsdelivr.net/gh/venera-app/venera-configs@main/"
                else base) + f
                runCatching {
                    val b = download(u, 50_000)
                    File(sourcesDir, f).writeBytes(b)
                    ok++
                }
            }
            AppLog.i(TAG, "源拉取完成：$ok/${files.size}")
            ok > 0
        }.getOrElse {
            AppLog.e(TAG, "源拉取失败：${it.message}", it)
            false
        }
    }

    private fun download(url: String, timeoutMs: Int): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", "MangaHost/1.0")
        return conn.inputStream.use { it.readBytes() }
    }

    private fun unzip(bytes: ByteArray, dest: File) {
        dest.mkdirs()
        ZipInputStream(bytes.inputStream()).use { zin ->
            var e = zin.nextEntry
            val root = dest.canonicalPath
            while (e != null) {
                // 去掉顶层目录（GitHub zip 的 repo-main/ 前缀）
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
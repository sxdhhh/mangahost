package dev.mangahost.app.core

import android.content.Context
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 工作区管理：把 APK 内置的 vhost.zip（venera-source 精简构建产物）解压到
 * `filesDir/vhost/`。这是「未从 GitHub 拉取时的内置兜底」。
 *
 * 与仓库拉取（[RepoFetcher]）是两条并存的路：
 *  - 内置：assets/vhost.zip（去 sharp 的精简 venera-source，离线可用）
 *  - 拉取：GitHub 仓库 → filesDir/repos/<repoId>/
 *
 * 启动时优先用「已拉取的仓库」；没有拉取记录就用内置 vhost。
 */
object Workspace {
    private const val TAG = "Workspace"
    private const val ASSET_ZIP = "vhost.zip"

    /** 内置 vhost 解压目录。 */
    fun dir(ctx: Context): File = File(ctx.filesDir, "vhost")

    /** 确保内置 vhost 已解压（缺 server.js 或标记时重解）。 */
    fun ensureReady(ctx: Context): Boolean {
        val dest = dir(ctx)
        if (File(dest, "server.js").exists() && File(dest, ".unpacked").exists()) {
            return true
        }
        return unpack(ctx, dest)
    }

    private fun unpack(ctx: Context, dest: File): Boolean {
        return runCatching {
            if (dest.exists()) dest.deleteRecursively()
            dest.mkdirs()
            ctx.assets.open(ASSET_ZIP).use { ain ->
                ZipInputStream(ain).use { zin ->
                    var entry = zin.nextEntry
                    val root = dest.canonicalPath
                    while (entry != null) {
                        val out = File(dest, entry.name)
                        if (!out.canonicalPath.startsWith(root)) {
                            entry = zin.nextEntry
                            continue
                        }
                        if (entry.isDirectory) {
                            out.mkdirs()
                        } else {
                            out.parentFile?.mkdirs()
                            out.outputStream().use { fos -> zin.copyTo(fos) }
                        }
                        entry = zin.nextEntry
                    }
                }
            }
            File(dest, ".unpacked").writeText("ok")
            AppLog.i(TAG, "内置工作区已解压：${dest.absolutePath}")
            true
        }.getOrElse {
            AppLog.e(TAG, "内置工作区解压失败：${it.message}", it)
            false
        }
    }
}
package dev.mangahost.app.core

import android.content.Context
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 工作区管理：把随 APK 打包的 venera-source-converter 解压到 filesDir。
 *
 * assets 里放 `vhost.zip`（已构建好的 dist/ + node_modules 纯 JS 依赖），
 * 首次启动解压，后续按版本号判断是否要重解（assets 里的 zip 带 version 标记）。
 */
object Workspace {
    private const val TAG = "Workspace"
    private const val ASSET_ZIP = "vhost.zip"

    /** 工作区根目录。 */
    fun dir(ctx: Context): File = File(ctx.filesDir, "vhost")

    /** 确保工作区已解压（缺 server.js 或标记版本变化时重解）。 */
    fun ensureReady(ctx: Context): Boolean {
        val dest = dir(ctx)
        if (File(dest, "server.js").exists() && File(dest, ".unpacked").exists()) {
            return true
        }
        return unpack(ctx, dest)
    }

    private fun unpack(ctx: Context, dest: File): Boolean {
        return runCatching {
            dest.mkdirs()
            ctx.assets.open(ASSET_ZIP).use { ain ->
                ZipInputStream(ain).use { zin ->
                    var entry = zin.nextEntry
                    val root = dest.canonicalPath
                    while (entry != null) {
                        val out = File(dest, entry.name)
                        // 防 zip slip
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
            AppLog.i(TAG, "工作区已解压到 ${dest.absolutePath}")
            true
        }.getOrElse {
            AppLog.e(TAG, "解压工作区失败：${it.message}", it)
            false
        }
    }

    /** 删掉工作区（卸载/重装用）。 */
    fun wipe(ctx: Context) {
        runCatching { dir(ctx).deleteRecursively() }
    }
}
package dev.mangahost.app

import android.app.Application
import dev.mangahost.app.core.AppLog

/**
 * Application 入口。
 * 只做一件事：初始化文件日志（AppLog.init）。
 */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.init(filesDir)
        // 漫画：搜索历史 + Coil 3 图片缓存（1GB 磁盘 / maxMemory÷8 内存 / janitor）
        dev.mangahost.app.core.MangaStore.init(this)
        dev.mangahost.app.core.DownloadStore.init(this)
        dev.mangahost.app.core.MangaDownloader.resumePending(this)
        runCatching { dev.mangahost.app.core.ImageCache.install(this) }
            .onFailure { AppLog.w("ImageCache", "初始化失败：${it.message}") }
        AppLog.i("App", "mangahost 启动")
    }
}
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
        installCrashHandler()
    }

    /**
     * 全局未捕获异常：落盘 → 立即拉起 [CrashGuardActivity]（NEW_TASK|CLEAR_TASK）→
     * 200ms 给系统一点时间启动 Activity → 交回系统默认处理器（进程结束）。
     *
     * 下次正常启动**不**显示崩溃页（只有真崩溃时拦）。
     */
    private fun installCrashHandler() {
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { dev.mangahost.app.core.CrashStore.save(applicationContext, t, e) }
            runCatching {
                val intent = android.content.Intent(
                    this,
                    CrashGuardActivity::class.java,
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
                startActivity(intent)
            }
            runCatching { Thread.sleep(200) }
            prev?.uncaughtException(t, e)
        }
    }
}
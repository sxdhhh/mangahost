package dev.mangahost.app

import android.app.Application
import dev.mangahost.app.core.AppLog

/**
 * Application 入口。
 * 只做一件事：初始化文件日志（AppLog.init）。
 */
class App : Application() {

    /** 是否运行在 `:guard` 进程（CrashGuardActivity 专用）：只做最小初始化。 */
    private val isGuardProcess: Boolean
        get() = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            getProcessName().endsWith(":guard")
        } else {
            false
        }

    override fun onCreate() {
        super.onCreate()
        AppLog.init(filesDir)
        if (isGuardProcess) {
            // 崩溃守卫进程：只保留文件日志，不跑源/隧道/图片缓存等重初始化
            return
        }
        // 漫画：搜索历史 + Coil 3 图片缓存（1GB 磁盘 / maxMemory÷8 内存 / janitor）
        dev.mangahost.app.core.MangaStore.init(this)
        dev.mangahost.app.core.DeployedSources.init(this)
        dev.mangahost.app.core.DownloadStore.init(this)
        dev.mangahost.app.core.MangaDownloader.resumePending(this)
        runCatching { dev.mangahost.app.core.ImageCache.install(this) }
            .onFailure { AppLog.w("ImageCache", "初始化失败：${it.message}") }
        AppLog.i("App", "mangahost 启动")
        installCrashHandler()
        dev.mangahost.app.core.RepoUpdater.autoCheck(this)
    }

    /**
     * 全局未捕获异常：落盘 → 立即拉起 [CrashGuardActivity]（NEW_TASK|CLEAR_TASK）→
     * 200ms 给系统一点时间启动 Activity → 交回系统默认处理器（进程结束）。
     *
     * 下次正常启动**不**显示崩溃页（只有真崩溃时拦）。
     */
    private fun installCrashHandler() {
        val ctx = applicationContext
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { dev.mangahost.app.core.CrashStore.save(ctx, t, e) }
            runCatching {
                val intent = android.content.Intent(
                    ctx,
                    CrashGuardActivity::class.java,
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
                ctx.startActivity(intent)
            }
            // 给 AMS 时间拉起 :guard 进程里的 CrashGuardActivity，再结束主进程。
            // 不调 prev?.uncaughtException（那会立刻杀进程，新 Activity 来不及起）。
            runCatching { Thread.sleep(400) }
            android.os.Process.killProcess(android.os.Process.myPid())
            kotlin.system.exitProcess(0)
        }
    }
}
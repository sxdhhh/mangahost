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
        AppLog.i("App", "mangahost 启动")
    }
}
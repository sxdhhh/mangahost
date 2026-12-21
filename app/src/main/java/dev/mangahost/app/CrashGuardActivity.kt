package dev.mangahost.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.mangahost.app.ui.CrashGuardPage
import dev.mangahost.app.ui.MangaHostTheme

/**
 * 崩溃守卫 Activity：仅由 [App] 的 UncaughtExceptionHandler 拉起（崩溃后立即显示）。
 *
 * - `singleTask`（manifest）；`NEW_TASK or CLEAR_TASK` 启动 → 只留它在前台；
 * - 独立 Compose（[MangaHostTheme]），不依赖 MainActivity 的状态；
 * - “退出”直接 finishAffinity + 杀进程（下次启动不会回来：next start 不显示）。
 */
class CrashGuardActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            MangaHostTheme {
                CrashGuardPage(onExit = {
                    finishAffinity()
                    android.os.Process.killProcess(android.os.Process.myPid())
                })
            }
        }
    }
}

package dev.mangahost.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import dev.mangahost.app.core.RepoStore
import dev.mangahost.app.core.Repositories
import dev.mangahost.app.core.UpdateCenter
import dev.mangahost.app.ui.MangaHostTheme
import fan.provision.OobeUtils

/**
 * 单 Activity：
 *  - 未完成引导（`OobeUtils.isProvisioned == false`）→ 拉起 HyperCeiler 原版 provision
 *    （`:provision` 模块 1:1 搬运：Startup → Permission → Terms → Basic → Congratulation，
 *     含原版渐变 logo / 字标、AGSL 光晕、scale-up 转场）；
 *    引导完成后由 `CongratulationFragment` 以 CLEAR_TASK 拉起本 Activity，直接进主界面。
 *  - 已完成引导 → 主界面（MainScreen），带淡入 + 上移入场动画。
 *
 * 这与 Praxis `ProvisionGate` 同思路：provision 自己持有引导状态（`pref_oobe_state`），
 * 这里只读不写（`OobeUtils.isProvisioned`）。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // ★ 引导闸门：第一次开机走原版 provision 引导（不再用自写的 Compose 三屏）
        if (!OobeUtils.isProvisioned(applicationContext)) {
            startActivity(
                Intent().setClassName(
                    packageName,
                    "com.sevtinge.hyperceiler.provision.activity.DefaultActivity",
                ),
            )
            finish()
            return
        }

        // 更新中心 / 应用设置初始化（需要 BuildConfig 版本号）
        UpdateCenter.init(applicationContext, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)
        dev.mangahost.app.core.AppSettings.init(applicationContext)
        // 自动启动「上次选择的仓库」的服务。
        // 必须放在 AppSettings.init 之后：App.onCreate 里调它时 prefs 还没加载，
        // selectedRepoId 只能读到默认值（用的不是上次选的仓库）。
        runCatching { dev.mangahost.app.core.AutoStart.onAppLaunch(applicationContext) }
            .onFailure { dev.mangahost.app.core.AppLog.w("AutoStart", "自动启动失败：${it.message}") }

        setContent {
            MangaHostTheme {
                // 壳：AppScaffold（Praxis 同款渐变模糊顶栏）+ 三个 Tab + 悬浮液态玻璃底栏。
                // 屏幕边缘：enableEdgeToEdge 已开；顶栏/底栏各自吃 inset，
                // **不给内容层整体 padding**（Praxis 教训：顶部限位会把内容永久裁在顶栏下）。
                androidx.compose.material3.Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.surface,
                ) {
                    dev.mangahost.app.ui.MangahostShell()
                }
            }
        }
    }
}

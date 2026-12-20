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
import dev.mangahost.app.ui.MainScreen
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

        // 更新中心初始化（需要 BuildConfig 版本号）
        UpdateCenter.init(applicationContext, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)

        setContent {
            MangaHostTheme {
                // ★ 「引导到最后一页也是，预加载一下主页」：进主界面时后台跑更新检查 + 已拉取列表
                var mainPreloaded by remember { mutableStateOf(false) }
                LaunchedEffect(mainPreloaded) {
                    if (mainPreloaded) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { UpdateCenter.check() }
                            runCatching { Repositories.ALL.forEach { RepoStore.isFetched(applicationContext, it.id) } }
                        }
                    }
                }
                LaunchedEffect(Unit) { mainPreloaded = true }

                Surface(modifier = Modifier.fillMaxSize()) {
                    // 进入主界面：淡入 + 轻微上移
                    AnimatedContent(
                        targetState = true,
                        transitionSpec = {
                            val enter = fadeIn(tween(360)) + slideInVertically(tween(360)) { it / 24 }
                            val exit = fadeOut(tween(220))
                            enter togetherWith exit
                        },
                        label = "enter-main",
                    ) {
                        MainScreen(
                            modifier = Modifier.padding(
                                WindowInsets.systemBars.asPaddingValues()
                            )
                        )
                    }
                }
            }
        }
    }
}
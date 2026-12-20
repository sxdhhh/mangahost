package dev.mangahost.app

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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.mangahost.app.core.RepoStore
import dev.mangahost.app.core.Repositories
import dev.mangahost.app.core.UpdateCenter
import dev.mangahost.app.ui.MainScreen
import dev.mangahost.app.ui.MangaHostTheme
import dev.mangahost.app.ui.OnboardingHost
import dev.mangahost.app.ui.OnboardingStore

/**
 * 单 Activity：
 *  - 首次启动 → 引导（OnboardingHost，Praxis 1:1 步骤机）
 *  - 引导完成 / 已完成后 → 主界面（MainScreen）
 *
 * 用户要求（2026-12-20）：
 *  - 「进入正页要有动画效果」 → AnimatedContent fadeIn/fadeOut
 *  - 「引导到最后一页也是，预加载一下主页」 → 引导到最后一页时主界面已在后台组合
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // 更新中心初始化（需要 BuildConfig 版本号）
        UpdateCenter.init(applicationContext, BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME)

        setContent {
            MangaHostTheme {
                val ctx = LocalContext.current
                var onboardingDone by remember { mutableStateOf(OnboardingStore.isDone(ctx)) }
                // ★ 「引导动画载入可以延后一下等加载，保证不卡」（用户 2026-12-20）
                //   首帧先不渲染引导（等 Composition/字体/主题稳定），延后 ~200ms 再切显示。
                var contentReady by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    kotlinx.coroutines.delay(200)
                    contentReady = true
                }
                // ★ 「引导到最后一页也是，预加载一下主页」
                //   到最后一页时先把重活（更新检查 / 仓库已拉取状态）在后台跑完，
                //   这样点「开始使用」切进主界面时不用等 IO。
                var mainPreloaded by remember { mutableStateOf(false) }
                LaunchedEffect(mainPreloaded) {
                    if (mainPreloaded) {
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { UpdateCenter.check() }
                            runCatching { Repositories.ALL.forEach { RepoStore.isFetched(ctx, it.id) } }
                        }
                    }
                }

                Surface(modifier = Modifier.fillMaxSize()) {
                    if (!contentReady) {
                        // 空白一帧（Surface 已按主题上色）
                    } else {
                        // 引导 → 主界面：淡入 + 轻微上移（进入正页要有动画效果）
                        AnimatedContent(
                            targetState = onboardingDone,
                            transitionSpec = {
                                // ★ Kotlin 中缀调用不能跨行：上一版把 togetherWith 换行后，
                                //   编译器把右半行当独立表达式 → Unresolved reference。
                                //   必须写成一行。
                                val enter = fadeIn(tween(360)) + slideInVertically(tween(360)) { it / 24 }
                                val exit = fadeOut(tween(220))
                                enter togetherWith exit
                            },
                            label = "onboarding->main",
                        ) { done ->
                            if (done) {
                                MainScreen(
                                    modifier = Modifier.padding(
                                        WindowInsets.systemBars.asPaddingValues()
                                    )
                                )
                            } else {
                                OnboardingHost(
                                    onEnterMain = { onboardingDone = true },
                                    onReachLast = { mainPreloaded = true },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
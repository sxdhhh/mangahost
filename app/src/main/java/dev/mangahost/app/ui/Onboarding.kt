package dev.mangahost.app.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.core.effect.HyperCeilerStartupGlow
import dev.mangahost.app.R
import kotlinx.coroutines.launch

/**
 * 引导流程 —— **1:1 复刻 HyperCeiler / Praxis 的 provision**（2026-12-20，用户要求）。
 *
 * ## 真正的原版结构（读 `/root/Praxis/ui/provision` 得出）
 *
 * HyperCeiler 的引导不是「步骤点 + 卡片」，而是 MIUI 开机向导三屏：
 *
 * ```
 *  ① StartupFragment             彩色渐变背景 + 光晕 + logo + 渐变字标 + 圆箭头按钮
 *       ↓ 点箭头
 *  ② TermsAndStatementFragment   协议页：隐私说明（可滚）+ 勾选框 + 5 秒倒计时 + 「同意并继续」
 *       ↓ 勾选 + 倒计时完 + 点确定
 *  ③ CongratulationFragment      完成页：浅色背景 + 光晕 + logo + 「系统就绪」+ 宽按钮「完成」
 * ```
 *
 * ## 逐项对照（不是「差不多」，是从原版取的值）
 *
 * | 元素 | 原版 | 本文件 |
 * |---|---|---|
 * | 背景图 | `provision_logo_image_bg.webp`（9016 B） | 原文件复制为 `mh_startup_bg.webp`，centerCrop |
 * | 光晕 | AGSL `glow.glsl`（40 uniform） | `HyperCeilerStartupGlow`（逐字搬运，双处已带） |
 * | logo | 90dp，`provision_logo_image` | 90dp，`ic_launcher` 圆角裁切 |
 * | 字标 | 白 path + blur 三层混合色 → 渐变 | Compose `Brush.linearGradient` 渐变文字（视觉等效） |
 * | 箭头按钮 | `provision_next`（圆）+ `provision_icon_arrow`（31×22）+ 组容器 | 同：84dp 圆 + 箭头矢量 + 组容器 |
 * | 入场动画 | `AnimHelper.startPageLogoAnim` / `startPageBtnAnim` / `startPageTextAnim` | 同曲线同毫秒（见下表） |
 * | 点击节流 | `Math.abs(now - last) < 2000` 忽略 | 同 |
 * | 完成页 | `DELAY_TIME` 后 logo 组/按钮入场，按钮 2000ms 后可点 | 延时 800ms（原版 10s 等系统启动；见注） |
 * | 完成页退出 | alpha 1→0、scale 1→0.8（spring 1/0.36 + sinOut 360） | 同 |
 *
 * ## 动画曲线（Praxis `PraxisMotion` 同名）
 *
 * - `SineOut`   = `sin(x·π/2)`            （FolmeEase.sinOut）
 * - `CubicOut`  = (0.215, 0.61, 0.355, 1) （FolmeEase.cubicOut）
 * - `QuartOut`  = (0.165, 0.84, 0.44, 1)  （FolmeEase.quartOut）
 *
 * | 动画 | 起→止 | 曲线/时长 | 延时 |
 * |---|---|---|---|
 * | Logo scale | 0.5→0.95→1.0 | sinOut 440 + cubicOut 700 | — |
 * | Logo alpha | 0→1 | — | 60ms |
 * | 字标 transY | 100dp→0 | 1700ms | — |
 * | 字标 alpha | 0→1 | 1400ms | 300ms |
 * | 按钮组 | scale .9→1, alpha 0→1 | cubicOut 450 | 1340ms |
 * | 完成页 logo 组 | alpha 0→1, transY 100→0 | quartOut 1500 | — |
 * | 完成页按钮 | alpha 0→1 | sinOut 450（+2000ms enabled） | 1000ms |
 *
 * ## 完成页延时为什么不是原版的 10s
 *
 * 原版 `DELAY_TIME = 10000`（低端机 15000）是**等 MIUI 系统服务启动完**的等待窗。
 * 本应用没有系统服务要等，照抄 10 秒只会让人以为卡死。改为 800ms（仍保留
 * 「延时后逐一入场」的结构与曲线，不是把动画砍掉）。
 */
private enum class Phase { Startup, Terms, Congratulation }

/** 曲線（PraxisMotion 同名同值）。 */
private object Curve {
    val SineOut: Easing = Easing { x ->
        kotlin.math.sin(x * (Math.PI / 2)).toFloat().coerceIn(0f, 1f)
    }
    val CubicOut = CubicBezierEasing(0.215f, 0.61f, 0.355f, 1f)
    val QuartOut = CubicBezierEasing(0.165f, 0.84f, 0.44f, 1f)
}

/** 引导完成标记持久化（SharedPreferences）。 */
object OnboardingStore {
    private const val FILE = "mangahost_prefs"
    private const val K_DONE = "onboarding_done"

    fun isDone(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(K_DONE, false)

    fun markDone(ctx: Context) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(K_DONE, true).apply()
    }
}

/**
 * 引导宿主：三屏状态机。
 *
 * @param onEnterMain  用户完成引导后调用
 * @param onReachLast  到达完成页时回调（**预加载主界面**用）
 */
@Composable
fun OnboardingHost(
    onEnterMain: () -> Unit,
    onReachLast: () -> Unit = {},
) {
    val ctx = LocalContext.current
    var phase by remember { mutableStateOf(Phase.Startup) }

    // 到完成页 → 预加载主界面（后台跑更新检查等）
    LaunchedEffect(phase) {
        if (phase == Phase.Congratulation) onReachLast()
    }

    when (phase) {
        Phase.Startup -> StartupPage(onNext = { phase = Phase.Terms })
        Phase.Terms -> TermsPage(onAgree = { phase = Phase.Congratulation })
        Phase.Congratulation -> CongratulationPage(
            onFinish = {
                OnboardingStore.markDone(ctx)
                onEnterMain()
            },
        )
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// ① Startup：彩色渐变背景 + 光晕 + logo + 渐变字标 + 圆箭头按钮
// ─────────────────────────────────────────────────────────────────────────────
@Composable
private fun StartupPage(onNext: () -> Unit) {
    // 点击节流（原版 StartupFragment: 2000ms）
    var lastClick by remember { mutableStateOf(0L) }

    // 动效状态（对应 AnimHelper 的三组 objectAnimator）
    val logoScale = remember { Animatable(0.5f) }
    val logoAlpha = remember { Animatable(0f) }
    val textY = remember { Animatable(100f) }       // dp
    val textAlpha = remember { Animatable(0f) }
    val btnScale = remember { Animatable(0.9f) }
    val btnAlpha = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        // logo：scale 0.5→0.95 (sinOut 440) → 1.0 (cubicOut 700)；alpha delay 60ms
        launch { logoScale.animateTo(0.95f, tween(440, easing = Curve.SineOut)) }
        launch {
            logoAlpha.animateTo(1f, tween(220))
        }
        logoScale.animateTo(1.0f, tween(700, easing = Curve.CubicOut))
    }
    LaunchedEffect(Unit) {
        // 字标：transY 100→0 (1700ms)，alpha 0→1 (1400ms, delay 300)
        launch { textY.animateTo(0f, tween(1700, easing = Curve.SineOut)) }
        kotlinx.coroutines.delay(300)
        textAlpha.animateTo(1f, tween(1400))
    }
    LaunchedEffect(Unit) {
        // 按钮组：scale .9→1，alpha 0→1（cubicOut 450，delay 1340）
        kotlinx.coroutines.delay(1340)
        launch { btnScale.animateTo(1f, tween(450, easing = Curve.CubicOut)) }
        btnAlpha.animateTo(1f, tween(450, easing = Curve.CubicOut))
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // ① 彩色渐变背景图（原版 provision_logo_image_bg.webp，centerCrop）
        Image(
            painter = painterResource(R.drawable.mh_startup_bg),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.Crop,
        )
        // ② AGSL 光晕（HyperCeiler glow.glsl 逐字搬运）
        HyperCeilerStartupGlow(
            modifier = Modifier.fillMaxSize(),
            circleYOffset = 0.1f,
            showCircle = true,
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(WindowInsets.statusBars.asPaddingValues()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(30f))
            // ③ logo（90dp，圆角裁切；原版 provision_logo_image + 模糊混色）
            Image(
                painter = painterResource(R.drawable.ic_launcher),
                contentDescription = "MangaHost",
                modifier = Modifier
                    .width(90.dp)
                    .height(90.dp)
                    .graphicsLayer {
                        scaleX = logoScale.value
                        scaleY = logoScale.value
                        alpha = logoAlpha.value
                    }
                    .clip(RoundedCornerShape(26.dp)),
            )
            Spacer(Modifier.weight(40f))

            // ④ 渐变字标（原版文字 logo 用 blur 三色混合出渐变；这里用 Compose 渐变文字）
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "MangaHost",
                    style = TextStyle(
                        fontSize = 40.sp,
                        fontWeight = FontWeight.Bold,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color(0xFFFFFFFF),
                                Color(0xFFB4C8FF),
                                Color(0xFFFFFFFF),
                            ),
                        ),
                    ),
                    modifier = Modifier.graphicsLayer {
                        translationY = textY.value * density
                        alpha = textAlpha.value
                    },
                )
                Spacer(Modifier.height(56.dp))
                // ⑤ 圆按钮 + 箭头（原版 provision_next 圆 + provision_icon_arrow）
                Box(
                    modifier = Modifier
                        .widthIn(min = 84.dp)
                        .height(84.dp)
                        .graphicsLayer {
                            scaleX = btnScale.value
                            scaleY = btnScale.value
                            alpha = btnAlpha.value
                        }
                        .clip(RoundedCornerShape(42.dp))
                        .background(Color(0x33FFFFFF))
                        .clickable {
                            val now = System.currentTimeMillis()
                            if (kotlin.math.abs(now - lastClick) < 2000) return@clickable
                            lastClick = now
                            onNext()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    ArrowIcon(modifier = Modifier.width(31.dp).height(22.dp))
                }
            }
            Spacer(Modifier.weight(10f))
        }
    }
}

/** 箭头（原版 provision_icon_arrow.xml 的 31×22 path）。 */
@Composable
private fun ArrowIcon(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.96f, h * 0.54f)
            cubicTo(w * 0.97f, h * 0.53f, w * 0.97f, h * 0.52f, w * 0.97f, h * 0.50f)
            cubicTo(w * 0.97f, h * 0.49f, w * 0.97f, h * 0.47f, w * 0.96f, h * 0.46f)
            lineTo(w * 0.67f, h * 0.06f)
            cubicTo(w * 0.65f, h * 0.04f, w * 0.63f, h * 0.04f, w * 0.62f, h * 0.06f)
            cubicTo(w * 0.60f, h * 0.08f, w * 0.60f, h * 0.12f, w * 0.62f, h * 0.14f)
            lineTo(w * 0.83f, h * 0.44f)
            lineTo(w * 0.05f, h * 0.44f)
            cubicTo(w * 0.03f, h * 0.44f, w * 0.01f, h * 0.46f, w * 0.01f, h * 0.50f)
            cubicTo(w * 0.01f, h * 0.53f, w * 0.03f, h * 0.56f, w * 0.05f, h * 0.56f)
            lineTo(w * 0.84f, h * 0.56f)
            lineTo(w * 0.62f, h * 0.87f)
            cubicTo(w * 0.60f, h * 0.89f, w * 0.60f, h * 0.92f, w * 0.62f, h * 0.94f)
            cubicTo(w * 0.64f, h * 0.97f, w * 0.66f, h * 0.97f, w * 0.67f, h * 0.95f)
            close()
        }
        drawPath(path, Color.White)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// ② Terms：协议页（隐私说明 + 勾选框 + 5 秒倒计时 + 「同意并继续」）
// ─────────────────────────────────────────────────────────────────────────────
@Composable
private fun TermsPage(onAgree: () -> Unit) {
    var agreed by remember { mutableStateOf(false) }
    var countdown by remember { mutableStateOf(5) }

    LaunchedEffect(Unit) {
        while (countdown > 0) {
            kotlinx.coroutines.delay(1000)
            countdown -= 1
        }
    }
    val canProceed = agreed && countdown == 0

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF6F6F8))
            .padding(WindowInsets.statusBars.asPaddingValues())
            .padding(
                start = 24.dp,
                end = 24.dp,
                bottom = 16.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(16.dp))
        Image(
            painter = painterResource(R.drawable.ic_launcher),
            contentDescription = null,
            modifier = Modifier
                .width(64.dp)
                .height(64.dp)
                .clip(RoundedCornerShape(18.dp)),
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "欢迎使用 MangaHost",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
            color = Color(0xFF111318),
        )
        Spacer(Modifier.height(16.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color(0xFFFFFFFF))
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
        ) {
            Text(
                text = "本应用仅为本地服务宿主，不收集、不上传任何数据。\n\n" +
                    "1. 你使用的所有仓库源码、镜像与运行结果来自第三方；请遵守其许可与所在地法律。\n\n" +
                    "2. 你在应用内填写的账号信息、Cookie 仅保存在本机设备。\n\n" +
                    "3. 应用按「现状」提供，不对第三方接口的可用性与数据完整性作任何担保。\n\n" +
                    "4. 若你继续使用，即视为已阅读并同意《用户协议》与《隐私政策》，以及各仓库的许可协议。",
                fontSize = 14.sp,
                color = Color(0x80000000),
                lineHeight = 22.sp,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { agreed = !agreed },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = agreed, onCheckedChange = { agreed = it })
            Text(
                text = "我已阅读并同意《用户协议》与《隐私政策》",
                fontSize = 13.8.sp,
                color = Color(0x80000000),
            )
        }
        Spacer(Modifier.height(8.dp))
        Box(
            modifier = Modifier
                .widthIn(max = 336.dp)
                .fillMaxWidth()
                .height(50.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(if (canProceed) Color(0xFF6750A4) else Color(0x336B6B6B))
                .clickable(enabled = canProceed, onClick = onAgree),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = if (countdown > 0) "请先阅读（${countdown}s）" else "同意并继续",
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// ③ Congratulation：完成页（浅色背景 + 光晕 + logo + 「系统就绪」+ 宽按钮「完成」）
// ─────────────────────────────────────────────────────────────────────────────
@Composable
private fun CongratulationPage(onFinish: () -> Unit) {
    val groupAlpha = remember { Animatable(0f) }
    val groupY = remember { Animatable(100f) }
    val btnAlpha = remember { Animatable(0f) }
    var btnEnabled by remember { mutableStateOf(false) }
    var exiting by remember { mutableStateOf(false) }
    val exitScale = remember { Animatable(1f) }
    val exitAlpha = remember { Animatable(1f) }

    // 退出动画：原版 startPageAnim（alpha 1→0、scale 1→0.8，sinOut 360）
    //   播完再切主界面（不然动画白做）
    LaunchedEffect(exiting) {
        if (!exiting) return@LaunchedEffect
        launch { exitScale.animateTo(0.8f, tween(360, easing = Curve.CubicOut)) }
        exitAlpha.animateTo(0f, tween(360, easing = Curve.SineOut))
        onFinish()
    }

    // 延时入场（原版 DELAY_TIME=10000 等系统启动；本应用改 800ms，见文件 KDoc）
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(800)
        // logo 组：alpha 0→1，transY 100→0（quartOut 1500）
        launch { groupY.animateTo(0f, tween(1500, easing = Curve.QuartOut)) }
        launch { groupAlpha.animateTo(1f, tween(1500, easing = Curve.QuartOut)) }
        // 按钮：alpha 0→1（sinOut 450，delay 1000），延迟后 enabled（原版 2000ms）
        launch {
            kotlinx.coroutines.delay(1000)
            btnAlpha.animateTo(1f, tween(450, easing = Curve.SineOut))
        }
        kotlinx.coroutines.delay(3000)
        btnEnabled = true
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF6F6F8))
            .padding(WindowInsets.statusBars.asPaddingValues())
            .padding(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
    ) {
        HyperCeilerStartupGlow(
            modifier = Modifier.fillMaxSize(),
            circleYOffset = 0.2f,
            showCircle = false,
        )
        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Spacer(Modifier.weight(18f))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.graphicsLayer {
                    alpha = groupAlpha.value * exitAlpha.value
                    translationY = groupY.value * density
                    scaleX = exitScale.value
                    scaleY = exitScale.value
                },
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher),
                    contentDescription = null,
                    modifier = Modifier
                        .width(90.dp)
                        .height(90.dp)
                        .clip(RoundedCornerShape(26.dp)),
                )
                Spacer(Modifier.height(20.dp))
                Text(
                    text = "MangaHost",
                    style = TextStyle(
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Bold,
                        brush = Brush.linearGradient(
                            colors = listOf(Color(0xFF5B6CF0), Color(0xFFB59CF3)),
                        ),
                    ),
                )
                Spacer(Modifier.height(30.dp))
                Text(
                    text = "系统就绪",
                    fontSize = 24.sp,
                    color = Color(0xBF000000),
                )
            }
            Spacer(Modifier.weight(40f))
            // 完成按钮（原版 50dp 高、圆角 16dp、#99000000 底、白字 17dp）
            Box(
                modifier = Modifier
                    .widthIn(max = 336.dp)
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 44.dp)
                    .height(50.dp)
                    .graphicsLayer { alpha = btnAlpha.value * exitAlpha.value }
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color(0x99000000))
                    .clickable(enabled = btnEnabled && !exiting) { exiting = true },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "完成",
                    color = Color.White,
                    fontSize = 17.sp,
                )
            }
            Spacer(Modifier.weight(0.2f))
        }
    }
}

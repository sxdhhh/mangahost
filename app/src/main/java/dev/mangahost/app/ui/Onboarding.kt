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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.mangahost.app.R
import dev.mangahost.app.core.effect.HyperCeilerStartupGlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 引导流程 —— **1:1 复刻 HyperCeiler / Praxis 的 provision 三屏**（2026-12-20）。
 *
 * 全部数值取自 `/root/Praxis/ui/provision` 的原始代码（布局 XML + dimens + AnimHelper），
 * 不是估的：
 *
 * ```
 * ① StartupFragment   : provision_startup_layout.xml
 *    FrameLayout
 *     ├ RenderViewLayout  (glow.glsl，HyperCeilerStartupGlow 逐字搬运)
 *     ├ ImageView background_image  provision_logo_image_bg.webp  centerCrop
 *     └ LinearLayout 竖向
 *          ├ weight 30 的空间
 *          ├ ImageView logo_image            90dp × 90dp  (gravity center)
 *          ├ weight 40 的 RelativeLayout
 *          │    ├ logo_image_wrapper (top):  text_logo_image 320dp × 45.28dp, marginTop 20dp
 *          │    └ next_layout (bottom,centerH, padding 4.5dp):
 *          │         next 70dp 圆 + next_arrow 29×20dp  (居中)
 *          └ weight 20 的空间
 *
 * ② TermsAndStatementFragment  : provision_terms_and_statement_layout.xml + provision_detail_layout.xml
 *    白底；标题「协议与声明」32sp，paddingH 35dp / paddingBottom 30dp；
 *    正文 privacy 13.8sp #80000000 padding 12dp + 圆角背景；
 *    CheckBox「我已阅读并同意…」13.8sp marginTop 8.7dp；
 *    底部按钮「同意并继续」（勾选 + 5 秒倒计时后可点）
 *
 * ③ CongratulationFragment  : provision_congratulation_layout.xml
 *    surface low light 底 + RenderViewLayout(0.2f, -16777216)
 *     ├ weight 18
 *     ├ weight 40：logo 90dp → text_logo 320×45.28 (mt 20dp) → 状态字 24sp #BF000000 (mt 30dp)
 *     │             底部 next_container：marginBottom 44dp, paddingH 20dp,
 *     │             50dp 高 / maxWidth 336dp / 圆角 16dp / #99000000 / 白字 17dp
 *     └ weight 0.2
 * ```
 *
 * ## 动画（数值来自 AnimHelper.java 与 CongratulationFragment.java）
 *
 * | 元素 | 动画 | 曲线/时长 | 延时 |
 * |---|---|---|---|
 * | Startup logo | scale 0.5→0.95→1.0 | sinOut 440 → cubicOut 700 | — |
 * | Startup logo | alpha 0→1 | — | 60ms |
 * | Startup 字标组 | translationY(dp) 100→0 | 1700ms | — |
 * | Startup 字标组 | alpha 0→1 | 1400ms | 300ms |
 * | Startup 按钮组 | scale 0.9→1.0 + alpha 0→1 | cubicOut 450 | 1340ms |
 * | 完成页 logo 组 | alpha 0→1 & translationY 100→0 | quartOut 1500 | — |
 * | 完成页按钮 | alpha 0→1 | sinOut 450 | 1000ms |
 * | 完成页按钮 | enabled | — | 2000ms（原版 `postDelayed(2000)`） |
 * | 完成页退出 | alpha 1→0 & scale 1→0.8 | sinOut 360 | — |
 *
 * ## 与原始的一处有意差异
 *
 * 完成页原版 `DELAY_TIME = 10000`（低端机 15000）是等 MIUI 系统服务启动的等待窗；
 * 本应用没有系统服务要等，照抄 10 秒会被当成卡死。改为 **800ms**（仍然「延时后
 * 逐一入场」的结构与曲线不变）。
 *
 * ## 为什么动画代码要写成「单协程顺序 animateTo」
 *
 * 之前那一版用了 3 个 `LaunchedEffect(Unit)` 相互 `launch`，
 * `Animatable.animateTo` 是**互斥的**：同一 Animatable 上并发调用后到的会取消先到的
 * （`MutatorMutex`），于是 0.5→0.95 那一段被后面的 1.0 抢掉，
 * 表现就是「看着像没有动画」。现在每段都在同一个协程里顺序 `animateTo`。
 */
private enum class Phase { Startup, Terms, Congratulation }

/** 与 Praxis `PraxisMotion.Curves` 同值（FolmeEase 对应）。 */
private object Curve {
    /** `FolmeEase.sinOut`：sin(x·π/2)。 */
    val SineOut: Easing = Easing { x ->
        kotlin.math.sin(x * (Math.PI / 2)).toFloat().coerceIn(0f, 1f)
    }

    /** `FolmeEase.cubicOut`：(0.215, 0.61, 0.355, 1)。 */
    val CubicOut = CubicBezierEasing(0.215f, 0.61f, 0.355f, 1f)

    /** `FolmeEase.quartOut`：(0.165, 0.84, 0.44, 1)。 */
    val QuartOut = CubicBezierEasing(0.165f, 0.84f, 0.44f, 1f)
}

/** 完成标记（SharedPreferences）。 */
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
 * @param onEnterMain 完成引导后进入主界面
 * @param onReachLast 到完成页时回调（主界面预加载）
 */
@Composable
fun OnboardingHost(
    onEnterMain: () -> Unit,
    onReachLast: () -> Unit = {},
) {
    val ctx = LocalContext.current
    var phase by remember { mutableStateOf(Phase.Startup) }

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
// ① Startup
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun StartupPage(onNext: () -> Unit) {
    // 原版 `mNextClickListener` 的 2000ms 节流
    var lastClick by remember { mutableStateOf(0L) }

    // 三组 Animatable（初值即原版 setTo 的起始值）
    val logoScale = remember { Animatable(0.5f) }
    val logoAlpha = remember { Animatable(0f) }
    val textGroupY = remember { Animatable(100f) }   // dp
    val textAlpha = remember { Animatable(0f) }
    val btnScale = remember { Animatable(0.9f) }
    val btnAlpha = remember { Animatable(0f) }

    // 每段动画在**同一协程里顺序 animateTo**：Animatable.animateTo 互斥，
    // 并发调用会被后一次取消前一次（旧的「没动画」根因）。
    LaunchedEffect(Unit) {
        // logo：alpha 0→1（delay 60ms, 220ms）与 scale 0.5→0.95(sinOut 440)→1.0(cubicOut 700)
        launch {
            delay(60)
            logoAlpha.animateTo(1f, tween(durationMillis = 220))
        }
        logoScale.animateTo(0.95f, tween(durationMillis = 440, easing = Curve.SineOut))
        logoScale.animateTo(1.0f, tween(durationMillis = 700, easing = Curve.CubicOut))
    }
    LaunchedEffect(Unit) {
        // 字标组：translationY 100dp→0 (1700ms) 与 alpha 0→1 (1400ms, delay 300)
        launch {
            delay(300)
            textAlpha.animateTo(1f, tween(durationMillis = 1400))
        }
        textGroupY.animateTo(0f, tween(durationMillis = 1700, easing = Curve.SineOut))
    }
    LaunchedEffect(Unit) {
        // 按钮组：cubicOut 450ms，delay 1340
        delay(1340)
        launch { btnAlpha.animateTo(1f, tween(durationMillis = 450, easing = Curve.CubicOut)) }
        btnScale.animateTo(1f, tween(durationMillis = 450, easing = Curve.CubicOut))
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.White)) {
        // ① 彩色渐变背景（原版 provision_logo_image_bg.webp，centerCrop）
        Image(
            painter = painterResource(R.drawable.mh_startup_bg),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        // ② AGSL 光晕（glow.glsl 逐字搬运；原版 RenderViewLayout）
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
            // 原版：weight 30 的空间
            Spacer(Modifier.weight(30f))

            // ③ logo 90dp（原版 logo_image，gravity center）
            Image(
                painter = painterResource(R.drawable.ic_launcher),
                contentDescription = "MangaHost",
                modifier = Modifier
                    .size(90.dp)
                    .graphicsLayer {
                        scaleX = logoScale.value
                        scaleY = logoScale.value
                        alpha = logoAlpha.value
                    }
                    .clip(RoundedCornerShape(22.dp)),
            )

            // 原版：weight 40 的区（字标 top + 按钮 bottom）
            Column(
                modifier = Modifier
                    .weight(40f)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(20.dp))   // 原版 text_logo marginTop 20dp
                // ④ 渐变字标：原版 320dp × 45.28dp
                Text(
                    text = "MangaHost",
                    style = TextStyle(
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Bold,
                        brush = Brush.linearGradient(
                            colors = listOf(
                                Color(0xFFFFFFFF),
                                Color(0xFFB7C7FF),
                                Color(0xFFFFFFFF),
                            ),
                        ),
                    ),
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .widthIn(max = 320.dp)
                        .height(45.28.dp)
                        .graphicsLayer {
                            translationY = textGroupY.value * density
                            alpha = textAlpha.value
                        },
                )
                Spacer(Modifier.weight(1f))
                // ⑤ 圆按钮 70dp + 箭头 29×20（原版 next + next_arrow，next_layout padding 4.5dp）
                Box(
                    modifier = Modifier
                        .padding(4.5.dp)
                        .size(70.dp)
                        .graphicsLayer {
                            scaleX = btnScale.value
                            scaleY = btnScale.value
                            alpha = btnAlpha.value
                        }
                        .clip(RoundedCornerShape(35.dp))
                        .background(Color(0x99000000))
                        .clickable {
                            val now = System.currentTimeMillis()
                            if (kotlin.math.abs(now - lastClick) < 2000) return@clickable
                            lastClick = now
                            onNext()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    ArrowIcon(modifier = Modifier.width(29.dp).height(20.dp))
                }
            }

            // 原版：weight 20 的空间
            Spacer(Modifier.weight(20f))
        }
    }
}

/** 箭头 —— 原版 provision_icon_arrow.xml（31×22 viewport 的 path）。 */
@Composable
private fun ArrowIcon(modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = androidx.compose.ui.graphics.Path().apply {
            // 把 31x22 的原始 path 缩放填充到目标尺寸
            val sx = w / 31f
            val sy = h / 22f
            moveTo(29.7773f * sx, 11.9345f * sy)
            cubicTo(30.0173f * sx, 11.6945f * sy, 30.1371f * sx, 11.3798f * sy, 30.1366f * sx, 11.0651f * sy)
            cubicTo(30.1406f * sx, 10.746f * sy, 30.0209f * sx, 10.4256f * sy, 29.7774f * sx, 10.182f * sy)
            lineTo(20.9212f * sx, 1.3259f * sy)
            cubicTo(20.4421f * sx, 0.8468f * sy, 19.6652f * sx, 0.8468f * sy, 19.1861f * sx, 1.3259f * sy)
            cubicTo(18.707f * sx, 1.8051f * sy, 18.707f * sx, 2.5819f * sy, 19.1861f * sx, 3.0611f * sy)
            lineTo(25.7778f * sx, 9.6528f * sy)
            lineTo(1.6739f * sx, 9.6527f * sy)
            cubicTo(0.9532f * sx, 9.6527f * sy, 0.3689f * sx, 10.237f * sy, 0.3689f * sx, 10.9577f * sy)
            cubicTo(0.3689f * sx, 11.6785f * sy, 0.9532f * sx, 12.2627f * sy, 1.6739f * sx, 12.2627f * sy)
            lineTo(25.9788f * sx, 12.2627f * sy)
            lineTo(19.186f * sx, 19.0555f * sy)
            cubicTo(18.7069f * sx, 19.5346f * sy, 18.7069f * sx, 20.3115f * sy, 19.186f * sx, 20.7906f * sy)
            cubicTo(19.6652f * sx, 21.2698f * sy, 20.442f * sx, 21.2698f * sy, 20.9212f * sx, 20.7906f * sy)
            close()
        }
        drawPath(path, Color.White)
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// ② Terms（协议与声明）
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun TermsPage(onAgree: () -> Unit) {
    var agreed by remember { mutableStateOf(false) }
    var countdown by remember { mutableStateOf(5) }

    LaunchedEffect(Unit) {
        while (countdown > 0) {
            delay(1000)
            countdown -= 1
        }
    }
    val canProceed = agreed && countdown == 0

    // 原版页面：白底 + 标题 32sp(paddingH 35dp, paddingBottom 30dp) + 正文 + CheckBox + 底部按钮
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
            .padding(WindowInsets.statusBars.asPaddingValues()),
    ) {
        // 标题区（原版 provision_lyt_title_layout：32sp，paddingH 35dp，paddingBottom 30dp）
        Text(
            text = "协议与声明",
            fontSize = 32.sp,
            color = Color(0xFF000000),
            fontFamily = FontFamily.SansSerif,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 35.dp, end = 35.dp, top = 8.dp, bottom = 30.dp),
        )

        // 正文区（原版 provision_terms_and_statement_layout：NestedScrollView + privacy + checkbox）
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            // privacy 文本：13.8sp，颜色 #80000000，padding 12dp，圆角背景
            Text(
                text = "本应用为本地服务宿主，不收集、不上传你的任何数据。\n\n" +
                    "1. 你使用的所有仓库源码、镜像与运行结果来自第三方，请遵守其许可与所在地法律。\n\n" +
                    "2. 你在应用内填写的账号信息、Cookie 仅保存在本机设备。\n\n" +
                    "3. 应用按「现状」提供，不对第三方接口的可用性与数据完整性作任何担保。\n\n" +
                    "4. 若你继续使用，即视为已阅读并同意《用户协议》与《隐私政策》，以及各仓库的许可协议。",
                fontSize = 13.8.sp,
                color = Color(0x80000000),
                lineHeight = 20.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0x0D000000))
                    .padding(12.dp),
            )
            // CheckBox：13.8sp，marginTop 8.7dp，正文带倒计时
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.7.dp, start = 6.5.dp)
                    .clickable { agreed = !agreed },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = agreed,
                    onCheckedChange = { agreed = it },
                    colors = CheckboxDefaults.colors(checkedColor = Color(0xFF3482FF)),
                )
                Text(
                    text = "我已阅读并同意用户协议与隐私政策" +
                        if (countdown > 0) "（${countdown}s）" else "",
                    fontSize = 13.8.sp,
                    color = Color(0x80000000),
                )
            }
        }

        // 底部按钮（原版底部确认按钮：高 50dp，圆角，居中，paddingH 20dp）
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = 20.dp, end = 20.dp,
                    top = 12.dp,
                    bottom = 16.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
                ),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 336.dp)
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (canProceed) Color(0xFF3482FF) else Color(0x33000000)
                    )
                    .clickable(enabled = canProceed, onClick = onAgree),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "同意并继续",
                    color = Color.White,
                    fontSize = 17.sp,
                )
            }
        }
    }
}

// ─────────────────────────────────────────────────────────────────────────────
// ③ Congratulation（完成页）
// ─────────────────────────────────────────────────────────────────────────────

@Composable
private fun CongratulationPage(onFinish: () -> Unit) {
    // 原版：startLogoAnim（alpha 0→1 + transY 100→0，quartOut 1500）
    val logoAlpha = remember { Animatable(0f) }
    val logoY = remember { Animatable(100f) }
    // 原版：startBtnAnim（alpha 0→1 sinOut 450 delay 1000；+2000ms enabled）
    val btnAlpha = remember { Animatable(0f) }
    var btnEnabled by remember { mutableStateOf(false) }
    // 退出：alpha 1→0 + scale 1→0.8（sinOut 360）
    var exiting by remember { mutableStateOf(false) }
    val exitAlpha = remember { Animatable(1f) }
    val exitScale = remember { Animatable(1f) }

    // 入场（原版 DELAY_TIME 10s 等系统服务；本应用 800ms，见文件头注释）
    LaunchedEffect(Unit) {
        delay(800)
        // logo 组：alpha 与 transY 同步 1500ms quartOut
        launch { logoAlpha.animateTo(1f, tween(durationMillis = 1500, easing = Curve.QuartOut)) }
        logoY.animateTo(0f, tween(durationMillis = 1500, easing = Curve.QuartOut))
        // 按钮：delay 1000 → alpha 0→1 (sinOut 450)；2000ms 后 enabled
        launch {
            delay(1000)
            btnAlpha.animateTo(1f, tween(durationMillis = 450, easing = Curve.SineOut))
        }
        delay(2000)
        btnEnabled = true
    }

    // 退出动画：播完后再切主界面
    LaunchedEffect(exiting) {
        if (!exiting) return@LaunchedEffect
        launch { exitAlpha.animateTo(0f, tween(durationMillis = 360, easing = Curve.SineOut)) }
        exitScale.animateTo(0.8f, tween(durationMillis = 360, easing = Curve.SineOut))
        onFinish()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFF7F8FA))
            .padding(WindowInsets.statusBars.asPaddingValues()),
    ) {
        // 原版 RenderViewLayout(0.2f, -16777216) → 光晕
        HyperCeilerStartupGlow(
            modifier = Modifier.fillMaxSize(),
            circleYOffset = 0.2f,
            showCircle = false,
        )

        Column(
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 原版：weight 18 的空间
            Spacer(Modifier.weight(18f))

            // 原版：weight 40 的区（logo 组 + 底部按钮容器）
            Column(
                modifier = Modifier
                    .weight(40f)
                    .fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // logo 90dp
                    Image(
                        painter = painterResource(R.drawable.ic_launcher),
                        contentDescription = null,
                        modifier = Modifier
                            .size(90.dp)
                            .graphicsLayer {
                                alpha = logoAlpha.value * exitAlpha.value
                                translationY = logoY.value * density
                                scaleX = exitScale.value
                                scaleY = exitScale.value
                            }
                            .clip(RoundedCornerShape(22.dp)),
                    )
                    Spacer(Modifier.height(20.dp))   // 原版 marginTop 20dp
                    // 字标 320dp × 45.28dp
                    Text(
                        text = "MangaHost",
                        style = TextStyle(
                            fontSize = 40.sp,
                            fontWeight = FontWeight.Bold,
                            brush = Brush.linearGradient(
                                colors = listOf(Color(0xFF5B6CF0), Color(0xFFB59CF3)),
                            ),
                        ),
                        textAlign = TextAlign.Center,
                        modifier = Modifier
                            .widthIn(max = 320.dp)
                            .height(45.28.dp)
                            .graphicsLayer {
                                alpha = logoAlpha.value * exitAlpha.value
                                translationY = logoY.value * density
                                scaleX = exitScale.value
                                scaleY = exitScale.value
                            },
                    )
                    Spacer(Modifier.height(30.dp))   // 原版 marginTop 30dp
                    // 状态文案：24sp，#BF000000
                    Text(
                        text = "系统就绪",
                        fontSize = 24.sp,
                        color = Color(0xBF000000),
                        modifier = Modifier.graphicsLayer {
                            alpha = logoAlpha.value * exitAlpha.value
                        },
                    )
                }

                Spacer(Modifier.weight(1f))

                // 底部按钮（原版 next_container: marginBottom 44dp, paddingH 20dp,
                // 按钮 50dp 高 / maxWidth 336dp / 圆角 16dp / #99000000 / 白字 17dp）
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 0.dp)
                        .padding(bottom = 44.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .widthIn(max = 336.dp)
                            .fillMaxWidth()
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
                }
            }

            // 原版：weight 0.2
            Spacer(Modifier.weight(0.2f))
        }
    }
}
package dev.mangahost.app.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 引导流程 —— **1:1 照 Praxis 的步骤机实现**（2026-12-20，用户要求）。
 *
 * 结构完全对齐 Praxis `feature/settings/.../onboarding/`：
 *  - [OnboardingStep]：枚举步骤 + `isBlocking`（流程层唯一的「拦不拦」判据）
 *  - [OnboardingDraft]：引导期间的中间态（内存）+ `canAdvance`
 *  - [OnboardingHost]：持有 draft、持久化完成标记、收尾
 *  - [OnboardingScreen]：进度点 + AnimatedContent 左右滑转场 + 固定操作条
 *  - [rememberDirection]：`remember(step)` 推导前进/后退方向（不在 transitionSpec 里算）
 *
 * 内容按用户要求精简为**只有协议确认**：
 *   Welcome → Terms（勾选协议）→ Done（开始使用）
 * 不引入模型/授权步骤。
 *
 * 动效参数取自 Praxis `PraxisMotion`：
 *  - 步骤转场 280ms（slide ±full + fade）
 *  - 操作条按钮 240ms 常规过渡
 */
enum class OnboardingStep(val title: String, val isBlocking: Boolean) {
    Welcome("欢迎", false),
    Terms("协议", true),
    Done("开始", false);

    val isFirst: Boolean get() = ordinal == 0
    val isLast: Boolean get() = ordinal == entries.lastIndex

    companion object {
        val count: Int get() = entries.size
        fun next(current: OnboardingStep): OnboardingStep? = entries.getOrNull(current.ordinal + 1)
        fun previous(current: OnboardingStep): OnboardingStep? = entries.getOrNull(current.ordinal - 1)
    }
}

/** 引导期间的中间态（只在内存；完成时写一条完成标记）。 */
data class OnboardingDraft(
    val agreedToTerms: Boolean = false,
    val step: OnboardingStep = OnboardingStep.Welcome,
) {
    /** 当前步骤能否前进 —— 界面只读这个值。 */
    val canAdvance: Boolean
        get() = when (step) {
            OnboardingStep.Terms -> agreedToTerms
            else -> !step.isBlocking
        }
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
 * 引导宿主：持有 draft，结束写标记并回调。
 * @param onEnterMain 用户完成引导（或跳过）后调用
 * @param onReachLast 到达最后一步时回调 —— **预加载主界面**用（用户要求）
 */
@Composable
fun OnboardingHost(
    onEnterMain: () -> Unit,
    onReachLast: () -> Unit = {},
) {
    val ctx = LocalContext.current
    var draft by remember { mutableStateOf(OnboardingDraft()) }

    // ★ 不能用裸 if 在组合期回调（会重复触发/写状态）：改 LaunchedEffect，
    //   key = step.ordinal，到最后一页只触发一次。
    LaunchedEffect(draft.step) {
        if (draft.step.isLast) onReachLast()
    }

    BackHandler(enabled = !draft.step.isFirst) {
        OnboardingStep.previous(draft.step)?.let { draft = draft.copy(step = it) }
    }

    OnboardingScreen(
        draft = draft,
        onDraftChange = { draft = it },
        onFinish = {
            OnboardingStore.markDone(ctx)
            onEnterMain()
        },
        onSkipAll = {
            OnboardingStore.markDone(ctx)
            onEnterMain()
        },
        stepContent = { step -> OnboardingStepContent(step, draft, { draft = it }) },
    )
}

@Composable
private fun OnboardingScreen(
    draft: OnboardingDraft,
    onDraftChange: (OnboardingDraft) -> Unit,
    onFinish: () -> Unit,
    onSkipAll: () -> Unit,
    stepContent: @Composable (OnboardingStep) -> Unit,
) {
    val step = draft.step
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MiuixTheme.colorScheme.background)
            .padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()),
    ) {
        OnboardingHeader(step = step, onSkipAll = if (step.isFirst) onSkipAll else null)
        val direction = rememberDirection(step)
        AnimatedContent(
            targetState = step,
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            transitionSpec = {
                val enter = slideInHorizontally(
                    animationSpec = tween(280),
                    initialOffsetX = { full -> if (direction > 0) full else -full },
                ) + fadeIn(animationSpec = tween(280))
                val exit = slideOutHorizontally(
                    animationSpec = tween(280),
                    targetOffsetX = { full -> if (direction > 0) -full else full },
                ) + fadeOut(animationSpec = tween(200))
                enter togetherWith exit
            },
            label = "onboarding-step",
        ) { current -> stepContent(current) }

        OnboardingActionBar(
            draft = draft,
            onBack = { OnboardingStep.previous(step)?.let { onDraftChange(draft.copy(step = it)) } },
            onNext = {
                if (step.isLast) onFinish()
                else OnboardingStep.next(step)?.let { onDraftChange(draft.copy(step = it)) }
            },
        )
    }
}

/** Praxis 同款方向推导：上一次 step 放 remember key，避免组合期写 state 时乱序。 */
@Composable
private fun rememberDirection(step: OnboardingStep): Int {
    var previous by remember { mutableStateOf(step) }
    var direction by remember { mutableStateOf(1) }
    if (previous != step) {
        direction = if (step.ordinal > previous.ordinal) 1 else -1
        previous = step
    }
    return direction
}

@Composable
private fun OnboardingHeader(step: OnboardingStep, onSkipAll: (() -> Unit)?) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OnboardingStep.entries.forEach { entry ->
                    ProgressDot(
                        state = when {
                            entry.ordinal < step.ordinal -> DotState.Done
                            entry.ordinal == step.ordinal -> DotState.Current
                            else -> DotState.Pending
                        },
                    )
                    if (!entry.isLast) Spacer(Modifier.width(6.dp))
                }
            }
            MiuixText(
                text = step.title,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                color = MiuixTheme.colorScheme.onBackground,
                modifier = Modifier.padding(top = 14.dp),
            )
            MiuixText(
                text = "第 ${step.ordinal + 1} 步，共 ${OnboardingStep.count} 步",
                fontSize = 12.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        if (onSkipAll != null) {
            TextButton(text = "跳过", onClick = onSkipAll)
        }
    }
}

private enum class DotState { Done, Current, Pending }

@Composable
private fun ProgressDot(state: DotState) {
    val color = when (state) {
        DotState.Done -> MiuixTheme.colorScheme.primary
        DotState.Current -> MiuixTheme.colorScheme.primary
        DotState.Pending -> MiuixTheme.colorScheme.onSurfaceVariantSummary
    }
    val alpha = when (state) {
        DotState.Done -> 0.45f
        DotState.Current -> 1f
        DotState.Pending -> 0.22f
    }
    Box(
        modifier = Modifier
            .height(6.dp)
            .width(if (state == DotState.Current) 18.dp else 6.dp)
            .background(color = color.copy(alpha = alpha), shape = CircleShape),
    )
}

@Composable
private fun OnboardingActionBar(
    draft: OnboardingDraft,
    onBack: () -> Unit,
    onNext: () -> Unit,
) {
    val step = draft.step
    val canAdvance = draft.canAdvance
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(
                start = 24.dp,
                end = 24.dp,
                top = 12.dp,
                bottom = 12.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
            ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (!step.isFirst) {
                TextButton(text = "上一步", onClick = onBack, modifier = Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            Button(
                onClick = onNext,
                enabled = canAdvance,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(),
            ) {
                MiuixText(text = if (step.isLast) "开始使用" else "下一步")
            }
        }
    }
}

@Composable
private fun OnboardingStepContent(
    step: OnboardingStep,
    draft: OnboardingDraft,
    onDraftChange: (OnboardingDraft) -> Unit,
) {
    when (step) {
        OnboardingStep.Welcome -> WelcomeStep()
        OnboardingStep.Terms -> TermsStep(
            agreed = draft.agreedToTerms,
            onAgreeChange = { onDraftChange(draft.copy(agreedToTerms = it)) },
        )
        OnboardingStep.Done -> DoneStep()
    }
}

@Composable
private fun WelcomeStep() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 8.dp),
    ) {
        MiuixText(
            text = "漫画宿主",
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.onBackground,
        )
        MiuixText(
            text = "内置 Node / Python 运行时，一键启动 bandcomic 的各源服务，并可由 Cloudflare 隧道公网访问。",
            fontSize = 15.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

@Composable
private fun TermsStep(agreed: Boolean, onAgreeChange: (Boolean) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
    ) {
        MiuixText(
            text = "开始之前，请确认协议",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(16.dp))
        Card(modifier = Modifier.fillMaxWidth(), colors = CardDefaults.defaultColors()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(280.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            ) {
                MiuixText(
                    text = "本应用仅为本地服务宿主，不收集、不上传你的任何数据。\n\n" +
                        "1. 你使用的所有仓库源码、镜像与运行结果均来自第三方；请你自行遵守其许可与所在地法律。\n\n" +
                        "2. 你在应用内填写的账号信息、Cookie 仅保存在本机。\n\n" +
                        "3. 应用按「现状」提供，不对第三方接口的可用性与数据完整性作任何担保。\n\n" +
                        "4. 若你继续使用，即视为已阅读并同意上述内容以及各仓库的许可协议。",
                    fontSize = 13.sp,
                    color = MiuixTheme.colorScheme.onSurfaceContainerVariant,
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onAgreeChange(!agreed) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(checked = agreed, onCheckedChange = { onAgreeChange(it) })
            MiuixText(
                text = "我已阅读并同意《用户协议》与《隐私政策》",
                fontSize = 14.sp,
                color = MiuixTheme.colorScheme.onBackground,
            )
        }
    }
}

@Composable
private fun DoneStep() {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Spacer(Modifier.height(40.dp))
        MiuixText(
            text = "一切就绪",
            fontSize = 26.sp,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.onBackground,
        )
        Spacer(Modifier.height(10.dp))
        MiuixText(
            text = "点击「开始使用」进入主界面",
            fontSize = 14.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
}
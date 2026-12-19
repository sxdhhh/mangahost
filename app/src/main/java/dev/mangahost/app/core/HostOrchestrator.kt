package dev.mangahost.app.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 宿主总编排：一键起服务 = 解压工作区 → 起 Node → 等就绪 → 起 Cloudflare 隧道。
 *
 * 状态机与 cn.apixiaoyuan.app 的 PkHostOrchestrator 同风格（sealed State + Compose 可观察）。
 */
object HostOrchestrator {
    private const val TAG = "Host"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    sealed interface State {
        data object Idle : State
        data object Starting : State
        data class Ready(
            val port: Int,
            val localUrl: String,
            val publicUrl: String?,
        ) : State
        data class Failed(val message: String) : State
    }

    var state: State by mutableStateOf(State.Idle)
        private set

    /** 官方源 vs 镜像源。 */
    enum class SourceMode(val label: String, val enabled: String) {
        OFFICIAL("官方源", OFFICIAL_SOURCES),
        MIRROR("镜像源", MIRROR_SOURCES),
    }

    /** 一键起服务。 */
    fun startOneClick(ctx: Context, mode: SourceMode) {
        if (state is State.Starting) return
        state = State.Starting
        AppLog.i(TAG, "开始一键起服务（${mode.label}）")
        scope.launch {
            try {
                // 1) 解压工作区
                if (!Workspace.ensureReady(ctx)) {
                    state = State.Failed("工作区解压失败")
                    return@launch
                }
                val ws = Workspace.dir(ctx)

                // 2) 起 Node（带 ENABLED_SOURCES）
                AppLog.i(TAG, "启动内置 Node…")
                if (!NodeRuntime.start(ctx, ws, mapOf("ENABLED_SOURCES" to mode.enabled))) {
                    state = State.Failed("内置 Node 启动失败")
                    return@launch
                }

                // 3) 等就绪
                AppLog.i(TAG, "等待服务就绪…")
                if (!NodeRuntime.awaitReady()) {
                    state = State.Failed("服务未就绪（超时）")
                    return@launch
                }
                val localUrl = "http://127.0.0.1:${NodeRuntime.port}"
                AppLog.i(TAG, "本机服务就绪：$localUrl")

                // 4) 起 Cloudflare 隧道
                var publicUrl: String? = null
                if (TunnelManager.available(ctx)) {
                    AppLog.i(TAG, "启动 Cloudflare 隧道…")
                    publicUrl = TunnelManager.start(ctx, NodeRuntime.port)
                } else {
                    AppLog.w(TAG, "cloudflared 不可用，跳过隧道（只能本机访问）")
                }

                state = State.Ready(NodeRuntime.port, localUrl, publicUrl)
                AppLog.i(TAG, "一键起服务完成，公网：${publicUrl ?: "无"}")
            } catch (t: Throwable) {
                AppLog.e(TAG, "起服务异常：${t.message}", t)
                state = State.Failed(t.message ?: "未知错误")
            }
        }
    }

    /** 停止。 */
    fun stop() {
        scope.launch {
            TunnelManager.stop()
            NodeRuntime.stop()
            state = State.Idle
        }
    }

    private const val OFFICIAL_SOURCES =
        "copy_manga,manga_dex,nhentai,picacg,ehentai,jm"
    private const val MIRROR_SOURCES =
        "copy_manga,manga_dex,nhentai,picacg,ehentai,jm,comick,hcomic,jcomic"
}
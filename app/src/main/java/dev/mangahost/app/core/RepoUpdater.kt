package dev.mangahost.app.core

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 全源自动更新：启动时检查全部 8 个 bandcomic 仓库与用户自部署源。
 *
 * 只做比较与后台拉取，不改变 HostOrchestrator 的当前运行源。
 */
object RepoUpdater {
    private const val TAG = "RepoStore"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** 每个仓库的检查状态（null = 未检查）。 */
    var states: Map<String, Boolean?> by mutableStateOf(emptyMap())
        private set
    var checking: Boolean by mutableStateOf(false)
        private set
    var lastCheckAt: Long by mutableStateOf(0L)
        private set
    var lastError: String? by mutableStateOf(null)
        private set

    /** 启动时自动检查：有更新就后台拉取。 */
    fun autoCheck(ctx: Context) {
        val app = ctx.applicationContext
        if (job?.isActive == true) return
        job = scope.launch {
            runCatching { checkAndUpdate(app) }
                .onFailure { AppLog.w(TAG, "全源自动检查异常：${it.message}") }
        }
    }

    /** 手动触发（源列表页）。 */
    fun checkNow(ctx: Context, onDone: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        if (job?.isActive == true) return
        job = scope.launch {
            runCatching { checkAndUpdate(app) }
                .onFailure { AppLog.w(TAG, "全源检查异常：${it.message}") }
            onDone?.invoke()
        }
    }

    private suspend fun checkAndUpdate(ctx: Context) {
        checking = true
        try { checkAll(ctx) } finally { checking = false }
    }

    private suspend fun checkAll(ctx: Context) {
        lastError = null
        val mirror = AppSettings.sourceMode.mirror
        val all = Repositories.ALL.map { it.id }
        val out = HashMap<String, Boolean?>()
        for (id in all) {
            val remote = RepoFetcher.remoteSha(id, mirror)
            val local = if (RepoStore.isFetched(ctx, id)) RepoStore.localSha(ctx, id) else null
            if (remote == null) {
                out[id] = if (local == null) null else false
                continue
            }
            if (local == remote) {
                out[id] = false
                continue
            }
            out[id] = true
            AppLog.i(TAG, "发现上游更新，自动拉取：$id（${local?.take(7) ?: "未拉取"} → ${remote.take(7)}）")
            val ok = RepoFetcher.ensureWithUpdateCheck(ctx, id, mirror) != null
            out[id] = if (ok) false else null
            if (ok) AppLog.i(TAG, "自动更新完成：$id @${remote.take(7)}")
            else AppLog.w(TAG, "自动拉取失败，回滚旧副本：$id")
        }
        states = out
        lastCheckAt = System.currentTimeMillis()
        val n = out.count { it.value == true }
        AppLog.i(TAG, "全源检查完成：${out.size} 个仓库，${n} 个有更新")
    }
}

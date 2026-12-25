package dev.mangahost.app.core

import android.content.Context

/**
 * 启动时自动起「上次选择的仓库」的服务。
 *
 * 用户要求：「打开软件自动启动上一次选择的仓库自动启服务」。
 */
object AutoStart {
    private const val TAG = "AutoStart"

    fun onAppLaunch(ctx: Context) {
        val app = ctx.applicationContext
        val provisioned = runCatching {
            fan.provision.OobeUtils.isProvisioned(app)
        }.getOrDefault(false)
        if (!provisioned) {
            AppLog.i(TAG, "未完成引导，跳过自动启动")
            return
        }
        val st = HostOrchestrator.state
        if (st is HostOrchestrator.State.Ready ||
            st is HostOrchestrator.State.Starting ||
            st is HostOrchestrator.State.Fetching
        ) {
            AppLog.i(TAG, "服务已在运行/启动中，跳过自动启动")
            return
        }
        val repoId = AppSettings.selectedRepoId
        val info = RepoCatalog.byId(repoId)
        if (info == null) {
            AppLog.w(TAG, "上次选择的仓库不在清单里：$repoId")
            return
        }
        if (!info.enabled) {
            AppLog.i(TAG, "上次选择的仓库已禁用：$repoId")
            return
        }
        AppLog.i(TAG, "自动启动上次选择的仓库：$repoId（${info.title}）")
        HostOrchestrator.startOneClick(app, repoId, AppSettings.sourceMode)
    }
}

package dev.mangahost.app.core

import android.content.Context
import java.io.File

/**
 * 仓库本地状态：是否已拉取 + 拉取标记文件。
 *
 * 用户要求：「做好管理，和检测是否已经拉取，拉取了的话就不重复拉了，
 *            就直接启动服务了，选哪个仓库就启动那个」
 *
 * 每个仓库独立目录：`filesDir/repos/<repoId>/`
 * 拉取成功后写 `filesDir/repos/<repoId>/.fetched`（内含时间戳），
 * 下次检测到标记就直接用，不再联网拉取。
 */
object RepoStore {
    private const val TAG = "RepoStore"
    private const val MARKER = ".fetched"

    /** 仓库目录。 */
    fun repoDir(ctx: Context, repoId: String): File =
        File(File(ctx.filesDir, "repos"), repoId)

    /** 是否已拉取（有标记文件 + 目录非空）。 */
    fun isFetched(ctx: Context, repoId: String): Boolean {
        val dir = repoDir(ctx, repoId)
        return File(dir, MARKER).exists() && dir.listFiles()?.any { it.name != MARKER } == true
    }

    /** 标记已拉取（可附带上游 commit sha，用于启动服务时判断上游是否有更新）。
     *
     * 文件格式：`<时间戳毫秒>` 换行 `<sha>`；旧标记只有时间戳，[localSha] 返回 null。
     */
    fun markFetched(ctx: Context, repoId: String, sha: String? = null) {
        val dir = repoDir(ctx, repoId)
        dir.mkdirs()
        val nl = System.lineSeparator()
        val text = if (sha.isNullOrBlank()) System.currentTimeMillis().toString()
        else System.currentTimeMillis().toString() + nl + sha
        File(dir, MARKER).writeText(text)
        AppLog.i(TAG, "已标记拉取：$repoId" + (sha?.let { " @${it.take(7)}" } ?: ""))
    }

    /** 本地记录的上游 commit sha（旧标记 / 未拉取 → null）。 */
    fun localSha(ctx: Context, repoId: String): String? {
        val f = File(repoDir(ctx, repoId), MARKER)
        if (!f.exists()) return null
        return runCatching {
            f.readText().lines().getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull()
    }

    /** 只更新 sha（不改变拉取状态）。 */
    fun updateSha(ctx: Context, repoId: String, sha: String?) {
        if (!isFetched(ctx, repoId)) return
        markFetched(ctx, repoId, sha)
    }

    /** 删除仓库本地副本。 */
    fun remove(ctx: Context, repoId: String) {
        runCatching { repoDir(ctx, repoId).deleteRecursively() }
        AppLog.i(TAG, "已删除本地仓库：$repoId")
    }

    /** 已拉取的仓库列表。 */
    fun fetchedRepos(ctx: Context): List<String> =
        RepoCatalog.repos.map { it.id }.filter { isFetched(ctx, it) }
}
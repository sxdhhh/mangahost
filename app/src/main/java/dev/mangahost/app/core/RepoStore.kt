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

    /** 标记已拉取。 */
    fun markFetched(ctx: Context, repoId: String) {
        val dir = repoDir(ctx, repoId)
        dir.mkdirs()
        File(dir, MARKER).writeText(System.currentTimeMillis().toString())
        AppLog.i(TAG, "已标记拉取：$repoId")
    }

    /** 删除仓库本地副本。 */
    fun remove(ctx: Context, repoId: String) {
        runCatching { repoDir(ctx, repoId).deleteRecursively() }
        AppLog.i(TAG, "已删除本地仓库：$repoId")
    }

    /** 已拉取的仓库列表。 */
    fun fetchedRepos(ctx: Context): List<String> =
        Repositories.ALL.map { it.id }.filter { isFetched(ctx, it) }
}
package dev.mangahost.app.core

/**
 * bandcomic 作者的 8 个仓库注册表。
 *
 * 用户要求：「能拉的源不止限于一个仓库，作者的每个仓库应该都可以」
 *          「选哪个仓库就启动那个」
 *
 * 技术栈：
 *  - RESTful-venera-source   JavaScript（Node，Fastify）→ 内置 Node 可直接跑
 *  - 其余 7 个               Python（Flask，index.py）→ App 内置 Python 3.14 启动
 *
 * `runnable`：是否能在本 App 内置运行时里直接启动（现在全部为 true）。
 */
data class RepoInfo(
    val id: String,          // 仓库名（bandcomic 下）
    val title: String,       // 界面展示名
    val language: String,    // node / python
    val runnable: Boolean,   // 能否内置运行时启动
    val sourceKey: String?,  // 对应的 venera 源 key（venera-source 用它聚合）
    val desc: String,
    val branch: String = "main",  // 默认分支（mangadex 是 master，其余是 main）
)

object Repositories {
    /** 作者 8 个仓库（与 GitHub 上 bandcomic 组织一一对应）。 */
    val ALL: List<RepoInfo> = listOf(
        RepoInfo(
            id = "RESTful-venera-source",
            title = "venera-source（多源聚合）",
            language = "node",
            runnable = true,
            sourceKey = null,
            desc = "Venera 源转换器，多源聚合，可一次挂所有 JS 源",
        ),
        RepoInfo(
            id = "RESTful-jmcomic-api",
            title = "JMComic",
            language = "python",
            runnable = true,
            sourceKey = "jmcomic",
            desc = "JMComic API（Flask，内置 Python）",
        ),
        RepoInfo(
            id = "RESTful-mangadex-api",
            title = "MangaDex",
            language = "python",
            runnable = true,
            sourceKey = "mangadex",
            desc = "MangaDex API（Flask，内置 Python）",
            branch = "master",   // ★ 这个仓库的默认分支是 master（其余是 main）
        ),
        RepoInfo(
            id = "RESTful-copymanga-api",
            title = "拷贝漫画",
            language = "python",
            runnable = true,
            sourceKey = "copymanga",
            desc = "拷贝漫画 API（Flask，内置 Python）",
        ),
        RepoInfo(
            id = "RESTful-bilibili-manga-api",
            title = "哔哩哔哩漫画",
            language = "python",
            runnable = true,
            sourceKey = "bilibili",
            desc = "B 站漫画 API（Flask，内置 Python）",
        ),
        RepoInfo(
            id = "RESTful-kuaikan-manga-api",
            title = "快看漫画",
            language = "python",
            runnable = true,
            sourceKey = "kuaikan",
            desc = "快看漫画 API（Flask，内置 Python）",
        ),
        RepoInfo(
            id = "RESTful-QQComic-api",
            title = "腾讯动漫",
            language = "python",
            runnable = true,
            sourceKey = "qqcomic",
            desc = "腾讯动漫 API（Flask，内置 Python）",
        ),
        RepoInfo(
            id = "RESTful-ehentai-api",
            title = "E-Hentai",
            language = "python",
            runnable = true,
            sourceKey = "ehentai",
            desc = "E-Hentai API（Flask，内置 Python）",
        ),
    )

    /** 默认选中：能跑的那个（venera-source）。 */
    val DEFAULT: RepoInfo = ALL.first()

    fun byId(id: String): RepoInfo? = ALL.firstOrNull { it.id == id }
}
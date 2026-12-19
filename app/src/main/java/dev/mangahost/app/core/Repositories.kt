package dev.mangahost.app.core

/**
 * bandcomic 作者的 8 个仓库注册表。
 *
 * 用户要求：「能拉的源不止限于一个仓库，作者的每个仓库应该都可以」
 *          「选哪个仓库就启动那个」
 *
 * 技术栈：
 *  - RESTful-venera-source   JavaScript（Node，Fastify）→ 内置 Node 可直接跑
 *  - 其余 7 个               Python（Flask，index.py + requirements.txt）
 *                            → 内置没有 Python 运行时，只能「拉取存档」，不能跑
 *                            （界面标注「仅拉取」）
 *
 * `runnable`：是否能在本 App 内置 Node 里直接启动。
 */
data class RepoInfo(
    val id: String,          // 仓库名（bandcomic 下）
    val title: String,       // 界面展示名
    val language: String,    // node / python
    val runnable: Boolean,   // 能否内置运行时启动
    val sourceKey: String?,  // 对应的 venera 源 key（venera-source 用它聚合）
    val desc: String,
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
            runnable = false,
            sourceKey = "jmcomic",
            desc = "JMComic API（Flask，需 Python）",
        ),
        RepoInfo(
            id = "RESTful-mangadex-api",
            title = "MangaDex",
            language = "python",
            runnable = false,
            sourceKey = "mangadex",
            desc = "MangaDex API（Flask，需 Python）",
        ),
        RepoInfo(
            id = "RESTful-copymanga-api",
            title = "拷贝漫画",
            language = "python",
            runnable = false,
            sourceKey = "copymanga",
            desc = "拷贝漫画 API（Flask，需 Python）",
        ),
        RepoInfo(
            id = "RESTful-bilibili-manga-api",
            title = "哔哩哔哩漫画",
            language = "python",
            runnable = false,
            sourceKey = "bilibili",
            desc = "B 站漫画 API（Flask，需 Python）",
        ),
        RepoInfo(
            id = "RESTful-kuaikan-manga-api",
            title = "快看漫画",
            language = "python",
            runnable = false,
            sourceKey = "kuaikan",
            desc = "快看漫画 API（Flask，需 Python）",
        ),
        RepoInfo(
            id = "RESTful-QQComic-api",
            title = "腾讯动漫",
            language = "python",
            runnable = false,
            sourceKey = "qqcomic",
            desc = "腾讯动漫 API（Flask，需 Python）",
        ),
        RepoInfo(
            id = "RESTful-ehentai-api",
            title = "E-Hentai",
            language = "python",
            runnable = false,
            sourceKey = "ehentai",
            desc = "E-Hentai API（Flask，需 Python）",
        ),
    )

    /** 默认选中：能跑的那个（venera-source）。 */
    val DEFAULT: RepoInfo = ALL.first()

    fun byId(id: String): RepoInfo? = ALL.firstOrNull { it.id == id }
}
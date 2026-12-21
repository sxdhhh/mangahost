package dev.mangahost.app.ui

import kotlinx.serialization.Serializable
import top.yukonga.miuix.kmp.nav.core.NavKey

/**
 * 导航目的地（对齐 Praxis `PraxisRoute` 的写法：`@Serializable sealed interface : NavKey`）。
 *
 * `@Serializable` 是硬要求：[rememberNavBackStack] 用 kotlinx.serialization 把整栈
 * 编成字符串存 Bundle；`data object` 序列化后只是类型标识，不含字段。
 *
 * 根 = Tab 壳（主页/漫画/设置 三 Tab 的 Pager + 液态玻璃底栏），
 * `About` / `Appearance` 是压栈的子页（进入/返回都有 miuix NavDisplay 的转场动画，
 * 并自动接入系统预测性返回）。
 */
@Serializable
sealed interface MangaRoute : NavKey {
    /** 根：Tab 壳。 */
    @Serializable
    data object Root : MangaRoute

    /** 关于页（KernelSU-Style-UI-Kit AboutMiuix 复刻）。 */
    @Serializable
    data object About : MangaRoute

    /** 外观设置页（Praxis AppearanceScreen 复刻）。 */
    @Serializable
    data object Appearance : MangaRoute
    /** 连接 AstroBox / 安装自签 RPK。 */
    @Serializable
    data object AstroBox : MangaRoute
    /** 源列表页（设置 → 源列表）。 */
    @Serializable
    data object Sources : MangaRoute
    /** 日志页（设置 → 日志，结构对齐 Praxis LogScreen）。 */
    @Serializable
    data object Log : MangaRoute
    /** 漫画详情页（从搜索结果卡片推进）。 */
    @Serializable
    data class MangaDetail(
        val comicId: String,
        val sourceKey: String,
        val title: String,
        val coverUrl: String,
    ) : MangaRoute
    /** 阅读页（垂直拼图，无翻页）。 */
    @Serializable
    data class MangaReader(
        val comicId: String,
        val sourceKey: String,
        val chapter: Int,
        val title: String,
    ) : MangaRoute
    /** 上传到手表页。 */
    @Serializable
    data class Upload(val comicIds: List<String>) : MangaRoute
    /** 下载页（下载中 + 已下载）。 */
    @Serializable
    data object Downloads : MangaRoute
    /** 调试页（设备信息 / 闪退测试 / 开发操作）。 */
    @Serializable
    data object Debug : MangaRoute
}

/**
 * 栈操作封装（照 Praxis `Navigator`）：
 *
 *  - `push` 判**栈顶相同**即返回（挡连点：`NavDisplay` 对重复 contentKey 直接抛
 *    `IllegalArgumentException`；用「栈中已存在」会挡掉合法的 A→B→A）；
 *  - `pop` 100ms 防抖（真机连按返回会一下退两层）；
 *  - `pop` / `popNow` 栈深 <= 1 不弹（栈底交给系统返回键，弹空会让 NavDisplay 抛异常）。
 */
class MangaNavigator(val backStack: top.yukonga.miuix.kmp.nav.core.NavBackStack) {
    fun push(key: MangaRoute) {
        if (backStack.lastOrNull() == key) return
        backStack.add(key)
    }

    fun pop() {
        val now = System.currentTimeMillis()
        if (now - lastPopTime < POP_DEBOUNCE_MS) return
        if (backStack.size <= 1) return
        lastPopTime = now
        backStack.removeAt(backStack.lastIndex)
    }

    /** 程序语义上的退回（无防抖）。 */
    fun popNow() {
        if (backStack.size <= 1) return
        backStack.removeAt(backStack.lastIndex)
    }

    /** 回根。 */
    fun popToRoot() {
        while (backStack.size > 1) {
            backStack.removeAt(backStack.lastIndex)
        }
    }

    fun backStackSize(): Int = backStack.size
    fun current(): MangaRoute? = backStack.lastOrNull() as? MangaRoute

    private var lastPopTime = 0L
    private companion object {
        const val POP_DEBOUNCE_MS = 100L
    }
}

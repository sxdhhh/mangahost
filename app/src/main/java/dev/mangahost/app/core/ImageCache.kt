package dev.mangahost.app.core

import android.content.Context
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.crossfade
import okio.Path.Companion.toPath
import java.io.File

/**
 * 漫画图片加载（Coil 3）：
 *
 * - 单例 [ImageLoader]（通过 [SingletonImageLoader] 注册，`AsyncImage` 直接复用）
 * - 磁盘缓存 `cacheDir/image_cache`，**LRU 上限 1GB**（Coil 自己按 maxSizeBytes 淘汰）
 * - 内存缓存上限 `maxMemory/8`
 * - 清晰度档位由 [AppSettings.imageClarity] 决定（`size(width)`）
 * - [janitor]：开机 / 进设置页时检查，磁盘 > 1GB 就 `clear()`
 */
object ImageCache {
    private const val TAG = "ImageCache"
    const val DISK_MAX_BYTES: Long = 1024L * 1024L * 1024L
    private const val DIR_NAME = "image_cache"

    /** 磁盘缓存目录。 */
    fun cacheDir(ctx: Context): File = File(ctx.cacheDir, DIR_NAME)

    /** 安装单例（App.onCreate 调一次）。 */
    fun install(ctx: Context) {
        val app = ctx.applicationContext
        SingletonImageLoader.setSafe { c -> build(app) }
        janitor(app)
    }

    /** 构建 ImageLoader（测试也用得到）。 */
    fun build(ctx: Context): ImageLoader {
        val dir = cacheDir(ctx)
        dir.mkdirs()
        val maxMem = (Runtime.getRuntime().maxMemory() / 8).coerceAtLeast(16L * 1024L * 1024L)
        val client = okHttpClient()
        return ImageLoader.Builder(ctx)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { client }))
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(dir.absolutePath.toPath())
                    .maxSizeBytes(DISK_MAX_BYTES)
                    .build()
            }
            .memoryCache {
                MemoryCache.Builder()
                    .maxSizeBytes(maxMem)
                    .build()
            }
            .build()
    }

    /** 当前磁盘缓存占用（字节）。 */
    fun diskSize(ctx: Context): Long = runCatching {
        fun walk(f: File): Long {
            if (!f.exists()) return 0L
            if (f.isFile) return f.length()
            return (f.listFiles()?.sumOf { walk(it) } ?: 0L)
        }
        walk(cacheDir(ctx))
    }.getOrDefault(0L)

    /** 手动清空磁盘图片缓存（设置页 / 调试页用）。 */
    fun clearDisk(ctx: Context) {
        val app = ctx.applicationContext
        runCatching { SingletonImageLoader.get(app).diskCache?.clear() }
            .onFailure { AppLog.w(TAG, "清空磁盘缓存失败：${it.message}") }
        runCatching { cacheDir(app).deleteRecursively() }
        AppLog.i(TAG, "已清空图片磁盘缓存")
    }

    /** 清空内存缓存。 */
    fun clearMemory(ctx: Context) {
        runCatching { SingletonImageLoader.get(ctx.applicationContext).memoryCache?.clear() }
    }

    /**
     * 缓存卫兵：磁盘缓存超过 [DISK_MAX_BYTES] → `clear()`。
     * 开机（[install]）与进设置页时调。
     *
     * Coil 的 DiskCache 自带 LRU，但 journal 异常/外部写入可能超标；这里做兵底。
     * @return 是否触发了清理
     */
    fun janitor(ctx: Context): Boolean {
        val app = ctx.applicationContext
        val size = diskSize(app)
        if (size <= DISK_MAX_BYTES) return false
        AppLog.w(TAG, "图片缓存 ${size / (1024 * 1024)}MB 超过 1GB，自动清理")
        clearDisk(app)
        return true
    }

    /** 估算：按清晰度档位算请求的宽（px）。 */
    fun requestSizePx(clarity: AppSettings.ImageClarity): Int? = clarity.widthPx

    /** 构造一个 ImageRequest（统一 crossfade + 清晰度）。 */
    fun request(ctx: Context, model: Any): ImageRequest {
        val b = ImageRequest.Builder(ctx)
            .data(model)
            .crossfade(true)
        val w = AppSettings.imageClarity.widthPx
        if (w != null) b.size(w)
        return b.build()
    }

    /** 图片请求 OkHttp：loopback 直连（绕过系统代理 / mihomo 系统代理模式）。 */
    private fun okHttpClient(): okhttp3.OkHttpClient {
        val defaultSelector = java.net.ProxySelector.getDefault()
        val selector = object : java.net.ProxySelector() {
            override fun select(uri: java.net.URI): List<java.net.Proxy> {
                val host = uri.host ?: return defaultSelector?.select(uri) ?: emptyList()
                if (host == "127.0.0.1" || host == "localhost" || host == "::1") {
                    return listOf(java.net.Proxy.NO_PROXY)
                }
                return defaultSelector?.select(uri) ?: emptyList()
            }

            override fun connectFailed(uri: java.net.URI?, sa: java.net.SocketAddress?, ioe: java.io.IOException?) {
                defaultSelector?.connectFailed(uri, sa, ioe)
            }
        }
        return okhttp3.OkHttpClient.Builder()
            .proxySelector(selector)
            .connectTimeout(10, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }
}

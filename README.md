<div align="center">
# MangaHost — 漫画宿主

**内置 Node / Python 运行时的 bandcomic 漫画源宿主 · 一键起服务 + Cloudflare 隧道 · 腕上漫画同步**

[![Build APK](https://github.com/sxdhhh/mangahost/actions/workflows/build.yml/badge.svg)](https://github.com/sxdhhh/mangahost/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/sxdhhh/mangahost?display_name=tag)](https://github.com/sxdhhh/mangahost/releases)
[![Downloads](https://img.shields.io/github/downloads/sxdhhh/mangahost/total)](https://github.com/sxdhhh/mangahost/releases)
![Android 9+](https://img.shields.io/badge/Android-9%2B-3DDC84?logo=android&logoColor=white)
![arm64-v8a](https://img.shields.io/badge/ABI-arm64--v8a-red)
[![License](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![QQ 群](https://img.shields.io/badge/QQ群-977837130-12B7F5)](https://qm.qq.com/q/977837130)

> 💬 **QQ 交流群：`977837130`**（反馈问题 / 获取新版本 / 交流使用）
</div>

## 介绍
**MangaHost** 是一个 Android 端「漫画源宿主」应用：把 [bandcomic](https://github.com/bandcomic) 的 8 个 RESTful 源仓库**直接装在手机上跑**，并可与小米手环 / 手表的快应用「腕上漫画」（`moe.yzf.comic`）同步漫画源、书架与封面。

内置两套运行时，**不需要 Termux、不需要电脑**：
- **内置 Node**（`libnode.so`，Termux `GOOS=android` 构建）→ 运行 `RESTful-venera-source`（多源聚合器）
- **内置 Python 3.14**（`libpython3.14bin.so` + `pyroot.zip`）→ 运行其余 7 个 Flask 源

选一个仓库 → 点一次「一键起服务」→ 本机 `http://127.0.0.1:8780`（Node）/ `:8890`（Python）起服务，同时自动申请一条 **Cloudflare Quick Tunnel** 拿到公网 URL，可直接给阅读器或浏览器使用。

UI 以 [Miuix](https://github.com/compose-miuix-ui/miuix)（0.9.4-rc01）+ Monet 取色为主：渐变模糊顶栏（低版本自动降级为毛玻璃）、液态玻璃悬浮底栏、miuix 控件与 Kyant 液态玻璃开关、HyperCeiler/Praxis 风格引导。

## 版本体系（N 代号）
版本号自 **N1** 起改为「下一代第 N 版」代号体系：
- `versionName = N1 / N2 / N3 …`，下一个版本就是 **N2**、再下一个 **N3**，以此递增
- `versionCode = 10000 + n`（N1 = `10001`、N2 = `10002` …），保证 Android 包管理升级判定单调递增
- 唯一真相源是仓库根 `version.properties`（当前 `versionName=N2`、`versionCode=10002`）；Gradle 构建与 CI 发布（tag / release 名）都读它
- `UpdateCenter` 支持 N 系列比较：同代比数字，旧 `vN` 代（如 v59 / v61）一律视为低于 N 系列

## 仓库清单
| 仓库 | 名称 | 运行时 | 端口 |
|---|---|---|---|
| `RESTful-venera-source` | venera-source（多源聚合） | Node | 8780 |
| `RESTful-jmcomic-api` | JMComic | Python | 8890 |
| `RESTful-mangadex-api` | MangaDex | Python | 8890 |
| `RESTful-copymanga-api` | 拷贝漫画 | Python | 8890 |
| `RESTful-bilibili-manga-api` | 哔哩哔哩漫画 | Python | 8890 |
| `RESTful-kuaikan-manga-api` | 快看漫画 | Python | 8890 |
| `RESTful-QQComic-api` | 腾讯动漫 | Python | 8890 |
| `RESTful-ehentai-api` | E-Hentai | Python | 8890 |

> 服务端口固定（Node 8780 / Python 8890），更换源时通过本机转发器（8790）重定向，**隧道和公网 URL 不重建**。

## 功能

### 四个 Tab
底栏悬浮液态玻璃（56→64dp，tab 最小宽 88dp），Tab 依次为 **主页 / 漫画 / 同步 / 设置**，采用 `HorizontalPager` 平移动画 + miuix `NavDisplay` 子页转场（含预测性返回）。

- **主页**：启动选项（上游仓库自绘可勾选列表 / 源下拉）、一键起服务 / 停止服务、状态（本机地址 / 本机 IP / 隧道 URL）、日志框（双引擎丝滑滚动）；整页可上下滑动
- **漫画**：漫画搜索与阅读（详见下方「漫画搜索与阅读」）：无源引导 / 搜索框 + 历史 / 瀑布流结果 / 详情 / 垂直拼图阅读 / 下载 / 上传手表
- **同步**：腕上漫画（`moe.yzf.comic`）同步（见下）
- **设置**：外观 / 同步（连接 AstroBox）/ 日志 / 关于

### 仓库管理
- 8 个作者仓库全部可选，**选哪个启哪个**
- **已拉取检测** —— 拉过的仓库记住状态（`filesDir/repos/<repoId>/.fetched`），下次直接启动，不重复下载
- 拉取优先 **镜像源**（`ghproxy.net` / `gh-proxy.com`），失败自动回退官方源与分支（`main` / `master`）

### 运行时
- **内置 Node**：`libnode.so`（62 MB）+ `vhost.zip`（5 MB，含 `dist/server.js` + `node_modules`）
- **内置 Python 3.14**：`libpython3.14bin.so` + `pyroot.zip`（10.8 MB，含 stdlib、Pillow、requests、jmcomic 2.6.18、asgiref、py_mini_racer 兼容层）
- 版本戳（`versionCode_lastUpdateTime`）自动重解压：**升级 APK 后不会再用旧 stdlib / 旧依赖**
- 统一入口引导：`python -c` 显式执行 `backend.app.run(host=127.0.0.1, port=8890)`
- 就绪探针接受 200..499（Flask 无 `/` 路由返回 404 也算已监听）

### 腕上漫画同步（可穿戴）
与小米运动健康 SDK（xms-wearable）对接，向手表快应用「腕上漫画」下发配置并拉取书架：
- **握手**：`hs_ping` ↔ `hs_pong`（读取 `settings.preferBridge` 显示网桥状态）
- **源下发**：`source_config`（≤64 KiB）；`apiUrl` 为回环地址时自动改写为手机 LAN 地址，手表网桥打开时改走互联 `tag:fetch` 转发
- **书架拉取**：`request_data` → `app_data_*`（逐条 ACK）→ `cover_data_chunk` / `cover_done`（封面 `data:image/...;base64,` 解码渲染为 48dp 缩略图）
- **删除**：`delete_item` / `delete_status`（协议 v1，二次确认弹窗，`requestId` 轮询最多 20s）
- **分片**：`MAX_CHUNK = 24576`（避免 `sendMessage failed` 46KB 超限）；`fetch-chunk` 走 1.5s 看门狗 + go-back-N 重发（最多 6 轮）
- **分栏**：同步页两段（设备书架 / 漫画源配置；「本地漫画」栏已移除，上传统一走漫画页的上传页）；设备书架分「已缓存漫画 / 已安装源」并带切换动画
- **手机与手表必须同包名且同签名**：本应用 `applicationId = moe.yzf.comic`（namespace 仍为 `dev.mangahost.app`），APK 与手表 RPK 使用同一把自签证书（SHA-1 `30:B5:E9:B2:26:12:6E:72:E6:B2:87:08:62:46:93:D0:78:1D:81:32`）

### AstroBox 本地 API（设置 → 连接 AstroBox）
- 地址默认 `http://127.0.0.1:10721`（不填就用默认，可改）
- **配对**：ed25519 `pairing-requests` → 在 AstroBox 里允许 → `challenges` → 签名 → `sessions` 拿 Bearer Token
- **设备 / 安装**：`/v2/devices` 读设备 → 选 RPK 或**从 Release 拉取最新 RPK** → `/v2/uploads` 上传 → `/v2/queue/install` → `/v2/queue/{id}/start` → 轮询进度
- 从 GitHub Release 拉取 `moe.yzf.comic.rpk` 时**镜像优先 + SHA-256 校验**

### 自签 RPK 的 CI 构建（与 APK 同证书）
- GitHub Actions 的 `rpk` job checkout 上游 `sf-yuzifu/bandcomic`（tag `v2.4`，`fetch-depth: 0` 防止 versionCode 变成 2）
- 从仓库中的 `keystore/mangahost.jks` 导出 `sign/release/{private,certificate}.pem` → `yarn run release` → 产物改名 `moe.yzf.comic.rpk` + `.sha256`
- 发 release 时与 `app-release.apk` 一起作为 release asset 上传（实测 v59 的 RPK：`versionCode 423`，内嵌证书与自签证书逐字节一致）

### 漫画搜索与阅读（N2）
- **无源引导**：`HostOrchestrator.state` 未就绪时居中卡片「还没有运行中的漫画源」+「去主页启动」；源就绪时 `snapshotFlow` 自动进搜索态
- **搜索态**：居中「漫画搜索」+ miuix TextField（ImeAction.Search）+ 源切换控件（单源不可点；多源 `WindowDialog` 按钮列表）+ 搜索历史 chips（点击直搜 / 长按确认删除 / 过长展开收起）
- **结果态**：顶部 sticky 搜索栏（返回 / 输入框 / 源名）+ 2 列瀑布流（封面 3:4、标题 ≤2 行）+ 触底加载更多；搜索框用 `SharedTransitionLayout` + `sharedBounds("search-box")` 真共享移位（320ms，返回反向）；搜索栏聚焦压暗 0→0.35 + 高度 44→56dp
- **详情页**：AppScaffold 顶栏 + 封面共享元素（`cover-<id>`）+ tags FlowRow + ID/页数/章节；三按钮 继续阅读 / 下载（状态 AnimatedContent）/ 上传手表；章节行尾单话下载；章节名懒取
- **阅读页**：AppScaffold 渐变模糊顶栏（内容从玻璃下穿过）、左 Back、右 Send 图标 → 上传；`LazyColumn` 无间隙垂直拼图；本地已下载优先，否则 Coil `AsyncImage`；`aspectRatio` 预估 + 解码回填真实比例；加载中 shimmer、失败 `Refresh` 重试；可见 ±2 预取（`memoryCachePolicy(DISABLED)` 只落盘）
- **下载**：`MangaDownloader` 队列（2 本并发 / 每章 3 页并发 / 单页重试 3 次指数退避 / `.tmp` → rename / 断点续传）；文件落 `filesDir/comics/<sourceKey>/<comicId>/{cover.jpg, chapters/<n>/001.jpg…}`；重启 `resumePending`；下载页（进度 + 暂停/继续 + 已下载 2 列瀑布流 + 长按多选 删除 / 批量上传手表 / 取消多选）
- **图片缓存**：Coil 3.7 单例，磁盘 `cacheDir/image_cache` LRU 上限 **1GB**（超限 `janitor` 自动清），内存 `maxMemory/8`；设置页「漫画图片缓存」分组：清理图片缓存（显示当前大小）+ 图片清晰度（原图 / 高清1280 / 中720 / 省流480）
### 上传到手表（不改 bandcomic · `import_comic_*` 原版协议）
- 依次：`import_comic_header`（single：`files`；multi：`chapters[].name="<num>　<名>"` + `files`）→ `import_header_ack`（5s × 3 重发）
- `import_comic_chunk`（16KB 原始字节/片 base64；逐片停等 `import_chunk_ack(file,index)`，1.5s × 4 轮）
- `import_comic_done` → `import_comic_result`（success / savedPages / error）；`WatchSync.extraMessageHandler` 转交回执；日志写 `AppLog` 分类 `post`
- 上传页：连接状态 / 源（可切换）/ 将上传清单 /「先下发源配置再上传」LiquidSwitchRow（默认开）/ 进度 / 开始-取消 / 上传日志
### 崩溃守卫与调试页
- `App` 装 `Thread.setDefaultUncaughtExceptionHandler`：`CrashStore.save`（`filesDir/crash/last_crash.txt` + 归档最近 3 份）→ 立即 `CrashGuardActivity`（`NEW_TASK|CLEAR_TASK`）→ sleep 200ms → 交回系统；**正常启动不再显示崩溃页**
- 崩溃守卫页：AppScaffold + 摘要 / 等宽横滚堆栈 / AppLog 尾部 / 复制日志 / 保存到本地（Downloads）/ 清空并退出
- 调试页（设置 → 调试）：设备与版本卡 + 复制诊断信息 / 闪退测试（OOM、主线程 NPE、后台线程异常、IllegalStateException、StackOverflow、System.exit，均二次确认）/ 开发操作（清空日志、清空图片缓存、清空下载记录、清空搜索历史、写假崩溃、打开崩溃守卫页、导出日志到 Downloads）/ 调试开关（LiquidSwitchRow）
### 界面与交互
- **顶栏**：所有页面用 `AppScaffold` 渐变模糊顶栏（miuix-blur `progressiveTextureBlur`），低版本自动降级毛玻璃
- **底栏**：Kyant / InstallerX 移植的 `FloatingBottomBar` 液态玻璃，可拖拽切换带阻尼动画
- **引导**：HyperCeiler/Praxis provision 三屏（彩色渐变背景 + AGSL 光晕 + logo + 渐变字标 → 协议页 5 秒倒计时 + 勾选 → 完成页）
- **日志框丝滑滚动**：揭示引擎（backlog^1.25）+ 弹簧跟随引擎（k=130, c=24, m=1），背压 0.55–1.0
- **日志单条淡入**：新日志 alpha 0→1 + 上移 8dp（320ms），旧行不重播；一键导出到剪贴板
- **日志页**（设置 → 日志，对齐 Praxis `LogScreen`）：分类下拉（`server` / `同步` / `astrabox` / `appcall`）、级别色块卡片、长消息折叠展开动画、自动跟随滚动、滚顶/滚底 FAB、清空二次确认
- **动画**：所有交互（Tab 切换、二级分段、子页转场、日志淡入、删除确认）有始有终

### 更新与公告
- **每次启动自动检查** GitHub Release 与公告（**镜像源优先**，失败回退官方）
- 有新版本 → miuix `WindowDialog` 显示**更新内容**（Release body），按钮：打开浏览器下载 / 直接下载（可展开选源）/ 取消
- 直接下载：进度条 + 百分比 → 下载完调系统安装器（FileProvider）
- **签名不一致先提示卸载旧版**：下载完成后比对已装 APK 与待装 APK 的签名（SHA-256 证书摘要）；不一致时提示「请先卸载旧版再安装」并提供「去卸载旧版」跳转到系统应用详情页
- 公告弹窗：「不再提醒」/「我知道了！」—— 公告未更新不再提醒，公告更新了会重新弹
- 关于页显示版本（N 代号）等信息

## 下载
前往 [Releases](https://github.com/sxdhhh/mangahost/releases) 获取最新 `app-release.apk`（R8 优化）。Release 同时附 `moe.yzf.comic.rpk`（手表快应用自签包）与 `.sha256`。

## 当前支持
| 项目 | 支持范围 |
|---|---|
| Android | 9.0+（minSdk 28）/ target 37 |
| 架构 | arm64-v8a |
| 语言 | Kotlin + Jetpack Compose |
| UI | Miuix 0.9.4-rc01（Elements + Monet 取色）+ 少量 Material 3 波浪进度条 |
| 包名 | `moe.yzf.comic`（与手表快应用「腕上漫画」同名） |
| 签名 | 自签证书（APK 与 RPK 同证书） |
| Node | libnode.so（Termux GOOS=android 构建） |
| Python | 3.14.10（Termux 构建，内置 stdlib / pip 包） |
| 隧道 | Cloudflare Quick Tunnel（`trycloudflare.com`） |
| 打包 | R8 minify + shrinkResources，仅发布 release |

## 安装与使用
1. 从 [Releases](https://github.com/sxdhhh/mangahost/releases) 下载并安装 `app-release.apk`。
2. 首次启动进入引导：协议页勾选「我已阅读并同意」并等 5 秒倒计时结束 →「同意并继续」→ 完成页「完成」。
3. 主界面选仓库 → 选官方源 / 镜像源 → 点「一键起服务」。
4. 等待日志出现 `本机服务就绪` 与 `公网就绪：https://xxx.trycloudflare.com`，即可把该 URL 填入阅读器或浏览器。
5. 更换仓库时直接选另一个再点「一键起服务」；隧道复用，不重新申请。
6. 同步：在「同步」Tab 或设置 → 连接 AstroBox，按提示完成配对 / 拉取 RPK 并安装到手表。
7. 日志：设置 → 日志，按分类（server / 同步 / astrabox / appcall）查看。

## 排查
**某个 Python 源起不来（exitCode=0 后退出）**
这些仓库的 `index.py` 只 `from backend import app`，`app.run()` 写在 `backend.py` 的 `if __name__ == "__main__"` 里（被 import 时不执行）。本应用统一用 `python -c` 引导 `backend.app.run(...)`，不依赖仓库入口。若仍失败，看日志里 `PythonRuntime` 的 traceback。

**ModuleNotFoundError（缺 Python 包）**
`pyroot.zip` 里已打包 stdlib、Pillow、requests、jmcomic 2.6.18、beautifulsoup4、cachetools、zhconv、redis、gunicorn、asgiref 与 `py_mini_racer` 兼容层（走 `libnode.so` 执行 JS）。升级 APK 后 `PythonRuntime.ensureRoot()` 会按 `versionCode_lastUpdateTime` 重新解压。

**公网 URL 拿不到 / `429`**
Cloudflare 匿名 Quick Tunnel 按 IP 限流，触发后自动退避重试（20s→40s→80s）。也可直接用「本机 IP:端口」在局域网访问。已建立的隧道在换源时不会重建。

**仓库拉取失败**
优先镜像 `ghproxy.net` / `gh-proxy.com`，失败回退 `codeload.github.com`（自动尝试 `main` / `master`）。确认网络与镜像可用性。

**手表报 `Couldn't connect to server` / `duplicate fetch header` / 发送失败**
- `Couldn't connect to server`：`apiUrl` 在手表上指向 127.0.0.1（手表自己）。在腕上漫画里打开「网桥」，或保证手机与手表在同一局域网（应用会把回环地址改写为手机 LAN 地址）。
- `duplicate fetch header`：消息监听被重复注册（`bindListener` 用同步护栏 `registeredNodeId` 修复）。
- `sendMessage failed（46KB 左右）`：分片过大，`MAX_CHUNK` 已从 32768 降到 24576，并带 1.5s 看门狗重发。

**界面卡顿 / 日志不滚动**
日志区由独立 `LogPane` + 双引擎（揭示 + 弹簧跟随）驱动，600ms 轮询；若持续卡顿，导出日志并附上设备型号反馈。

**更新时提示卸载旧版**
下载的新 APK 与当前安装版本签名不一致时，系统安装器会报「应用未安装」。更新弹窗会先比对签名并提示先卸载旧版再装（卸载会清除 App 数据）。

## 技术说明
- **工程**：单 Activity + Jetpack Compose；核心逻辑在 `app/src/main/java/dev/mangahost/app/core/`，UI 在 `ui/`
- **版本**：`version.properties`（`versionName=N2`、`versionCode=10002`）→ `app/build.gradle.kts`；CI 读同一文件；`UpdateCenter` 支持 N 系列 / 旧 vN 兼容比较
- **运行时**：`NodeRuntime`（`libnode.so` + `vhost.zip`）、`PythonRuntime`（`libpython3.14bin.so` + `pyroot.zip`，`-c` 引导 `backend.app.run`）
- **隧道**：`TunnelManager`（`libcloudflared.so`，generation 令牌可取消 + 指数退避重试）+ `LocalForwarder`（固定监听 8790，换源只 retarget）
- **同步**：`WearableBridge`（xms-wearable 1.4 封装，含包名/签名不匹配诊断）+ `WatchSync`（握手、源下发、书架、封面、删除、fetch 桥接）
- **AstroBox**：`AstroBoxApi`（ed25519 配对 + 本地 API v2）+ `AstroBoxPage`
- **日志**：`AppLog`（内存环形 2000 条 + 写入文件 + `server/同步/astrabox/appcall` 分类）+ `LogPage`（对齐 Praxis LogScreen）
- **更新**：`UpdateCenter`（GitHub Releases / `announcement.json`，镜像优先，SharedPreferences 缓存；APK / RPK 下载与 SHA-256 校验）
- **漫画/上传/崩溃**：`MangaRepository`（/config、search、detail、chapterImages）、`MangaSourceLoader`、`MangaStore`、`DownloadStore`、`MangaDownloader`、`ImageCache`（Coil 3）、`WatchUploader`、`CrashStore`、`CrashGuardActivity`、`DebugPage`
- **动效**：`AutoFollowScroll`（双引擎）、`AppearancePage` / `SyncScreen` / `SyncBookShelf`（AnimatedContent 切换）、`Onboarding`（AGSL 光晕 + HyperCeiler 风格）
- **构建**：GitHub Actions（JDK 21、R8、`assembleRelease`），`rpk` job 用仓库 keystore 导出签名并构建 bandcomic RPK；发版由 workflow_dispatch 勾选 `publish_release` 生成 Release（含 APK + RPK + sha256），tag 用 `version.properties` 的 `versionName`

## 许可
本项目采用 [MIT License](LICENSE)。

---
本项目与 bandcomic、各源仓库作者**无关**，仅用于学习交流。

## 鸣谢
- [bandcomic](https://github.com/bandcomic) —— 全部 8 个 RESTful 源仓库
- HyperCeiler —— 引导页 Startup/Terms/Congratulation 三屏、`glow.glsl` 光晕 shader 与 AGSL 渲染方案
- [Miuix](https://github.com/compose-miuix-ui/miuix) —— UI 组件与 Monet 取色
- InstallerX / Kyant AndroidLiquidGlass —— 悬浮液态玻璃底栏
- dsh-smooth-stream —— 双引擎丝滑滚动原理（揭示引擎 + 弹簧跟随引擎）

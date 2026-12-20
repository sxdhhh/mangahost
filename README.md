<div align="center">

# MangaHost — 漫画宿主

**内置 Node / Python 运行时的 bandcomic 漫画源宿主 · 一键起服务 + Cloudflare 隧道**

[![Build APK](https://github.com/sxdhhh/mangahost/actions/workflows/build.yml/badge.svg)](https://github.com/sxdhhh/mangahost/actions/workflows/build.yml)
[![Release](https://img.shields.io/github/v/release/sxdhhh/mangahost?display_name=tag)](https://github.com/sxdhhh/mangahost/releases)
[![Downloads](https://img.shields.io/github/downloads/sxdhhh/mangahost/total)](https://github.com/sxdhhh/mangahost/releases)
![Android 7+](https://img.shields.io/badge/Android-7%2B-3DDC84?logo=android&logoColor=white)
![arm64-v8a](https://img.shields.io/badge/ABI-arm64--v8a-red)
[![License](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)
[![QQ 群](https://img.shields.io/badge/QQ群-977837130-12B7F5)](https://qm.qq.com/q/977837130)

> 💬 **QQ 交流群：`977837130`**（反馈问题 / 获取新版本 / 交流使用）

</div>

## 介绍

**MangaHost** 是一个 Android 端「漫画源宿主」应用：把 [bandcomic](https://github.com/bandcomic) 的 8 个 RESTful 源仓库**直接装在手机上跑**。

内置两套运行时，**不需要 Termux、不需要电脑**：

- **内置 Node**（`libnode.so`，Termux `GOOS=android` 构建）→ 运行 `RESTful-venera-source`（多源聚合器）
- **内置 Python 3.14**（`libpython3.14bin.so` + `pyroot.zip`）→ 运行其余 7 个 Flask 源

选一个仓库 → 点一次「一键起服务」→ 本机 `http://127.0.0.1:8780`（Node）/ `:8890`（Python）起服务，同时自动申请一条 **Cloudflare Quick Tunnel** 拿到公网 URL，可直接给阅读器或浏览器使用。

UI 对齐 [Miuix](https://github.com/compose-miuix-ui/miuix)（Elements + Monet 取色）、Material 3 弹窗与 HyperCeiler 风格引导。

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

### 仓库管理
- 8 个作者仓库全部可选，**选哪个启哪个**
- **已拉取检测** —— 拉过的仓库记住状态（`filesDir/repos/<repoId>/.fetched`），下次直接启动，不重复下载
- 拉取优先 **镜像源**（`ghproxy.net` / `gh-proxy.com`），失败自动回退官方源与分支（`main` / `master`）

### 运行时
- **内置 Node**：`libnode.so`（62 MB）+ `vhost.zip`（5 MB，含 `dist/server.js` + `node_modules`）
- **内置 Python 3.14**：`libpython3.14bin.so` + `pyroot.zip`（10.8 MB，含 stdlib、Pillow、requests、jmcomic 2.6.18、asgiref、py_mini_racer 兼容层）
- 版本戳（`versionCode_lastUpdateTime`）自动重解压：**升级 APK 后不会再用旧 stdlib / 旧依赖**
- 统一入口引导：`python -c` 显式执行 `backend.app.run(host=127.0.0.1, port=8890)`（仓库 `index.py` 不调 `app.run()` 也能起）
- 就绪探针接受 200..499（Flask 无 `/` 路由返回 404 也算已监听）

### 公网访问
- **Cloudflare Quick Tunnel**（`libcloudflared.so`，Termux `GOOS=android` 构建）
- 429 限流时**快速失败 + 指数退避重试**（20s → 40s → 80s，最多 3 次），不再干等 40s 超时
- 换源**不重建隧道**：隧道固定指向本机转发器 `127.0.0.1:8790`，只更新转发目标
- UI 显示：本机地址 / 本机 IP / 隧道 URL

### 界面与交互
- **引导**：1:1 复刻 HyperCeiler/Praxis provision 三屏 —— 彩色渐变背景 + AGSL 光晕 + logo + 渐变字标 + 箭头的 Startup 页 → 协议页（5 秒倒计时 + 勾选）→ 完成页
- **开场动画**：引导载入延后 200ms；进入主界面淡入 + 轻微上移；引导到最后一页预加载主界面数据
- **日志框丝滑滚动**（对齐 dsh-smooth-stream）：揭示引擎（backlog^1.25 推进）+ 弹簧跟随引擎（k=130, c=24, m=1）双引擎，0.55–1.0 倍背压耦合，单帧 dt ≤ 32ms
- **日志单条淡入**：新日志出现时 alpha 0→1 + 轻微上移（320ms），旧行不重播
- **导出日志**：一键复制全部日志到系统剪贴板
- 顶部避让状态栏；源选择有选中态反馈

### 更新与公告
- **每次启动自动检查** GitHub Release 与公告（**镜像源优先**，失败回退官方）
- 有新版本 → Material 3 弹窗显示**更新内容**（Release body）+ 三个按钮：**打开浏览器下载** / **直接下载**（可展开选官方源 / 镜像源）/ 取消
- 直接下载：**Material 3 波浪进度条**（`LinearWavyProgressIndicator`）+ 百分比 → 下载完自动调系统安装器（FileProvider）
- 公告弹窗：「不再提醒」/「我知道了！」—— **公告未更新不再提醒，公告更新了会重新弹**
- 右上角 **关于**：版本、作者 `sxd`、仓库、交流群 `977837130`

## 下载

前往 [Releases](https://github.com/sxdhhh/mangahost/releases) 获取最新 `app-release.apk`（R8 优化，约 75 MB）。

## 当前支持

| 项目 | 支持范围 |
|---|---|
| Android | 7.0+（minSdk 24）/ target 37 |
| 架构 | arm64-v8a |
| 语言 | Kotlin + Jetpack Compose |
| UI | Miuix 0.9.4-rc01（Elements + Monet 取色）+ Material 3 |
| Node | libnode.so（Termux GOOS=android 构建） |
| Python | 3.14.10（Termux 构建，内置 stdlib / pip 包） |
| 隧道 | Cloudflare Quick Tunnel（`trycloudflare.com`） |
| 打包 | R8 minify + shrinkResources，仅发布 release |

## 安装与使用

1. 从 [Releases](https://github.com/sxdhhh/mangahost/releases) 下载并安装 `app-release.apk`。
2. 首次启动进入引导：协议页勾选「我已阅读并同意」并等 5 秒倒计时结束 →「同意并继续」→ 完成页「完成」。
3. 主界面选仓库（可先点「已拉取」列查看状态）→ 选官方源 / 镜像源 → 点「一键起服务」。
4. 等待日志出现 `本机服务就绪` 与 `公网就绪：https://xxx.trycloudflare.com`，即可把该 URL 填入阅读器（Venera 等）或浏览器。
5. 更换仓库时直接选另一个再点「一键起服务」；隧道复用，不重新申请。
6. 点「停止服务」可停掉 Node / Python 与隧道。

## 排查

**某个 Python 源起不来（exitCode=0 后退出）**
这些仓库的 `index.py` 只 `from backend import app`，`app.run()` 写在 `backend.py` 的 `if __name__ == "__main__"` 里（被 import 时不执行）。本应用统一用 `python -c` 引导 `backend.app.run(...)`，不依赖仓库入口。若仍失败，看日志里 `PythonRuntime` 的 traceback。

**ModuleNotFoundError（缺 Python 包）**
`pyroot.zip` 里已打包 stdlib、Pillow、requests、jmcomic 2.6.18、beautifulsoup4、cachetools、zhconv、redis、gunicorn、asgiref 与 `py_mini_racer` 兼容层（走 `libnode.so` 执行 JS）。升级 APK 后 `PythonRuntime.ensureRoot()` 会按 `versionCode_lastUpdateTime` 重新解压。

**公网 URL 拿不到 / `429`**
Cloudflare 匿名 Quick Tunnel 按 IP 限流，触发后自动退避重试（20s→40s→80s）。也可直接用「本机 IP:端口」在局域网访问。已建立的隧道在换源时不会重建。

**仓库拉取失败**
优先镜像 `ghproxy.net` / `gh-proxy.com`，失败回退 `codeload.github.com`（自动尝试 `main` / `master`）。确认网络与镜像可用性。

**界面卡顿 / 日志不滚动**
日志区由独立 `LogPane` + 双引擎（揭示 + 弹簧跟随）驱动，600ms 轮询；若持续卡顿，导出日志并附上设备型号反馈。

## 技术说明

- **工程**：单 Activity + Jetpack Compose；核心逻辑在 `app/src/main/java/dev/mangahost/app/core/`，UI 在 `ui/`
- **运行时**：`NodeRuntime`（`libnode.so` + `vhost.zip`）、`PythonRuntime`（`libpython3.14bin.so` + `pyroot.zip`，`-c` 引导 `backend.app.run`）
- **隧道**：`TunnelManager`（`libcloudflared.so`，generation 令牌可取消 + 指数退避重试）+ `LocalForwarder`（固定监听 8790，换源只 retarget）
- **更新**：`UpdateCenter`（GitHub Releases / `announcement.json`，镜像优先，SharedPreferences 缓存）
- **动效**：`AutoFollowScroll`（双引擎）、`UpdateDialogs`（Material 3 波浪进度条）、`Onboarding`（AGSL 光晕 + HyperCeiler 风格 Startup/Terms/Congratulation）
- **构建**：GitHub Actions（JDK 21、R8、`assembleRelease`），`BUILD_NUMBER=${{ github.run_number }}` → `versionCode`；每次成功构建自动发布 `vN` release 并写入更新内容

## 许可

本项目采用 [MIT License](LICENSE)。

---

本项目与 bandcomic、各源仓库作者**无关**，仅用于学习交流。

## 鸣谢

- [bandcomic](https://github.com/bandcomic) —— 全部 8 个 RESTful 源仓库
- HyperCeiler —— 引导页 Startup/Terms/Congratulation 三屏、`glow.glsl` 光晕 shader 与 AGSL 渲染方案
- [Miuix](https://github.com/compose-miuix-ui/miuix) —— UI 组件与 Monet 取色
- Material 3（AndroidX）—— `AlertDialog` 与 `LinearWavyProgressIndicator`
- dsh-smooth-stream —— 双引擎丝滑滚动原理（揭示引擎 + 弹簧跟随引擎）
- [Termux](https://github.com/termux/termux-packages) —— Python 3.14 / Node / cloudflared 的 Android 构建来源
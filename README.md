# MangaHost — 漫画宿主

内置 Node 的漫画源聚合服务 Android 应用。

## 功能

- 仓库拉取：bandcomic/RESTful-venera-source（多源聚合器）
- 官方源 / 镜像源 切换
- 一键起服务（内置 Node 运行 venera-source-converter）
- Cloudflare 快速隧道（trycloudflare.com）
- 显示隧道 URL 与本机地址
- 日志框丝滑滚动（同「逆向系老叟」）

## 技术栈

| 项 | 值 |
|---|---|
| minSdk / target / compile | 24 / 37 / 37 |
| 语言 | Kotlin + Compose |
| UI | miuix 0.9.4-rc01 / material3 |
| Node | libnode.so（Termux GOOS=android 构建，jniLibs）|
| 隧道 | libcloudflared.so（Termux GOOS=android 构建）|
| 服务 | venera-source-converter（去 sharp，精简依赖）|
| 构建 | GitHub Actions + release |

## 产物

- `assets/vhost.zip`（4.9MB，含 dist + node_modules + sources）
- `jniLibs/arm64-v8a/libnode.so`（62MB）
- `jniLibs/arm64-v8a/libcloudflared.so`（29MB）

## 已完成节点

- 工程骨架、MainActivity、Application、主题
- NodeRuntime（libnode.so 启动 + 端口动态探测 + 就绪探测）
- TunnelManager（cloudflared Quick Tunnel）
- Workspace（解压 vhost.zip）
- RepoFetcher（仓库拉取 + 官方源列表）
- HostOrchestrator（状态机：解压→起Node→等就绪→起隧道）
- AutoFollowScrollLazy（弹簧跟随，与老叟同款）
- MainScreen（布局：仓库 / 源选择 / 一键起服务 / 日志框）
- 本地构建去 sharp 已验证可运行

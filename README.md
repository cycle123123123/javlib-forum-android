# javlib-forum-android

面向 Android 的 JAVLibrary 原生客户端，提供 **大众论坛**、**影片与演员目录**、**收藏/历史**、**私信**、**帐号与社交管理** 以及 **GitHub Releases 应用内自动更新**。

## 功能概览

- **论坛（`MainTab.FORUM`）**：版块切换、标题/坛友搜索、帖子详情、引用/隐藏块展开、发帖/回复/编辑/删帖、楼层图片全屏缩放与保存、作者筛选。
- **影片（`MainTab.CATALOG`）**：新话题、新发行、新加入、最想要、高评价（含金银铜名次徽章）、依分类（支持即时筛选）、演员排行（Top 20）、演员名鉴（A–Z 双列网格）、识别码搜索（完整番号直达详情 / 前缀浏览列表）；影片详情页含封面放大、识别码复制、导演/制作商/发行商/演员/分类跳转、**速览图画廊**（自动升级 DMM 高清图）、影评与评论（清理 BBCode 与可点击链接）及评论一键跳转。
- **收藏（`MainTab.SAVED`）**：本地帖子收藏、浏览历史与收藏更新检测。
- **私信（`MainTab.PM`）**：收件箱/发件箱隔离、私信详情、发送与回复、未读角标。
- **我的（`MainTab.ACCOUNT`）**：登录与 Cloudflare 会话同步、镜像域名与语言切换、深色模式、省流无图模式、关注/黑名单/签名档/评论记录、原生退出登录、GitHub Releases 检查更新与 Root 静默安装。

## 技术栈

| 类别 | 组件 / 版本 |
| :--- | :--- |
| 语言与 SDK | Kotlin、Java 17、`minSdk = 24`、`compileSdk / targetSdk = 35` |
| UI 框架 | Jetpack Compose BOM `2024.10.01`、Material 3、Material Icons Extended |
| 状态与生命周期 | AndroidX Lifecycle `2.8.7`、`ViewModel`、`StateFlow`、Coroutines `1.9.0` |
| 网络与解析 | 隐藏 Chromium `WebViewHttpEngine`（`window.fetch`）+ OkHttp `4.12.0` + Jsoup `1.18.3` |
| 图片加载 | Coil Compose `2.7.0` + Coil GIF `2.7.0` |
| 单元测试 | JUnit `4.13.2`、`org.json:json:20240303` |

## 本地运行与构建

在项目根目录（Windows PowerShell）执行：

```powershell
# 运行全部 JVM 单元测试
.\gradlew.bat testDebugUnitTest

# 构建 Debug APK（app/build/outputs/apk/debug/app-debug.apk）
.\gradlew.bat assembleDebug

# 构建 Release APK（启用 R8 混淆与资源裁剪）
.\gradlew.bat assembleRelease

# 安装到指定 ADB 设备
adb -s <device-serial> install -r app\build\outputs\apk\debug\app-debug.apk
```

版本与仓库信息配置在 [gradle.properties](gradle.properties)：`APP_VERSION_NAME`、`APP_VERSION_CODE`、`GITHUB_REPO`。

## 发布流程

项目提供安全的 GitHub Release 发布脚本 [scripts/publish_release.ps1](scripts/publish_release.ps1)，会基于已推送的 commit 创建干净 detached worktree，自动跑单测、构建 Release APK、校验包名/版本/签名指纹，并按 `Draft -> Upload -> Verify -> Publish` 流程发布：

```powershell
$env:GITHUB_TOKEN = "<pat>"
.\scripts\publish_release.ps1 `
    -Ref "<pushed-commit-sha>" `
    -ExpectedCertSha256 "<64-hex>" `
    -SdkBuildToolsDir "C:\Android\Sdk\build-tools\35.0.0" `
    -Notes "Release notes"
```

## 文档导航

- [AGENTS.md](AGENTS.md)：AI 多智能体协作、禁止改动项、测试与提交规范（含 Gemini / GPT 提交分离要求）。
- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)：模块划分、数据流、导航栈与缓存机制。
- [docs/PROGRESS.md](docs/PROGRESS.md)：当前版本进度、待处理事项、已知问题与最近验证结果。
- [CHANGELOG.md](CHANGELOG.md)：各版本更新记录。

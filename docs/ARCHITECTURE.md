# 架构设计（ARCHITECTURE）

## 1. 模块与包结构

包根路径：`com.javlib.forum`

```text
app/src/main/java/com/javlib/forum/
├── JavLibApplication.kt          # 全局依赖组装（SessionStore、ForumRepository、CatalogRepository、AppStateStore、AppUpdateCoordinator、Coil ImageLoader）
├── MainActivity.kt               # 单 Activity 宿主、1dp 隐藏 WebView 挂载、Layer 1–6 Z 轴叠加与 BackHandler
├── data/
│   ├── model/                    # 不可变数据模型（ForumModels.kt、CatalogModels.kt）
│   ├── network/                  # 隐藏 WebView 抓取引擎、HTML/JSON 解析器、Repository、会话与图片策略
│   │   ├── WebViewHttpEngine.kt  # Chromium window.fetch 引擎 + FetchBridge + Origin 就绪协调
│   │   ├── SessionStore.kt       # SharedPreferences 持久化（镜像域名、语言、模式、帖子/影片书签与历史、影片搜索历史、黑名单等）
│   │   ├── ImageRequestPolicy.kt # 按域名设置 Referer / UA（镜像站防指纹污染，sinaimg 等防盗链）
│   │   ├── ForumParser.kt        # 论坛版块/帖子/评论/账号/社交解析与 BBCode 清理
│   │   ├── ForumRepository.kt    # 论坛读写、AJAX 搜索/发帖/删帖/关注/拉黑、账号资料与登出
│   │   ├── PmParser.kt / PmRepository.kt
│   │   └── CatalogParser.kt / CatalogRepository.kt  # 影片目录解析、想看/看过/拥有与评分 AJAX、search.php 多重筛选 AJAX
│   ├── session/
│   │   ├── AppStateStore.kt      # 全局会话状态、AccountSessionCoordinator、WebView 任务、书签更新检测
│   │   ├── BookmarkUpdateCheck.kt
│   │   └── LocalForumRecords.kt  # 本地书签/历史/搜索记录读写封装
│   ├── media/ImageSaver.kt       # 流式保存图片到相册
│   └── update/                   # AppUpdater、AppUpdateCoordinator（GitHub Releases OTA + Root 静默安装）
└── ui/
    ├── theme/IosTheme.kt         # 浅色/深色 iOS 调色板与通用组件（IosGroupedCard、IosSegmentedControl 等）
    ├── viewmodel/                # FeedViewModel、CatalogViewModel、TopicViewModel、PmViewModel、AccountViewModel、UserProfileViewModel
    ├── app/                      # 分层容器（MainTabsContent、TopicDetailLayer、UserProfileLayer、SocialSubPageLayer、CatalogLayer、OverlayModalsLayer、FullScreenLayer）
    └── screens/                  # 各功能页面 Compose 实现（含 topic/ 与 catalog/ 子组件）
```

## 2. 核心数据流

```text
Compose Screen
   │ (用户交互)
   ▼
ViewModel (StateFlow<UiState>, AtomicLong generation 防过期响应)
   │ (挂起调用)
   ▼
Repository (ForumRepository / PmRepository / CatalogRepository)
   │
   ▼
WebViewHttpEngine (MainActivity 中 1dp 隐藏 Chromium WebView, window.fetch credentials:'include')
   │ (WebViewHttpResponse)
   ▼
parsePage (Dispatchers.Default + Jsoup)
   │ (CloudflareChallengeException / LoginRequiredException / 数据模型)
   ▼
AppStateStore (WebView 验证弹窗 / 登录同步 / SessionRefreshEvent 广播)
```

- **单 WebView 引擎原因**：JAVLibrary 与 Cloudflare 指纹高度绑定，复用真实 Activity 窗口挂载的隐藏 WebView 发 `window.fetch` 可共享 Cookie 与 TLS/JS 环境。
- **图片加载通道**：Coil 使用独立的 `OkHttpClient`，通过 `imageCookieJar` 读取 `CookieManager` 中的实时 Cookie，并由 `ImageRequestPolicy` 注入按域名定制的 `Referer`。

## 3. 导航与 Z 轴层级（`MainActivity.kt`）

采用单 Activity + 分层 Compose 覆盖层（无 Navigation Component）：

| 层级 | 组件 | 说明 |
| :--- | :--- | :--- |
| Layer 1 | `Scaffold` + `MainTabContent` | 5 个底部标签页：`FORUM`、`CATALOG`、`SAVED`、`PM`、`ACCOUNT` |
| Layer 2 | `SocialSubPageLayer` | 关注用户、签名档、黑名单、评论记录 |
| Layer 3 | `TopicDetailLayer` | 论坛主题详情（支持栈式跳转） |
| Layer 3.5 | `UserProfileLayer` | 原生用户主页 |
| Layer 3.6 | `CatalogSubListLayer` / `VideoDetailLayer` | 影片子列表与影片详情，由 `CatalogOverlayKind` 栈控制交错顺序 |
| Layer 4 | `ComposeTopicLayer` / `PmDetailLayer` / `PmComposeModalLayer` | 发帖与私信弹层 |
| Layer 5 | `WebViewModalScreen` | Cloudflare 验证、登录及外部网页查看 |
| Layer 6 | `SnackbarHost` / `AppUpdateDialogHost` | 全局提示与更新弹窗 |

`BackHandler` 严格按上述层级**逆序**消费返回键。

## 4. 缓存与会话隔离机制

| 缓存 / 机制 | 位置 | 策略与清理时机 |
| :--- | :--- | :--- |
| 搜索会话缓存 | `ForumRepository.searchSessionCache` | `LruCache<String, Pair<String, String>>(64)`，切镜像/会话变更时 `evictAll()` |
| 主题标题缓存 | `ForumRepository.topicTitleCache` | `LruCache<Int, String>(256)`，切镜像/会话变更时 `evictAll()` |
| 影片分类缓存 | `CatalogRepository.cachedGenres` | 按 `mirrorHost/languagePath` 单键内存缓存，切镜像/语言/登出时清空 |
| 图片内存/磁盘缓存 | `JavLibApplication` Coil `ImageLoader` | 内存 20%，磁盘 `cacheDir/image_cache` 256MB，`allowHardware(false)`；「我的帐号」页支持查看占用并一键清理 |
| 影片收藏与足迹 | `SessionStore` + `LocalForumRecords` + `AppStateStore` | `SavedVideoRecord` 本地 JSON 持久化（足迹上限 100 条，自动同步收藏元数据），与论坛帖子在「收藏与足迹」页分栏展示 |
| 影片搜索历史 | `SessionStore.catalog_search_history` | 最多保存 10 条去重记录，重启应用后保留 |
| 外观主题模式 | `SessionStore.theme_mode` (`ThemeMode`) | 支持 `SYSTEM`（跟随系统）/ `LIGHT` / `DARK`，自动兼容旧版 `dark_mode` 布尔值 |
| 本地备份与隐私 | `LocalDataBackup` + SAF JSON + `allowBackup="false"` | 支持导出/合并恢复帖子与影片收藏、足迹、搜索历史与黑名单，并关闭系统自动云备份 |
| 并发与会话世代 | `AccountSessionCoordinator` / `CatalogViewModel` / `FeedViewModel` | `AtomicLong` generation 校验 + 取消旧 `Job`，防止切换站点/页面后旧响应覆盖新状态 |
| 滚动状态保留 | `CatalogScreen` / `CatalogSubListScreen` | `rememberSaveable` 记录 `previousScrollKey`，仅在查询键变化时重置到顶部，避免返回详情时丢滚动位置 |
| 全局状态刷新广播 | `AppStateStore.refreshEvents` | `SessionRefreshEvent` 协调论坛、影片、私信、帐号在登录/切镜/过 CF 后的局部或全量刷新 |

### 4.1 页面请求和本地数据归属（2026-12-31）

- 影片标记、评分、续页和语言切换由 `CatalogViewModel.runVideoAction` 统一处理。以 `entryId` 和刷新代次定位原条目，回包时核对会话。隐藏层允许收尾，只有当前页触发弹窗和提示。两类评论首屏均成功后再提交语言与页码。
- 搜索和候选查询使用独立 Job，离开栏目、切站或会话变化时取消。回复提交按实例收尾，资料页在会话变化时重新加载。匿名写私信先引导登录。
- 帖子追更区分最近已读末页和最近观测页。足迹按上次阅读页打开，收藏可跳到有更新的末页。检查间隔覆盖普通失败。
- 导入从文件流最多读取 16 MiB。校验 JSON 后，`LocalForumRecords` 在后台串行合并，`SessionStore` 以一次偏好提交写入收藏、足迹、搜索历史和本地屏蔽。提交成功后才更新界面，期间的记录变化另行合并。
- 屏蔽按镜像和帐号区分，匿名使用独立空间。站点快照和本机导入项分开保存，读取时合并。仅本机存在的条目不向站点提交。旧版无归属的偏好键保留，不直接分配给新帐号。网页同步无法确认时，优先保留已确认的站点操作结果。

### 4.2 导航、分类与缓存隔离（2026-12-31）

- 资料、主题和社交页的版块链接统一调用根组件的 `openBoard`，关闭覆盖层后按目标页码选版块。普通返回仍按层恢复。可见网页自行处理全屏、网页历史和关闭，避免下层评论面板抢先响应。
- 新主题和弹窗私信的顶部退出、系统返回共享放弃确认。私信仅预填收件人或标题不算编辑，发送中沿用原退出行为。
- 高级搜索与分类栏目共用 `loadActiveSection` 的分类加载和代次保护，快捷分类和筛选抽屉复用同一状态与重试入口。影评和评论共享请求及合并逻辑，分别维护页码、在途状态和下一页标记。
- `ForumRepository` 重置时替换整组 LRU，`CatalogRepository` 重置时替换分类缓存对象。请求只回写启动时持有的对象，分类键和值一次发布。图片清理通过 Coil 的内存及磁盘 API 执行，界面根据磁盘缓存实际大小反馈。

## 5. CI 与发布校验流水线

- **持续集成**：[.github/workflows/android-ci.yml](../.github/workflows/android-ci.yml) 在 `push`/`pull_request` 到 `main` 时自动执行 `bash ./gradlew testDebugUnitTest assembleDebug`。
- **正式发布**：[scripts/publish_release.ps1](../scripts/publish_release.ps1) 确保发布包可复现：
1. 校验目标 commit 已推送到 GitHub `main` 分支，校验版本号单调递增且无 tag 冲突。
2. 在临时目录创建干净 detached worktree 执行 `testDebugUnitTest assembleRelease`。
3. 通过 `aapt2` 与 `apksigner` 校验包名、版本及证书 SHA-256 指纹。
4. 按 `Draft Release -> Upload Asset -> Re-fetch Verify -> Publish` 流程上线。

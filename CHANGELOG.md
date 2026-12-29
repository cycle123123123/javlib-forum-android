# 更新日志（CHANGELOG）

所有重要版本变更记录均按时间倒序整理自 Git 历史与发布记录。

## [v1.3.4] - 2026-12-29
- **修复**：`CatalogParser.isFavoriteSpanMarked` 补充检查 `!darkBtn.hasClass("hidden")`，彻底解决原站未标记状态下使用 `class="smalldarkbutton hidden"` 导致打开任意影片详情页时「想看 / 看过 / 拥有」按钮默认全亮的问题（`840b0b1`）。
- **版本**：`APP_VERSION_NAME=1.3.4`、`APP_VERSION_CODE=20`。

## [v1.3.3] - 2026-12-29
- **修复**：`CatalogParser.parseVideoUserStatus` 排除带 `style="display: none;"` 的隐藏 `.smalldarkbutton`，解决打开任意影片详情页时「想看 / 看过 / 拥有」按钮默认全亮的问题（`2987b58`）。
- **版本**：`APP_VERSION_NAME=1.3.3`、`APP_VERSION_CODE=19`。

## [v1.3.2] - 2026-12-29
- **修复**：影评解析兼容性修复，同时匹配 `table.comment` 与 `table.review` 并提取 `div.ratingN` 评分，解决影片影评一直显示为 0 的问题（`fbe4078`）。
- **新增**：影片评论抽屉接入 `videocomments.php` 与 `videoreviews.php` 分页加载（「加载更多影评 / 加载更多评论」）以及「当前语言 / 全部语言」切换（`mode=1|2`），突破详情页默认仅显示 10 条评论 / 3 条影评的限制。
- **版本**：`APP_VERSION_NAME=1.3.2`、`APP_VERSION_CODE=18`。

## [v1.3.1] - 2026-12-29
- **新增**：原生 `search.php` 进阶搜索支持，顶部可按「识别码 / 标题 / 演员 / 导演 / 制作商 / 发行商」切换搜索（`ajax_simplesearch.php`），并新增「多重条件筛选」底部抽屉（标题、年份区间、0–10 评分、演员/导演/制作商/发行商在线联想查找、最多 2 个分类标签，`ajax_combosearch.php` & `ajax_combosearch_*.php`）（`c183e63`）。
- **版本**：`APP_VERSION_NAME=1.3.1`、`APP_VERSION_CODE=17`。

## [v1.3.0] - 2026-12-29
- **新增**：影片本地收藏与浏览足迹（在「收藏与足迹」页按「帖子 / 影片」分栏展示、支持无图模式与详情页右上角星标收藏），影片识别码搜索历史跨重启持久化（`0da8c34`）。
- **新增**：影片详情页原生「想看 / 看过 / 拥有」状态切换（含实时人数）与 1–10 快速评分（`ajax_cv_favoriteadd.php` / `ajax_cv_favoriteremove.php` / `ajax_cv_review_edit.php`）；发表评论因上游图形验证码保留网页入口（`3218ff0`）。
- **新增**：外观主题支持「跟随系统 / 浅色 / 深色」三态切换；「我的帐号」新增图片缓存占用统计与一键清理、本地数据 JSON 备份导出与合并恢复（SAF）（`0da8c34`、`bee02c1`）。
- **优化与安全**：`MainActivity` 迁移至 Android 15 Edge-to-Edge（`enableEdgeToEdge`）；`AndroidManifest.xml` 关闭 `allowBackup` 防止隐私记录自动云备份；拆分 `CatalogScreen.kt` 至 `ui/screens/catalog/` 并统一 `IosColors.Indigo`；新增 GitHub Actions CI 工作流（`925e5e4`）。
- **版本**：`APP_VERSION_NAME=1.3.0`、`APP_VERSION_CODE=16`。

## [v1.2.6] - 2026-12-28
- **修复**：应用内检查更新在 GitHub REST API 返回 HTTP 403 / 429（共享代理 IP 限流）时，自动降级通过 GitHub 网页版 Release 重定向与 `expanded_assets` 获取最新版本与 APK 下载链接，绕开 60 次/小时匿名 API 限流（`91b247c`）。
- **版本**：`APP_VERSION_NAME=1.2.6`、`APP_VERSION_CODE=15`。

## [v1.2.5] - 2026-12-28
- **新增**：影片详情页「速览图」全屏预览支持 `HorizontalPager` 左右滑动切换，顶部页码指示与缩放提示不重叠，底部操作针对当前页，并兼容双指缩放、平移、双击还原与单击关闭手势（`cddbdbe`）。
- **新增**：影片详情页底部可拖拽评论抽屉 `VideoCommentsSheet`，支持「全部 / 影评 / 评论」分段切换、「默认 / 最新」排序与长评论展开收起。
- **版本**：`APP_VERSION_NAME=1.2.5`、`APP_VERSION_CODE=14`。

## [v1.2.4] - 2026-12-28
- **修复**：恢复必要的原站网页操作入口，避免部分操作缺少兜底通道（`6a232f8`）。
- **修复**：保留列表滚动位置与导航状态，避免切换模式或从详情返回时错误重置到顶部。
- **修复**：列表存在错误且旧数据为空时避免误渲染为空状态提示。
- **版本**：`APP_VERSION_NAME=1.2.4`、`APP_VERSION_CODE=13`（`e850e02`）。

## [v1.2.3] - 2026-12-28
- **新增**：番号详情页「速览图」横向预览画廊，自动将 `pics.dmm.co.jp` 缩略图升级为高清 `jp-N.jpg`，点击支持全屏缩放与保存相册；无图模式下改为紧凑「图 1 / 图 2」芯片按需加载（`71da66f`）。
- **优化**：移除「我的」页面中的 `myaccount.php` WebView 入口，已登录时提供原生「退出当前帐号」确认弹窗；移除详情页底部重复的网页评分按钮。
- **版本**：`APP_VERSION_NAME=1.2.3`、`APP_VERSION_CODE=12`（`e75cf5a`）。

## [v1.2.2] - 2026-12-28
- **优化**：移除论坛页顶部搜索栏的搜索历史保存与横向历史标签堆积，仅保留「搜标题 / 查坛友」（不影响影片库进阶搜索历史）（`2dc20f4`）。
- **版本**：`APP_VERSION_NAME=1.2.2`、`APP_VERSION_CODE=11`（`b1e8d96`）。

## [v1.2.1] - 2026-12-28
- **重构**：清理冗余原站 WebView 入口，将评论过列表、用户主页动态及影片评论中的 `?v=` 影片链接改为直接打开原生影片详情页（`3484b31`）。
- **优化**：演员排行头像解析兼容 `data-src` / `data-original` / `data-lazy-src`，并改用 `SubcomposeAsyncImage` 提供圆形默认人物占位图标。
- **版本**：`APP_VERSION_NAME=1.2.1`、`APP_VERSION_CODE=10`（`4812720`）。

## [v1.2.0] - 2026-12-28
- **新增**：底部第 5 个标签页「影片」，支持新话题、新发行、新加入、最想要、高评价、依分类（即时筛选）、演员排行（Top 20）、演员名鉴（A–Z 双列网格）、识别码搜索（完整番号直达详情 / 前缀列表）。
- **新增**：原生影片详情页（封面放大/保存、识别码复制、导演/制作商/发行商/演员/分类跳转、影评与评论展示、BBCode 清理与可点击链接、评论一键跳转芯片）。
- **优化**：无图模式切换为紧凑单列列表与 52dp 详情横条；榜单金银铜徽章与细边框；重复识别码短 ID 后缀区分；快速跳页弹窗优化；Android 13+ 避免双重复制提示；修复 `BackHandler` 与 Layer 3.6 Z 顺序对齐（`8bd3690`）。
- **版本**：`APP_VERSION_NAME=1.2.0`、`APP_VERSION_CODE=9`（`33c64c3`）。

## [v1.1.3] - 2026-12-27
- **重构**：精简未使用代码并共享论坛 UI 流程（`9e56e69`）。
- **版本**：`APP_VERSION_NAME=1.1.3`（`b7f7537`）。

## [v1.1.2] - 2026-12-26
- **性能**：分组列表懒加载、图片流式保存至相册（`f31fd97`）。
- **修复**：切换更新仓库时丢弃过期 Release（`5f5b71e`）；强化主题并发写入与草稿保护（`f771211`）。
- **性能/修复**：协调版块加载与按需解析可见标题（`4ec9910`）、隔离私信收发件箱并支持书签更新检测（`415cb48`）、复用解析文档与协调 WebView 读取（`0400e3f`）。
- **版本**：`APP_VERSION_NAME=1.1.2`（`9c5f023`）。

## [v1.1.1] - 2026-12-23
- **重构**：拆分私信（`1546544`）、帐号社交协调器（`fbc8568`）、`MainActivity` 分层（`accb535`）与 `AppUpdateCoordinator`（`f54a62f`）。
- **工程**：加固 `publish_release.ps1` 并补充离线 stub 测试（`3bc3a89`）；加固发帖、帐号、社交、私信、书签与更新流程（`7bd3a56`）。
- **新增**：GitHub Releases 应用内自动更新与 Root 静默安装（`327c1b0`）。

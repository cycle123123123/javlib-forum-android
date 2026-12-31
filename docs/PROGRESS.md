# 开发进度（PROGRESS）

> 当前基线版本：**`v1.3.4`**（`versionCode = 20`，功能 commit `840b0b1`）

## 2026-12-31 体检修复（未发布）

- 第一批覆盖 F01、F02、F07、F08、F10、F19。调整影片回包、CI 启动方式、续看目标、评论语言、回复引用和追更检查节流。
- 第二批覆盖 F03–F06、F09、F11、F12、F14–F16。调整会话变化后的编辑器与资料、屏蔽归属、追更基线、搜索、导入、私信登录及社交写入反馈。
- 第三批覆盖 F13、F17、F18，统一版块跳转、缓存清理反馈和高级搜索分类重试。同步调整 U01–U03 的网页返回、编辑中退出确认和标签选中语义。
- 第四批复现 R04 后改为按缓存实例隔离晚到结果，合并影评和评论的重复续页逻辑，保留独立请求状态。没有裁剪回退栈或更换存储框架。
- 本地离线验证通过。真机（2109119BC）覆盖安装和启动正常，论坛、影片、收藏、私信、我的可切换；公开主题可打开并返回论坛列表顶部，未见崩溃。MIUI 拒绝 ADB 自动点按，导航由用户手动操作。Linux CI、文件选择和持久化、帐号切换及登录写入路径仍未验证；未进行线上写入。

## 已完成

- **论坛核心**：版块列表、帖子分页、标题/坛友搜索、帖子详情、引用/隐藏块、发帖/回复/编辑/删帖、楼层图片缩放与保存、作者筛选；已移除论坛顶部冗余搜索历史堆积（`v1.2.2`）。
- **影片与演员目录（`v1.2.0`–`v1.2.5`）**：
  - 底部第 5 个标签页「影片」：新话题、新发行、新加入、最想要、高评价、依分类（即时筛选）、演员排行（Top 20）、演员名鉴（A–Z 双列网格）、识别码搜索（完整番号直达详情 / 前缀浏览列表）。
  - 影片详情页：封面放大、识别码一键复制（Android 13+ 避免双重提示）、元数据跳转（导演/制作商/发行商/演员/分类）、**速览图画廊**（DMM 高清图升级 + 无图模式芯片 + 全屏左右滑动切换）、**底部可拖拽评论抽屉**（全部/影评/评论分段切换、默认/最新排序、长评论展开收起、BBCode 清理与可点击链接）。
  - 体验与导航：无图模式紧凑单列列表与 52dp 详情横条；榜单金银铜徽章与细边框；重复识别码短 ID 后缀；站内 `?v=` 链接原生路由；保留返回时的列表滚动位置与导航状态（`v1.2.4`）。
- **私信、帐号与社交**：收发件箱隔离、未读计数、关注/黑名单/签名档/评论记录、登录与 Cloudflare 会话同步、原生退出登录、恢复必要原站网页操作入口（`v1.2.4`）。
- **应用内更新与发布脚本**：GitHub Releases 检查更新（支持 API 403/429 自动降级至网页版 Release 链路）、Root 静默安装、[scripts/publish_release.ps1](../scripts/publish_release.ps1) 安全发布流水线。
- **工程文档与协作规范**：新增 `README.md`、`AGENTS.md`、`docs/ARCHITECTURE.md`、`docs/PROGRESS.md`、`CHANGELOG.md`。

合成性能观察（R01、R02）使用桌面 JVM，0、1,000、10,000 条影片记录解码中位数分别约 0.003、5.61、33.93 ms。100 轮交替打开列表和详情再退 200 次恢复初始状态。并行构建期间的结果不能直接推算 Android 首帧、堆占用或性能变化。

## 待处理（Backlog）

- [x] 影片本地收藏与浏览历史（在「收藏与足迹」标签页按「帖子 / 影片」分栏展示，并支持影片搜索历史持久化）。
- [x] 为桌面端 `search.php` 的常用筛选条件（标题/演员/导演/制作商/发行商/年份/评分/多标签）补齐原生 Compose 搜索与多重筛选抽屉（`ajax_simplesearch.php`、`ajax_combosearch.php`、`ajax_combosearch_*.php`）。
- [x] 通过原生 AJAX 支持影片评分与想看/看过/拥有标记（`ajax_cv_favoriteadd.php` / `ajax_cv_favoriteremove.php` / `ajax_cv_review_edit.php`）；发表评论因上游图形验证码 `img_confirmobj.php` 保留网页入口。
- [x] 迁移 `MainActivity.kt` 中 `statusBarColor` / `navigationBarColor` 废弃 API 告警（Edge-to-Edge）。

## 已知问题与上游限制

- **演员排行仅 20 条**：上游 `star_mostfav.php` 固定返回 Top 20 且无分页，需浏览更多演员时请使用「演员名鉴」（A–Z 分页）。
- **演员头像/封面受网络环境影响**：`v1.2.1` 已兼容懒加载属性并添加圆形默认人物占位图标；若设备网络直连 DMM/镜像 CDN 受限，头像仍可能回退为占位图标。
- **Release 构建临时 worktree 清理告警**：Windows 下 `publish_release.ps1` 收尾时偶发因文件句柄占用无法自动删除临时目录 `C:\Users\CYCLE\AppData\Local\Temp\javlib-release-*`，不影响已发布的 Release，可手动清理。
- **Debug 签名证书**：当前 Release 包使用 Android Debug 证书签名（`b0edc1a9...eea5f3`），后续若切换正式签名证书需评估老用户覆盖安装兼容性。

## 最近一次验证结果

| 时间 | 范围 | 命令 / 环境 | 结果 |
| :--- | :--- | :--- | :--- |
| 2026-12-31 | 小米 2109119BC 真机导航回归 | `adb install -r`、手动切换五个底部标签、进入公开主题并系统返回、检查 `logcat` | 首页与五个标签可用，主题返回论坛顶部，未发现 `FATAL EXCEPTION`；MIUI 阻止 ADB 自动点按，未测试线上写入 |
| 2026-12-31 | 第三、第四批 | `.\gradlew.bat --offline testDebugUnitTest assembleDebug lintDebug` | 30 组 238 项通过，Debug 构建成功，Lint 0 错误、1 条既有警告 |
| 2026-12-31 | 隔离副本 14 项合成检查 | 抽取入口、假请求、AndroidX 返回分发和 Coil 临时磁盘缓存 | 全部通过。标题与分类旧请求在修复前可重新填充缓存，修复后不会。未做实际触屏或读屏测试 |
| 2026-12-31 | 体检第一、第二批修复 | `.\gradlew.bat --offline testDebugUnitTest assembleDebug lintDebug` | 30 组 236 项通过，0 失败、0 跳过，Debug 构建成功，Lint 0 错误、1 条既有 DataExtractionRules 警告 |
| 2026-12-29 | 修复 `class="smalldarkbutton hidden"` 导致想看/看过/拥有全亮 | `.\gradlew.bat testDebugUnitTest assembleRelease` | 验证中 |
| 2026-12-29 | 修复隐藏 `.smalldarkbutton` 导致想看/看过/拥有全亮误判 | `.\gradlew.bat testDebugUnitTest assembleRelease` | 验证中 |
| 2026-12-29 | 修复影评 `table.review` 解析 + 评论/影评 `videocomments.php` 分页与全部语言切换 | `.\gradlew.bat testDebugUnitTest assembleDebug` | 30 suites / 226 项单测通过，0 失败，Debug 构建成功 |
| 2026-12-29 | 原生 `search.php` 简易搜索与多重条件筛选抽屉 | `.\gradlew.bat testDebugUnitTest assembleDebug` | 30 suites / 224 项单测通过，0 失败，Debug 构建成功 |
| 2026-12-29 | 原生影片想看/看过/拥有与 1–10 评分 AJAX | `.\gradlew.bat testDebugUnitTest assembleDebug` | 29 suites / 221 项单测通过，0 失败，Debug 构建成功 |
| 2026-12-29 | 拆分 `CatalogScreen.kt` 至 `ui/screens/catalog/` + 统一 `IosColors.Indigo` | `.\gradlew.bat testDebugUnitTest assembleDebug` | 28 suites / 217 项单测通过，0 失败，Debug 构建成功 |
| 2026-12-29 | 三态主题模式、本地 JSON 备份导出/导入、`allowBackup="false"` | `.\gradlew.bat testDebugUnitTest assembleDebug` | 28 suites / 217 项单测通过，0 失败，Debug 构建成功 |
| 2026-12-29 | 影片收藏/足迹、搜索历史持久化、Edge-to-Edge、缓存清理、CI | `.\gradlew.bat testDebugUnitTest assembleDebug` | 26 suites / 211 项单测通过，0 失败，Debug 构建成功 |
| 2026-12-28 | `v1.2.6` 更新 403 自动降级 | `scripts/publish_release.ps1`（`0c752c8`） | 208 项单测通过，已发布 `v1.2.6` |
| 2026-12-28 | `v1.2.5` 速览图滑动与评论抽屉 | `scripts/publish_release.ps1`（`580bd86`） | 已打 tag `v1.2.5` 并发布 |
| 2026-12-28 | `v1.2.4` 发布 | `scripts/publish_release.ps1`（`e850e02`） | 已打 tag `v1.2.4` 并发布（以实际 CI/脚本输出为准） |
| 2026-12-28 | `v1.2.3` 速览图与单测 | `testDebugUnitTest assembleRelease` + `emulator-5572` 实测 `YAKO-104`（速览图 19 张） | 通过（`01327607...2ee63`） |
| 2026-12-28 | `v1.2.2` 论坛搜索栏清理 | `testDebugUnitTest assembleRelease` | 通过（`15ee4d04...245b`） |
| 2026-12-28 | `v1.2.0` 3 轮多智能体 QA | `emulator-5572` 浅色/深色/无图全流程实测 + `testDebugUnitTest assembleDebug assembleRelease` | 通过，零 `AndroidRuntime:E` |
| 2026-12-28 | 文档建立 | 仅新增 Markdown 文档（未改动源码） | 无需重复构建，已核对 `git status` 与路径 |

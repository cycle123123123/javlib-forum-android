# AGENTS.md — AI 开发与协作规范

本文件约束所有参与本仓库开发的 AI 智能体（包括 **Gemini** 与 **GPT / Codex**）。

## 1. Gemini 与 GPT 提交分离规范

为便于追踪来源、评审与回滚，**严格分离 Gemini 与 GPT 的提交**：

1. **禁止混提交**：同一个 Git commit 内只能包含**单一 AI 智能体**的改动；不要将 Gemini 与 GPT 的代码或文档修改合并到一个 commit。
2. **开始前检查工作区**：动手前先运行 `git status --short` 和 `git diff --stat`。如工作区存在另一智能体未提交的改动，先提示用户确认或单独提交后再继续。
3. **显式来源标注**：提交信息采用 Conventional Commits，并在末尾附带 `AI-Agent` 与 `Co-Authored-By` trailer：
   - **Gemini 提交示例**：
     ```text
     feat(catalog): add video preview gallery

     AI-Agent: gemini
     Co-Authored-By: Gemini <gemini@google.com>
     ```
   - **GPT / Codex 提交示例**：
     ```text
     fix(catalog): preserve navigation state

     AI-Agent: gpt
     Co-Authored-By: GPT <gpt@openai.com>
     ```
4. **功能与发版提交分离**：业务逻辑提交与版本号提交（`chore(release): set version to X.Y.Z`）保持独立。
5. **只暂存自己修改的文件**：优先使用 `git add <path...>`，避免误吞无关或临时文件。

## 2. 禁止改动与安全红线

- **禁止修改 `ForumParser.parseForumLink` 去解析 `?v=` 影片链接**：[ForumParserTest.kt](app/src/test/java/com/javlib/forum/data/network/ForumParserTest.kt) 明确断言 `parseForumLink(".../?v=javli777") == null`。影片链接解析必须保留在 `CatalogParser.parseVideoLink`。
- **禁止绕过 Cloudflare / CAPTCHA / 登录校验**：遇到验证页只能交由用户在可见 `WebViewModalScreen` 中完成；禁止编写绕过脚本或伪造指纹。
- **禁止提交任何敏感信息**：不得将 Cookie、GitHub Token、PAT、keystore 或签名密码写入仓库、测试或日志。
- **禁止删除 ProGuard 关键保留规则**：[app/proguard-rules.pro](app/proguard-rules.pro) 中对 `WebViewHttpEngine$FetchBridge` 与 `@android.webkit.JavascriptInterface` 的 `-keep` 规则不可移除，否则 Release 包的 fetch 桥接会失效。
- **禁止绕过 `scripts/publish_release.ps1` 手动发版**：所有正式 GitHub Release 必须从已推送 commit 的干净 worktree 构建并校验。
- **禁止破坏现有测试或擅自删除用户数据**：安装测试 APK 时使用 `adb install -r` 覆盖安装，避免无故 `pm clear` / 卸载。

## 3. 代码与 UI 约定

- **主题与无图模式**：新增/修改 UI 必须复用 `ui/theme/IosTheme.kt` 中的 `IosColors.*`（`Background`、`Surface`、`Glass`、`Fill`、`Hairline`、`Label`、`SecondaryLabel`、`Muted`、`Blue`、`BlueSoft`、`Red`、`RedSoft`、`Green`、`Orange`、`QuoteBg`），禁止硬编码浅色背景；图片区域必须适配 `textOnlyMode`。
- **Z 轴与返回键一致**：[MainActivity.kt](app/src/main/java/com/javlib/forum/MainActivity.kt) 中 `BackHandler` 的判定顺序必须与页面渲染层级（Layer 1–6）严格逆序一致。
- **并发与过期响应防护**：ViewModel 中的异步请求应使用 `AtomicLong` generation 或 job cancellation，切换镜像/语言时清理内存缓存并重置状态。
- **URL 与解析边界**：图片 URL 需处理协议相对路径（`//...` -> `https://...`）与懒加载属性（`src`、`data-src`、`data-original`、`data-lazy-src`）；评论文本需清理 BBCode。

## 4. 测试与验证要求

- 每次代码改动提交前，必须运行并通过：
  ```powershell
  .\gradlew.bat testDebugUnitTest assembleDebug
  ```
- 涉及 R8/混淆、发布配置或准备打 tag 发版时，必须运行并通过：
  ```powershell
  .\gradlew.bat testDebugUnitTest assembleRelease
  ```
- 涉及界面布局、解析器选择器或 WebView 行为改动时，尽量在模拟器/真机上安装验证关键流程并检查 `logcat` 无 `AndroidRuntime:E`。

## 5. 文档同步要求

- 模块结构、数据流或缓存策略变化时，同步更新 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。
- 完成阶段性功能、修复已知问题或完成新一轮验证时，同步更新 [docs/PROGRESS.md](docs/PROGRESS.md)。
- 每次发版时，在 [CHANGELOG.md](CHANGELOG.md) 顶部追加该版本记录。

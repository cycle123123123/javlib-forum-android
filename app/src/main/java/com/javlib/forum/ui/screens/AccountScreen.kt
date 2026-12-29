package com.javlib.forum.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.Coil
import coil.annotation.ExperimentalCoilApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import com.javlib.forum.BuildConfig
import com.javlib.forum.data.model.DefaultMirrors
import com.javlib.forum.data.network.ThemeMode
import com.javlib.forum.data.session.AccountAuthState
import com.javlib.forum.data.session.AccountFailureKind
import com.javlib.forum.data.session.AppSessionState
import com.javlib.forum.data.update.AppUpdateCoordinator
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.theme.IosSegmentedControl
import com.javlib.forum.ui.viewmodel.SocialSubPage
import java.text.SimpleDateFormat
import java.util.Date

internal enum class AccountCardAction {
    NONE,
    LOGIN,
    VERIFY_CF,
    RETRY
}

internal data class AccountCardDisplay(
    val statusText: String,
    val statusState: AccountAuthState,
    val avatarText: String,
    val title: String,
    val subtitle: String,
    val actionLabel: String,
    val actionType: AccountCardAction
)

internal fun resolveAccountCardDisplay(state: AppSessionState): AccountCardDisplay {
    return when (state.accountAuthState) {
        AccountAuthState.LOGGED_IN -> AccountCardDisplay(
            statusText = "● 已登录",
            statusState = AccountAuthState.LOGGED_IN,
            avatarText = state.userProfile.username.take(2).uppercase(),
            title = state.userProfile.username,
            subtitle = state.userProfile.region,
            actionLabel = "刷新过盾",
            actionType = AccountCardAction.VERIFY_CF
        )
        AccountAuthState.CONFIRMING -> AccountCardDisplay(
            statusText = "● 正在确认",
            statusState = AccountAuthState.CONFIRMING,
            avatarText = "…",
            title = "正在确认登录状态",
            subtitle = "正在校验 ${state.mirrorHost} 会话",
            actionLabel = "确认中",
            actionType = AccountCardAction.NONE
        )
        AccountAuthState.UNVERIFIED -> {
            val isCf = state.accountFailureKind == AccountFailureKind.CLOUDFLARE
            val subtitle = when (state.accountFailureKind) {
                AccountFailureKind.CLOUDFLARE -> "需要完成 Cloudflare 安全验证"
                AccountFailureKind.DNS -> "域名无法解析，暂无法确认登录状态"
                AccountFailureKind.TIMEOUT -> "请求超时，暂无法确认登录状态"
                AccountFailureKind.NETWORK, null -> "当前镜像暂时无法访问，暂无法确认"
            }
            AccountCardDisplay(
                statusText = "● 暂无法确认",
                statusState = AccountAuthState.UNVERIFIED,
                avatarText = "?",
                title = "暂无法确认登录状态",
                subtitle = subtitle,
                actionLabel = if (isCf) "过盾验证" else "重试",
                actionType = if (isCf) AccountCardAction.VERIFY_CF else AccountCardAction.RETRY
            )
        }
        AccountAuthState.LOGGED_OUT -> AccountCardDisplay(
            statusText = "● 未登录",
            statusState = AccountAuthState.LOGGED_OUT,
            avatarText = state.userProfile.username.take(2).uppercase(),
            title = state.userProfile.username,
            subtitle = state.userProfile.region,
            actionLabel = "登录",
            actionType = AccountCardAction.LOGIN
        )
    }
}

@Composable
fun AccountScreen(
    state: AppSessionState,
    onOpenLogin: () -> Unit,
    onOpenVerify: () -> Unit,
    onRetryAccount: () -> Unit,
    onOpenSocial: (SocialSubPage) -> Unit,
    onSwitchMirror: (String) -> Unit,
    onSwitchLanguage: (String) -> Unit,
    onSelectThemeMode: (ThemeMode) -> Unit,
    onToggleTextOnly: (Boolean) -> Unit,
    onExportBackupJson: () -> String = { "" },
    onImportBackupJson: (String) -> Result<String> = { Result.failure(IllegalStateException("未配置导入功能")) },
    onShowMessage: (String) -> Unit = {},
    onLogout: () -> Unit,
    updateCoordinator: AppUpdateCoordinator
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var imageCacheSizeText by remember { mutableStateOf("计算中…") }
    var isClearingImageCache by remember { mutableStateOf(false) }
    var showMirrorDialog by remember { mutableStateOf(false) }
    var customMirrorInput by remember(state.mirrorHost) { mutableStateOf(state.mirrorHost) }
    var showRepoDialog by remember { mutableStateOf(false) }
    var showLogoutDialog by remember { mutableStateOf(false) }
    var repoInput by remember { mutableStateOf("") }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val json = onExportBackupJson()
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                        out.flush()
                    } ?: error("无法打开目标文件写入")
                }
            }
            if (result.isSuccess) {
                onShowMessage("已导出本地备份")
            } else {
                onShowMessage(result.exceptionOrNull()?.message ?: "导出备份失败")
            }
        }
    }

    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use {
                        it.readText()
                    } ?: error("无法读取所选备份文件")
                }.fold(
                    onSuccess = { raw -> onImportBackupJson(raw) },
                    onFailure = { err -> Result.failure(err) }
                )
            }
            result.fold(
                onSuccess = { msg -> onShowMessage(msg) },
                onFailure = { err -> onShowMessage(err.message ?: "导入备份失败") }
            )
        }
    }

    LaunchedEffect(Unit) {
        val bytes = withContext(Dispatchers.IO) {
            computeDirectorySize(File(context.cacheDir, "image_cache"))
        }
        imageCacheSizeText = formatByteSize(bytes)
    }
    val cardDisplay = remember(
        state.accountAuthState,
        state.accountFailureKind,
        state.mirrorHost,
        state.userProfile
    ) { resolveAccountCardDisplay(state) }
    val statusColor = when (cardDisplay.statusState) {
        AccountAuthState.LOGGED_IN -> IosColors.Green
        AccountAuthState.CONFIRMING -> IosColors.Blue
        AccountAuthState.UNVERIFIED, AccountAuthState.LOGGED_OUT -> IosColors.Orange
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.Bottom
        ) {
            Text(
                text = "我的帐号",
                color = IosColors.Label,
                fontSize = 28.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = cardDisplay.statusText,
                color = statusColor,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
        }
        IosHairline()

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Apple ID style profile card
            item {
                IosGroupedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(enabled = cardDisplay.actionType != AccountCardAction.NONE) {
                                when (cardDisplay.actionType) {
                                    AccountCardAction.VERIFY_CF -> onOpenVerify()
                                    AccountCardAction.LOGIN -> onOpenLogin()
                                    AccountCardAction.RETRY -> onRetryAccount()
                                    AccountCardAction.NONE -> Unit
                                }
                            }
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(Color(0xFF007AFF), Color(0xFF5856D6))
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = cardDisplay.avatarText,
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = cardDisplay.title,
                                    color = IosColors.Label,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = cardDisplay.subtitle,
                                    color = IosColors.Muted,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(
                                    if (cardDisplay.actionType == AccountCardAction.NONE) IosColors.Background
                                    else IosColors.BlueSoft
                                )
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = cardDisplay.actionLabel,
                                color = if (cardDisplay.actionType == AccountCardAction.NONE) IosColors.Muted else IosColors.Blue,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            // Forum Social Section
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "论坛社交",
                        color = IosColors.Muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    IosGroupedCard {
                        AccountRow("关注的坛友", "") {
                            onOpenSocial(SocialSubPage.FAV_USERS)
                        }
                        IosHairline(modifier = Modifier.padding(start = 16.dp))
                        AccountRow("论坛个性签名", "") {
                            onOpenSocial(SocialSubPage.SIGNATURE)
                        }
                        IosHairline(modifier = Modifier.padding(start = 16.dp))
                        AccountRow("黑名单管理", "") {
                            onOpenSocial(SocialSubPage.BLACKLIST)
                        }
                        IosHairline(modifier = Modifier.padding(start = 16.dp))
                        AccountRow("我的讨论记录", "") {
                            onOpenSocial(SocialSubPage.COMMENTED)
                        }
                    }
                }
            }

            // Node & App Preferences
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "节点与阅读偏好",
                        color = IosColors.Muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 6.dp)
                    )
                    IosGroupedCard {
                        AccountRow(
                            title = "镜像域名",
                            trailing = state.mirrorHost,
                            trailingColor = IosColors.Blue
                        ) {
                            showMirrorDialog = true
                        }
                        IosHairline(modifier = Modifier.padding(start = 16.dp))
                        AccountRow(
                            title = "站点语言",
                            trailing = if (state.languagePath == "cn") "简体中文 (/cn/)" else "正體中文 (/tw/)"
                        ) {
                            onSwitchLanguage(if (state.languagePath == "cn") "tw" else "cn")
                        }
                        IosHairline(modifier = Modifier.padding(start = 16.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "外观主题",
                                    color = IosColors.Label,
                                    fontSize = 15.sp
                                )
                                Text(
                                    text = "支持跟随系统或手动固定浅色 / 深色外观",
                                    color = IosColors.Muted,
                                    fontSize = 12.sp
                                )
                            }
                            IosSegmentedControl(
                                options = ThemeMode.entries.map { it.label },
                                selectedIndex = ThemeMode.entries.indexOf(state.themeMode).coerceAtLeast(0),
                                onSelect = { idx ->
                                    ThemeMode.entries.getOrNull(idx)?.let(onSelectThemeMode)
                                }
                            )
                        }
                        IosHairline(modifier = Modifier.padding(start = 16.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "省流无图模式",
                                    color = IosColors.Label,
                                    fontSize = 15.sp
                                )
                                Text(
                                    text = "隐藏帖子内嵌图片，点击后再单独加载",
                                    color = IosColors.Muted,
                                    fontSize = 12.sp
                                )
                            }
                            Switch(
                                checked = state.textOnlyMode,
                                onCheckedChange = onToggleTextOnly,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = IosColors.Green
                                )
                            )
                        }
                        IosHairline(modifier = Modifier.padding(start = 16.dp))
                        AccountRow(
                            title = "清理图片缓存",
                            trailing = if (isClearingImageCache) "清理中…" else imageCacheSizeText,
                            trailingColor = IosColors.Muted
                        ) {
                            if (!isClearingImageCache) {
                                isClearingImageCache = true
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        clearCoilImageCache(context)
                                    }
                                    imageCacheSizeText = "0 B"
                                    isClearingImageCache = false
                                    onShowMessage("已清理图片缓存")
                                }
                            }
                        }
                        IosHairline(modifier = Modifier.padding(start = 16.dp))
                        AccountRow(
                            title = "导出本地备份",
                            trailing = "JSON",
                            trailingColor = IosColors.Blue
                        ) {
                            val dateStamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                            exportBackupLauncher.launch("javlib-backup-$dateStamp.json")
                        }
                        IosHairline(modifier = Modifier.padding(start = 16.dp))
                        AccountRow(
                            title = "导入本地备份",
                            trailing = "合并恢复",
                            trailingColor = IosColors.Blue
                        ) {
                            importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                        }
                        if (state.userProfile.loggedIn) {
                            IosHairline(modifier = Modifier.padding(start = 16.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { showLogoutDialog = true }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text(
                                    text = "退出当前帐号",
                                    color = IosColors.Red,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            // Group 4: In-App OTA Updates & Root Install
            item {
                AccountUpdateSection(
                    updateCoordinator = updateCoordinator,
                    onEditGithubRepo = { currentRepo ->
                        repoInput = currentRepo
                        showRepoDialog = true
                    }
                )
            }
        }
    }

    if (showLogoutDialog) {
        AlertDialog(
            onDismissRequest = { showLogoutDialog = false },
            containerColor = IosColors.Surface,
            title = { Text("退出登录", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = { Text("确定要退出当前帐号吗？", color = IosColors.SecondaryLabel, fontSize = 14.sp) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showLogoutDialog = false
                        onLogout()
                    }
                ) {
                    Text("退出", color = IosColors.Red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showLogoutDialog = false }) {
                    Text("取消", color = IosColors.Muted)
                }
            }
        )
    }

    if (showMirrorDialog) {
        AlertDialog(
            onDismissRequest = { showMirrorDialog = false },
            containerColor = IosColors.Surface,
            title = {
                Text("切换镜像域名", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DefaultMirrors.forEach { m ->
                        val active = state.mirrorHost == m.host
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) IosColors.BlueSoft else IosColors.Background)
                                .clickable {
                                    onSwitchMirror(m.host)
                                    showMirrorDialog = false
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = m.host,
                                    color = if (active) IosColors.Blue else IosColors.Label,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(m.label, color = IosColors.Muted, fontSize = 12.sp)
                            }
                            if (active) {
                                Text("✓", color = IosColors.Blue, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    OutlinedTextField(
                        value = customMirrorInput,
                        onValueChange = { customMirrorInput = it },
                        label = { Text("自定义域名", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (customMirrorInput.isNotBlank()) {
                            onSwitchMirror(customMirrorInput)
                        }
                        showMirrorDialog = false
                    }
                ) {
                    Text("应用", color = IosColors.Blue, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showMirrorDialog = false }) {
                    Text("取消", color = IosColors.Muted)
                }
            }
        )
    }

    if (showRepoDialog) {
        AlertDialog(
            onDismissRequest = { showRepoDialog = false },
            containerColor = IosColors.Surface,
            title = {
                Text("设置 GitHub 更新仓库", fontWeight = FontWeight.Bold, fontSize = 17.sp)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("格式为 owner/repo，例如 cycle123123123/javlib-forum-android", color = IosColors.Muted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = repoInput,
                        onValueChange = { repoInput = it },
                        label = { Text("GitHub 仓库", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        updateCoordinator.updateGithubRepo(repoInput)
                        showRepoDialog = false
                    }
                ) {
                    Text("保存", color = IosColors.Blue, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRepoDialog = false }) {
                    Text("取消", color = IosColors.Muted)
                }
            }
        )
    }
}

@Composable
private fun AccountUpdateSection(
    updateCoordinator: AppUpdateCoordinator,
    onEditGithubRepo: (String) -> Unit
) {
    val updateState by updateCoordinator.state.collectAsStateWithLifecycle()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = "应用更新 (GitHub Releases)",
            color = IosColors.Muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        IosGroupedCard {
            val available = updateState.availableRelease
            val updateTrailing = when {
                updateState.isChecking -> "检查中..."
                updateState.isDownloading -> "下载中 ${(updateState.downloadProgress * 100).toInt()}%"
                updateState.isInstalling -> "安装中..."
                available != null -> "发现新版 v${available.versionName}"
                else -> "当前 v${BuildConfig.VERSION_NAME}"
            }
            AccountRow(
                title = "检查应用更新",
                trailing = updateTrailing,
                trailingColor = if (available != null) IosColors.Red else IosColors.Muted
            ) {
                updateCoordinator.checkForUpdates(manual = true)
            }
            IosHairline(modifier = Modifier.padding(start = 16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("启动时自动检查更新", color = IosColors.Label, fontSize = 15.sp)
                    Text("打开 App 时静默检查是否有新版本", color = IosColors.Muted, fontSize = 12.sp)
                }
                Switch(
                    checked = updateState.autoCheckUpdate,
                    onCheckedChange = { updateCoordinator.toggleAutoCheckUpdate(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = IosColors.Green
                    )
                )
            }
            IosHairline(modifier = Modifier.padding(start = 16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("Root 静默自动安装", color = IosColors.Label, fontSize = 15.sp)
                    Text("通过 su 后台覆盖安装并自动重启，失败自动回退系统安装", color = IosColors.Muted, fontSize = 12.sp)
                }
                Switch(
                    checked = updateState.rootSilentInstall,
                    onCheckedChange = { updateCoordinator.toggleRootSilentInstall(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = IosColors.Green
                    )
                )
            }
            IosHairline(modifier = Modifier.padding(start = 16.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text("后台全自动更新", color = IosColors.Label, fontSize = 15.sp)
                    Text("检测到新版免弹窗直接下载并 Root 安装", color = IosColors.Muted, fontSize = 12.sp)
                }
                Switch(
                    checked = updateState.autoSilentUpdate,
                    onCheckedChange = { updateCoordinator.toggleAutoSilentUpdate(it) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = IosColors.Green
                    )
                )
            }
            IosHairline(modifier = Modifier.padding(start = 16.dp))
            AccountRow("GitHub 更新仓库", updateState.githubRepo) {
                if (!updateState.isDownloading && !updateState.isInstalling) onEditGithubRepo(updateState.githubRepo)
            }
        }
    }
}

@Composable
private fun AccountRow(
    title: String,
    trailing: String,
    trailingColor: Color = IosColors.Muted,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 13.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = IosColors.Label,
            fontSize = 15.sp
        )
        Text(
            text = if (trailing.isBlank()) "›" else "$trailing ›",
            color = trailingColor,
            fontSize = if (trailing.isBlank()) 18.sp else 13.sp
        )
    }
}

@OptIn(ExperimentalCoilApi::class)
private fun clearCoilImageCache(context: android.content.Context) {
    val loader = Coil.imageLoader(context)
    loader.memoryCache?.clear()
    loader.diskCache?.clear()
    val dir = File(context.cacheDir, "image_cache")
    if (dir.exists()) {
        dir.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
    }
}

private fun computeDirectorySize(dir: File): Long {
    if (!dir.exists()) return 0L
    if (dir.isFile) return dir.length()
    return dir.listFiles()?.sumOf { computeDirectorySize(it) } ?: 0L
}

private fun formatByteSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

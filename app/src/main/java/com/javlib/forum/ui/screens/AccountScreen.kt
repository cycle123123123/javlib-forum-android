package com.javlib.forum.ui.screens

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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.BuildConfig
import com.javlib.forum.data.model.DefaultMirrors
import com.javlib.forum.data.session.AppSessionState
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.viewmodel.SocialSubPage

@Composable
fun AccountScreen(
    state: AppSessionState,
    onOpenLogin: () -> Unit,
    onOpenVerify: () -> Unit,
    onOpenSocial: (SocialSubPage) -> Unit,
    onSwitchMirror: (String) -> Unit,
    onSwitchLanguage: (String) -> Unit,
    onToggleDarkMode: (Boolean) -> Unit,
    onToggleTextOnly: (Boolean) -> Unit,
    onOpenWebPage: (String, String) -> Unit,
    onCheckUpdate: () -> Unit,
    onToggleAutoCheckUpdate: (Boolean) -> Unit,
    onToggleRootSilentInstall: (Boolean) -> Unit,
    onToggleAutoSilentUpdate: (Boolean) -> Unit,
    onUpdateGithubRepo: (String) -> Unit
) {
    var showMirrorDialog by remember { mutableStateOf(false) }
    var customMirrorInput by remember(state.mirrorHost) { mutableStateOf(state.mirrorHost) }
    var showRepoDialog by remember { mutableStateOf(false) }
    var repoInput by remember(state.githubRepo) { mutableStateOf(state.githubRepo) }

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
                text = if (state.userProfile.loggedIn) "● 已登录" else "● 未登录",
                color = if (state.userProfile.loggedIn) IosColors.Green else IosColors.Orange,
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
                            .clickable {
                                if (state.userProfile.loggedIn) onOpenVerify() else onOpenLogin()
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
                                    text = state.userProfile.username.take(2).uppercase(),
                                    color = Color.White,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = state.userProfile.username,
                                    color = IosColors.Label,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = state.userProfile.region,
                                    color = IosColors.Muted,
                                    fontSize = 12.sp
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(IosColors.BlueSoft)
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (state.userProfile.loggedIn) "刷新过盾" else "登录",
                                color = IosColors.Blue,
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
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(
                                    text = "深色模式",
                                    color = IosColors.Label,
                                    fontSize = 15.sp
                                )
                                Text(
                                    text = "切换 iOS 深色外观，夜间阅读更护眼",
                                    color = IosColors.Muted,
                                    fontSize = 12.sp
                                )
                            }
                            Switch(
                                checked = state.darkMode,
                                onCheckedChange = onToggleDarkMode,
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
                        AccountRow("番号资料库（附带入口）", "WebView") {
                            onOpenWebPage("JAVLibrary 资料库", "vl_newrelease.php")
                        }
                        IosHairline(modifier = Modifier.padding(start = 16.dp))
                        AccountRow("管理原站帐号 / 登出", "myaccount.php") {
                            onOpenWebPage("原站帐号页", "myaccount.php")
                        }
                    }
                }
            }

            // Group 4: In-App OTA Updates & Root Install
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "应用更新 (GitHub Releases)",
                        color = IosColors.Muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                    IosGroupedCard {
                        val available = state.updateState.availableRelease
                        val updateTrailing = when {
                            state.updateState.isChecking -> "检查中..."
                            state.updateState.isDownloading -> "下载中 ${(state.updateState.downloadProgress * 100).toInt()}%"
                            state.updateState.isInstalling -> "安装中..."
                            available != null -> "发现新版 v${available.versionName}"
                            else -> "当前 v${BuildConfig.VERSION_NAME}"
                        }
                        AccountRow(
                            title = "检查应用更新",
                            trailing = updateTrailing,
                            trailingColor = if (available != null) IosColors.Red else IosColors.Muted
                        ) {
                            onCheckUpdate()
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
                                checked = state.autoCheckUpdate,
                                onCheckedChange = onToggleAutoCheckUpdate,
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
                                checked = state.rootSilentInstall,
                                onCheckedChange = onToggleRootSilentInstall,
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
                                checked = state.autoSilentUpdate,
                                onCheckedChange = onToggleAutoSilentUpdate,
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.White,
                                    checkedTrackColor = IosColors.Green
                                )
                            )
                        }
                        IosHairline(modifier = Modifier.padding(start = 16.dp))
                        AccountRow("GitHub 更新仓库", state.githubRepo) {
                            repoInput = state.githubRepo
                            showRepoDialog = true
                        }
                    }
                }
            }
        }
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
                        onUpdateGithubRepo(repoInput)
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

package com.javlib.forum.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.javlib.forum.BuildConfig
import com.javlib.forum.data.update.AppUpdateCoordinator
import com.javlib.forum.data.update.AppUpdateState
import com.javlib.forum.ui.theme.IosColors
import java.util.Locale

@Composable
fun AppUpdateDialogHost(updateCoordinator: AppUpdateCoordinator) {
    val updateState by updateCoordinator.state.collectAsStateWithLifecycle()
    AppUpdateDialog(
        state = updateState,
        onConfirm = { updateCoordinator.downloadAndInstallUpdate() },
        onDismiss = { updateCoordinator.dismissUpdateDialog() }
    )
}

@Composable
fun AppUpdateDialog(
    state: AppUpdateState,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val availableRelease = state.availableRelease
    if (!state.showDialog || availableRelease == null) return

    AlertDialog(
        onDismissRequest = {
            if (!state.isDownloading && !state.isInstalling) {
                onDismiss()
            }
        },
        containerColor = IosColors.Surface,
        title = {
            Text(
                text = "发现新版本 v${availableRelease.versionName}",
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = IosColors.Label
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "当前版本：v${BuildConfig.VERSION_NAME}",
                    color = IosColors.Muted,
                    fontSize = 12.sp
                )
                if (availableRelease.releaseNotes.isNotBlank()) {
                    Text(
                        text = availableRelease.releaseNotes,
                        color = IosColors.SecondaryLabel,
                        fontSize = 13.sp,
                        lineHeight = 19.sp
                    )
                }
                if (state.isDownloading) {
                    LinearProgressIndicator(
                        progress = { state.downloadProgress },
                        modifier = Modifier.fillMaxWidth(),
                        color = IosColors.Blue
                    )
                    val pct = (state.downloadProgress * 100).toInt()
                    val dlMb = state.downloadedBytes / (1024f * 1024f)
                    val totalMb = state.totalBytes / (1024f * 1024f)
                    val sizeLabel = if (totalMb > 0f) {
                        String.format(Locale.getDefault(), "%.1f / %.1f MB (%d%%)", dlMb, totalMb, pct)
                    } else {
                        String.format(Locale.getDefault(), "已下载 %.1f MB", dlMb)
                    }
                    Text(sizeLabel, color = IosColors.Muted, fontSize = 12.sp)
                } else if (state.isInstalling) {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = IosColors.Green
                    )
                    Text(
                        if (state.rootSilentInstall) "正在通过 Root 静默覆盖安装并重启..." else "正在打开系统安装器...",
                        color = IosColors.Blue,
                        fontSize = 12.sp
                    )
                }
                if (!state.installError.isNullOrBlank()) {
                    Text(
                        text = state.installError,
                        color = IosColors.Red,
                        fontSize = 12.sp
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !state.isDownloading && !state.isInstalling,
                onClick = onConfirm
            ) {
                Text(
                    text = when {
                        state.isDownloading -> "下载中..."
                        state.isInstalling -> "安装中..."
                        state.rootSilentInstall -> "下载并 Root 安装"
                        else -> "下载并安装"
                    },
                    color = IosColors.Blue,
                    fontWeight = FontWeight.SemiBold
                )
            }
        },
        dismissButton = {
            if (!state.isDownloading && !state.isInstalling) {
                TextButton(onClick = onDismiss) {
                    Text("稍后再说", color = IosColors.Muted)
                }
            }
        }
    )
}

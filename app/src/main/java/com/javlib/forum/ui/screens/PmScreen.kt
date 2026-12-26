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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.data.model.PrivateMessage
import com.javlib.forum.data.model.PrivateMessageDetail
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosGroupedRow
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.theme.IosSegmentedControl
import com.javlib.forum.ui.viewmodel.PmListErrorKind
import com.javlib.forum.ui.viewmodel.PmUiState

internal enum class PmErrorAction {
    LOGIN,
    RETRY
}

internal data class PmErrorCardDisplay(
    val message: String,
    val actionLabel: String,
    val actionType: PmErrorAction
)

internal fun resolvePmErrorCardDisplay(
    error: String,
    errorKind: PmListErrorKind?
): PmErrorCardDisplay {
    return when (errorKind) {
        PmListErrorKind.LOGIN_REQUIRED -> PmErrorCardDisplay(
            message = error,
            actionLabel = "去登录并同步 Cookie",
            actionType = PmErrorAction.LOGIN
        )
        PmListErrorKind.CLOUDFLARE,
        PmListErrorKind.PARSE,
        PmListErrorKind.NETWORK,
        null -> PmErrorCardDisplay(
            message = error,
            actionLabel = "重试",
            actionType = PmErrorAction.RETRY
        )
    }
}

@Composable
fun PmScreen(
    state: PmUiState,
    onSwitchBox: (Boolean) -> Unit,
    onOpenCompose: () -> Unit,
    onCloseCompose: () -> Unit,
    onRecipientChange: (String) -> Unit,
    onSubjectChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onSendPm: () -> Unit,
    onOpenPmDetail: (PrivateMessage) -> Unit,
    onOpenLogin: () -> Unit,
    onRetry: () -> Unit = { onSwitchBox(state.pmOutbox) }
) {
    val recipient = state.pmRecipientDraft
    val subject = state.pmSubjectDraft
    val body = state.pmBodyDraft
    val isSending = state.isSendingPmCompose
    val rowKeys = remember(state.pmOutbox, state.pmList) {
        // Rows without a server ID can share the same sender and timestamp.
        val occurrences = mutableMapOf<String, Int>()
        state.pmList.map { pm ->
            val occurrence = occurrences.getOrDefault(pm.id, 0)
            occurrences[pm.id] = occurrence + 1
            "${state.pmOutbox}:$occurrence:${pm.id}"
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "站内私信",
                    color = IosColors.Label,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = if (state.pmComposeOpen) "返回列表" else "写私信",
                    color = IosColors.Blue,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable {
                        if (state.pmComposeOpen) onCloseCompose() else onOpenCompose()
                    }
                )
            }

            if (!state.pmComposeOpen) {
                IosSegmentedControl(
                    options = listOf("收件夹 (上限50)", "寄件夹"),
                    selectedIndex = if (state.pmOutbox) 1 else 0,
                    onSelect = { onSwitchBox(it == 1) }
                )
            }
        }
        IosHairline()

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(if (state.pmComposeOpen) 12.dp else 0.dp)
        ) {
            if (state.pmComposeOpen) {
                if (isSending) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(IosColors.BlueSoft)
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = IosColors.Blue
                            )
                            Text(
                                text = "正在发送私信，请稍候…（返回会关闭草稿，但不会中断已发出的请求）",
                                color = IosColors.Blue,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }
                } else if (!state.pmComposeError.isNullOrBlank()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(IosColors.RedSoft)
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text(
                                text = state.pmComposeError,
                                color = IosColors.Red,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                        }
                    }
                }
                item {
                    IosGroupedCard {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("收件人", color = IosColors.Muted, fontSize = 14.sp)
                            Box(modifier = Modifier.weight(1f)) {
                                if (recipient.isEmpty()) {
                                    Text("输入用户名", color = IosColors.Muted, fontSize = 14.sp)
                                }
                                BasicTextField(
                                    value = recipient,
                                    onValueChange = onRecipientChange,
                                    enabled = !isSending,
                                    singleLine = true,
                                    textStyle = TextStyle(color = IosColors.Label, fontSize = 14.sp),
                                    cursorBrush = SolidColor(IosColors.Blue),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        IosHairline(modifier = Modifier.padding(start = 14.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text("标题", color = IosColors.Muted, fontSize = 14.sp)
                            Box(modifier = Modifier.weight(1f)) {
                                if (subject.isEmpty()) {
                                    Text("最多 90 字", color = IosColors.Muted, fontSize = 14.sp)
                                }
                                BasicTextField(
                                    value = subject,
                                    onValueChange = { if (it.length <= 90) onSubjectChange(it) },
                                    enabled = !isSending,
                                    singleLine = true,
                                    textStyle = TextStyle(color = IosColors.Label, fontSize = 14.sp),
                                    cursorBrush = SolidColor(IosColors.Blue),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                        IosHairline(modifier = Modifier.padding(start = 14.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(180.dp)
                                .padding(14.dp)
                        ) {
                            if (body.isEmpty()) {
                                Text("输入私信正文（纯文本，最多 3000 字）", color = IosColors.Muted, fontSize = 14.sp)
                            }
                            BasicTextField(
                                value = body,
                                onValueChange = { if (it.length <= 3000) onBodyChange(it) },
                                enabled = !isSending,
                                textStyle = TextStyle(color = IosColors.Label, fontSize = 14.sp, lineHeight = 20.sp),
                                cursorBrush = SolidColor(IosColors.Blue),
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }
                item {
                    Button(
                        onClick = onSendPm,
                        enabled = !isSending,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue)
                    ) {
                        Text(
                            text = if (isSending) "发送中..." else "送出私信",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            } else {
                if (state.isLoadingPm) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 40.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(color = IosColors.Blue, strokeWidth = 2.5.dp)
                            Text(
                                if (state.pmOutbox) "正在加载寄件夹…" else "正在加载收件夹…",
                                color = IosColors.SecondaryLabel,
                                fontSize = 14.sp
                            )
                        }
                    }
                } else if (state.pmError != null) {
                    val display = resolvePmErrorCardDisplay(state.pmError, state.pmErrorKind)
                    item {
                        IosGroupedCard {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Text(display.message, color = IosColors.SecondaryLabel, fontSize = 14.sp)
                                Button(
                                    onClick = when (display.actionType) {
                                        PmErrorAction.LOGIN -> onOpenLogin
                                        PmErrorAction.RETRY -> onRetry
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue),
                                    shape = RoundedCornerShape(12.dp)
                                ) {
                                    Text(display.actionLabel, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                } else if (state.pmList.isEmpty()) {
                    item {
                        IosGroupedCard {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(32.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (state.pmOutbox) "寄件夹暂无记录" else "收件夹暂无新私信",
                                    color = IosColors.Muted,
                                    fontSize = 14.sp
                                )
                            }
                        }
                    }
                } else {
                    itemsIndexed(state.pmList, key = { index, _ -> rowKeys[index] }) { idx, pm ->
                        IosGroupedRow(idx == 0, idx == state.pmList.lastIndex) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onOpenPmDetail(pm) }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        if (pm.unread) {
                                            Box(
                                                modifier = Modifier
                                                    .size(8.dp)
                                                    .clip(CircleShape)
                                                    .background(IosColors.Blue)
                                            )
                                        }
                                        Text(
                                            text = pm.senderOrRecipient,
                                            color = IosColors.Label,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    Text(
                                        text = "${pm.date} ›",
                                        color = IosColors.Muted,
                                        fontSize = 12.sp
                                    )
                                }
                                Text(
                                    text = pm.subject,
                                    color = if (pm.unread) IosColors.Label else IosColors.Muted,
                                    fontSize = 13.sp,
                                    fontWeight = if (pm.unread) FontWeight.Medium else FontWeight.Normal,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (idx < state.pmList.lastIndex) {
                                IosHairline(modifier = Modifier.padding(start = 16.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PmComposeModalScreen(
    recipient: String,
    subject: String,
    body: String,
    isSending: Boolean,
    error: String? = null,
    onRecipientChange: (String) -> Unit,
    onSubjectChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onBack: () -> Unit,
    onSend: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "‹ 返回",
                color = IosColors.Blue,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable { onBack() }
            )
            Text(
                text = "发送私信",
                color = IosColors.Label,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = if (isSending) "发送中" else "送出",
                color = if (!isSending && recipient.isNotBlank() && subject.isNotBlank() && body.isNotBlank()) IosColors.Blue else IosColors.Muted,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(enabled = !isSending) {
                    onSend()
                }
            )
        }
        IosHairline()

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isSending) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(IosColors.BlueSoft)
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = IosColors.Blue
                        )
                        Text(
                            text = "正在发送私信，请稍候…（返回会关闭草稿，但不会中断已发出的请求）",
                            color = IosColors.Blue,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            } else if (!error.isNullOrBlank()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(IosColors.RedSoft)
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Text(
                            text = error,
                            color = IosColors.Red,
                            fontSize = 12.sp,
                            lineHeight = 17.sp
                        )
                    }
                }
            }
            item {
                IosGroupedCard {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("收件人", color = IosColors.Muted, fontSize = 14.sp)
                        Box(modifier = Modifier.weight(1f)) {
                            if (recipient.isEmpty()) {
                                Text("输入用户名", color = IosColors.Muted, fontSize = 14.sp)
                            }
                            BasicTextField(
                                value = recipient,
                                onValueChange = onRecipientChange,
                                enabled = !isSending,
                                singleLine = true,
                                textStyle = TextStyle(color = IosColors.Label, fontSize = 14.sp),
                                cursorBrush = SolidColor(IosColors.Blue),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    IosHairline(modifier = Modifier.padding(start = 14.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text("标题", color = IosColors.Muted, fontSize = 14.sp)
                        Box(modifier = Modifier.weight(1f)) {
                            if (subject.isEmpty()) {
                                Text("最多 90 字", color = IosColors.Muted, fontSize = 14.sp)
                            }
                            BasicTextField(
                                value = subject,
                                onValueChange = { if (it.length <= 90) onSubjectChange(it) },
                                enabled = !isSending,
                                singleLine = true,
                                textStyle = TextStyle(color = IosColors.Label, fontSize = 14.sp),
                                cursorBrush = SolidColor(IosColors.Blue),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    IosHairline(modifier = Modifier.padding(start = 14.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(200.dp)
                            .padding(14.dp)
                    ) {
                        if (body.isEmpty()) {
                            Text("输入私信正文（纯文本，最多 3000 字）", color = IosColors.Muted, fontSize = 14.sp)
                        }
                        BasicTextField(
                            value = body,
                            onValueChange = { if (it.length <= 3000) onBodyChange(it) },
                            enabled = !isSending,
                            textStyle = TextStyle(color = IosColors.Label, fontSize = 14.sp, lineHeight = 20.sp),
                            cursorBrush = SolidColor(IosColors.Blue),
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                }
            }
            item {
                Button(
                    onClick = onSend,
                    enabled = !isSending,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue)
                ) {
                    Text(
                        text = if (isSending) "发送中..." else "送出私信",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
fun PmDetailScreen(
    detail: PrivateMessageDetail,
    isLoading: Boolean,
    onBack: () -> Unit,
    onReply: (String, String) -> Unit,
    onDelete: (PrivateMessageDetail) -> Unit
) {
    var showDeleteConfirm by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "‹ 私信",
                color = IosColors.Blue,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.clickable { onBack() }
            )
            Text(
                text = if (detail.isOutbox) "已发送私信" else "阅读私信",
                color = IosColors.Label,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "删除",
                color = IosColors.Red,
                fontSize = 15.sp,
                modifier = Modifier.clickable(enabled = !isLoading) { showDeleteConfirm = true }
            )
        }
        IosHairline()

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                IosGroupedCard {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SelectionContainer {
                            Text(
                                text = detail.subject,
                                color = IosColors.Label,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        IosHairline()
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "${if (detail.isOutbox) "收件人" else "寄件人"}：${detail.senderOrRecipient}",
                                color = IosColors.SecondaryLabel,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            Text(
                                text = detail.date,
                                color = IosColors.Muted,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }

            item {
                IosGroupedCard {
                    if (isLoading) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(36.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            CircularProgressIndicator(color = IosColors.Blue, strokeWidth = 2.5.dp)
                        }
                    } else {
                        SelectionContainer {
                            Text(
                                text = detail.body,
                                color = IosColors.Label,
                                fontSize = 15.sp,
                                lineHeight = 22.sp,
                                modifier = Modifier.padding(16.dp)
                            )
                        }
                    }
                }
            }
        }

        if (!detail.isOutbox) {
            IosHairline()
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(IosColors.Glass)
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Button(
                    onClick = {
                        val reSubject = if (detail.subject.startsWith("Re:", ignoreCase = true) ||
                            detail.subject.startsWith("回复:") || detail.subject.startsWith("回覆:")
                        ) detail.subject else "Re: ${detail.subject}"
                        onReply(detail.senderOrRecipient, reSubject)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(44.dp),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue)
                ) {
                    Text(
                        text = "回复 ${detail.senderOrRecipient}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = IosColors.Surface,
            title = { Text("删除私信", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
            text = {
                Text(
                    text = "确定要删除这封私信吗？清理旧私信可避免收件夹达到 50 封上限。",
                    color = IosColors.SecondaryLabel,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(detail)
                    }
                ) {
                    Text("确定删除", color = IosColors.Red, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("取消", color = IosColors.Muted)
                }
            }
        )
    }
}

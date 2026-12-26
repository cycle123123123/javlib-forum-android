package com.javlib.forum.ui.screens.topic

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.data.model.ForumPost
import com.javlib.forum.ui.theme.IosColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TopicReplySheet(
    topicId: Int,
    draft: String,
    editingPost: ForumPost?,
    replyTargetPost: ForumPost?,
    isSubmittingReply: Boolean,
    replyError: String?,
    onDraftChange: (String) -> Unit,
    onClearReplyTarget: () -> Unit,
    onClearReplyError: () -> Unit,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    ModalBottomSheet(
        sheetState = sheetState,
        onDismissRequest = {
            if (!isSubmittingReply) {
                onDismiss()
            }
        },
        containerColor = IosColors.Surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "取消",
                    color = IosColors.Muted,
                    fontSize = 15.sp,
                    modifier = Modifier.clickable(enabled = !isSubmittingReply) {
                        onDismiss()
                    }
                )
                Text(
                    text = when {
                        editingPost != null -> "编辑 #${editingPost.floor} 楼"
                        replyTargetPost != null -> "回复 #${replyTargetPost.floor} 楼"
                        else -> "回复主题 #$topicId"
                    },
                    color = IosColors.Label,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (isSubmittingReply) "提交中..." else if (editingPost != null) "保存" else "发送",
                    color = if (!isSubmittingReply && draft.isNotBlank()) IosColors.Blue else IosColors.Muted,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable(enabled = !isSubmittingReply && draft.isNotBlank()) {
                        onSubmit()
                    }
                )
            }

            if (replyTargetPost != null && editingPost == null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(IosColors.BlueSoft)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "回复 #${replyTargetPost.floor} 楼 · ${replyTargetPost.author}",
                            color = IosColors.Blue,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = replyTargetPost.rawPlainText.take(60),
                            color = IosColors.SecondaryLabel,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        text = "取消对象",
                        color = IosColors.Muted,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .clickable { onClearReplyTarget() }
                            .padding(start = 8.dp)
                    )
                }
            }

            if (!replyError.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(IosColors.RedSoft)
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(text = replyError, color = IosColors.Red, fontSize = 12.sp)
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    "粗体" to "[b][/b]",
                    "隐藏" to "[hide][/hide]",
                    "贴图" to "[img][/img]",
                    "链接" to "[url=][/url]"
                ).forEach { (label, tag) ->
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(IosColors.Fill)
                            .clickable(enabled = !isSubmittingReply) { onDraftChange(draft + tag) }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text(text = label, color = IosColors.Label, fontSize = 12.sp)
                    }
                }
            }

            OutlinedTextField(
                value = draft,
                readOnly = isSubmittingReply,
                onValueChange = {
                    onDraftChange(it)
                    if (replyError != null) onClearReplyError()
                },
                placeholder = {
                    Text(
                        text = when {
                            editingPost != null -> "修改楼层内容..."
                            replyTargetPost != null -> "输入对 ${replyTargetPost.author} 的回复..."
                            else -> "输入回复内容（无验证码，支持 BBCode）"
                        },
                        fontSize = 13.sp
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp),
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = IosColors.Blue,
                    unfocusedBorderColor = IosColors.Hairline,
                    focusedContainerColor = IosColors.Background,
                    unfocusedContainerColor = IosColors.Background
                )
            )

            Button(
                onClick = onSubmit,
                enabled = !isSubmittingReply && draft.isNotBlank(),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue)
            ) {
                Text(
                    text = when {
                        isSubmittingReply -> "正在提交..."
                        editingPost != null -> "保存修改"
                        replyTargetPost != null -> "回复 ${replyTargetPost.author}"
                        else -> "发送回复"
                    },
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

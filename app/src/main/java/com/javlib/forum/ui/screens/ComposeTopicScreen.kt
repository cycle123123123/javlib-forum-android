package com.javlib.forum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.data.model.ForumBoard
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosHairline
import com.javlib.forum.ui.theme.IosSegmentedControl

@Composable
fun ComposeTopicScreen(
    boards: List<ForumBoard>,
    selectedBoardId: Int,
    title: String,
    body: String,
    isSubmitting: Boolean,
    error: String?,
    onSelectBoard: (Int) -> Unit,
    onTitleChange: (String) -> Unit,
    onBodyChange: (String) -> Unit,
    onCancel: () -> Unit,
    onPublish: () -> Unit
) {
    var modeIndex by rememberSaveable { mutableIntStateOf(0) } // 0 = edit, 1 = preview
    val canPublish = !isSubmitting && title.isNotBlank() && body.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
            .imePadding()
    ) {
        // iOS Modal Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "取消",
                color = IosColors.Blue,
                fontSize = 15.sp,
                modifier = Modifier.clickable { onCancel() }
            )
            Text(
                text = "发表新主题",
                color = IosColors.Label,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.clickable(enabled = canPublish) {
                    onPublish()
                }
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = IosColors.Blue
                    )
                }
                Text(
                    text = if (isSubmitting) "发布中..." else "发布",
                    color = if (canPublish) IosColors.Blue else IosColors.Muted,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        IosHairline()

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (isSubmitting) {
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
                        text = "正在发布新主题，请稍候…（取消会关闭草稿，但不会中断已发出的请求）",
                        color = IosColors.Blue,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
            } else if (!error.isNullOrBlank()) {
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

            // Board Picker Card
            IosGroupedCard {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "选择发布版块",
                        color = IosColors.Muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        boards.filter { it.id != 10 }.forEach { board ->
                            val selected = board.id == selectedBoardId
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(if (selected) IosColors.Blue else IosColors.Fill)
                                    .clickable(enabled = !isSubmitting) { onSelectBoard(board.id) }
                                    .padding(horizontal = 14.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = board.name,
                                    color = if (selected) Color.White else IosColors.SecondaryLabel,
                                    fontSize = 13.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                )
                            }
                        }
                    }
                }
            }

            IosSegmentedControl(
                options = listOf("编辑正文", "实时预览"),
                selectedIndex = modeIndex,
                onSelect = { modeIndex = it }
            )

            // Title & Body Grouped Card
            IosGroupedCard {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        if (title.isEmpty()) {
                            Text("输入主题标题（最多 60 字）", color = IosColors.Muted, fontSize = 14.sp)
                        }
                        BasicTextField(
                            value = title,
                            onValueChange = onTitleChange,
                            enabled = !isSubmitting,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = IosColors.Label,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            ),
                            cursorBrush = SolidColor(IosColors.Blue),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text(
                        text = "${title.length}/60",
                        color = IosColors.Muted,
                        fontSize = 12.sp
                    )
                }

                IosHairline(modifier = Modifier.padding(start = 14.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (modeIndex == 0) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 200.dp)
                        ) {
                            if (body.isEmpty()) {
                                Text(
                                    text = "输入正文内容（支持 BBCode，无图形验证码）...",
                                    color = IosColors.Muted,
                                    fontSize = 14.sp
                                )
                            }
                            BasicTextField(
                                value = body,
                                onValueChange = onBodyChange,
                                enabled = !isSubmitting,
                                textStyle = TextStyle(
                                    color = IosColors.Label,
                                    fontSize = 14.sp,
                                    lineHeight = 21.sp
                                ),
                                cursorBrush = SolidColor(IosColors.Blue),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 200.dp)
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 200.dp)
                        ) {
                            Text(
                                text = body
                                    .replace(Regex("\\[/?(b|i|u|code|url[^\\]]*|img)\\]", RegexOption.IGNORE_CASE), "")
                                    .replace(Regex("\\[hide\\]([\\s\\S]*?)\\[/hide\\]", RegexOption.IGNORE_CASE), "\n🔒 隐藏内容：$1\n")
                                    .ifBlank { "暂无正文内容" },
                                color = IosColors.Label,
                                fontSize = 14.sp,
                                lineHeight = 21.sp
                            )
                        }
                    }
                    Text(
                        text = "${body.length}/18000 · 原生直发，无图形验证码",
                        color = IosColors.Muted,
                        fontSize = 12.sp
                    )
                }
            }
        }

        // BBCode Accessory Toolbar
        IosHairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(IosColors.Glass)
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            listOf(
                "粗体" to "[b][/b]",
                "斜体" to "[i][/i]",
                "下划线" to "[u][/u]",
                "链接" to "[url=][/url]",
                "贴图" to "[img][/img]",
                "代码" to "[code][/code]",
                "隐藏" to "[hide][/hide]"
            ).forEach { (label, tag) ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(IosColors.Surface)
                        .clickable(enabled = !isSubmitting) {
                            if (body.length + tag.length <= 18000) {
                                onBodyChange(body + tag)
                            }
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = label,
                        color = if (isSubmitting) IosColors.Muted else IosColors.Label,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

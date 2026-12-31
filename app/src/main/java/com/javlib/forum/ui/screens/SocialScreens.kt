package com.javlib.forum.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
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
import com.javlib.forum.data.model.BlacklistPage
import com.javlib.forum.data.model.CommentedItem
import com.javlib.forum.data.model.CommentedListPage
import com.javlib.forum.data.model.FavUsersPage
import com.javlib.forum.data.model.SignaturePage
import com.javlib.forum.data.model.SocialUserItem
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosGroupedCard
import com.javlib.forum.ui.theme.IosGroupedRow
import com.javlib.forum.ui.theme.IosHairline

@Composable
private fun SocialTopBar(
    title: String,
    onBack: () -> Unit,
    trailingText: String? = null,
    trailingEnabled: Boolean = true,
    onTrailingClick: (() -> Unit)? = null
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
            text = "‹ 我的",
            color = IosColors.Blue,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.clickable { onBack() }
        )
        Text(
            text = title,
            color = IosColors.Label,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        if (trailingText != null && onTrailingClick != null) {
            Text(
                text = trailingText,
                color = if (trailingEnabled) IosColors.Blue else IosColors.Muted,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable(enabled = trailingEnabled) { onTrailingClick() }
            )
        } else {
            Text(text = "    ", fontSize = 15.sp)
        }
    }
    IosHairline()
}

@Composable
fun FavUsersScreen(
    page: FavUsersPage?,
    isLoading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenUserProfile: (String) -> Unit,
    onPmUser: (String) -> Unit,
    onRemoveUser: (SocialUserItem) -> Unit,
    isMutating: Boolean = false
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        SocialTopBar(
            title = "关注的坛友",
            onBack = onBack,
            trailingText = "刷新",
            onTrailingClick = onRefresh
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.Top
        ) {
            if (isLoading && page == null) {
                item { LoadingCenter() }
            } else if (error != null) {
                item { ErrorCard(error, onRefresh) }
            } else if (page == null || page.users.isEmpty()) {
                item { EmptyCard("你还没有关注任何坛友") }
            } else {
                item {
                    Text(
                        text = "共关注 ${page.users.size} 位坛友",
                        color = IosColors.Muted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
                itemsIndexed(page.users, key = { index, user -> "${user.username}:$index" }) { idx, user ->
                    IosGroupedRow(idx == 0, idx == page.users.lastIndex, Modifier.padding(top = if (idx == 0) 12.dp else 0.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable { onOpenUserProfile(user.username) }
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(36.dp)
                                        .clip(CircleShape)
                                        .background(IosColors.BlueSoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = user.username.take(1).uppercase(),
                                        color = IosColors.Blue,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                Column {
                                    Text(
                                        text = user.username,
                                        color = IosColors.Label,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (user.subtitle.isNotBlank()) {
                                        Text(
                                            text = user.subtitle,
                                            color = IosColors.Muted,
                                            fontSize = 12.sp
                                        )
                                    }
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(
                                    text = "私信",
                                    color = IosColors.Blue,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clickable { onPmUser(user.username) }
                                )
                                Text(
                                    text = "取关",
                                    color = if (!isMutating) IosColors.Red else IosColors.Muted,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clickable(enabled = !isMutating) { onRemoveUser(user) }
                                )
                            }
                        }
                        if (idx < page.users.lastIndex) {
                            IosHairline(modifier = Modifier.padding(start = 64.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SignatureScreen(
    page: SignaturePage?,
    isLoading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onSave: (String) -> Unit,
    isMutating: Boolean = false
) {
    val isBusy = isLoading || isMutating
    var draft by remember(page?.currentSignature) { mutableStateOf(page?.currentSignature.orEmpty()) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
            .imePadding()
    ) {
        SocialTopBar(
            title = "论坛个性签名",
            onBack = onBack,
            trailingText = if (isBusy) "保存中" else "保存",
            trailingEnabled = !isBusy && page != null,
            onTrailingClick = { onSave(draft) }
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (isLoading && page == null) {
                item { LoadingCenter() }
            } else if (error != null) {
                item { ErrorCard(error, onRefresh) }
            } else if (page != null) {
                item {
                    Text(
                        text = "签名会显示在你的论坛发帖与楼层底部",
                        color = IosColors.Muted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 4.dp)
                    )
                }
                item {
                    IosGroupedCard {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(160.dp)
                            ) {
                                if (draft.isEmpty()) {
                                    Text(
                                        text = "输入你的论坛个性签名...",
                                        color = IosColors.Muted,
                                        fontSize = 14.sp
                                    )
                                }
                                BasicTextField(
                                    value = draft,
                                    enabled = !isBusy,
                                    onValueChange = { if (it.length <= page.maxLength) draft = it },
                                    textStyle = TextStyle(
                                        color = IosColors.Label,
                                        fontSize = 14.sp,
                                        lineHeight = 21.sp
                                    ),
                                    cursorBrush = SolidColor(IosColors.Blue),
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                            IosHairline()
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "清空签名",
                                    color = IosColors.Red,
                                    fontSize = 12.sp,
                                    modifier = Modifier.clickable(enabled = !isBusy) { draft = "" }
                                )
                                Text(
                                    text = "${draft.length} / ${page.maxLength}",
                                    color = IosColors.Muted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                    }
                }
                item {
                    Button(
                        onClick = { onSave(draft) },
                        enabled = !isBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp),
                        shape = RoundedCornerShape(14.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue)
                    ) {
                        Text(
                            text = if (isBusy) "正在保存..." else "保存个性签名",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun BlacklistScreen(
    page: BlacklistPage?,
    isLoading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onAddUser: (String) -> Unit,
    onRemoveUser: (SocialUserItem) -> Unit,
    isMutating: Boolean = false
) {
    val isBusy = isLoading || isMutating
    var inputUser by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
            .imePadding()
    ) {
        SocialTopBar(
            title = "黑名单管理",
            onBack = onBack,
            trailingText = "刷新",
            onTrailingClick = onRefresh
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.Top
        ) {
            if (isLoading && page == null) {
                item { LoadingCenter() }
            } else if (error != null) {
                item { ErrorCard(error, onRefresh) }
            } else if (page != null) {
                // Add user card
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "添加屏蔽用户",
                            color = IosColors.Muted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 4.dp)
                        )
                        IosGroupedCard {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    if (inputUser.isEmpty()) {
                                        Text("输入要屏蔽的用户名", color = IosColors.Muted, fontSize = 14.sp)
                                    }
                                    BasicTextField(
                                        value = inputUser,
                                        onValueChange = { inputUser = it },
                                        singleLine = true,
                                        textStyle = TextStyle(color = IosColors.Label, fontSize = 14.sp),
                                        cursorBrush = SolidColor(IosColors.Blue),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (inputUser.isNotBlank() && !isBusy) IosColors.Red else IosColors.Fill)
                                        .clickable(enabled = inputUser.isNotBlank() && !isBusy) {
                                            val target = inputUser.trim()
                                            inputUser = ""
                                            onAddUser(target)
                                        }
                                        .padding(horizontal = 14.dp, vertical = 7.dp)
                                ) {
                                    Text(
                                        text = "屏蔽",
                                        color = if (inputUser.isNotBlank() && !isBusy) Color.White else IosColors.Muted,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }

                // Blocked users list
                item {
                    Text(
                        text = "已屏蔽列表 (${page.users.size})",
                        color = IosColors.Muted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 14.dp)
                    )
                }

                if (page.users.isEmpty()) {
                    item {
                        Spacer(Modifier.height(14.dp))
                        EmptyCard("黑名单中暂无任何用户")
                    }
                } else {
                    itemsIndexed(page.users, key = { index, user -> "${user.username}:$index" }) { idx, user ->
                        IosGroupedRow(idx == 0, idx == page.users.lastIndex, Modifier.padding(top = if (idx == 0) 14.dp else 0.dp)) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 13.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = user.username,
                                        color = IosColors.Label,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    if (user.subtitle.isNotBlank()) {
                                        Text(user.subtitle, color = IosColors.Muted, fontSize = 12.sp)
                                    }
                                }
                                Text(
                                    text = "移除",
                                    color = if (!isMutating) IosColors.Red else IosColors.Muted,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    modifier = Modifier.clickable(enabled = !isMutating) { onRemoveUser(user) }
                                )
                            }
                            if (idx < page.users.lastIndex) {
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
fun CommentedListScreen(
    page: CommentedListPage?,
    isLoading: Boolean,
    error: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onLoadPage: (Int) -> Unit,
    onOpenItem: (CommentedItem) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(IosColors.Background)
    ) {
        SocialTopBar(
            title = "我的讨论记录",
            onBack = onBack,
            trailingText = "刷新",
            onTrailingClick = onRefresh
        )

        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.Top
        ) {
            if (isLoading && page == null) {
                item { LoadingCenter() }
            } else if (error != null) {
                item { ErrorCard(error, onRefresh) }
            } else if (page == null || page.items.isEmpty()) {
                item { EmptyCard("暂时还没有参与讨论过的记录") }
            } else {
                itemsIndexed(page.items, key = { index, item -> "${item.id}:$index" }) { idx, item ->
                    IosGroupedRow(idx == 0, idx == page.items.lastIndex) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onOpenItem(item) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = item.title,
                                color = IosColors.Label,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (item.timestamp.isNotBlank()) {
                                Text(
                                    text = item.timestamp,
                                    color = IosColors.Muted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        if (idx < page.items.lastIndex) {
                            IosHairline(modifier = Modifier.padding(start = 16.dp))
                        }
                    }
                }

                if (page.totalPages > 1) {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "‹ 上一页",
                                color = if (page.currentPage > 1) IosColors.Blue else IosColors.Muted,
                                fontSize = 14.sp,
                                modifier = Modifier
                                    .clickable(enabled = page.currentPage > 1) {
                                        onLoadPage(page.currentPage - 1)
                                    }
                                    .padding(8.dp)
                            )
                            Text(
                                text = "第 ${page.currentPage} / ${page.totalPages} 页",
                                color = IosColors.Muted,
                                fontSize = 13.sp
                            )
                            Text(
                                text = "下一页 ›",
                                color = if (page.hasNextPage) IosColors.Blue else IosColors.Muted,
                                fontSize = 14.sp,
                                modifier = Modifier
                                    .clickable(enabled = page.hasNextPage) {
                                        onLoadPage(page.currentPage + 1)
                                    }
                                    .padding(8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoadingCenter() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        contentAlignment = Alignment.Center
    ) {
        CircularProgressIndicator(color = IosColors.Blue, strokeWidth = 2.5.dp)
    }
}

@Composable
private fun EmptyCard(message: String) {
    IosGroupedCard(Modifier.padding(top = 12.dp)) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(32.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text = message, color = IosColors.Muted, fontSize = 14.sp)
        }
    }
}

@Composable
private fun ErrorCard(message: String, onRetry: () -> Unit) {
    IosGroupedCard {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(text = message, color = IosColors.SecondaryLabel, fontSize = 14.sp)
            Button(
                onClick = onRetry,
                colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue),
                shape = RoundedCornerShape(10.dp)
            ) {
                Text("重试", fontSize = 13.sp)
            }
        }
    }
}

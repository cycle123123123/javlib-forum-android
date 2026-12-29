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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.ui.theme.IosColors
import com.javlib.forum.ui.theme.IosHairline

@Composable
internal fun CatalogInlineErrorBanner(
    message: String,
    isCloudflareError: Boolean,
    onRetry: () -> Unit,
    onVerify: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(IosColors.RedSoft)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = message,
            color = IosColors.Red,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onRetry, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
            Text("重试", color = IosColors.Blue, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        if (isCloudflareError) {
            TextButton(onClick = onVerify, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)) {
                Text("验证", color = IosColors.Orange, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}


internal fun rankBadgeColors(rank: Int): Pair<Color, Color>? = when (rank) {
    1 -> Color(0xFFFFC93C) to Color(0xFF3A2A00)
    2 -> Color(0xFFD5D9E0) to Color(0xFF22252A)
    3 -> Color(0xFFD99457) to Color(0xFF2D1600)
    else -> null
}


@Composable
internal fun CatalogChip(
    label: String,
    accent: Boolean = false,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (accent) IosColors.Blue.copy(alpha = 0.12f) else IosColors.Fill)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            color = if (accent) IosColors.Blue else IosColors.Label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium
        )
    }
}

@Composable
internal fun CatalogPaginationBar(
    currentPage: Int,
    totalPages: Int,
    hasNextPage: Boolean,
    enabled: Boolean,
    onLoadPage: (Int) -> Unit
) {
    val safeTotal = totalPages.coerceAtLeast(currentPage)
    var showJump by remember { mutableStateOf(false) }
    var jumpInput by remember { mutableStateOf(currentPage.toString()) }

    if (showJump) {
        JumpPageDialog(
            currentPage = currentPage,
            totalPages = safeTotal,
            jumpInput = jumpInput,
            firstPageLabel = "首页",
            onInputChange = { jumpInput = it },
            onDismiss = { showJump = false },
            onLoadPage = onLoadPage
        )
    }

    Column(modifier = Modifier.fillMaxWidth().background(IosColors.Glass)) {
        IosHairline()
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(
                onClick = { onLoadPage((currentPage - 1).coerceAtLeast(1)) },
                enabled = enabled && currentPage > 1
            ) {
                Icon(Icons.Rounded.ChevronLeft, contentDescription = null, modifier = Modifier.size(18.dp))
                Text("上一页", fontSize = 13.sp)
            }
            Text(
                text = "$currentPage / $safeTotal",
                color = IosColors.Blue,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = enabled && safeTotal > 1) {
                        jumpInput = currentPage.toString()
                        showJump = true
                    }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            )
            TextButton(
                onClick = { onLoadPage(currentPage + 1) },
                enabled = enabled && (hasNextPage || currentPage < safeTotal)
            ) {
                Text("下一页", fontSize = 13.sp)
                Icon(Icons.Rounded.ChevronRight, contentDescription = null, modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
internal fun CatalogLoadingState() {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            CircularProgressIndicator(color = IosColors.Blue)
            Text("加载中...", color = IosColors.Muted, fontSize = 13.sp)
        }
    }
}

@Composable
internal fun CatalogEmptyState(message: String) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = message,
            color = IosColors.Muted,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(24.dp)
        )
    }
}

@Composable
internal fun CatalogErrorState(
    message: String,
    isCloudflareError: Boolean = false,
    onRetry: () -> Unit,
    onVerify: () -> Unit
) {
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            Text(
                text = message,
                color = IosColors.Muted,
                fontSize = 14.sp,
                textAlign = TextAlign.Center
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onRetry,
                    colors = ButtonDefaults.buttonColors(containerColor = IosColors.Blue)
                ) {
                    Text("重试")
                }
                if (isCloudflareError) {
                    Button(
                        onClick = onVerify,
                        colors = ButtonDefaults.buttonColors(containerColor = IosColors.Orange)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("去验证")
                    }
                }
            }
        }
    }
}

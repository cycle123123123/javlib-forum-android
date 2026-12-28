package com.javlib.forum.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.javlib.forum.ui.theme.IosColors

@Composable
internal fun JumpPageDialog(
    currentPage: Int,
    totalPages: Int,
    jumpInput: String,
    firstPageLabel: String,
    onInputChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onLoadPage: (Int) -> Unit
) {
    val performJump = {
        val target = jumpInput.toIntOrNull()?.coerceIn(1, totalPages) ?: currentPage
        onDismiss()
        onLoadPage(target)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = IosColors.Surface,
        title = { Text("快速跳页", fontWeight = FontWeight.Bold, fontSize = 17.sp) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "请输入页码（1 ~ ${totalPages}）",
                    color = IosColors.Muted,
                    fontSize = 13.sp
                )
                OutlinedTextField(
                    value = jumpInput,
                    onValueChange = { value -> onInputChange(value.filter { it.isDigit() }) },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(
                        textAlign = TextAlign.Center,
                        fontWeight = FontWeight.SemiBold
                    ),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Go
                    ),
                    keyboardActions = KeyboardActions(onGo = { performJump() }),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            onDismiss()
                            onLoadPage(1)
                        }
                    ) {
                        Text(firstPageLabel, color = IosColors.Blue)
                    }
                    TextButton(
                        onClick = {
                            onDismiss()
                            onLoadPage(totalPages)
                        }
                    ) {
                        Text("直达末页 (${totalPages})", color = IosColors.Blue)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = performJump) {
                Text("跳转", color = IosColors.Blue, fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = IosColors.Muted)
            }
        }
    )
}

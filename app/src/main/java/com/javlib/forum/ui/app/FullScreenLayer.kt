package com.javlib.forum.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.javlib.forum.ui.theme.IosColors

@Composable
internal fun FullScreenLayer(content: @Composable BoxScope.() -> Unit) {
    Surface(modifier = Modifier.fillMaxSize(), color = IosColors.Background) {
        Box(
            modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
            content = content
        )
    }
}

package com.javlib.forum.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

data class IosPalette(
    val background: Color,
    val surface: Color,
    val glass: Color,
    val fill: Color,
    val hairline: Color,
    val label: Color,
    val secondaryLabel: Color,
    val muted: Color,
    val blue: Color,
    val blueSoft: Color,
    val red: Color,
    val redSoft: Color,
    val green: Color,
    val greenSoft: Color,
    val orange: Color,
    val orangeSoft: Color,
    val indigo: Color,
    val quoteBg: Color
)

private val LightIosPalette = IosPalette(
    background = Color(0xFFF2F2F7),
    surface = Color(0xFFFFFFFF),
    glass = Color(0xF0F9F9F9),
    fill = Color(0x1F767680),
    hairline = Color(0x213C3C43),
    label = Color(0xFF000000),
    secondaryLabel = Color(0xFF3C3C43),
    muted = Color(0xFF8E8E93),
    blue = Color(0xFF007AFF),
    blueSoft = Color(0x1F007AFF),
    red = Color(0xFFFF3B30),
    redSoft = Color(0x1FFF3B30),
    green = Color(0xFF34C759),
    greenSoft = Color(0x2234C759),
    orange = Color(0xFFFF9500),
    orangeSoft = Color(0x22FF9500),
    indigo = Color(0xFF5856D6),
    quoteBg = Color(0xFFF2F2F7)
)

private val DarkIosPalette = IosPalette(
    background = Color(0xFF000000),
    surface = Color(0xFF1C1C1E),
    glass = Color(0xF01C1C1E),
    fill = Color(0x3D767680),
    hairline = Color(0x73545458),
    label = Color(0xFFFFFFFF),
    secondaryLabel = Color(0xFFEBEBF5),
    muted = Color(0xFF8E8E93),
    blue = Color(0xFF0A84FF),
    blueSoft = Color(0x2E0A84FF),
    red = Color(0xFFFF453A),
    redSoft = Color(0x2EFF453A),
    green = Color(0xFF30D158),
    greenSoft = Color(0x2E30D158),
    orange = Color(0xFFFF9F0A),
    orangeSoft = Color(0x2EFF9F0A),
    indigo = Color(0xFF5E5CE6),
    quoteBg = Color(0xFF2C2C2E)
)

object IosColors {
    private var current by mutableStateOf(LightIosPalette)

    fun setDark(dark: Boolean) {
        current = if (dark) DarkIosPalette else LightIosPalette
    }

    val Background: Color get() = current.background
    val Surface: Color get() = current.surface
    val Glass: Color get() = current.glass
    val Fill: Color get() = current.fill
    val Hairline: Color get() = current.hairline
    val Label: Color get() = current.label
    val SecondaryLabel: Color get() = current.secondaryLabel
    val Muted: Color get() = current.muted
    val Blue: Color get() = current.blue
    val BlueSoft: Color get() = current.blueSoft
    val Red: Color get() = current.red
    val RedSoft: Color get() = current.redSoft
    val Green: Color get() = current.green
    val GreenSoft: Color get() = current.greenSoft
    val Orange: Color get() = current.orange
    val OrangeSoft: Color get() = current.orangeSoft
    val Indigo: Color get() = current.indigo
    val QuoteBg: Color get() = current.quoteBg
}

private val IosLightColorScheme = lightColorScheme(
    primary = LightIosPalette.blue,
    onPrimary = Color.White,
    background = LightIosPalette.background,
    onBackground = LightIosPalette.label,
    surface = LightIosPalette.surface,
    onSurface = LightIosPalette.label,
    surfaceVariant = LightIosPalette.background,
    onSurfaceVariant = LightIosPalette.muted,
    outline = LightIosPalette.hairline,
    error = LightIosPalette.red
)

private val IosDarkColorScheme = darkColorScheme(
    primary = DarkIosPalette.blue,
    onPrimary = Color.White,
    background = DarkIosPalette.background,
    onBackground = DarkIosPalette.label,
    surface = DarkIosPalette.surface,
    onSurface = DarkIosPalette.label,
    surfaceVariant = DarkIosPalette.background,
    onSurfaceVariant = DarkIosPalette.muted,
    outline = DarkIosPalette.hairline,
    error = DarkIosPalette.red
)

@Composable
fun IosLightTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    IosColors.setDark(darkTheme)
    MaterialTheme(
        colorScheme = if (darkTheme) IosDarkColorScheme else IosLightColorScheme,
        content = content
    )
}

@Composable
fun IosGroupedCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = IosColors.Surface,
        shadowElevation = 0.5.dp
    ) {
        Column(content = content)
    }
}

@Composable
fun IosGroupedRow(
    first: Boolean,
    last: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    val top = if (first) 16.dp else 0.dp
    val bottom = if (last) 16.dp else 0.dp
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(top, top, bottom, bottom),
        color = IosColors.Surface
    ) {
        Column(content = content)
    }
}

@Composable
fun IosHairline(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        thickness = 0.5.dp,
        color = IosColors.Hairline
    )
}

@Composable
fun IosSegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(IosColors.Fill)
            .padding(2.dp)
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (selected) {
                            Modifier
                                .shadow(1.5.dp, RoundedCornerShape(8.dp))
                                .clip(RoundedCornerShape(8.dp))
                                .background(IosColors.Surface)
                        } else {
                            Modifier.clip(RoundedCornerShape(8.dp))
                        }
                    )
                    .clickable { onSelect(index) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = IosColors.Label
                )
            }
        }
    }
}

@Composable
fun IosSearchBar(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    onSearch: () -> Unit = {},
    onClear: () -> Unit = { onValueChange("") }
) {
    val focusManager = LocalFocusManager.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(IosColors.Fill)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Rounded.Search,
            contentDescription = "搜索",
            tint = IosColors.Muted,
            modifier = Modifier.padding(end = 6.dp)
        )
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    color = IosColors.Muted,
                    fontSize = 14.sp
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(
                    onSearch = {
                        focusManager.clearFocus()
                        onSearch()
                    }
                ),
                textStyle = TextStyle(
                    color = IosColors.Label,
                    fontSize = 14.sp
                ),
                cursorBrush = SolidColor(IosColors.Blue),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (value.isNotEmpty()) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "清除",
                tint = IosColors.Muted,
                modifier = Modifier
                    .clickable {
                        focusManager.clearFocus()
                        onClear()
                    }
                    .padding(start = 6.dp)
            )
        }
    }
}

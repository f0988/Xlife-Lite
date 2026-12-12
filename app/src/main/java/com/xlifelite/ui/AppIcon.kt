package com.xlifelite.ui

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import com.itos.coui.theme.CouiTheme

/**
 * 轻量图标组件。
 *
 * COUI-Kit 17.0.0 的核心包不包含图标 Composable，
 * 这里直接用 Compose 的矢量绘制，并默认继承 COUI 内容色。
 */
@Composable
fun AppIcon(
    imageVector: ImageVector,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color = CouiTheme.colorScheme.onSurface,
) {
    val painter = rememberVectorPainter(imageVector)
    Image(
        painter = painter,
        contentDescription = contentDescription,
        modifier = modifier,
        colorFilter = remember(tint) {
            if (tint.isSpecified) ColorFilter.tint(tint) else null
        },
    )
}

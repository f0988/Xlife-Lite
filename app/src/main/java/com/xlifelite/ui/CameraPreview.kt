package com.xlifelite.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * 全屏预览。直接绘制 Bitmap，按传感器角度旋转，并可水平镜像。
 *
 * 用 Canvas 而不是 Image + graphicsLayer，是为了在 90°/270° 时
 * 按旋转后的外接矩形重新计算缩放，避免画面被裁掉。
 */
@Composable
fun CameraPreview(
    bitmap: Bitmap?,
    rotation: Int,
    mirror: Boolean,
    modifier: Modifier = Modifier,
    zoom: Float = 1f,
    pan: Offset = Offset.Zero,
    showGrid: Boolean = false,
) {
    val image: ImageBitmap? = remember(bitmap) { bitmap?.asImageBitmap() }
    Canvas(modifier.background(Color.Black)) {
        val source = image ?: return@Canvas
        val w = source.width.toFloat()
        val h = source.height.toFloat()
        if (w <= 0f || h <= 0f) return@Canvas

        val radians = Math.toRadians(rotation.toDouble())
        val cosValue = abs(cos(radians)).toFloat()
        val sinValue = abs(sin(radians)).toFloat()
        val rotatedWidth = w * cosValue + h * sinValue
        val rotatedHeight = w * sinValue + h * cosValue
        if (rotatedWidth <= 0f || rotatedHeight <= 0f) return@Canvas

        val baseScale = min(size.width / rotatedWidth, size.height / rotatedHeight)
        val scale = baseScale * zoom.coerceAtLeast(1f)
        val centerX = size.width / 2f + pan.x
        val centerY = size.height / 2f + pan.y

        withTransform({
            translate(centerX, centerY)
            rotate(rotation.toFloat(), pivot = Offset.Zero)
            scale(scale, scale, pivot = Offset.Zero)
            if (mirror) {
                scale(-1f, 1f, pivot = Offset.Zero)
            }
            translate(-w / 2f, -h / 2f)
        }) {
            drawImage(
                image = source,
                srcOffset = IntOffset.Zero,
                srcSize = IntSize(source.width, source.height),
                dstOffset = IntOffset.Zero,
                dstSize = IntSize(source.width, source.height),
                filterQuality = FilterQuality.Medium,
            )
        }

        if (showGrid) {
            val thin = 1.dp.toPx()
            val gridColor = Color.White.copy(alpha = 0.22f)
            val centerColor = Color.White.copy(alpha = 0.48f)
            for (i in 1..2) {
                val x = size.width * i / 3f
                val y = size.height * i / 3f
                drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), thin)
                drawLine(gridColor, Offset(0f, y), Offset(size.width, y), thin)
            }
            val cross = 14.dp.toPx()
            drawLine(
                centerColor,
                Offset(size.width / 2f - cross, size.height / 2f),
                Offset(size.width / 2f + cross, size.height / 2f),
                thin,
            )
            drawLine(
                centerColor,
                Offset(size.width / 2f, size.height / 2f - cross),
                Offset(size.width / 2f, size.height / 2f + cross),
                thin,
            )
        }
    }
}

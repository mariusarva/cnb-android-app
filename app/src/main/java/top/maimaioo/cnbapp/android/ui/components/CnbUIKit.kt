package top.maimaioo.cnbapp.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** KSU 风卡片底色：深色 1C1C1E，浅色 FFFFFF。 */
@Composable
fun cnbCardColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF1C1C1E) else Color(0xFFFFFFFF)

/** KSU 风实心圆角卡片：无玻璃、无描边。 */
@Composable
fun CnbSolidCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = RoundedCornerShape(cornerRadius)
    var surface = modifier.clip(shape).background(cnbCardColor(), shape)
    if (onClick != null) surface = surface.clickable(onClick = onClick)
    Column(modifier = surface.padding(contentPadding), content = content)
}

/**
 * 轻量环境光晕：只画不响应点击，供玻璃底栏 backdrop 采样出彩色模糊。
 * 上方渐隐、下半屏更强；使用主色与紫/青补色光斑。
 */
@Composable
fun CnbAmbientGlow(modifier: Modifier = Modifier) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val primary = MaterialTheme.colorScheme.primary
    val primaryAlpha = if (dark) 0.30f else 0.18f
    val violetAlpha = if (dark) 0.24f else 0.14f
    val topAlpha = if (dark) 0.14f else 0.08f
    Box(
        modifier.drawWithCache {
            val w = size.width.coerceAtLeast(1f)
            val h = size.height.coerceAtLeast(1f)
            val bottomRight = Brush.radialGradient(
                colors = listOf(primary.copy(alpha = primaryAlpha), primary.copy(alpha = 0f)),
                center = Offset(w * 0.82f, h * 0.86f),
                radius = w * 0.62f,
            )
            val bottomLeft = Brush.radialGradient(
                colors = listOf(
                    Color(0xFF7C4DFF).copy(alpha = violetAlpha),
                    Color(0xFF7C4DFF).copy(alpha = 0f),
                ),
                center = Offset(w * 0.12f, h * 0.96f),
                radius = w * 0.60f,
            )
            val top = Brush.radialGradient(
                colors = listOf(
                    primary.copy(alpha = topAlpha),
                    Color(0xFF00BCD4).copy(alpha = 0f),
                ),
                center = Offset(w * 0.5f, h * 0.02f),
                radius = w * 0.55f,
            )
            val fade = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color.Black),
                startY = h * 0.20f,
                endY = h * 0.55f,
            )
            val layerPaint = Paint()
            onDrawWithContent {
                drawContent()
                val canvas = drawContext.canvas
                canvas.saveLayer(Rect(0f, 0f, w, h), layerPaint)
                drawRect(bottomRight)
                drawRect(bottomLeft)
                drawRect(top)
                drawRect(brush = fade, blendMode = BlendMode.DstIn)
                canvas.restore()
            }
        }
    )
}

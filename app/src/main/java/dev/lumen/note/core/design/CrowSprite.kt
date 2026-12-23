package dev.lumen.note.core.design

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * P9：深色模式顶栏灯上的访客——**乌鸦**（预烘贴图，同 [BirdSprite] 的手法）。
 *
 * 用户原话：*「左上角的铃铛，在深色模式可以换一下，换为灯，类似西式的灯，
 * 来的也不是鸟，而是乌鸦，需要注意彩度和明度的问题，制作有区分性」*。
 *
 * 为什么不用纯黑：深色背景 `#1F1F1D` 上的纯黑乌鸦等于看不见。
 * 这里选的是**带蓝紫倾向的板岩灰**（`#5A6480`，相对亮度 0.13，对深底对比 2.8:1），
 * 轮廓线 / 翅缘用亮一档的 `#8E98B3`（5.7:1），眼睛是暖黄 `#F0E0A8`（12.5:1）——
 * 三档明度 + 彩度把它从深底上「抠」出来，又不至于像贴纸。
 *
 * 尺寸与 [BirdSprite] 相同（44×30），`DoorbellBell` 里可以原样替换。
 */
object CrowSprite {

    const val WIDTH = 44
    const val HEIGHT = 30

    /** 明度/彩度三档（文档与测试引用这三条，不在别处硬编码）。 */
    const val BODY_HEX = 0xFF5A6480
    const val RIM_HEX = 0xFF8E98B3
    const val EYE_HEX = 0xFFF0E0A8

    private var cached: ImageBitmap? = null

    fun image(): ImageBitmap = cached ?: bake().also { cached = it }

    internal fun resetForTest() {
        cached = null
    }

    private fun bake(): ImageBitmap {
        val bitmap = ImageBitmap(WIDTH, HEIGHT)
        val canvas = Canvas(bitmap)
        val body = Color(BODY_HEX)
        val rim = Color(RIM_HEX)
        val eye = Color(EYE_HEX)
        val deep = Color(0xFF3B4156)

        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = canvas,
            size = Size(WIDTH.toFloat(), HEIGHT.toFloat()),
        ) {
            // 尾（比小鸟更长更尖——鸦尾是楔形）
            drawPath(
                Path().apply {
                    moveTo(10f, 17f); lineTo(0f, 10f); lineTo(3f, 19f); lineTo(10f, 22f); close()
                },
                deep,
            )
            // 身体：板岩灰的宽椭圆
            drawOval(body, topLeft = Offset(7f, 9f), size = Size(28f, 16f))
            // 腹部/翅缘的亮面（明度档，勾出轮廓）
            drawOval(rim, topLeft = Offset(12f, 19f), size = Size(20f, 5f))
            drawOval(rim.copy(alpha = 0.55f), topLeft = Offset(12f, 11f), size = Size(18f, 6f))
            // 头
            drawCircle(body, radius = 7f, center = Offset(32f, 10f))
            drawCircle(rim.copy(alpha = 0.45f), radius = 3f, center = Offset(35f, 8f))
            // 喙：粗、尖、朝右（乌鸦）
            drawPath(
                Path().apply { moveTo(37f, 9f); lineTo(44f, 12f); lineTo(37f, 14f); close() },
                rim,
            )
            // 眼：暖黄小点，深底上最亮的那一笔
            drawCircle(eye, radius = 1.6f, center = Offset(33f, 9.2f))
            drawCircle(deep, radius = 0.7f, center = Offset(33.2f, 9.2f))
            // 腿 / 爪（抓在灯沿上）
            drawLine(deep, Offset(20f, 24f), Offset(20f, 29f), strokeWidth = 1.2f)
            drawLine(deep, Offset(26f, 24f), Offset(26f, 29f), strokeWidth = 1.2f)
            drawLine(deep, Offset(20f, 29f), Offset(17f, 29f), strokeWidth = 1.2f)
            drawLine(deep, Offset(26f, 29f), Offset(29f, 29f), strokeWidth = 1.2f)
        }
        return bitmap
    }
}

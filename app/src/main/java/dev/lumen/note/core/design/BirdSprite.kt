package dev.lumen.note.core.design

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * 横杆上的小鸟（彩蛋）——**预烘贴图**（[[D-005]] §8.7）。
 *
 * 为什么要把一只 20×16 的鸟「预烘」成一张 `ImageBitmap`：
 * 它不是一次性画完就完了——只要鸟停在横杆上，每一帧都要把它画出来。
 * 而这里的鸟是十几段 `drawPath`／`drawOval` 拼的（身体、头、喙、尾、翅、腿、眼），
 * 若每帧重跑这些路径构造，会白白占着 CPU；烘成位图之后每帧只剩一次 `drawImage`。
 *
 * 烘的时机是**第一次取用时**（`lazy` 语义），不是类初始化——象鸟这种彩蛋
 * 大多数时间不出现，没必要为它拖慢冷启动。
 *
 * 这里没有 `Context`、没有资源 id：贴图是代码画的（与 [VineArt] 的叶子同源），
 * 不占 `res/drawable`，也就不会因为密度目录缺一份而糊。
 */
object BirdSprite {

    /** 贴图尺寸（px）。不要改大：这是一只停在横杆上的小鸟，不是壁纸。 */
    const val WIDTH = 44
    const val HEIGHT = 30

    private var cached: ImageBitmap? = null

    /** 取预烘好的贴图。**同一个对象**，不会每次新建。 */
    fun image(): ImageBitmap = cached ?: bake().also { cached = it }

    /** 仅供测试：清掉缓存，重新烘一张。 */
    internal fun resetForTest() {
        cached = null
    }

    private fun bake(): ImageBitmap {
        val bitmap = ImageBitmap(WIDTH, HEIGHT)
        val canvas = Canvas(bitmap)
        val ink = Color(0xFF4A4842)
        val body = Color(0xFF8E8F96)
        val belly = Color(0xFFB7B3AA)
        val beak = Color(0xFFC4A98A)

        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = canvas,
            size = Size(WIDTH.toFloat(), HEIGHT.toFloat()),
        ) {
            // 尾（左后）
            drawPath(
                Path().apply {
                    moveTo(11f, 16f)
                    lineTo(2f, 11f)
                    lineTo(4f, 18f)
                    lineTo(11f, 20f)
                    close()
                },
                ink.copy(alpha = 0.85f),
            )
            // 身体
            drawOval(body, topLeft = Offset(8f, 10f), size = Size(26f, 15f))
            drawOval(belly, topLeft = Offset(14f, 17f), size = Size(18f, 7f))
            // 翅
            drawOval(ink.copy(alpha = 0.45f), topLeft = Offset(13f, 13f), size = Size(16f, 8f))
            // 头
            drawCircle(body, radius = 7f, center = Offset(31f, 11f))
            // 喙（朝右）
            drawPath(
                Path().apply {
                    moveTo(37f, 10f); lineTo(43f, 12f); lineTo(37f, 14f); close()
                },
                beak,
            )
            // 眼
            drawCircle(Color(0xFF2B2A27), radius = 1.4f, center = Offset(33f, 9.5f))
            // 腿
            drawLine(ink, Offset(20f, 24f), Offset(20f, 29f), strokeWidth = 1.2f)
            drawLine(ink, Offset(26f, 24f), Offset(26f, 29f), strokeWidth = 1.2f)
            // 抓在横杆上的爪（两个小钩）
            drawLine(ink, Offset(20f, 29f), Offset(17f, 29f), strokeWidth = 1.2f)
            drawLine(ink, Offset(26f, 29f), Offset(29f, 29f), strokeWidth = 1.2f)
        }
        return bitmap
    }
}

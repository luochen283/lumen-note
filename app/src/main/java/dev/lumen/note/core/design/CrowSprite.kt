package dev.lumen.note.core.design

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection

/**
 * 深色模式顶栏灯上的访客——**乌鸦**（预烘贴图，同 [BirdSprite] 的手法）。
 *
 * 用户原话（P9）：*「左上角的铃铛，在深色模式可以换一下，换为灯，类似西式的灯，
 * 来的也不是鸟，而是乌鸦，需要注意彩度和明度的问题，制作有区分性」*。
 * 1.2.0 真机反馈又说：*「彩蛋触发逻辑有问题，无乌鸦，猜测是贴图覆盖或优先级问题」*，
 * 并说两只鸟都太小、图里那只「看起来不是乌鸦」。截图里的访客其实一直是这张贴图——
 * 旧版 44×30、放大到 20dp 宽，头是圆球、喙很小、通体板岩蓝，看上去更像蓝鸣禽。
 * 所以 P13 重画成一眼能认出的鸦科轮廓：
 *
 * - **楔形长尾**：从腰后一直拖到画布左下角，两根尖羽，和停栖的小鸟短尾区分开；
 * - **又长又厚的喙**：从额头斜下到画布右边，上喙带一点钩，闭着（不再像张开的鸭嘴）；
 * - **厚实身体 + 收拢的翅**：翅尖压到尾根，翅前缘/初级飞羽有亮边，背、头顶、颊有板岩色反光；
 * - **蓬开的喉羽**：喙下的锯齿状喉羽，是乌鸦的「胡子」；
 * - **小圆眼 + 暖黄**：眼比旧版小一圈（不是卡通大眼），瞳孔/高光都保留；
 * - **粗腿与脚爪**：两腿分前后，三趾抓住灯顶。
 *
 * 颜色仍是 P9 的三档（[BODY_HEX] / [RIM_HEX] / [EYE_HEX]，`P9LayerTest` 直接断言这三个常量），
 * 但**主色不再是通体板岩蓝**：身体/尾/头的大块用近黑蓝 `#3B4156`/`#242733` 打底，
 * 三档里的 [BODY_HEX] 只做背、头顶、颊的反光（翅用深一档的过渡色），亮边才用 [RIM_HEX]。
 * 这样在深底上读起来是「月光下的黑鸦」，而不是蓝色小鸟；同时三个常量的对比度
 * （2.8:1 / 5.7:1 / 12.5:1）与蓝紫倾向（B−R=38）原样保留，测试不用改。
 * 额外的近黑档（`deep` #3B4156 对深底 1.63:1、`ink` #242733 对深底 1.11:1）不替代三档，
 * 只负责「黑色羽毛」的体积，轮廓靠 [RIM_HEX] 的翅前缘/头顶线/喙脊来抠。
 *
 * 尺寸取 96×48（2:1）是给 `DoorbellBar` 放大到 30dp 宽用的：贴图本身仍是代码预烘、
 * 第一次取用时烘一张并缓存、`resetForTest()` 清缓存，不占 `res/drawable`。
 */
object CrowSprite {

    /**
     * 贴图尺寸（px）。2:1 是为了在 30dp 宽时只有 15dp 高——灯顶的停点离画布上沿很近，
     * 再高就会顶出 64×52dp 的 `DoorbellBell` 画布（见 `DoorbellBar.drawVisitBird`）。
     */
    const val WIDTH = 96
    const val HEIGHT = 48

    /** F5：翅膀两帧（0 = 合 / 1 = 开）。 */
    const val FRAMES = 2

    /** 明度/彩度三档（文档与测试引用这三条，不在别处硬编码）。 */
    const val BODY_HEX = 0xFF5A6480
    const val RIM_HEX = 0xFF8E98B3
    const val EYE_HEX = 0xFFF0E0A8

    private var cached: Array<ImageBitmap>? = null

    /** 取预烘好的贴图。**同一帧取到的总是同一个对象**。 */
    fun image(frame: Int = 0): ImageBitmap {
        val all = cached ?: Array(FRAMES) { bake(it) }.also { cached = it }
        return all[frame.coerceIn(0, FRAMES - 1)]
    }

    internal fun resetForTest() {
        cached = null
    }

    private fun bake(frame: Int): ImageBitmap {
        val bitmap = ImageBitmap(WIDTH, HEIGHT)
        val canvas = Canvas(bitmap)
        val body = Color(BODY_HEX)
        val rim = Color(RIM_HEX)
        val eye = Color(EYE_HEX)

        // 近黑的三档：身体打底 / 喙与眼窝 / 最深阴影。深底上不能纯黑，但也不能通体蓝。
        val deep = Color(0xFF3B4156)
        val dark = Color(0xFF2E3344)
        val ink = Color(0xFF242733)

        // 过渡色（由上面三档按固定比例混出，避免 alpha 叠出不可控的颜色）。
        val mid = Color(0xFF495169)
        val mid2 = Color(0xFF525B76)
        val rimDim = Color(0xFF7C86A1)
        val glint = Color(0xFFFFF8DC)

        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = canvas,
            size = Size(WIDTH.toFloat(), HEIGHT.toFloat()),
        ) {
            // ---- 楔形长尾（在身体后面，向左下拖出；两根尖羽）----
            drawPath(
                Path().apply {
                    moveTo(34f, 26.5f)
                    cubicTo(25f, 27.5f, 12f, 31.5f, 3f, 36f)
                    lineTo(0.6f, 38.6f)
                    lineTo(9.5f, 39.4f)
                    lineTo(5.4f, 44.2f)
                    lineTo(17f, 41.2f)
                    lineTo(34f, 37.5f)
                    close()
                },
                deep,
            )
            // 尾上缘月光 / 两片尾羽分界 / 尾尖
            drawPath(
                Path().apply { moveTo(30.5f, 27.8f); cubicTo(21f, 29.4f, 10f, 33.2f, 2.8f, 37.8f) },
                rimDim,
                style = Stroke(width = 1.6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawLine(mid2, Offset(9.8f, 39.2f), Offset(18f, 37.2f), strokeWidth = 1.2f, cap = StrokeCap.Round)
            drawLine(mid2, Offset(6.6f, 43.2f), Offset(16f, 40.6f), strokeWidth = 1.1f, cap = StrokeCap.Round)
            drawLine(rimDim, Offset(3.4f, 38.6f), Offset(9.3f, 38.5f), strokeWidth = 1.1f, cap = StrokeCap.Round)

            // ---- 远侧腿（在身体后面，露在灯顶上）----
            drawPath(
                Path().apply { moveTo(60.5f, 40f); cubicTo(60.8f, 42.5f, 60.4f, 45f, 59.8f, 47.2f) },
                mid2,
                style = Stroke(width = 2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawLine(mid2, Offset(59.8f, 47.2f), Offset(54.6f, 47.8f), strokeWidth = 2f, cap = StrokeCap.Round)
            drawLine(mid2, Offset(59.8f, 47.2f), Offset(64.8f, 47.8f), strokeWidth = 2f, cap = StrokeCap.Round)
            drawLine(mid2, Offset(59.8f, 47.2f), Offset(59f, 48f), strokeWidth = 2f, cap = StrokeCap.Round)

            // ---- 头 + 颈 + 身的连续剪影（没有独立的「圆头」，鸦是伏着肩的）----
            drawPath(
                Path().apply {
                    moveTo(80.4f, 12.2f)
                    cubicTo(78.6f, 8f, 74f, 5.2f, 68f, 5.6f) // 额头 -> 头顶
                    cubicTo(61f, 6f, 55.5f, 9.2f, 51.5f, 14f) // 头顶 -> 后颈
                    cubicTo(44f, 17.2f, 36f, 21f, 29f, 26.5f) // 背 -> 腰
                    cubicTo(26f, 29f, 26f, 33f, 28f, 36f) // 腰后转弯
                    cubicTo(35f, 41.2f, 47f, 44f, 59f, 43.8f) // 腹
                    cubicTo(70f, 43.4f, 79.5f, 38.8f, 82.4f, 31.5f) // 胸
                    cubicTo(84.2f, 27.5f, 83.8f, 22.5f, 82f, 18.6f) // 喉前
                    cubicTo(81f, 16f, 80.4f, 14f, 80.4f, 12.2f)
                    close()
                },
                deep,
            )
            // 背/后颈的板岩反光（只留一条，别把整只鸟铺成蓝色）
            drawPath(
                Path().apply {
                    moveTo(66.5f, 8.2f)
                    cubicTo(61f, 9.2f, 56f, 12f, 52f, 15.6f)
                    cubicTo(45f, 18.6f, 38f, 22f, 32f, 26f)
                    cubicTo(31f, 27.6f, 31f, 29f, 32f, 30.4f)
                    cubicTo(40f, 25f, 50f, 20.4f, 60.8f, 16.4f)
                    cubicTo(63.6f, 13.6f, 65.6f, 10.8f, 66.5f, 8.2f)
                    close()
                },
                body,
            )
            // 腹下阴影（最深一档，让肚子不发光）
            drawPath(
                Path().apply {
                    moveTo(82f, 31f)
                    cubicTo(79.5f, 38.8f, 70f, 43.4f, 59f, 43.8f)
                    cubicTo(47f, 44f, 35f, 41.2f, 28f, 36f)
                    cubicTo(38f, 39f, 48f, 40.2f, 58f, 39.2f)
                    cubicTo(68f, 38.2f, 77f, 35f, 82f, 31f)
                    close()
                },
                ink,
            )
            // 头顶/后颈一层薄反光 + 颊部反光（跟着头骨走，不是「头盔」）
            drawPath(
                Path().apply {
                    moveTo(68.6f, 8.4f)
                    cubicTo(64f, 9.6f, 60f, 12.4f, 57f, 15.4f)
                    cubicTo(60f, 16.6f, 64.5f, 16.8f, 68.6f, 16.2f)
                    cubicTo(71.4f, 13.4f, 70.6f, 10.2f, 68.6f, 8.4f)
                    close()
                },
                body,
            )
            drawPath(
                Path().apply {
                    moveTo(71f, 17.4f)
                    cubicTo(73f, 17f, 75.6f, 17.2f, 77.6f, 18f)
                    cubicTo(77f, 20.8f, 74.4f, 23f, 70.4f, 23.6f)
                    cubicTo(68.6f, 21.8f, 68.8f, 19f, 71f, 17.4f)
                    close()
                },
                body,
            )

            // ---- 蓬开的喉羽（喙下的「胡子」，锯齿边）----
            drawPath(
                Path().apply {
                    moveTo(78.2f, 24.6f)
                    lineTo(82.6f, 29f)
                    lineTo(78.6f, 30.8f)
                    lineTo(81f, 35.6f)
                    lineTo(75.8f, 34f)
                    lineTo(76.6f, 39f)
                    lineTo(71f, 35.4f)
                    lineTo(71.6f, 30.2f)
                    lineTo(75.2f, 27f)
                    close()
                },
                mid,
            )
            drawPath(
                Path().apply {
                    moveTo(72.4f, 31f)
                    lineTo(74f, 37.4f)
                    lineTo(69.8f, 40f)
                    lineTo(65f, 36.2f)
                    close()
                },
                deep,
            )
            drawLine(rimDim, Offset(74.6f, 29f), Offset(78f, 34.4f), strokeWidth = 1f, cap = StrokeCap.Round)
            drawLine(rimDim, Offset(71.6f, 32f), Offset(73.2f, 37.6f), strokeWidth = 0.9f, cap = StrokeCap.Round)

            if (frame == 0) {
            // ---- 收拢的翅膀（盖住身体大半，翅尖压到尾根）----
            drawPath(
                Path().apply {
                    moveTo(64.4f, 20.6f)
                    cubicTo(56f, 22.6f, 42f, 27.2f, 31f, 32f)
                    lineTo(18.5f, 37.6f)
                    cubicTo(28f, 37.4f, 37.5f, 39.2f, 46.5f, 39.2f)
                    cubicTo(56f, 38.8f, 63.6f, 33.2f, 67f, 26.6f)
                    close()
                },
                mid,
            )
            // 翅下缘深影
            drawPath(
                Path().apply {
                    moveTo(46.5f, 39.2f)
                    cubicTo(56f, 38.8f, 63.6f, 33.2f, 67f, 26.6f)
                    cubicTo(65.6f, 33.6f, 58.2f, 39.6f, 46.5f, 40.8f)
                    close()
                },
                deep,
            )
            // 翅前缘：最亮的一条，从肩到尾尖（月光勾边）
            drawPath(
                Path().apply {
                    moveTo(62.8f, 21.7f)
                    cubicTo(55f, 23.7f, 42f, 28.2f, 31f, 33f)
                    lineTo(21f, 37.3f)
                },
                rim,
                style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            // 覆羽 / 飞羽分界与初级飞羽
            drawPath(
                Path().apply { moveTo(56.6f, 26f); cubicTo(49f, 28.5f, 40f, 32.2f, 32f, 34.8f) },
                rimDim,
                style = Stroke(width = 1.35f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                Path().apply { moveTo(57.6f, 29.6f); cubicTo(50f, 32f, 42f, 35f, 35f, 36.7f) },
                rimDim,
                style = Stroke(width = 1.15f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                Path().apply { moveTo(58.1f, 33.2f); cubicTo(52f, 35f, 45.5f, 36.8f, 39.5f, 37.6f) },
                mid2,
                style = Stroke(width = 1.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawLine(rimDim, Offset(20.5f, 37.3f), Offset(28.6f, 35.4f), strokeWidth = 1f, cap = StrokeCap.Round)
            drawLine(rimDim, Offset(23.4f, 38.2f), Offset(31f, 36.8f), strokeWidth = 0.95f, cap = StrokeCap.Round)
            drawLine(mid2, Offset(27f, 39.2f), Offset(33.6f, 38f), strokeWidth = 0.9f, cap = StrokeCap.Round)
            } else {
                // F5 开翅帧：翅膀向上抬起，初级飞羽张开
                drawPath(
                    Path().apply {
                        moveTo(64f, 21f)
                        cubicTo(60f, 14f, 49f, 4.5f, 30f, 0.4f)
                        cubicTo(37f, 10f, 43f, 20f, 45f, 30f)
                        cubicTo(51f, 29f, 58f, 25.5f, 64f, 21.5f)
                        close()
                    },
                    mid,
                )
                drawPath(
                    Path().apply {
                        moveTo(45f, 30f)
                        cubicTo(51f, 29f, 58f, 25.5f, 64f, 21.5f)
                        cubicTo(58f, 29.5f, 51f, 33f, 44f, 33.5f)
                        close()
                    },
                    deep,
                )
                drawPath(
                    Path().apply { moveTo(63.5f, 20.6f); cubicTo(59f, 13.6f, 48.5f, 4.6f, 31f, 1.2f) },
                    rim,
                    style = Stroke(width = 2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    Path().apply { moveTo(54f, 17.5f); cubicTo(49f, 11f, 42f, 6f, 36f, 3.6f) },
                    rimDim,
                    style = Stroke(width = 1.35f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    Path().apply { moveTo(51.5f, 21f); cubicTo(47f, 15f, 41f, 10f, 36.5f, 7.4f) },
                    rimDim,
                    style = Stroke(width = 1.15f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    Path().apply { moveTo(49.5f, 25.5f); cubicTo(45.5f, 19.5f, 40.5f, 14.5f, 37f, 11.5f) },
                    mid2,
                    style = Stroke(width = 1.2f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }

            // ---- 头顶 / 喉前的轮廓光（细线，不是一整顶帽子）----
            drawPath(
                Path().apply {
                    moveTo(58f, 10.8f)
                    cubicTo(62.6f, 7.2f, 69.6f, 5.2f, 76f, 7.2f)
                    cubicTo(78.4f, 8f, 80f, 9.8f, 80.8f, 11.8f)
                },
                rim,
                style = Stroke(width = 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                Path().apply { moveTo(82f, 18.8f); cubicTo(83.4f, 21.8f, 83.6f, 26f, 82.2f, 29f) },
                rimDim,
                style = Stroke(width = 1.3f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            // 眉脊（压在眼睛上方，让眼神变「冷」）
            drawPath(
                Path().apply { moveTo(72.8f, 10.2f); cubicTo(75.2f, 9.2f, 78.4f, 9.4f, 80.6f, 11f) },
                body,
                style = Stroke(width = 1.3f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            // ---- 又长又厚的喙（闭着，上喙微钩）----
            drawPath(
                Path().apply {
                    moveTo(79.4f, 11.4f)
                    cubicTo(84.2f, 11.2f, 89.6f, 13.4f, 94.4f, 21f)
                    cubicTo(94.8f, 22.4f, 94.2f, 23.2f, 93.2f, 23.5f)
                    cubicTo(89.8f, 24.6f, 86.2f, 25f, 82.6f, 24.6f)
                    cubicTo(81f, 24.4f, 80f, 23.8f, 79.2f, 23f)
                    close()
                },
                dark,
            )
            // 上喙的受光面（细长一条，不是半张喙）
            drawPath(
                Path().apply {
                    moveTo(80f, 12.2f)
                    cubicTo(84.6f, 12f, 89.6f, 14f, 93.8f, 20.8f)
                    cubicTo(90f, 16.6f, 85.6f, 15.4f, 80.4f, 16f)
                    close()
                },
                deep,
            )
            // 喙脊高光 / 上下喙合缝 / 下喙缘
            drawPath(
                Path().apply { moveTo(80f, 12.2f); cubicTo(84.8f, 12f, 90f, 14.2f, 94.2f, 21.2f) },
                rim,
                style = Stroke(width = 1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                Path().apply { moveTo(79.8f, 17.8f); cubicTo(84.2f, 17.2f, 88.6f, 17.8f, 92.6f, 19.4f) },
                ink,
                style = Stroke(width = 0.9f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                Path().apply { moveTo(81.2f, 23.2f); cubicTo(84.6f, 23.8f, 88.2f, 23.2f, 91.2f, 22.2f) },
                mid,
                style = Stroke(width = 0.9f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            // 鼻孔 + 嘴角
            drawCircle(ink, radius = 0.6f, center = Offset(84.2f, 14.2f))
            drawCircle(ink, radius = 0.9f, center = Offset(80.2f, 17.8f))

            // ---- 小圆眼（暖黄，比旧版小一圈，不做卡通大眼）----
            drawCircle(ink, radius = 2.7f, center = Offset(77.2f, 13.2f))
            drawCircle(eye, radius = 2.05f, center = Offset(77.2f, 13.2f))
            drawCircle(ink, radius = 1f, center = Offset(77.6f, 13.5f))
            drawCircle(glint, radius = 0.5f, center = Offset(76.6f, 12.5f))
            drawPath(
                Path().apply { moveTo(74.6f, 11f); cubicTo(75.8f, 10.2f, 77.8f, 10.2f, 79.2f, 11f) },
                rimDim,
                style = Stroke(width = 0.7f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            // ---- 近侧腿 + 脚爪（三趾，抓住灯顶）----
            drawPath(
                Path().apply { moveTo(49f, 41f); cubicTo(48.6f, 43.2f, 48f, 45.4f, 47.2f, 47.3f) },
                mid2,
                style = Stroke(width = 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawLine(mid2, Offset(47.2f, 47.3f), Offset(41.8f, 47.9f), strokeWidth = 2.1f, cap = StrokeCap.Round)
            drawLine(mid2, Offset(47.2f, 47.3f), Offset(52.2f, 47.9f), strokeWidth = 2.1f, cap = StrokeCap.Round)
            drawLine(mid2, Offset(47.2f, 47.3f), Offset(46.4f, 48f), strokeWidth = 2.1f, cap = StrokeCap.Round)
            drawPath(
                Path().apply { moveTo(49.7f, 41.2f); cubicTo(49.2f, 43.4f, 48.6f, 45.2f, 48f, 46.6f) },
                rimDim,
                style = Stroke(width = 0.8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
        }
        return bitmap
    }
}

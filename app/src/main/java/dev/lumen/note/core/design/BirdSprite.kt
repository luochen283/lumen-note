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
 * 门铃/灯上的小鸟（彩蛋）——**预烘贴图**（[[D-005]] §8.7）。
 *
 * 为什么要把一只 96×48 的鸟「预烘」成一张 `ImageBitmap`：
 * 它不是一次性画完就完了——只要鸟停在铃架/灯上，每一帧都要把它画出来。
 * 而这里的鸟是三十几段 `drawPath`／`drawOval` 拼的（身体、头、喙、尾、翅、腿、眼、爪），
 * 若每帧重跑这些路径构造，会白白占着 CPU；烘成位图之后每帧只剩一次 `drawImage`。
 *
 * 烘的时机是**第一次取用时**（`lazy` 语义），不是类初始化——象鸟这种彩蛋
 * 大多数时间不出现，没必要为它拖慢冷启动。
 *
 * P13（1.2.0 真机反馈）：用户说「两只鸟都太小了」，图里那只白框里只有 12dp 左右的
 * 蓝灰圆球。旧贴图 44×30、画布上放大到 20dp 宽；现在贴图 96×48、按 **30dp 宽**画
 * （见 `DoorbellBar.drawVisitBird`）。高度只到 15dp——因为浅色托架的停点离画布上沿
 * 只有 14dp，2:1 的扁长站姿刚好能完整落在 64×52dp 的画布里，不会被顶栏裁掉头尾。
 *
 * 造型上它必须一直是**小鸟**、不能变成乌鸦：圆头、短而细的尖喙、圆胖身体、短尾
 * （比起 [CrowSprite] 的楔形长尾/厚长喙/蓬松喉羽，这里是短尾 + 短嘴 + 浅色肚皮）。
 * 配色沿用旧的灰蓝 + 米色肚皮，另加更深的翅/冠/尾三档，浅色底上轮廓更清楚；
 * 眼睛是深色小圆眼，不是乌鸦的暖黄眼。
 *
 * 这里没有 `Context`、没有资源 id：贴图是代码画的（与 [VineArt] 的叶子同源），
 * 不占 `res/drawable`，也就不会因为密度目录缺一份而糊。
 */
object BirdSprite {

    /**
     * 贴图尺寸（px）。2:1 是为了 30dp 宽时只有 15dp 高，能让浅色托架上沿的停点
     * 仍然完整落在 `DoorbellBell` 的画布里（见文件头说明）。
     */
    const val WIDTH = 96
    const val HEIGHT = 48

    /** F5：翅膀两帧（0 = 合 / 1 = 开）。 */
    const val FRAMES = 2

    private var cached: Array<ImageBitmap>? = null

    /** 取预烘好的贴图。**同一帧取到的总是同一个对象**，不会每次新建。 */
    fun image(frame: Int = 0): ImageBitmap {
        val all = cached ?: Array(FRAMES) { bake(it) }.also { cached = it }
        return all[frame.coerceIn(0, FRAMES - 1)]
    }

    /** 仅供测试：清掉缓存，重新烘一张。 */
    internal fun resetForTest() {
        cached = null
    }

    private fun bake(frame: Int): ImageBitmap {
        val bitmap = ImageBitmap(WIDTH, HEIGHT)
        val canvas = Canvas(bitmap)

        // 旧版四色（墨 / 身 / 肚 / 喙）继续用；深一档的翅、冠、尾是 P13 新加的层次。
        val ink = Color(0xFF4A4842)
        val body = Color(0xFF8E8F96)
        val belly = Color(0xFFC4BEB1)
        val wing = Color(0xFF5B5A57)
        val cap = Color(0xFF6D6D6E)
        val tail = Color(0xFF5E5D5B)
        val tailHi = Color(0xFF6F6F70)
        val tailFeather = Color(0xFF696868)
        val shoulder = Color(0xFFA19F9F)
        val cheek = Color(0xFFBCB7AD)
        val wingTop = Color(0xFF6F6F70)
        val wingStreak = Color(0xFFAEABA6)
        val wingLow = Color(0xFF7A7A7D)
        val beak = Color(0xFFC9A876)
        val beakDark = Color(0xFFA98B5F)
        val beakHi = Color(0xFFDEC9A8)
        val beakGape = Color(0xFF70634E)
        val eye = Color(0xFF2B2A27)
        val glint = Color(0xFFF7F2E6)

        CanvasDrawScope().draw(
            density = Density(1f),
            layoutDirection = LayoutDirection.Ltr,
            canvas = canvas,
            size = Size(WIDTH.toFloat(), HEIGHT.toFloat()),
        ) {
            // ---- 短尾（左后；比乌鸦的楔形尾短一半、带一点扇开）----
            drawPath(
                Path().apply {
                    moveTo(35f, 25f)
                    cubicTo(27f, 23.5f, 17f, 21.5f, 6f, 21.5f)
                    lineTo(3f, 24f)
                    lineTo(10f, 27f)
                    lineTo(5f, 30.5f)
                    lineTo(14f, 31f)
                    lineTo(9f, 34.5f)
                    lineTo(20f, 33.5f)
                    lineTo(35f, 34f)
                    close()
                },
                tail,
            )
            // 尾上缘亮线 / 两片尾羽
            drawPath(
                Path().apply { moveTo(31f, 26f); cubicTo(23f, 24.5f, 14f, 23f, 5.5f, 23.2f) },
                tailHi,
                style = Stroke(width = 1.3f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawLine(tailFeather, Offset(9f, 26.8f), Offset(18f, 27.2f), strokeWidth = 1f, cap = StrokeCap.Round)
            drawLine(tailFeather, Offset(7f, 30.6f), Offset(16f, 30.2f), strokeWidth = 1f, cap = StrokeCap.Round)

            // ---- 远侧腿（在身体后面）----
            drawPath(
                Path().apply { moveTo(57.5f, 38.5f); cubicTo(57.8f, 41.5f, 58f, 44.5f, 58.2f, 46.8f) },
                ink,
                style = Stroke(width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawLine(ink, Offset(58.2f, 46.8f), Offset(53.6f, 47.3f), strokeWidth = 1.5f, cap = StrokeCap.Round)
            drawLine(ink, Offset(58.2f, 46.8f), Offset(62.6f, 47.3f), strokeWidth = 1.5f, cap = StrokeCap.Round)
            drawLine(ink, Offset(58.2f, 46.8f), Offset(57.6f, 47.8f), strokeWidth = 1.5f, cap = StrokeCap.Round)

            // ---- 圆胖身体（小鸟的站姿比鸦更立、更圆）----
            drawPath(
                Path().apply {
                    moveTo(58f, 17f)
                    cubicTo(68f, 18f, 76f, 23.5f, 76.5f, 29.5f)
                    cubicTo(77f, 36f, 69f, 41.5f, 58f, 43f)
                    cubicTo(46f, 44.5f, 34f, 41f, 29f, 35.5f)
                    cubicTo(25.5f, 31.5f, 29f, 25.5f, 38f, 21.5f)
                    cubicTo(44f, 18.5f, 51f, 16.5f, 58f, 17f)
                    close()
                },
                body,
            )
            // 米色胸口与肚皮（和深色乌鸦最明显的区分之一）
            drawPath(
                Path().apply {
                    moveTo(76.5f, 29.5f)
                    cubicTo(77f, 36f, 69f, 41.5f, 58f, 43f)
                    cubicTo(49f, 44f, 40f, 42f, 34f, 39f)
                    cubicTo(43f, 39.2f, 52f, 38.8f, 60f, 37f)
                    cubicTo(68f, 35.2f, 73.5f, 32.5f, 76.5f, 29.5f)
                    close()
                },
                belly,
            )
            // 肩下淡影，把「圆球」压成有肩背的鸟
            drawPath(
                Path().apply {
                    moveTo(46f, 24f)
                    cubicTo(52f, 21.5f, 60f, 21f, 67f, 22.8f)
                    cubicTo(64f, 27f, 57f, 29f, 50f, 28.5f)
                    close()
                },
                shoulder,
            )

            // ---- 圆头 ----
            drawPath(
                Path().apply {
                    moveTo(60.5f, 14f)
                    cubicTo(63f, 7f, 74.5f, 4.5f, 81.5f, 10f)
                    cubicTo(86f, 14f, 85f, 21f, 80.5f, 24.5f)
                    cubicTo(75f, 28.5f, 66f, 27f, 61.5f, 22.5f)
                    cubicTo(58.5f, 19.5f, 58.5f, 16.5f, 60.5f, 14f)
                    close()
                },
                body,
            )
            // 深一档的冠羽
            drawPath(
                Path().apply {
                    moveTo(62f, 13.5f)
                    cubicTo(64.5f, 7.2f, 74.5f, 4.8f, 81.3f, 10.2f)
                    cubicTo(76f, 8.2f, 68.5f, 9.6f, 64.2f, 15.8f)
                    close()
                },
                cap,
            )
            // 浅色颊斑（让圆头看起来是小鸣禽）
            drawOval(cheek, topLeft = Offset(68.5f, 17.5f), size = Size(12.5f, 7.2f))

            if (frame == 0) {
            // ---- 收拢的翅 ----
            drawPath(
                Path().apply {
                    moveTo(62f, 22.5f)
                    cubicTo(54f, 24f, 42.5f, 27.5f, 33f, 31.5f)
                    lineTo(24f, 35f)
                    cubicTo(32.5f, 36f, 41f, 37f, 49.5f, 36.6f)
                    cubicTo(57f, 36f, 62f, 32.5f, 65f, 27f)
                    close()
                },
                wing,
            )
            // 翅上缘 / 覆羽两道浅纹 / 下缘收边
            drawPath(
                Path().apply {
                    moveTo(61f, 23.5f)
                    cubicTo(53f, 25f, 42f, 28.5f, 32.5f, 32.2f)
                    lineTo(25.5f, 34.8f)
                },
                wingTop,
                style = Stroke(width = 1.6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                Path().apply { moveTo(57f, 27.5f); cubicTo(49f, 29.5f, 41f, 32f, 34f, 34.2f) },
                wingStreak,
                style = Stroke(width = 1.1f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                Path().apply { moveTo(57.5f, 31f); cubicTo(50f, 33f, 43f, 35f, 37f, 36f) },
                wingStreak,
                style = Stroke(width = 1f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                Path().apply { moveTo(58.5f, 34.2f); cubicTo(52f, 35.5f, 46f, 36.3f, 40f, 36.5f) },
                wingLow,
                style = Stroke(width = 1f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            } else {
                // F5 开翅帧：翅膀从肩背抬起（上举），初级飞羽张开
                drawPath(
                    Path().apply {
                        moveTo(61f, 23f)
                        cubicTo(57.5f, 16f, 49f, 7f, 35f, 2.2f)
                        cubicTo(39.5f, 10f, 45.5f, 19f, 47f, 29.5f)
                        cubicTo(51.5f, 28.5f, 57f, 26f, 61f, 24f)
                        close()
                    },
                    wing,
                )
                drawPath(
                    Path().apply { moveTo(60.5f, 22.4f); cubicTo(57f, 15.4f, 49f, 7f, 35.6f, 3f) },
                    wingTop,
                    style = Stroke(width = 1.6f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    Path().apply { moveTo(55f, 19.5f); cubicTo(50.5f, 12.5f, 44f, 7.4f, 38f, 4.8f) },
                    wingStreak,
                    style = Stroke(width = 1.1f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    Path().apply { moveTo(53f, 23f); cubicTo(49.5f, 16.5f, 44f, 11f, 39.5f, 7.5f) },
                    wingStreak,
                    style = Stroke(width = 1f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    Path().apply { moveTo(51.5f, 27f); cubicTo(48.5f, 20.5f, 44f, 15f, 40.5f, 11f) },
                    wingLow,
                    style = Stroke(width = 1f, cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
            }

            // ---- 短而细的尖喙（和乌鸦的厚长喙区分）----
            drawPath(
                Path().apply {
                    moveTo(79f, 13.5f)
                    cubicTo(83f, 14f, 87.5f, 16.5f, 90.5f, 19.2f)
                    cubicTo(86f, 18.2f, 82f, 17.8f, 79f, 18.2f)
                    close()
                },
                beak,
            )
            drawPath(
                Path().apply {
                    moveTo(79f, 19.5f)
                    cubicTo(82.5f, 19.6f, 85.5f, 19.8f, 88f, 20.3f)
                    cubicTo(85.5f, 23f, 81.5f, 23.5f, 78.5f, 22.7f)
                    close()
                },
                beakDark,
            )
            drawPath(
                Path().apply { moveTo(79.3f, 14.4f); cubicTo(83f, 14.9f, 87f, 17f, 89.8f, 19f) },
                beakHi,
                style = Stroke(width = 1f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawPath(
                Path().apply { moveTo(79.5f, 19.2f); cubicTo(82.5f, 19.2f, 85.5f, 19.5f, 87.7f, 20.1f) },
                beakGape,
                style = Stroke(width = 0.8f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            // ---- 深色小圆眼（不是乌鸦的暖黄眼）+ 眉线 ----
            drawCircle(eye, radius = 2.7f, center = Offset(74.2f, 15.2f))
            drawCircle(glint, radius = 0.75f, center = Offset(73.8f, 14.7f))
            drawPath(
                Path().apply { moveTo(70.5f, 13f); cubicTo(72.5f, 11.6f, 76f, 11.7f, 78.2f, 13.3f) },
                wing,
                style = Stroke(width = 1.1f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )

            // ---- 近侧腿 + 脚爪（三趾，抓住托架）----
            drawPath(
                Path().apply { moveTo(47f, 39.5f); cubicTo(46.5f, 42f, 45.8f, 44.5f, 45f, 46.8f) },
                ink,
                style = Stroke(width = 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            drawLine(ink, Offset(45f, 46.8f), Offset(40.5f, 47.3f), strokeWidth = 1.5f, cap = StrokeCap.Round)
            drawLine(ink, Offset(45f, 46.8f), Offset(49.4f, 47.3f), strokeWidth = 1.5f, cap = StrokeCap.Round)
            drawLine(ink, Offset(45f, 46.8f), Offset(44.4f, 47.8f), strokeWidth = 1.5f, cap = StrokeCap.Round)
        }
        return bitmap
    }
}

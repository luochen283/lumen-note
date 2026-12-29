package dev.lumen.note.feature.timeline

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.lumen.note.core.design.BirdMood
import dev.lumen.note.core.design.BirdPose
import dev.lumen.note.core.design.BirdSprite
import dev.lumen.note.core.design.BirdVisit
import dev.lumen.note.core.design.CrowSprite
import dev.lumen.note.core.design.DAY_BELL_ARM_Y
import dev.lumen.note.core.design.DAY_BELL_PERCH_X
import dev.lumen.note.core.design.Ease
import dev.lumen.note.core.design.Motion
import dev.lumen.note.core.design.NIGHT_LANTERN_CX
import dev.lumen.note.core.design.NIGHT_LANTERN_ROOF_Y
import dev.lumen.note.core.design.drawHangingBell
import dev.lumen.note.core.design.drawWallLantern
import dev.lumen.note.core.design.isolatedDrawLayer
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** 顶栏左上角「轴 + 铃」的 testTag。 */
const val DOORBELL_BELL_TAG = "doorbell-bell"

/**
 * 访客（浅色小鸟 / 深色乌鸦）的显示宽度（dp）。两张贴图都是 96×48（2:1），
 * 所以高度只有一半——P13 从 20dp 放大到 30dp，是靠「拉长」而不是「拉高」，
 * 这样 64×52dp 的画布里，浅色托架上沿（0.27h≈14dp）和深色灯顶（0.30h≈15.6dp）
 * 的停点都还放得下 15dp 高的整只鸟：头顶到画布上沿仍有一截透明留白。
 */
internal const val VISIT_BIRD_WIDTH_DP = 30f

/**
 * 顶栏左上角的「轴 + 铃」——左侧玻璃门菜单的入口（P7）。
 *
 * 用户第二轮反馈：「这里需要放到左边绿色框框住的地方。只露一个轴和铃铛就行」。
 * P9 起深色模式换成西式挂灯 + 乌鸦。1.1.1 按参考图的元素表把两套造型补完整：
 * - 浅色：老式门铃——墙座 + 卷曲托架 + 吊挂 + 钟形黄铜铃 + 下坠串珠拉绳（P14 起整只
 *   左右镜像：墙座在左、托架朝右、铃在右）；
 * - 深色：西式壁灯——左墙托板 + 鹅颈卷臂 + 吊环 + 六角灯顶盖 + 上宽下窄三格玻璃罩 +
 *   底座弧托与尖坠 + 暖黄径向灯光（夜间背景上明显可见）。
 *
 * **动画（[[D-005]] §16.2）**：
 * - 鸟/乌鸦不再瞬间出现/消失：[BirdVisit.poseAt] 给出 ABSENT / FLING_IN / PERCHED / FLING_OUT，
 *   飞入从左上方弧线落到铃架/灯顶，飞离向右上方飞走，途中按姿态 alpha 淡入淡出；
 * - 点铃：只有浅色的铃绕悬点按 [Motion.bellShakeDeg] 阻尼摇晃（520ms）；深色的灯**不晃**
 *   （用户：「铃铛的动效是正常的，但是你把同样的逻辑套到灯上是什么意思……」）；
 * - 菜单延迟 [Motion.MENU_OPEN_DELAY_MS]（300ms）再展开——先看见铃摆，菜单已在路上；
 * - 深色灯的暖光按 [Motion.lampGlow] 做 3.8 秒一呼一吸的呼吸（内部 60ms 一帧，只重组这个小画布），
 *   呼吸只改暖光的 alpha 与半径，灯的位置不动。
 *
 * 时间全部由纯函数算；`nowMillis` 由顶栏按 [BirdVisit.nextClockDelayMs] 送来（飞行时密帧，平时省电）。
 *
 * P13：两张访客贴图从 44×30 重画为 96×48，显示宽度 20dp → 30dp（[VISIT_BIRD_WIDTH_DP]），
 * 64×52dp 的外框不动、停点不动、绘制顺序（灯/铃 → 鸟）不动。深色的乌鸦不再通体板岩蓝，
 * 改成近黑鸦体 + 板岩色反光 + 暖黄眼（见 [CrowSprite]）；浅色小鸟仍是圆头短喙的小鸣禽
 * （见 [BirdSprite]）。
 */
@Composable
fun DoorbellBell(
    nowMillis: Long,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    /** P17 · B3：下一只访客的停栖开始时刻。null = 走旧的 wall-clock 取模（只给旧语义测试）。 */
    visitAt: Long? = null,
) {
    // P9：深色模式换「西式灯 + 乌鸦」。判据用背景相对亮度（不是 isSystemInDarkTheme：
    // 设置里的「深色」是显式 ThemeMode.DARK，跟系统无关）。
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val pose = if (visitAt != null) BirdVisit.poseAt(nowMillis, visitAt) else BirdVisit.poseAt(nowMillis)
    val perched = pose.perching
    val visitorDesc = if (dark) "灯上停着乌鸦" else "轴上有只鸟"

    // 点击摇晃：只在浅色（铃）里启动；本地时钟 30ms 跳一次，播完自动停。
    var shakeStart by remember { mutableStateOf<Long?>(null) }
    var shakeElapsed by remember { mutableLongStateOf(0L) }
    LaunchedEffect(shakeStart) {
        val start = shakeStart ?: return@LaunchedEffect
        while (true) {
            val elapsing = System.currentTimeMillis() - start
            shakeElapsed = elapsing
            if (elapsing >= Motion.BELL_SHAKE_MS) break
            delay(30)
        }
        shakeStart = null
        shakeElapsed = Motion.BELL_SHAKE_MS
    }
    val shakeDeg = if (!dark && shakeStart != null) Motion.bellShakeDeg(shakeElapsed) else 0f

    // 灯的呼吸：只在深色下 60ms 一帧。浅色下没有灯，这个 effect 直接结束。
    var breatheNow by remember { mutableLongStateOf(nowMillis) }
    LaunchedEffect(dark) {
        if (!dark) {
            breatheNow = nowMillis
            return@LaunchedEffect
        }
        while (true) {
            breatheNow = System.currentTimeMillis()
            delay(60)
        }
    }
    val glaw = Motion.lampGlow(breatheNow)

    Box(
        modifier = modifier
            .size(width = 64.dp, height = 52.dp)
            // P14：灯呼吸（60ms）/时钟 tick（1s）/摇铃（30ms）的 invalidateDraw 只重录这个小层，
            // 不再冒到整屏根 layer（否则每次 tick 都会全屏重录、重跑所有可见藤蔓）。
            .isolatedDrawLayer()
            .testTag(DOORBELL_BELL_TAG)
            .semantics {
                contentDescription = if (perched) "打开菜单（$visitorDesc）" else "打开菜单"
                stateDescription = if (dark) "深色·灯" else "浅色·铃"
            }
            .clickable(onClick = {
                // 只有铃（浅色）启动摇晃；灯（深色）点击只开菜单，位置不动。
                if (!dark) {
                    shakeStart = System.currentTimeMillis()
                    shakeElapsed = 0L
                }
                onOpen()
            }),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.matchParentSize()) {
            if (dark) {
                drawWallLantern(
                    metal = Color(0xFFB3A588),
                    metalLight = Color(0xFFE8D9BA),
                    metalDark = Color(0xFF4B4437),
                    glow = Color(0xFFF2D08A),
                    glowCore = Color(0xFFFFEDBE),
                    glaw = glaw,
                )
                drawVisitBird(dark = true, pose = pose, w = size.width, h = size.height)
            } else {
                drawHangingBell(
                    bell = Color(0xFFB99B5E),
                    bellLight = Color(0xFFE9D194),
                    bellDark = Color(0xFF7A6337),
                    iron = Color(0xFF7E7A6B),
                    ironLight = Color(0xFFB5AE97),
                    ironDark = Color(0xFF464338),
                    shakeDeg = shakeDeg,
                )
                drawVisitBird(dark = false, pose = pose, w = size.width, h = size.height)
            }
        }
    }
}

/**
 * 鸟/乌鸦按姿态画：飞入从左上方弧线落到铃架/灯顶的停点，停住时在原位，飞离向右上方飞走。
 * 不可见时什么都不画（不是「画在某个默认位置然后透明」，避免测试/读屏把它当成停着）。
 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawVisitBird(
    dark: Boolean,
    pose: BirdPose,
    w: Float,
    h: Float,
) {
    if (!pose.visibel || pose.alpha <= 0f) return
    // F5：按 [BirdPose.wingFrame] 取两帧翅膀之一（停栖时恒为 0 = 合）。
    val sprite = if (dark) CrowSprite.image(pose.wingFrame) else BirdSprite.image(pose.wingFrame)
    val dstW = VISIT_BIRD_WIDTH_DP.dp.toPx().roundToInt()
    val dstH = (dstW * sprite.height) / sprite.width
    // 停点：深色在灯顶盖上沿（乌鸦），浅色在墙座伸出的托架上沿（小鸟）。
    // 贴图 96×48 → dstH=15dp；两种停点都在 52dp 高画布内（浅色 0.27h≈14dp，
    // 深色 0.30h≈15.6dp），可见的鸟身上缘距画布顶还有 1dp 以上透明留白。
    val rodY = h * (if (dark) NIGHT_LANTERN_ROOF_Y else DAY_BELL_ARM_Y)
    val perchX = if (dark) {
        w * NIGHT_LANTERN_CX - dstW / 2f
    } else {
        // P14：浅色门铃（drawHangingBell）整只左右镜像了，鸟的停点也跟着镜像到 0.34w。
        w * DAY_BELL_PERCH_X - dstW / 2f
    }
    val perchY = rodY - dstH + 1.dp.toPx()
    val offX = -dstW * 0.35f
    val offY = -dstH * 0.85f
    val exitX = w + dstW * 0.35f
    val exitY = -dstH * 0.85f

    val x: Float
    val y: Float
    when (pose.mood) {
        BirdMood.FLING_IN -> {
            // F5 速度曲线：起飞快 → 中段匀 → 落点前减速；弧线只添一点上扬曲线。
            val k = Motion.birdFlightEase(pose.progress)
            val arc = 4f * k * (1f - k)
            x = offX + (perchX - offX) * k
            y = offY + (perchY - offY) * k + dstH * 0.25f * arc
        }
        BirdMood.FLING_OUT -> {
            val k = Motion.birdFlightEase(pose.progress)
            x = perchX + (exitX - perchX) * k
            y = perchY + (exitY - perchY) * k - dstH * 0.35f * (4f * k * (1f - k))
        }
        BirdMood.PERCHED -> {
            x = perchX
            y = perchY
        }
        BirdMood.ABSENT -> return
    }
    drawImage(
        image = sprite,
        srcOffset = IntOffset.Zero,
        srcSize = IntSize(sprite.width, sprite.height),
        dstOffset = IntOffset(x.roundToInt(), y.roundToInt()),
        dstSize = IntSize(dstW, dstH),
        alpha = Ease.clamp01(pose.alpha),
    )
}

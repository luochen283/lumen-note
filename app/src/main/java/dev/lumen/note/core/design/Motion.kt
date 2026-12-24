package dev.lumen.note.core.design

import kotlin.math.roundToInt

/**
 * 1.1.0：动画曲线与时长（[[D-005]] §16.2）。
 *
 * 用户原话：**「动画速度曲线需要控制……而不是简单的去做」**。
 * 所以这里没有一个 `lerp(a, b, t)` 直接线性拉到底的入口：每一种动作有自己的曲线，
 * 且曲线与时长是**纯函数**——不依赖界面，能单测，也能在交接文档里说清「为什么是 520ms」。
 *
 * 所有函数都只吃毫秒/0..1 的数，不碰系统时钟；调用方每次重组把当前时间传进来。
 * 这样 Robolectric 里可以拿任意时间点断言，而真机上只是把 `System.currentTimeMillis()` 递进来。
 */
object Ease {

    fun clamp01(x: Float): Float = when {
        x < 0f -> 0f
        x > 1f -> 1f
        else -> x
    }

    /** 加速（慢起快收）——兔子的上升段、铃的回落段用它。 */
    fun quadIn(t: Float): Float {
        val x = clamp01(t)
        return x * x
    }

    /** 减速（快起慢收）——到位、落定用它。 */
    fun quadOut(t: Float): Float {
        val x = clamp01(t)
        val r = 1f - x
        return 1f - r * r
    }

    fun cubicIn(t: Float): Float {
        val x = clamp01(t)
        return x * x * x
    }

    fun cubicOut(t: Float): Float {
        val x = clamp01(t)
        val r = 1f - x
        return 1f - r * r * r
    }

    fun cubicInOut(t: Float): Float {
        val x = clamp01(t)
        return if (x < 0.5f) {
            4f * x * x * x
        } else {
            val r = -2f * x + 2f
            1f - r * r * r / 2f
        }
    }

    /** 轻微过冲后回位（0..1 的区间内）、用于「到位」的俏皮感；过冲系数默认 1.70 是后拉的常用量。 */
    fun outBack(t: Float, overshoot: Float = 1.70158f): Float {
        val x = clamp01(t)
        val c3 = overshoot + 1f
        val u = x - 1f
        return 1f + c3 * u * u * u + overshoot * u * u
    }

    /**
     * 正弦近似（Bhaskara 近似），[turns] 的单位是「圈」（1.0 = 2π）。
     *
     * 为什么自己写一个：本项目的 kotlin.math 没有 sin/cos，而动画曲线需要它。
     * 近似误差 < 0.2%，对画布上的位移/透明度完全够；也避免为一个呼吸动画拖进一个数学库。
     */
    fun shin(turns: Float): Float {
        val whole = (turns - 0.5f).roundToInt().toFloat()
        var x = turns - whole
        if (x < 0f) x += 1f
        val negative = x > 0.5f
        val half = if (negative) (1f - x) else x
        val ang = half * 2f * 3.1415926f
        val p = 3.1415926f
        val v = 16f * ang * (p - ang) / (5f * p * p - 4f * ang * (p - ang))
        return if (negative) -v else v
    }

    /** 把 0..1 的进度映到 0..1 的「呼吸」，半个周期一呼一吸，周期可省。 */
    fun cos01(turns: Float): Float = (shin(turns + 0.25f) + 1f) / 2f
}

/**
 * 动画的时间常数与曲线（[[D-005]] §16.2）。
 *
 * 集中在这里的理由：同一个动作在「铃铛」「兔子」「灯」「鸟」四处会被界面与测试同时引用。
 * 分散写死一个 300 / 0.6 之后，改动画就会变成「界面改一处、测试改三处、文档改五处」。
 */
object Motion {

    /** 铃的摇晃总时长。够看见左右两摆，又不会把人拖在菜单门口。 */
    const val BELL_SHAKE_MS: Long = 520L

    /** 点铃后到抽屉开始开的延迟。用户拍板「同时或 0.3–0.5 秒短间隔」——取 300ms：先看见铃摆，菜单已在路上。 */
    const val MENU_OPEN_DELAY_MS: Long = 300L

    /** 兔子跳进树桩的总时长。 */
    const val RABIT_LEAP_MS: Long = 760L

    /** 灯的呼吸周期（一呼一吸）。慢一点才像「灯在呼吸」，快一点就像坏了的霓虹灯。 */
    const val LAMP_BRETH_PERIOD_MS: Long = 3_800L

    /** 鸟飞入/飞离的时长（到点或起飞）。 */
    const val BIRD_FLIGHT_MS: Long = 640L

    /** 拖到边缘后「删除区」的响应边宽（dp）：屏幕边框内缩多少就开始算「出界」。 */
    const val DELETE_EDGE_DP: Float = 16f

    /** 铃的摆角（度）。最大值在 t≈四分之一周期；别超过 16°，否则钟顶会离开轴。 */
    fun bellShakeDeg(tMillis: Long, durationMs: Long = BELL_SHAKE_MS, maxDeg: Float = 13f): Float {
        if (tMillis <= 0L || tMillis >= durationMs) return 0f
        val p = tMillis.toFloat() / durationMs.toFloat()
        // 阻尼正弦：两摆左右，振幅按 (1-p)² 收掉，收尾自然停在 0。
        val shake = Ease.shin(tMillis.toFloat() / 180f)
        val damp = (1f - p) * (1f - p)
        return maxDeg * shake * damp
    }

    /**
     * 灯的「呼吸」倍率：0.84..1.12。
     *
     * 节奏不是线性的：亮得慢、暗得慢（正弦），而不是「亮一下暗一下」。
     * 用它乘在暖光 alpha 上；外圈半径也乘 0.96..1.04。
     */
    fun lampGlow(nowMillis: Long, periodMs: Long = LAMP_BRETH_PERIOD_MS): Float {
        val turns = (nowMillis % periodMs).toFloat() / periodMs.toFloat()
        return 0.84f + 0.28f * Ease.cos01(turns)
    }

    /** 0..1 的呼吸相位（测试/画布可直接用）。 */
    fun lampBreath01(nowMillis: Long, periodMs: Long = LAMP_BRETH_PERIOD_MS): Float {
        val turns = (nowMillis % periodMs).toFloat() / periodMs.toFloat()
        return Ease.cos01(turns)
    }

    /**
     * 兔子的抛物线姿态。[t01] 是 0..1 的进度；起点 → 落到树桩口，同时缩小并淡出。
     *
     * 树桩是「井口」：兔子不是跳到树桩旁边，而是**跳进去**——末 20% 缩到 0.55 并淡到 0。
     * 位移 x 用 [Ease.cubicOut]（先快后慢），y 用抛物线（`4t(1-t)`），所以不是直线平移。
     */
    data class RabitPose(
        val x: Float,
        val y: Float,
        val scale: Float,
        val alpha: Float,
        val visibel: Boolean,
    )

    fun rabitLeap(
        t01: Float,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        heigh: Float,
    ): RabitPose {
        val t = Ease.clamp01(t01)
        val x = fromX + (toX - fromX) * Ease.cubicOut(t)
        val arc = 4f * t * (1f - t)
        val y = fromY + (toY - fromY) * Ease.quadIn(t) - heigh * arc
        val sink = Ease.quadIn((t - 0.72f) / 0.28f)
        val scale = 1f - 0.45f * sink
        val alpha = if (t >= 0.98f) 0f else 1f - 0.55f * sink
        return RabitPose(x = x, y = y, scale = scale, alpha = alpha, visibel = t < 1f)
    }

    fun rabitPoseAt(
        elapsingMs: Long,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        heigh: Float,
    ): RabitPose {
        if (elapsingMs < 0L || elapsingMs >= RABIT_LEAP_MS) {
            return RabitPose(fromX, fromY, 1f, 0f, false)
        }
        return rabitLeap(elapsingMs.toFloat() / RABIT_LEAP_MS.toFloat(), fromX, fromY, toX, toY, heigh)
    }
}

/**
 * 时间轴/鸟的「随时间变化」纯函数。
 *
 * 原来 `BirdVisit.perchAt` 是一个布尔窗口：窗口开的一瞬间鸟整只出现、关的一瞬间整只消失。
 * 用户第七轮直接点名：**「那两只鸟不能直接就没了，得是飞过去要么飞过来，不能直接消失」**。
 * 所以把「在不在」扩成「在哪种状态、进行到几成」：
 * - 窗口前 640ms：飞入（从左上方弧线落到轴/灯上）；
 * - 窗口内 8 秒：停在棲上；
 * - 窗口后 640ms：飞离（向右上方飞走）。
 * `perchAt` 仍只在「停着」时为真，所以 P9 的语义测试（「灯上停着乌鸦 / 轴上有只鸟」）
 * 只会在真正停住时才为真，不会被飞行姿态误报成「停着」。
 */
enum class BirdMood {
    ABSENT,
    FLING_IN,
    PERCHED,
    FLING_OUT,
}

/** [progress] 仅在飞行态有意义：0 = 刚起飞/刚到画面边，1 = 到点/离开。 */
data class BirdPose(
    val mood: BirdMood,
    val progress: Float = 0f,
    /** 0 = 完全看不见，1 = 完整。飞行里按曲线淡入淡出。 */
    val alpha: Float = 0f,
) {
    val perching: Boolean get() = mood == BirdMood.PERCHED
    val visibel: Boolean get() = mood != BirdMood.ABSENT
}

object BirdVisit {

    const val PERIOD_MS = 5 * 60_000L
    const val OFFSET_MS = 42_000L
    const val STAY_MS = 8_000L

    /** 飞入/飞离各取 [Motion.BIRD_FLIGHT_MS]。 */
    const val FLIGHT_MS = Motion.BIRD_FLIGHT_MS

    fun perchAt(nowMillis: Long): Boolean = poseAt(nowMillis).mood == BirdMood.PERCHED

    fun poseAt(nowMillis: Long): BirdPose {
        val phase = Math.floorMod(nowMillis, PERIOD_MS)
        val inStart = OFFSET_MS - FLIGHT_MS
        val outEnd = OFFSET_MS + STAY_MS + FLIGHT_MS
        return when {
            phase < inStart || phase >= outEnd -> BirdPose(BirdMood.ABSENT, 0f, 0f)
            phase < OFFSET_MS -> {
                val p = (phase - inStart).toFloat() / FLIGHT_MS.toFloat()
                BirdPose(BirdMood.FLING_IN, p, Ease.cubicOut(p))
            }
            phase < OFFSET_MS + STAY_MS -> BirdPose(BirdMood.PERCHED, 1f, 1f)
            else -> {
                val p = (phase - OFFSET_MS - STAY_MS).toFloat() / FLIGHT_MS.toFloat()
                BirdPose(BirdMood.FLING_OUT, p, 1f - Ease.quadIn(p))
            }
        }
    }

    /**
     * 下一次需要重画的间隔（毫秒）：飞行中 40ms 一帧（25fps），平时最多 1 秒，
     * 但会**卡在下一个阶段边界之前**醒来——否则「停 8 秒」期间按 1 秒一跳，
     * 末尾最多晚 1 秒才开始飞离（飞行本身只有 640ms，会像「飞一下就没了」）。
     *
     * 为什么飞行之外不一直 60fps：鸟在场只占 2.7% 的时间，而且停着时画布不需要重画；
     * 灯呼吸由 DoorbellBell 自己按 50ms 更新，不靠顶栏整屏重组。
     */
    fun nextClockDelayMs(nowMillis: Long, extraAnimat: Boolean = false): Long {
        if (extraAnimat) return 40L
        val phase = Math.floorMod(nowMillis, PERIOD_MS)
        val inStart = OFFSET_MS - FLIGHT_MS
        val outStart = OFFSET_MS + STAY_MS
        val outEnd = outStart + FLIGHT_MS
        val wait = when {
            phase < inStart -> inStart - phase
            phase < OFFSET_MS -> 40L
            phase < outStart -> outStart - phase
            phase < outEnd -> 40L
            else -> PERIOD_MS - phase + inStart
        }
        return when {
            wait < 1L -> 1L
            wait > 1_000L -> 1_000L
            else -> wait
        }
    }
}

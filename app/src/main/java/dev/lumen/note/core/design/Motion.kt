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
 * 兔子拖出删除动画的阶段（用户真机反馈：奔跑 → 钻入停留卡住蹬腿 → 彻底进入树桩）。
 *
 * [ABSENT] 是动画尚未开始或已经结束（此时 [RabitPose.visibel] 为 false）。
 */
enum class RabitMood {
    ABSENT,
    RUN,
    STUCK,
    ENTER,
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

    /**
     * 兔子删除动画的三阶段时长（集中定义，overlay 只读 [RABIT_TOTAL_MS]）。
     *
     * 用户真机反馈：「奔跑 → 钻入停留（像被自己躯体卡住，蹬腿）→ 彻底进入树桩，
     * 不是直接进去……同时要注意速度曲线」。
     * - RUN 620ms：从屏幕内侧加速起跑 → 匀速 → 到桩前收速；
     * - STUCK 600ms：钻入桩口后卡住，后半身露在外面，后腿正弦交替蹬 5 个周期（120ms 一周期）；
     * - ENTER 420ms：被吸进树桩，加速下沉/缩小并淡出；
     * 总计 1640ms：够让人看清「卡住蹬腿」，又不至于把删除流程拖到 2 秒。
     */
    const val RABIT_RUN_MS: Long = 620L
    const val RABIT_STUCK_MS: Long = 600L
    const val RABIT_ENTER_MS: Long = 420L
    const val RABIT_TOTAL_MS: Long = RABIT_RUN_MS + RABIT_STUCK_MS + RABIT_ENTER_MS

    /**
     * 旧名兼容：原 760ms 的单段抛物线已不存在；保留常量名并指向新的总时长，
     * 避免旧调用方/测试还以为动画只有 760ms。新代码请用 [RABIT_TOTAL_MS]。
     */
    const val RABIT_LEAP_MS: Long = RABIT_TOTAL_MS

    /** RUN 内摆腿的整周期数（4 次 / 620ms ≈ 155ms 一个左右摆腿周期）。 */
    const val RABIT_RUN_STRIDE_CYCLES: Float = 4f

    /** STUCK 内后腿蹬动的整周期数（5 次 / 600ms = 120ms 一个左右交替周期）。 */
    const val RABIT_STUCK_KICK_CYCLES: Float = 5f

    /** STUCK 前 200ms 从跑姿翻成 180°「头下尾上」钻入态；之后 400ms 卡住蹬腿。 */
    const val RABIT_STUCK_DIVE_MS: Long = 200L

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
     * 兔子的一帧姿态。
     *
     * 旧字段 [x] [y] [scale] [alpha] [visibel] 保持原名、原顺序，旧构造/只读旧字段的测试仍兼容。
     * 新字段都有默认值：
     * - [mood]：当前阶段（ABSENT / RUN / STUCK / ENTER）；
     * - [runPhase]：RUN 内进度 0..1（非 RUN 时只作进度留档）；
     * - [legSwing]：RUN 的摆腿相位 [-1,1]（两条后腿前后交替）；
     * - [kick]：STUCK 的蹬腿相位 [-1,1]（正弦左右交替，钻入时渐强）；
     * - [facing]：+1 朝右跑、-1 朝左跑，由 fromX → toX 的方向自动决定；
     * - [tiltDeg]：身体倾斜角（度，正 = 顺时针）；RUN 前倾，STUCK 翻到 ±180° 头下尾上。
     */
    data class RabitPose(
        val x: Float,
        val y: Float,
        val scale: Float,
        val alpha: Float,
        val visibel: Boolean,
        val mood: RabitMood = RabitMood.RUN,
        val runPhase: Float = 0f,
        val legSwing: Float = 0f,
        val kick: Float = 0f,
        val facing: Float = 1f,
        val tiltDeg: Float = 0f,
    )

    /** 兔子当前阶段（[elapsingMs] 为自 startedAt 起经过的毫秒；越界一律 ABSENT）。 */
    fun rabitPhaseAt(elapsingMs: Long): RabitMood = when {
        elapsingMs < 0L || elapsingMs >= RABIT_TOTAL_MS -> RabitMood.ABSENT
        elapsingMs < RABIT_RUN_MS -> RabitMood.RUN
        elapsingMs < RABIT_RUN_MS + RABIT_STUCK_MS -> RabitMood.STUCK
        else -> RabitMood.ENTER
    }

    /** 当前阶段内的局部进度 0..1（ABSENT 为 0）。 */
    fun rabitPhaseProgressAt(elapsingMs: Long): Float {
        val phase = rabitPhaseAt(elapsingMs)
        val startMs = when (phase) {
            RabitMood.RUN -> 0L
            RabitMood.STUCK -> RABIT_RUN_MS
            RabitMood.ENTER -> RABIT_RUN_MS + RABIT_STUCK_MS
            RabitMood.ABSENT -> return 0f
        }
        val durationMs = when (phase) {
            RabitMood.RUN -> RABIT_RUN_MS
            RabitMood.STUCK -> RABIT_STUCK_MS
            RabitMood.ENTER -> RABIT_ENTER_MS
            RabitMood.ABSENT -> return 0f
        }
        return Ease.clamp01((elapsingMs - startMs).toFloat() / durationMs.toFloat())
    }

    /** 动画是否已过总时长（overlay 用它在循环里 break 并调 onFinished）。 */
    fun rabitAnimationDone(elapsingMs: Long): Boolean = elapsingMs >= RABIT_TOTAL_MS

    /**
     * RUN 的横向速度曲线：加速起跑（前 30%）→ 匀速（中 36%）→ 到桩前收速（后 34%）。
     *
     * 为什么不是线性 lerp、也不是整段 cubicOut：
     * - 起步用三次加速（初速 0），慢起、越跑越快，像真的蹬地起跑；
     * - 中段以 1.59 倍平均速度匀速（略冲过行程中点），让人看见「跑」而不是「飘」；
     * - 末段速度线性收到 0，到桩前自然减速，不会一头撞上去；
     * - 三段在接缝处位置与速度都连续（C1），所以 x 不会在阶段内突然顿一下。
     * 取 v 使总位移正好为 1：v = 1 / (a/3 + m + d/2)，a + m + d = 1。
     */
    fun rabitRunEase(t01: Float): Float {
        val t = Ease.clamp01(t01)
        if (t <= 0f) return 0f
        if (t >= 1f) return 1f
        val a = 0.30f
        val m = 0.36f
        val d = 0.34f
        val cruise = 1f / (a / 3f + m + d / 2f)
        return when {
            t < a -> {
                val c = cruise / (3f * a * a)
                c * t * t * t
            }
            t < a + m -> cruise * (a / 3f + (t - a))
            else -> {
                val u = (t - a - m) / d
                val start = cruise * (a / 3f + m)
                start + cruise * d * (u - u * u / 2f)
            }
        }
    }

    /**
     * 兔子三阶段姿态（纯函数）：RUN 奔跑 → STUCK 钻入卡住蹬腿 → ENTER 彻底进入。
     *
     * [toX]/[toY] 是树桩口处「卡住时兔子身体中心」；[heigh] 仍从旧签名沿用，
     * 现在只用来标定小幅参数（跑动上下颠、拉扯/抖动、进入下沉的幅度），不再是一条抛物线高度。
     * 方向由 fromX → toX 自动决定：拖到左边缘时兔子从右（内侧）往左跑，拖到右边缘则反向。
     */
    fun rabitPoseAt(
        elapsingMs: Long,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        heigh: Float,
    ): RabitPose {
        val facing = if (toX >= fromX) 1f else -1f
        if (elapsingMs < 0L || elapsingMs >= RABIT_TOTAL_MS) {
            val ended = elapsingMs >= RABIT_TOTAL_MS
            return RabitPose(
                x = if (ended) toX else fromX,
                y = if (ended) toY else fromY,
                scale = if (ended) 0.55f else 1f,
                alpha = 0f,
                visibel = false,
                mood = RabitMood.ABSENT,
                runPhase = if (ended) 1f else 0f,
                facing = facing,
            )
        }
        return when {
            elapsingMs < RABIT_RUN_MS -> rabitRunningPose(elapsingMs, fromX, fromY, toX, toY, heigh, facing)
            elapsingMs < RABIT_RUN_MS + RABIT_STUCK_MS ->
                rabitStuckPose(elapsingMs - RABIT_RUN_MS, toX, toY, heigh, facing)
            else -> rabitEnterPose(elapsingMs - RABIT_RUN_MS - RABIT_STUCK_MS, toX, toY, heigh, facing)
        }
    }

    /** RUN：加速/匀速/收速跑向树桩；前倾、轻微上下颠、双腿交替摆。 */
    private fun rabitRunningPose(
        elapsingMs: Long,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        heigh: Float,
        facing: Float,
    ): RabitPose {
        val p = Ease.clamp01(elapsingMs.toFloat() / RABIT_RUN_MS.toFloat())
        val x = fromX + (toX - fromX) * rabitRunEase(p)
        val yBase = fromY + (toY - fromY) * Ease.cubicInOut(p)
        val swing = Ease.shin(p * RABIT_RUN_STRIDE_CYCLES)
        // 每迈一步身体轻颠一次（一个 stride 一个起伏），幅度约 3dp（heigh≈34dp 时），不是旧版的抛物线大跳。
        val hop = (1f - Ease.cos01(p * RABIT_RUN_STRIDE_CYCLES)) * heigh * 0.05f
        val y = yBase - hop
        // 前倾：起步更俯（15°），跑顺后收到 8°；朝左为负角、朝右为正角。
        val lean = 8f + (15f - 8f) * (1f - p) * (1f - p)
        return RabitPose(
            x = x,
            y = y,
            scale = 1f,
            alpha = 1f,
            visibel = true,
            mood = RabitMood.RUN,
            runPhase = p,
            legSwing = swing,
            kick = 0f,
            facing = facing,
            tiltDeg = facing * lean,
        )
    }

    /**
     * STUCK：钻入桩口后卡住，后半身（屁股/尾巴/两只后腿/部分外套）露在桩外蹬腿。
     *
     * 前 200ms 用 cubicOut 从跑姿 8° 翻成 180°（头下尾上，树桩前层盖住头/前半），
     * 之后保持卡住；kick 用正弦左右交替（5 个周期 / 600ms），并渐强到满幅。
     * 身体另加 ±4.5° 的轻微摇晃与沿朝向的前后拉扯（两端归零，和 RUN/ENTER 接缝）。
     */
    private fun rabitStuckPose(
        localMs: Long,
        toX: Float,
        toY: Float,
        heigh: Float,
        facing: Float,
    ): RabitPose {
        val p = Ease.clamp01(localMs.toFloat() / RABIT_STUCK_MS.toFloat())
        val diveFraction = RABIT_STUCK_DIVE_MS.toFloat() / RABIT_STUCK_MS.toFloat()
        val inDive = Ease.clamp01(p / diveFraction)
        val dive = Ease.cubicOut(inDive)
        val tiltMag = 8f + (180f - 8f) * dive
        val kickAmp = Ease.quadOut(inDive)
        val kick = kickAmp * Ease.shin(p * RABIT_STUCK_KICK_CYCLES)
        val afterDive = if (p <= diveFraction) 0f else (p - diveFraction) / (1f - diveFraction)
        val wobble = 4.5f * Ease.shin(afterDive * 2f) * kickAmp
        val tug = Ease.shin(p * 2f) * kickAmp
        val jerk = Ease.shin(p * 3f) * kickAmp
        return RabitPose(
            x = toX + facing * heigh * 0.04f * tug,
            y = toY + heigh * 0.012f * jerk,
            scale = 1f,
            alpha = 1f,
            visibel = true,
            mood = RabitMood.STUCK,
            runPhase = 1f,
            legSwing = 0f,
            kick = kick,
            facing = facing,
            tiltDeg = facing * (tiltMag + wobble),
        )
    }

    /**
     * ENTER：卡住的身体被吸/拽进树桩。
     *
     * 下沉与缩小用 quadIn（越吸越快），下沉量 0.45×heigh、缩到 0.55；
     * 后 45% 再用 cubicIn 淡出，保证头/耳不会从桩底露出来，最后干净消失。
     */
    private fun rabitEnterPose(
        localMs: Long,
        toX: Float,
        toY: Float,
        heigh: Float,
        facing: Float,
    ): RabitPose {
        val p = Ease.clamp01(localMs.toFloat() / RABIT_ENTER_MS.toFloat())
        val sink = Ease.quadIn(p)
        val y = toY + heigh * 0.45f * sink
        val scale = 1f - 0.45f * Ease.quadIn(p)
        val fade = Ease.clamp01((p - 0.55f) / 0.45f)
        val alpha = 1f - Ease.cubicIn(fade)
        return RabitPose(
            x = toX,
            y = y,
            scale = scale,
            alpha = alpha,
            visibel = p < 1f,
            mood = RabitMood.ENTER,
            runPhase = 1f,
            legSwing = 0f,
            kick = 0f,
            facing = facing,
            tiltDeg = facing * 180f,
        )
    }

    /**
     * 旧归一化入口，名字保留但已重写为三阶段时间线的别名（overlay 已不再走它）。
     * [t01] 是 0..1 的总进度：0.5 落在 STUCK，0.9 落在 ENTER；1.0 为已结束。
     */
    fun rabitLeap(
        t01: Float,
        fromX: Float,
        fromY: Float,
        toX: Float,
        toY: Float,
        heigh: Float,
    ): RabitPose {
        val t = Ease.clamp01(t01)
        return rabitPoseAt((t * RABIT_TOTAL_MS.toFloat()).toLong(), fromX, fromY, toX, toY, heigh)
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

package dev.lumen.note.core.design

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
 *
 * P13 起这个对象从 Motion.kt 拆出成独立文件：兔子计时与彩蛋计时由不同工作流维护，
 * 纯函数口径不变，所有旧调用方继续同包引用。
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

    /**
     * 彩蛋周期。P13 从 5 分钟改成 **3 分钟**：1.2.0 真机反馈说「彩蛋触发逻辑有问题，无乌鸦」，
     * 但从截图看访客其实是出现的（只是旧乌鸦贴图 44×30、通体板岩蓝、头圆喙小，像蓝色小鸟不像乌鸦）；
     * 触发本身还有一个 UX 问题——5 分钟 × 8 秒的窗口太稀，随手打开时几乎撞不上。降到 3 分钟后
     * 停栖占空比 8s/180s≈4.4%（含飞入/飞离 ≈5.2%），仍是「偶尔才来」；[OFFSET_MS] 42s 和
     * [STAY_MS] 8s 不动，P6/P9/P11 里按 OFFSET 写的边界断言与「占空比 <50‰」断言都原样成立。
     *
     * 为什么不改成「首屏必有一次」：这个对象必须是**纯函数**（同一 nowMillis 答案一致、
     * 可测、可被 [nextClockDelayMs] 调度），它看不到 App 何时冷启动；要「首屏就来」得让
     * TimelineScreen 传入启动时刻或相对时钟，那是另一处工作流的改动。这里只做无状态的
     * 降周期，保持所有旧调用方与测试口径。
     */
    const val PERIOD_MS = 3 * 60_000L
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
     * 为什么飞行之外不一直 60fps：鸟在场只占 8s/180s ≈ 4.4% 的时间（含飞入/飞离 ≈ 5.2%），
     * 而且停着时画布不需要重画；灯呼吸由 DoorbellBell 自己按 60ms 更新，不靠顶栏整屏重组。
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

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
    /** F5：翅膀帧（0 合 / 1 开）。停栖与不在场时固定 0——不在静止时扇。 */
    val wingFrame: Int = 0,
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

    /** F5：飞行时扇翅频率（Hz，只影响翅膀帧的切换，不改飞行轨迹）。 */
    const val FLAP_HZ: Float = 8f

    /** 飞行段第 [elapsedInFlightMs] 毫秒该用哪一帧翅膀（0 合 / 1 开，8Hz 交替）。 */
    fun wingFrameAt(elapsedInFlightMs: Long): Int =
        if (elapsedInFlightMs <= 0L) 0
        else ((elapsedInFlightMs * FLAP_HZ * 2f / 1000f).toInt()) and 1

    fun perchAt(nowMillis: Long): Boolean = poseAt(nowMillis).mood == BirdMood.PERCHED

    fun poseAt(nowMillis: Long): BirdPose {
        val phase = Math.floorMod(nowMillis, PERIOD_MS)
        val inStart = OFFSET_MS - FLIGHT_MS
        val outEnd = OFFSET_MS + STAY_MS + FLIGHT_MS
        return when {
            phase < inStart || phase >= outEnd -> BirdPose(BirdMood.ABSENT, 0f, 0f)
            phase < OFFSET_MS -> {
                val elapsed = phase - inStart
                val p = elapsed.toFloat() / FLIGHT_MS.toFloat()
                BirdPose(BirdMood.FLING_IN, p, Ease.cubicOut(p), wingFrameAt(elapsed))
            }
            phase < OFFSET_MS + STAY_MS -> BirdPose(BirdMood.PERCHED, 1f, 1f)
            else -> {
                val elapsed = phase - OFFSET_MS - STAY_MS
                val p = elapsed.toFloat() / FLIGHT_MS.toFloat()
                BirdPose(BirdMood.FLING_OUT, p, 1f - Ease.quadIn(p), wingFrameAt(elapsed))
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

    // ------------------------------------------------------------------ P17 · B3：会话级随机访客
    //
    // 上面那套 wall-clock 取模（PERIOD_MS / OFFSET_MS / STAY_MS / FLIGHT_MS / 无参 poseAt）
    // 是 P6/P11/P13 老用例依赖的旧口径，**原样保留**。
    // P17 起访客时刻改由 PrefsStore 的 birdLastVisitAt / birdNextVisitAt 驱动：
    // 到了 nextVisitAt，就把它当 visitAt 传进下面这套带 visitAt 的纯函数。

    /** P17：冷启动后首屏第一次访客的等待区间（毫秒）——20–40 秒内保底出现一次。 */
    const val FIRST_MIN_MS = 20_000L
    const val FIRST_MAX_MS = 40_000L

    /** P17：一次访客的停栖起点到下一次停栖起点的间隔区间（毫秒）——90–240 秒。 */
    const val GAP_MIN_MS = 90_000L
    const val GAP_MAX_MS = 240_000L

    /** P17：没有 visitAt 时 `nextClockDelayMs` 的轮询上限（毫秒）。 */
    const val IDLE_POLL_MS = 1_000L

    /**
     * P17：首屏第一次访客延迟。`r` 是 `random()` 的返回值，约定在 [0,1]；
     * 越界按端点夹住（不让脏值把「20–40 秒」的约定破坏掉）。
     */
    fun firstVisitDelayMs(r: Double): Long =
        FIRST_MIN_MS + ((FIRST_MAX_MS - FIRST_MIN_MS) * r.coerceIn(0.0, 1.0)).toLong()

    /** P17：两次访客之间的间隔（从这一次的 visitAt 起算到下一次的 visitAt）。 */
    fun nextGapMs(r: Double): Long =
        GAP_MIN_MS + ((GAP_MAX_MS - GAP_MIN_MS) * r.coerceIn(0.0, 1.0)).toLong()

    /**
     * P17：以 [visitAt]（**停栖开始**的绝对时刻）为锚的四态。
     *
     * `[visitAt - FLIGHT_MS, visitAt)` 是 FLING_IN，`[visitAt, visitAt + STAY_MS)` 是
     * PERCHED，再 `FLIGHT_MS` 是 FLING_OUT，其余 ABSENT——与旧 `poseAt(nowMillis)` 的
     * 曲线、alpha、`wingFrameAt` 完全同一套，只是把「阶段相位」从取模换成绝对时刻。
     */
    fun poseAt(nowMillis: Long, visitAt: Long): BirdPose {
        val d = nowMillis - visitAt
        return when {
            d < -FLIGHT_MS || d >= STAY_MS + FLIGHT_MS -> BirdPose(BirdMood.ABSENT, 0f, 0f)
            d < 0L -> {
                val elapsed = d + FLIGHT_MS
                val p = elapsed.toFloat() / FLIGHT_MS.toFloat()
                BirdPose(BirdMood.FLING_IN, p, Ease.cubicOut(p), wingFrameAt(elapsed))
            }
            d < STAY_MS -> BirdPose(BirdMood.PERCHED, 1f, 1f)
            else -> {
                val elapsed = d - STAY_MS
                val p = elapsed.toFloat() / FLIGHT_MS.toFloat()
                BirdPose(BirdMood.FLING_OUT, p, 1f - Ease.quadIn(p), wingFrameAt(elapsed))
            }
        }
    }

    /**
     * P17：带 [visitAt] 的下一帧唤醒（毫秒）。
     *
     * - 飞行段（飞入 / 飞离）：40ms 一帧；
     * - 其余阶段：卡到下一个阶段边界（与旧 `nextClockDelayMs` 同口径，最多等 [IDLE_POLL_MS]）；
     * - [visitAt] 为 null（还没排到下一只）：最多 [IDLE_POLL_MS]。
     */
    fun nextClockDelayMs(nowMillis: Long, visitAt: Long?): Long {
        if (visitAt == null) return IDLE_POLL_MS
        val inStart = visitAt - FLIGHT_MS
        val outStart = visitAt + STAY_MS
        val outEnd = outStart + FLIGHT_MS
        val wait = when {
            nowMillis < inStart -> inStart - nowMillis
            nowMillis < visitAt -> 40L
            nowMillis < outStart -> outStart - nowMillis
            nowMillis < outEnd -> 40L
            else -> IDLE_POLL_MS
        }
        return when {
            wait < 1L -> 1L
            wait > IDLE_POLL_MS -> IDLE_POLL_MS
            else -> wait
        }
    }
}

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

    /** 加速（慢起快收）——铃的回落段用它。 */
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

    /** 灯的呼吸周期（一呼一吸）。慢一点才像「灯在呼吸」，快一点就像坏了的霓虹灯。 */
    const val LAMP_BRETH_PERIOD_MS: Long = 3_800L

    /** 鸟飞入/飞离的时长（到点或起飞）。 */
    const val BIRD_FLIGHT_MS: Long = 640L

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
     * F5：鸟飞行的位移曲线——**起飞快 → 中段匀 → 落点前减速**。
     *
     * 起手段不从 0 速加起：鸟是扇着翅膀
     * 「扑」出去的，第一段速度由 1.6× 巡航速度线性收到巡航速度，中段匀速，最后 30%
     * 线性收到 0（落点前减速）。接缝处位置与速度都连续（C1），不会顿一下。
     */
    fun birdFlightEase(t01: Float): Float {
        val t = Ease.clamp01(t01)
        if (t <= 0f) return 0f
        if (t >= 1f) return 1f
        val a = 0.25f
        val m = 0.45f
        val d = 0.30f
        val v0 = 1.6f
        val vc = 1f / (a * (v0 + 1f) / 2f + m + d / 2f)
        return when {
            t < a -> {
                val u = t / a
                a * vc * (v0 * u - (v0 - 1f) * u * u / 2f)
            }
            t < a + m -> a * vc * (v0 + 1f) / 2f + vc * (t - a)
            else -> {
                val u = (t - a - m) / d
                a * vc * (v0 + 1f) / 2f + vc * m + vc * d * (u - u * u / 2f)
            }
        }
    }

}

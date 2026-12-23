package dev.lumen.note

import dev.lumen.note.core.web.FetchErrorCode
import dev.lumen.note.core.web.FetchPipeline
import dev.lumen.note.core.web.FetchRetry
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 重试判定（[[D-006]] K19）。
 *
 * 这个套件**不用 Robolectric**：`FetchRetry` 是纯函数，没有 Android 依赖。
 * 不加 `@RunWith` 不只是图快——它同时证明了这个类确实没碰 Android，
 * 一旦有人往里面塞 `Log` 或 `Context`，这里会立刻编译失败。
 *
 * 要钉住的三件事：
 * ① 抓到了 / 条目没了 → 正常结束，不重试；
 * ② 不值得重试的失败码 → 直接放弃，别白耗电；
 * ③ **最多 3 次**：`runAttemptCount` 为 0、1 时可重试，为 2 时放弃。
 *
 * 第 ③ 条是 K19 的核心。原实现靠「WorkManager 自己会停」，而它不会；
 * 如果这条用例不存在，那个 bug 会以「后台一直在抓」的形式活到线上，
 * 且不报任何错。
 */
class FetchRetryTest {

    private fun failed(code: FetchErrorCode, httpStatus: Int? = null) =
        FetchPipeline.Outcome.Failed(code, httpStatus)

    // ------------------------------------------------ ① 正常结束

    @Test
    fun `抓取成功是 Done`() {
        assertEquals(FetchRetry.Decision.Done, FetchRetry.decide(FetchPipeline.Outcome.Saved, 0))
    }

    @Test
    fun `条目已不存在也是 Done 而不是失败`() {
        // 抓取期间被删是正常路径：它不是「抓取失败」，重试也没有意义。
        assertEquals(FetchRetry.Decision.Done, FetchRetry.decide(FetchPipeline.Outcome.ItemGone, 0))
    }

    // ------------------------------------------------ ② 不值得重试

    @Test
    fun `不可重试的失败码首跑就放弃`() {
        // 4xx、超大、非 HTML、抽不出正文：重试一次结果一样。
        listOf(
            FetchErrorCode.HTTP_ERROR,
            FetchErrorCode.TOO_LARGE,
            FetchErrorCode.UNSUPPORTED_TYPE,
            FetchErrorCode.EXTRACT_FAILED,
            FetchErrorCode.BAD_SCHEME,
            FetchErrorCode.CLEARTEXT_BLOCKED,
            FetchErrorCode.TOO_MANY_REDIRECTS,
        ).forEach { code ->
            assertEquals(
                "$code 不该重试",
                FetchRetry.Decision.GiveUp,
                FetchRetry.decide(failed(code, httpStatus = 404), attemptsSoFar = 0),
            )
        }
    }

    @Test
    fun `4xx 的 HTTP_ERROR 即使是首跑也放弃`() {
        // 同为 HTTP_ERROR，4xx 与 5xx 的结论必须相反，否则「服务端抽风值得再试」这条就不成立。
        assertEquals(
            FetchRetry.Decision.GiveUp,
            FetchRetry.decide(failed(FetchErrorCode.HTTP_ERROR, httpStatus = 404), 0),
        )
    }

    @Test
    fun `5xx 的 HTTP_ERROR 可以重试`() {
        assertEquals(
            FetchRetry.Decision.Retry,
            FetchRetry.decide(failed(FetchErrorCode.HTTP_ERROR, httpStatus = 503), 0),
        )
    }

    // ------------------------------------------- ③ 最多 3 次（K19 的核心）

    @Test
    fun `第 1 次与第 2 次失败都可以重试`() {
        // runAttemptCount: 0 = 首跑刚失败，1 = 已经重试过一次。
        assertEquals(
            FetchRetry.Decision.Retry,
            FetchRetry.decide(failed(FetchErrorCode.TIMEOUT), attemptsSoFar = 0),
        )
        assertEquals(
            FetchRetry.Decision.Retry,
            FetchRetry.decide(failed(FetchErrorCode.TIMEOUT), attemptsSoFar = 1),
        )
    }

    @Test
    fun `第 3 次失败必须放弃，否则会一直重排`() {
        // runAttemptCount = 2 表示这是第 3 次跑（0、1、2）。
        // 若不放弃，WorkManager 会继续按退避策略排下去——它没有内建次数上限（K19）。
        assertEquals(
            FetchRetry.Decision.GiveUp,
            FetchRetry.decide(failed(FetchErrorCode.TIMEOUT), attemptsSoFar = 2),
        )
    }

    @Test
    fun `次数超了也仍然放弃，不会因为计数更大就回退成重试`() {
        // runAttemptCount 理论上到不了 3，但万一 WorkManager 的语义与预期不同，
        // 判定必须是单调的：越往后越该放弃，不能出现「第 4 次又开始重试」。
        listOf(3, 10, 99).forEach { attempt ->
            assertEquals(
                "attempt=$attempt 居然被判成可重试",
                FetchRetry.Decision.GiveUp,
                FetchRetry.decide(failed(FetchErrorCode.TIMEOUT), attempt),
            )
        }
    }

    @Test
    fun `MAX_ATTEMPTS 就是 3`() {
        // 这个数字写进设计口径（[[D-005]] §4.3），被改小或改大都该在这里显形。
        assertEquals(3, FetchRetry.MAX_ATTEMPTS)
    }
}

package dev.lumen.note

import android.util.Log
import dev.lumen.note.core.data.PrefsStore
import dev.lumen.note.core.model.CategoryRepository
import dev.lumen.note.core.model.ItemRepository
import kotlinx.coroutines.flow.first

/**
 * 首启初始化（[[D-005]] §3.2；种子盒子由 [[D-006]] Q2 定为「要」）。
 *
 * **幂等靠 `firstLaunchDone`，不靠「`categories` 表有没有行」。**
 * 这个区别是我在 P3 写测试时才真正看清的：`CategoryRepository.ensureSeeded` 的口径是
 * 「表非空就不种」，所以用户把三个盒子全删光之后，下次冷启动它会**照样补满 3 个**。
 * 当时我把用例写成「删光后应当仍是 0 个」，跑出来是 3——错的是断言，不是实现。
 * （那条用例已改成 `ensureSeeded 只看表是否为空，删光后会重新补种`，把这个事实钉住。）
 *
 * 真正的防线在这里：`firstLaunchDone` 一旦置位，[bootstrapCategories] 就再也不碰盒子表。
 *
 * 为什么抽成顶层函数而不是留在 `AppContainer` 的方法里：
 * 测试里再造一个 `AppContainer` 会撞上 DataStore 的「同一个文件不允许两个实例」，
 * 那样验的是框架限制而不是我们的逻辑。抽出来之后，测试可以塞临时 DataStore + 内存库直接调它。
 *
 * 失败不抛：少了三个初始盒子，用户自己新建即可；为它崩在启动路径上不划算。
 * 所以这里吞异常，只打日志——但**不**置位 `firstLaunchDone`，下次启动会重试。
 */
suspend fun bootstrapCategories(
    prefsStore: PrefsStore,
    categories: CategoryRepository,
    now: () -> Long = System::currentTimeMillis,
) {
    val prefs = prefsStore.flow.first()
    if (prefs.firstLaunchDone) return

    runCatching { categories.ensureSeeded(now()) }
        .onSuccess { seeded ->
            Log.i(ShiguangApp.TAG, "首启补种盒子 $seeded 个")
            prefsStore.setFirstLaunchDone()
        }
        .onFailure { Log.w(ShiguangApp.TAG, "首启补种失败，下次启动重试", it) }
}

/**
 * P7：回收站 30 天自动清理（用户拍板「是 30 天自动清理，这个就是默认的」）。
 *
 * 判据是 `deletedAt < now - 30 天`：**只删过期的软删条目**，正常的、刚删的都不动。
 * 启动时扫一次（[ShiguangApp.onCreate]），失败只记日志——清理晚一天没有后果。
 * 抽成顶层函数是为了能纯 JVM 测（与 [bootstrapCategories] 同样的理由）。
 */
suspend fun autoPurgeRecycleBin(
    items: ItemRepository,
    now: Long = System.currentTimeMillis(),
    retentionDays: Int = ItemRepository.RECYCLE_RETENTION_DAYS,
): Int {
    val cutoff = now - retentionDays.toLong() * ItemRepository.DAY_MILLIS
    return items.purgeRecycleBinOlderThan(cutoff).getOrElse {
        Log.w(ShiguangApp.TAG, "回收站自动清理失败", it)
        0
    }
}

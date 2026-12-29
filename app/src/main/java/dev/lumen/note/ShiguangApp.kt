package dev.lumen.note

import android.app.Application
import android.util.Log
import kotlinx.coroutines.launch

/**
 * 拾光 Application。
 *
 * 这里只做三件启动期的事，且都不允许抛异常：
 *
 * 1. 装崩溃落盘（[CrashLog]）——没有真机可测，logcat 缓冲区一滚就什么都不剩。
 * 2. 持有 [AppContainer]（手写 DI，否决 Hilt 的理由见设计口径 §2）。
 *    容器自身是懒加载的，这里只构造对象，不碰数据库、不碰磁盘。
 * 3. 打一行启动日志，带 pid 与版本。
 *
 * **不在这里开数据库**：`onCreate` 在主线程，打开 Room 会做磁盘 IO。
 * 首次访问 `container.database` 的时机交给仓库的第一个真实调用。
 */
class ShiguangApp : Application() {

    /**
     * 全局容器。
     *
     * `lateinit` + 在 `onCreate` 里赋值：Robolectric 的测试有时直接 new 一个 Application
     * 而不走 `onCreate`，所以读取方要允许「还没初始化」。见 [containerOrNull]。
     */
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // 框架只会调一次；但 Robolectric 的用例会手动再调一次来验证「启动不抛异常」。
        // 挡住重复初始化：两个 AppContainer 会各自打开同一个 Room 文件与 DataStore，
        // 在测试里就成了「同一个库两个实例」的噪声。真实进程不会走到这个分支。
        if (::container.isInitialized) return

        CrashLog.install(this)
        container = AppContainer(this)
        Log.i(TAG, "拾光启动 pid=${android.os.Process.myPid()} ver=$APP_VERSION sdk=${android.os.Build.VERSION.SDK_INT}")

        // 首启补种盒子（[[D-005]] §3.2）。放 IO 线程：onCreate 在主线程，
        // 开库与写 DataStore 都是磁盘 IO，不能在这里同步等。
        // 失败不抛——少了三个初始盒子，用户自己新建即可，不值得为它崩在启动路径上。
        container.appScope.launch { container.bootstrap() }

        // 补排漏掉的抓取（[[D-005]] §4.3）。
        //
        // 为什么需要：写 `PENDING` 行与入队 WorkRequest 不是同一个事务。进程若恰好在
        // 两者之间被杀，库里就留下一条永远没人抓的链接，列表里一直显示「待抓取」。
        // 这里扫一次把它们重新排上。
        //
        // 放在 bootstrap 之后单独 launch：两件事互不依赖，分开之后任何一边慢或失败
        // 都不会拖住另一边。扫描失败也只是这一轮没补排，不影响启动。
        // 2.0 · B4（第③步）：补排改走 `IngestionRouter` —— 写 `tasks` 行（dedupe 幂等）
        // 再按表里是否还有 PENDING 决定要不要唤醒 TaskWorker。
        container.appScope.launch {
            val rescheduled = container.ingestionRouter.reschedulePending(
                items = container.itemRepository,
            )
            if (rescheduled > 0) Log.i(TAG, "补排待抓取 $rescheduled 条")
        }

        // P7：回收站 30 天自动清理。一次性的启动扫描，过期（deletedAt < now-30d）的软删条目连快照一起删。
        container.appScope.launch {
            val swept = autoPurgeRecycleBin(container.itemRepository)
            if (swept > 0) Log.i(TAG, "回收站自动清理 $swept 条（30 天）")
        }
    }

    companion object {
        const val TAG = "Shiguang"
        const val APP_VERSION = "2.0.0"

        /** 安全读取容器；未初始化时返回 null，调用方自行决定怎么提示。 */
        fun containerOrNull(app: Application): AppContainer? =
            (app as? ShiguangApp)?.takeIf { it::container.isInitialized }?.container
    }
}

package dev.lumen.note.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.lumen.note.feature.axis.AxisScreen
import dev.lumen.note.feature.categories.BoxesScreen
import dev.lumen.note.feature.detail.ItemDetailScreen
import dev.lumen.note.feature.detail.SnapshotScreen
import dev.lumen.note.feature.feeds.FeedSnapshotScreen
import dev.lumen.note.feature.feeds.SubscriptionsScreen
import dev.lumen.note.feature.notes.NoteEditorScreen
import dev.lumen.note.feature.notes.NoteEditorViewModel
import dev.lumen.note.feature.recycle.RecycleBinScreen
import dev.lumen.note.feature.settings.SettingsScreen
import dev.lumen.note.feature.timeline.TimelineScreen

/**
 * 导航表（[[D-005]] §2：单 Activity + Navigation Compose）。
 *
 * 四个目的，**不引底部导航栏**：这个应用的主路径是「列表 → 看一条」和
 * 「列表 → 丢一条」，底部栏里放三个入口反而会让人以为还有别的地方可去。
 * 盒子页与（P5 的）设置页作为顶栏动作接入，不占底部。
 */
object Routes {
    const val TIMELINE = "timeline"

    /** 时光轴（P7）：藤蔓时间轴的独立页面。从左侧玻璃门菜单的「时光轴」进。 */
    const val AXIS = "axis"

    /** 订阅（P9）：RSS 信源的独立页。从左侧玻璃门菜单的「订阅」进。 */
    const val SUBSCRIPTIONS = "subscriptions"

    /** P9：订阅条目的快照页（不是 items 的快照）。 */
    const val FEED_SNAPSHOT = "feed-snapshot/{entryId}"

    fun feedSnapshot(entryId: String): String = "feed-snapshot/$entryId"

    const val BOXES = "boxes"

    /** 便签编辑。`itemId` 为 null 表示新建；`categoryId` 非空 = 从某个盒子筛选里新建（P9）。 */
    const val NOTE_EDITOR = "note?itemId={itemId}&categoryId={categoryId}"

    fun noteEditor(itemId: String? = null, categoryId: String? = null): String {
        val parts = buildList {
            if (itemId != null) add("itemId=$itemId")
            if (categoryId != null) add("categoryId=$categoryId")
        }
        return if (parts.isEmpty()) "note" else "note?" + parts.joinToString("&")
    }

    const val DETAIL = "detail/{itemId}"

    fun detail(itemId: String): String = "detail/$itemId"

    /**
     * 快照查看（[[D-005]] §5.5）。
     *
     * 独立一页而不是详情页里的弹层：快照常常很长，塞进详情页会让「看正文」与
     * 「看原文」两个动作互相打断；独立页还能直接返回，不丢详情页的滚动位置。
     */
    const val SNAPSHOT = "snapshot/{itemId}"

    fun snapshot(itemId: String): String = "snapshot/$itemId"

    /**
     * 设置（[[D-005]] §8.4 屏幕 6）。
     *
     * 从时光流那一行的「设置」进入，不做底部导航第五个 tab：
     * 这个应用的日常只有两个动作，多一个 tab 会让首屏看起来比实际复杂。
     */
    const val SETTINGS = "settings"

    /** 回收站。从设置页进入——它是「清理」类动作，不该和「看内容」并列。 */
    const val RECYCLE_BIN = "recycle"
}

@Composable
fun ShiguangNavHost() {
    val nav = rememberNavController()

    NavHost(
        navController = nav,
        startDestination = Routes.TIMELINE,
        // P8：页面切换不做转场动画。默认的 fade 700ms 期间上一屏还留在组合里、还能被点到：
        // 「返回」按钮和下一屏左上角的铃铛/返回键重叠在同一块位置。真机反馈「返回后立刻点
        // 左上角 → 白屏」：那一指点到的是上一屏的「返回」→ 再 pop 一次 → 回退栈空了。
        enterTransition = { EnterTransition.None },
        exitTransition = { ExitTransition.None },
        popEnterTransition = { EnterTransition.None },
        popExitTransition = { ExitTransition.None },
    ) {
        composable(Routes.TIMELINE) {
            TimelineScreen(
                onOpenItem = { itemId -> nav.navigate(Routes.detail(itemId)) },
                onNewNote = { categoryId -> nav.navigate(Routes.noteEditor(categoryId = categoryId)) },
                onOpenBoxes = { nav.navigate(Routes.BOXES) },
                onOpenSettings = { nav.navigate(Routes.SETTINGS) },
                onOpenAxis = { nav.navigate(Routes.AXIS) },
                onOpenSubscriptions = { nav.navigate(Routes.SUBSCRIPTIONS) },
            )
        }

        composable(Routes.AXIS) {
            AxisScreen(
                onBack = { nav.popBackIfOn(Routes.AXIS) },
                onOpenItem = { itemId -> nav.navigate(Routes.detail(itemId)) },
            )
            NavBackHandler { nav.popBackFromSecondary() }
        }

        composable(Routes.SUBSCRIPTIONS) {
            SubscriptionsScreen(
                onBack = { nav.popBackIfOn(Routes.SUBSCRIPTIONS) },
                onOpenSnapshot = { entryId -> nav.navigate(Routes.feedSnapshot(entryId)) },
            )
            NavBackHandler { nav.popBackFromSecondary() }
        }

        composable(Routes.FEED_SNAPSHOT) { entry ->
            val entryId = entry.arguments?.getString("entryId").orEmpty()
            FeedSnapshotScreen(entryId = entryId, onBack = { nav.popBackIfOn(Routes.FEED_SNAPSHOT) })
            NavBackHandler { nav.popBackFromSecondary() }
        }

        composable(Routes.SETTINGS) {
            SettingsScreen(
                onBack = { nav.popBackIfOn(Routes.SETTINGS) },
                onOpenRecycleBin = { nav.navigate(Routes.RECYCLE_BIN) },
            )
            NavBackHandler { nav.popBackFromSecondary() }
        }

        composable(Routes.RECYCLE_BIN) {
            RecycleBinScreen(onBack = { nav.popBackIfOn(Routes.RECYCLE_BIN) })
            NavBackHandler { nav.popBackFromSecondary() }
        }

        composable(Routes.BOXES) {
            BoxesScreen(onBack = { nav.popBackIfOn(Routes.BOXES) })
            NavBackHandler { nav.popBackFromSecondary() }
        }

        composable(
            route = Routes.NOTE_EDITOR,
            arguments = listOf(
                navArgument("itemId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
                navArgument("categoryId") {
                    type = NavType.StringType
                    nullable = true
                    defaultValue = null
                },
            ),
        ) { entry ->
            val itemId = entry.arguments?.getString("itemId")
            val categoryId = entry.arguments?.getString("categoryId")
            // 1.1.0：系统返回键也要走「返回即保存」。把 ViewModel 提到这里拿同一份实例，
            // 交给屏幕显示、也交给 NavBackHandler 在 pop 之前调 saveIfChanged()。
            val editor: NoteEditorViewModel = viewModel(
                factory = NoteEditorViewModel.factory(itemId, categoryId),
            )
            NoteEditorScreen(
                itemId = itemId,
                categoryId = categoryId,
                onDone = { nav.popBackIfOn(Routes.NOTE_EDITOR) },
                viewModel = editor,
            )
            NavBackHandler {
                editor.saveIfChanged()
                nav.popBackFromSecondary()
            }
        }

        composable(Routes.DETAIL) { entry ->
            val itemId = entry.arguments?.getString("itemId").orEmpty()
            ItemDetailScreen(
                itemId = itemId,
                onBack = { nav.popBackIfOn(Routes.DETAIL) },
                onEdit = { nav.navigate(Routes.noteEditor(itemId)) },
                onOpenSnapshot = { nav.navigate(Routes.snapshot(itemId)) },
                // P10：关联跳转**替换**当前详情页，不是往上叠。
                //
                // 详情页没有「唯一的详情页」：`detail/a` → `detail/b` → `detail/a` 若各自压栈，
                // 回退栈会随点击次数线性变长，返回要按好几次才回到列表，且每层都持着完整的
                // ViewModel 与抓取记录订阅。先 popUpTo(DETAIL, inclusive) 把当前这层弹掉、
                // 再压新的：详情栈深度恒为 1 层，返回一次就回到来处。
                onOpenRelated = { relatedId ->
                    nav.navigate(Routes.detail(relatedId)) {
                        popUpTo(Routes.DETAIL) { inclusive = true }
                    }
                },
            )
            NavBackHandler { nav.popBackFromSecondary() }
        }

        composable(Routes.SNAPSHOT) { entry ->
            val itemId = entry.arguments?.getString("itemId").orEmpty()
            SnapshotScreen(
                itemId = itemId,
                onBack = { nav.popBackIfOn(Routes.SNAPSHOT) },
            )
            NavBackHandler { nav.popBackFromSecondary() }
        }
    }
}

/**
 * 1.1.0：系统返回键的二级页出口。
 *
 * 用 Compose 库真实的 `androidx.activity.compose.BackHandler(enabled, onBack)` 注册，
 * 它内部走 `LocalNavigationEventDispatcherOwner` / `OnBackPressedDispatcher`，后注册且
 * enabled 的处理器优先。各目的地内容在 NavHost 自带返回处理器之后组合，所以系统返回
 * 会先落到本屏的 [onBack]（例如编辑器先 saveIfChanged 再 pop）。
 *
 * **主页面（timeline）不挂这个处理器**：抽屉关着时返回键必须交回系统正常退出/退后台。
 */
@Composable
private fun NavBackHandler(onBack: () -> Unit) {
    BackHandler(true) { onBack() }
}

/**
 * 1.1.0：系统返回键从任意二级页退回上一页。
 *
 * 与按钮用的 [popBackIfOn] 不同：参数化 route（`detail/{itemId}`、`note?...` 等）下
 * `currentDestination.route` 的形态可能因库版本不同而是模式串或带参路径，系统返回不能
 * 因字面不等就把事件吞掉。这里只守住底线——当前是主页面就绝不 pop（主页面不能被
 * pop 成空栈/白屏），当前是任意二级页就 pop 一层。系统返回处理器只在对应二级页
 * 组合时注册，回到主页面后随之 dispose，不会继续触发。
 */
private fun NavHostController.popBackFromSecondary() {
    val current = currentDestination?.route ?: return
    if (current == Routes.TIMELINE) return
    popBackStack()
}

/**
 * P8：只在「当前目的地还是本屏」时才 pop。
 *
 * 防二次 pop：返回后旧屏残留的按钮（默认转场期间还在组合里）再触发一次 onBack，
 * 会把刚回到的 timeline 也 pop 掉 → 回退栈空 → 整屏空白（真机反馈的白屏）。
 */
private fun NavHostController.popBackIfOn(route: String) {
    if (currentDestination?.route == route) popBackStack()
}

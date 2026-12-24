package dev.lumen.note.feature.timeline

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lumen.note.core.design.BirdVisit
import dev.lumen.note.core.design.BoxChip
import dev.lumen.note.core.design.DELETE_ZONE_KEY
import dev.lumen.note.core.design.ItemDragController
import dev.lumen.note.core.design.ItemRow
import dev.lumen.note.core.design.Motion
import dev.lumen.note.core.design.paperGrain
import dev.lumen.note.core.design.boxColorOf
import dev.lumen.note.core.design.boxDropTarget
import dev.lumen.note.core.design.itemDragSource
import dev.lumen.note.core.design.swipeHorizontal
import dev.lumen.note.core.design.swipeLeftTo
import dev.lumen.note.core.model.Item
import dev.lumen.note.core.model.connectedToNextIds
import dev.lumen.note.feature.buffer.BufferSheet
import dev.lumen.note.feature.menu.GlassDoorMenu
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 玻璃门菜单打开时右侧遮罩的 testTag：点罩或在罩上右→左滑都关闭菜单。 */
const val GLASS_DOOR_SCRIM_TAG = "glass-door-scrim"

/** P16：主界面内容区（双向手势层）的 testTag。空态与列表都在这一层下面。 */
const val TIMELINE_GESTURE_TAG = "timeline-gesture"

/**
 * 时光流（[[D-005]] §8.4 屏幕 1）。
 *
 * 首屏就是列表，没有引导页、没有空启动动画：这个应用的全部价值在「把东西丢进去」，
 * 让用户先看一屏介绍再进来是浪费他的耐心。
 *
 * **P7 的布局变动**（用户第二轮真机反馈）：
 * - 顶栏左上：一小段「轴 + 铃」= 左侧玻璃门菜单的入口（原 P6 的全宽横杆门铃收小）；
 * - 顶栏下一行（原来横杆门铃那条宽的位置）就是搜索框；
 * - 左侧半屏的**玻璃门菜单**（[GlassDoorMenu]）是二级菜单：时光轴 / 盒子 / 设置；
 * - 原来的右侧藤蔓抽屉整块删掉——藤蔓时间轴变成独立的「时光轴」页（`feature/axis`）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TimelineScreen(
    onOpenItem: (String) -> Unit,
    /** P9：参数改成「新便签该落进哪个盒子」——从盒子筛选里点「写便签」时带上它。 */
    onNewNote: (String?) -> Unit,
    onOpenBoxes: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onOpenAxis: () -> Unit = {},
    onOpenSubscriptions: () -> Unit = {},
    viewModel: TimelineViewModel = viewModel(factory = TimelineViewModel.Factory),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    // P15：提示条单独 collect（原来读 state.message 会把整个 TimelineScreen 挂在 uiState 上：
    // 一条 Snackbar 的出现 + 消费各让整屏重组一次）。
    val message by viewModel.message.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var showCapture by remember { mutableStateOf(false) }
    /** 1.1.0：缓冲区面板是否展开（顶栏「缓冲区」按钮进入）。 */
    var showBuffer by remember { mutableStateOf(false) }
    /** 正在归类的那一条。null 表示对话框关闭。 */
    var classifyTarget by remember { mutableStateOf<Item?>(null) }

    /**
     * 关联多选（=「文档关联」）。两个入口：
     * - 1.1.0 起：顶栏「多选」，点条目加选；
     * - P16 恢复 P9：**主界面内容区右→左滑** → 进入选择态（用户 1.5.0 反馈
     *   「主界面从右往左滑 无法正常唤起文档关联」）。1.1.0 删它时以为与「左→右返回」冲突，
     *   其实二级页返回是左→右、主页面右→左本来空着（只有抽屉开时才用于关菜单）。
     *   必须用 `swipeHorizontal` 一个检测器按方向分派（两个 pointerInput 会互抢 consume）。
     *
     * [selectedIds] 用 **List 而不是 Set**：顺序 = 用户点选顺序，第一条就是组锚点
     * （用户拍板：「用户第一个选定的文档…a 就长出来的比较多」）。
     * Set 不保证迭代顺序（尤其换成别的实现时），锚点会变成不可预测的一篇。
     *
     * 点「关联」→ ViewModel.joinItems(selectedIds) 把这几条并进同一个组；
     * 组仍是扁平集合，不是边，没有环（[[D-006]] K53）。
     */
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<List<String>>(emptyList()) }
    // P15：这里原来有一行无条件读 `state.filter` 的 `val newNoteCategoryId = …`。
    // 它把整个 TimelineScreen 体挂在 uiState 上：任何字段一变 → 整屏自上而下重组 →
    // TopAppBar/Scaffold/BoxChipRow/TimelineList 全部重建 → 每张 ItemRow 的 draw lambda
    // 换新 → 全部藤蔓重画（审计根因链 F3）。现在只在两个 onClick 里现算（读发生在点击时），
    // 不再在屏幕体作用域读 state。

    // 左侧玻璃门菜单：ModalNavigationDrawer 的默认（LTR）起始边就是左边，
    // 不用 P6 那个 RTL 翻转的招了；「半屏」由 ModalDrawerSheet 的 fillMaxWidth(0.5f) 给。
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    /**
     * 1.1.0：抽屉是否已经打开或正在打开。系统返回键、点罩、右→左滑都认这一个条件：
     * `isOpen` 要等开动画落定才为真，`targetValue == Open` 覆盖开动画中的那一小段，
     * 免得刚拉开一点就按返回把应用退掉。
     */
    val drawerOpenOrOpening = drawerState.isOpen || drawerState.targetValue == DrawerValue.Open

    // 1.1.0：若上次进程在菜单开着时被杀（DrawerState 可能以 Open 存过），
    // 回到时光流时先收回 Closed，不让首帧停在一个「菜单自己开着」的状态。
    // 正常进入时本来就是 Closed，这个分支不会动。
    LaunchedEffect(Unit) {
        if (!drawerState.isClosed) drawerState.close()
    }

    /**
     * 拖拽状态机。**整个屏幕共用一份**：拖拽源与落点通过它通信，
     * 而不是走系统的窗口级 `DragEvent`（P6 换掉的原因见 `DragAndDrop.kt` 顶部）。
     */
    val drag = remember { ItemDragController() }

    /** 根容器的窗口位置。幽灵卡片按「窗口坐标 − 根位置」定位，否则会整体偏一个状态栏。 */
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }

    /** 1.1.0：删除区响应边宽（dp→px）与松手后的兔子树桩动画。 */
    val density = LocalDensity.current
    val deleteEdgePx = with(density) { Motion.DELETE_EDGE_DP.dp.toPx() }
    var rabitDrop by remember { mutableStateOf<RabitDrop?>(null) }

    LaunchedEffect(drag, deleteEdgePx) {
        drag.deleteEdgePx = deleteEdgePx
    }

    // 松在删除区（超出边框或贴边）→ 软删进回收站 + 记录落点播动画。
    // 盒子落点优先在 hitTest 里已定，这里只在 key = DELETE_ZONE_KEY 时被调用。
    LaunchedEffect(drag, viewModel) {
        drag.setDeleteHandler { dragged ->
            viewModel.softDeleteToRecycle(dragged.itemId)
            rabitDrop = RabitDrop(
                windowPoint = drag.position,
                startedAt = System.currentTimeMillis(),
            )
        }
    }

    // 门铃/鸟的时钟已下沉到顶栏里的独立叶子 [DoorbellBellWithClock]：
    // 空闲 1 秒 / 飞行 40ms 的 tick 只重组这个 child（及内部的 DoorbellBell）。
    // 注：旧实现也是在 navigationIcon lambda 里读的（按 Compose scope 本就只重组那个 slot）；
    // 下沉后不依赖 lambda 的重启边界，读点更明确，也不会牵连顶栏其它 slot。

    // 一次性提示：显示完立刻清空，否则转屏或重组时会再弹一次。
    LaunchedEffect(message) {
        val msg = message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        // 1.1.0：关掉 Material 自带的抽屉手势。它跟「左→右返回 / 拖出屏幕删除」抢轨迹
        // （真机反馈「拖条目到右边缘菜单莫名展开」）。手势统一由本文件的 swipeHorizontal /
        // swipeLeftTo 与拖拽控制器管；库自带手势关掉后它的 Scrim 点击也一并失效，
        // 所以菜单打开时的点罩关闭由下面自己画的可点遮罩补上。
        gesturesEnabled = false,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier
                    .fillMaxWidth(0.5f)
                    // 1.1.0：右→左滑 = 关玻璃门菜单回主页面。挂在半屏抽屉面上，
                    // 不抢 GlassDoorMenu 内部的纵向滚动；纵向滚不消费水平判定。
                    .swipeLeftTo {
                        if (drawerState.targetValue == DrawerValue.Open) {
                            scope.launch { drawerState.close() }
                        }
                    },
                drawerContainerColor = MaterialTheme.colorScheme.background,
                windowInsets = WindowInsets(0),
            ) {
                // P8：**先等 close() 完再导航**，不要并行 launch + navigate。
                // 转场设成 None 之后，一导航整屏立刻 dispose → rememberCoroutineScope 被取消 →
                // close() 的动画中途夭折 → DrawerState 还是 Open → 被 rememberSaveable 存下 →
                // 返回时光流时抽屉「自己开着」（玻璃门盖半屏）。等 close 结束再走就没这问题。
                GlassDoorMenu(
                    onOpenTimeline = { scope.launch { drawerState.close(); onOpenAxis() } },
                    onOpenBoxes = { scope.launch { drawerState.close(); onOpenBoxes() } },
                    onOpenSettings = { scope.launch { drawerState.close(); onOpenSettings() } },
                    onOpenSubscriptions = { scope.launch { drawerState.close(); onOpenSubscriptions() } },
                )
            }
        },
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { coords ->
                    rootOrigin = coords.positionInWindow()
                    drag.setWindowBounds(coords.boundsInWindow())
                },
        ) {
            Scaffold(
                // 1.1.0：整屏薄薄一层纸面颗粒（覆盖层，不挡点击）。
                modifier = Modifier.fillMaxSize().paperGrain(
                    color = MaterialTheme.colorScheme.onBackground,
                ),
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        navigationIcon = {
                            // 轴 + 铃（P7）：点它开左侧玻璃门菜单。
                            DoorbellBellWithClock(
                                onOpen = {
                                    // 1.1.0：先让铃摇起来，菜单延迟 300ms 再开（用户：「增加一个较短的时间间隔，
                                    // 让人看清，比如 0.3–0.5 秒，不是把人控制在那里硬看动画播完」）。
                                    scope.launch {
                                        delay(Motion.MENU_OPEN_DELAY_MS)
                                        if (drawerState.isClosed) drawerState.open()
                                    }
                                },
                            )
                        },
                        title = {
                            Text(
                                text = "拾光",
                                style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                            )
                        },
                        actions = {
                            // 1.1.0：选择态入口（顶栏「多选」）。P16 起主界面内容区右→左滑也能进入
                            // （见 swipeHorizontal），这里仍保留，作为看得见、读屏可达的入口。
                            TextButton(onClick = {
                                selecting = !selecting
                                selectedIds = emptyList()
                            }) {
                                Text(
                                    text = if (selecting) "完成" else "多选",
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                )
                            }
                            // 1.1.0：剪贴板缓冲区入口 + 待处理计数。
                            TextButton(onClick = { showBuffer = true }) {
                                Text(
                                    text = if (state.bufferEntries.isEmpty()) {
                                        "缓冲区"
                                    } else {
                                        "缓冲区 ${state.bufferEntries.size}"
                                    },
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                )
                            }
                            // 只剩「写便签」以外的盒子/设置在玻璃门菜单里。
                            TextButton(onClick = { onNewNote((state.filter as? TimelineFilter.Box)?.id) }) {
                                Text("写便签", style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                            }
                        },
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.background,
                        ),
                    )
                },
                floatingActionButton = {
                    FloatingActionButton(
                        onClick = { showCapture = true },
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Text("＋", style = MaterialTheme.typography.headlineMedium)
                    }
                },
            ) { padding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(padding),
                ) {
                    // 搜索框：P7 起就在原横杆门铃那条宽的位置（顶栏下一行，撑满宽）。
                    SearchBarRow(
                        query = state.query,
                        onQueryChange = viewModel::setQuery,
                    )

                    BoxChipRow(
                        state = state,
                        onSelect = viewModel::selectFilter,
                        onDrop = viewModel::moveTo,
                        drag = drag,
                    )

                    if (selecting) {
                        SelectionBar(
                            count = selectedIds.size,
                            onCancel = {
                                selecting = false
                                selectedIds = emptyList()
                            },
                            onLink = {
                                // List 保留点选顺序：第一条 = 组锚点（见 selectedIds 注释）。
                                viewModel.joinItems(selectedIds)
                                selecting = false
                                selectedIds = emptyList()
                            },
                        )
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag(TIMELINE_GESTURE_TAG)
                            // 1.1.0 统一手势：左→右滑 = 打开现有左侧玻璃门菜单（用户纠正「不是挪到右边」）。
                            // drawer 自带手势已关，这里从内容区起手，不抢顶栏返回键。
                            // P16：同一检测器再分派 右→左 = 进入关联选择态（用户「主界面从右往左滑
                            // 无法正常唤起文档关联」）。两向必须一个 swipeHorizontal，不能叠两个检测器。
                            .swipeHorizontal(
                                onSwipeRight = {
                                    if (drawerState.isClosed) scope.launch { drawerState.open() }
                                },
                                onSwipeLeft = {
                                    if (!selecting && drawerState.isClosed) {
                                        selecting = true
                                        selectedIds = emptyList()
                                    }
                                },
                            ),
                    ) {
                        when {
                            // 首帧不画骨架屏：加载通常在一帧内完成，闪一下反而更脏。
                            state.loading -> Unit
                            state.total == 0 -> EmptyState(
                                filtered = state.filter !is TimelineFilter.All,
                                query = state.query,
                                onNewNote = { onNewNote((state.filter as? TimelineFilter.Box)?.id) },
                            )
                            else -> TimelineList(
                                state = state,
                                onOpenItem = onOpenItem,
                                onClassify = { classifyTarget = it },
                                drag = drag,
                                selecting = selecting,
                                selectedIds = selectedIds,
                                onToggleSelect = { id ->
                                    selectedIds = if (id in selectedIds) {
                                        selectedIds.filter { it != id }
                                    } else {
                                        selectedIds + id
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // 幽灵卡片画在所有内容之上，且自己不接收任何指针事件（Surface 无 onClick），
            // 否则手指压着它时命中测试会先落到卡片上，落点就永远高亮不了。
            DragGhost(drag = drag, rootOrigin = rootOrigin)

            // 1.1.0：进入删除区时的提示（盒子落点优先，命中盒子不会显示这条）。
            // 拖拽状态在这个小 Composable 里读：hoveredKey 每跨过一个落点就变，
            // 放在父屏作用域会把整个 TimelineScreen 跟着重组。
            DeleteZoneHint(
                drag = drag,
                modifier = Modifier.align(Alignment.TopCenter),
            )

            // 兔子跳进树桩（松手时记录起点与时间；播完自己清空）。
            val rabit = rabitDrop
            if (rabit != null) {
                DeleteRabitOverlay(
                    windowPoint = rabit.windowPoint,
                    rootOrigin = rootOrigin,
                    startedAt = rabit.startedAt,
                    onFinished = {
                        if (rabitDrop?.startedAt == rabit.startedAt) rabitDrop = null
                    },
                )
            }
        }
    }

    // 1.1.0：玻璃门菜单打开时补一层可点遮罩（只盖右半屏，不挡左半屏的门牌）。
    //
    // 为什么需要自己补：`gesturesEnabled = false` 时库里的 Scrim 虽然画出来了，但它的
    // onClick 回调会先检查 gesturesEnabled，等于「看得见、点不动」；用户真机就卡在
    // 这个没有关闭按钮的抽屉里。遮罩放在 ModalNavigationDrawer 之后，叠在最上层；
    // 右半屏才能点/右→左滑，左半屏的 GlassDoorMenu 仍然可点可滚。
    //
    // P15（用户 1.4.0 真机「阴阳屏问题：在侧边栏页面点击画面右侧后显示」）：
    //  1) 遮罩的可见性只看 `drawerState.targetValue == DrawerValue.Open`，不再用
    //     drawerOpenOrOpening：后者的 isOpen 读 settledValue，关闭动画整段仍是 true。
    //     点遮罩那一下 targetValue 立刻变 Closed → 遮罩当帧就移出组合，不用等动画落定。
    //  2) 不再用带 Material3 ripple 的 Surface(onClick)：ripple 的 pressed state layer
    //     就是整块 0.1 黑（与截图像素 242→216 吻合）且是 Android View 层的 RippleHostView
    //     画的；节点在动画收尾被销毁时会把最后一帧留在右半屏上。改 Box +
    //     clickable(indication = null)，没有这层不能退场的 alpha。
    val drawerScrimVisible = drawerState.targetValue == DrawerValue.Open
    if (drawerScrimVisible) {
        Row(modifier = Modifier.fillMaxSize()) {
            Spacer(Modifier.weight(0.5f))
            Box(
                modifier = Modifier
                    .weight(0.5f)
                    .fillMaxHeight()
                    .testTag(GLASS_DOOR_SCRIM_TAG)
                    .semantics {
                        contentDescription = "关闭菜单"
                        role = Role.Button
                    }
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {
                        if (drawerState.targetValue == DrawerValue.Open) {
                            scope.launch { drawerState.close() }
                        }
                    }
                    .swipeLeftTo {
                        if (drawerState.targetValue == DrawerValue.Open) {
                            scope.launch { drawerState.close() }
                        }
                    },
            )
        }
    }

    // 1.1.0：系统返回键（含手势返回/三键返回）在玻璃门菜单打开时先关菜单、留在主页面，
    // 不退出应用、也不走到 NavHost 的 pop。只在菜单打开/正在打开时启用，关着时交回系统。
    BackHandler(drawerOpenOrOpening) {
        if (drawerState.targetValue == DrawerValue.Open) {
            scope.launch { drawerState.close() }
        }
    }

    if (showCapture) {
        QuickCaptureSheet(
            onDismiss = { showCapture = false },
            onSubmit = { text ->
                viewModel.submit(text)
                showCapture = false
            },
        )
    }

    if (showBuffer) {
        BufferSheet(
            entries = state.bufferEntries,
            onDismiss = { showBuffer = false },
            onPromote = viewModel::promoteBuffer,
            onPromoteAll = viewModel::promoteAllBuffer,
            onDismissEntry = viewModel::dismissBuffer,
            onDismissAll = viewModel::dismissAllBuffer,
        )
    }

    val target = classifyTarget
    if (target != null) {
        MoveToBoxDialog(
            itemTitle = target.displayTitle,
            boxes = state.boxes,
            currentCategoryId = target.categoryId,
            onDismiss = { classifyTarget = null },
            onPick = { categoryId, boxName ->
                // 与拖拽走同一个方法：两条入口一份逻辑（[[D-006]] F8）。
                viewModel.moveTo(target.id, categoryId, boxName)
            },
        )
    }
}

/**
 * 顶栏门铃 + 它自己的时钟（P13）。
 *
 * 鸟的 `nowMillis` 空闲时最多 1 秒变一次、飞行时 40ms 变一次。P13 之前这个状态在
 * [TimelineScreen] 里声明、在 TopAppBar 的 navigationIcon lambda 里被读取：按 Compose
 * 的 scope 本应只重组那个 lambda（以及 [DoorbellBell]）。现在读取点固定在独立 child，
 * tick 只重组这里，不依赖外层 lambda 的重启边界。
 * 循环仍按 [BirdVisit.nextClockDelayMs] 排下一次唤醒，飞行中密、空闲时省电；
 * [DoorbellBell] 的签名与 onOpen 语义（浅色/深色都延迟 300ms 开抽屉）不变。
 */
@Composable
private fun DoorbellBellWithClock(onOpen: () -> Unit) {
    var nowMillis by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            val now = System.currentTimeMillis()
            nowMillis = now
            delay(BirdVisit.nextClockDelayMs(now))
        }
    }
    DoorbellBell(nowMillis = nowMillis, onOpen = onOpen)
}

/**
 * 搜索框。
 *
 * P7：它现在就在顶栏下面那一行、撑满宽——即原横杆门铃的那条位置（用户说的蓝框）。
 * 搜索是高频动作，藏进图标再展开要多点一次；把整条宽度给它也是最省的版式。
 */
@Composable
private fun SearchBarRow(query: String, onQueryChange: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            modifier = Modifier.weight(1f),
            singleLine = true,
            placeholder = {
                Text(
                    text = "搜标题、正文或链接",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            textStyle = MaterialTheme.typography.bodyMedium,
            shape = MaterialTheme.shapes.small,
            trailingIcon = {
                // 只在有内容时出现：空框里放一个「×」是纯噪声。
                if (query.isNotEmpty()) {
                    TextButton(onClick = { onQueryChange("") }) {
                        Text("×", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
        )
    }
}

/**
 * 盒子横条：全部 / 未分类 / 各盒子。
 *
 * 「全部」**不是**落点——把条目拖到「全部」没有语义，让它可接收只会制造
 * 「拖上去了但什么也没发生」的困惑。只有「未分类」和具体盒子才接收。
 *
 * P13：`hoveredKey` 在这里读而不是由父屏传进来。它每跨过一个落点就变一次，
 * 读在 TimelineScreen 作用域会让父 scope 重进（可跳过的子项不必然重组，但至少多一轮
 * 父级测量/重组）；现在只重组这条横条。
 */
@Composable
private fun BoxChipRow(
    state: TimelineUiState,
    onSelect: (TimelineFilter) -> Unit,
    onDrop: (itemId: String, categoryId: String?, boxName: String?) -> Unit,
    drag: ItemDragController,
) {
    val hoveredChip = drag.hoveredKey
    // P14：原来在 chip-all 的 item lambda 里每次重组 sumOf 全盒子；缓存一下。
    val allCount = remember(state.boxes, state.uncategorizedCount) {
        state.boxes.sumOf { it.count } + state.uncategorizedCount
    }
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "chip-all") {
            BoxChip(
                name = "全部",
                count = allCount,
                color = MaterialTheme.colorScheme.primary,
                selected = state.filter is TimelineFilter.All,
                onClick = { onSelect(TimelineFilter.All) },
            )
        }

        item(key = "chip-unc") {
            BoxChip(
                name = "未分类",
                count = state.uncategorizedCount,
                color = MaterialTheme.colorScheme.outline,
                selected = state.filter is TimelineFilter.Uncategorized,
                onClick = { onSelect(TimelineFilter.Uncategorized) },
                modifier = Modifier.boxDropTarget(
                    controller = drag,
                    key = CHIP_UNC,
                    onDrop = { itemId -> onDrop(itemId, null, null) },
                ),
                highlighted = hoveredChip == CHIP_UNC,
            )
        }

        items(state.boxes, key = { it.id }) { box ->
            BoxChip(
                name = box.name,
                count = box.count,
                color = boxColorOf(box.colorKey),
                selected = (state.filter as? TimelineFilter.Box)?.id == box.id,
                onClick = { onSelect(TimelineFilter.Box(box.id)) },
                modifier = Modifier.boxDropTarget(
                    controller = drag,
                    key = box.id,
                    onDrop = { itemId -> onDrop(itemId, box.id, box.name) },
                ),
                highlighted = hoveredChip == box.id,
            )
        }
    }
}

@Composable
private fun TimelineList(
    state: TimelineUiState,
    onOpenItem: (String) -> Unit,
    onClassify: (Item) -> Unit,
    drag: ItemDragController,
    selecting: Boolean,
    selectedIds: List<String>,
    onToggleSelect: (String) -> Unit,
) {
    // 当前显示顺序（跨天组平铺）：相邻同组判定只看这个顺序，不靠「数据库 id 相邻」。
    //
    // P13：显示顺序、组映射、相邻连接都只由 state.groups / state.groupVines 决定，
    // 用 remember 缓存后，选择态、拖拽高亮等其它原因引起的重组不再每次 flatMap 全列表、
    // 重建 HashMap、重扫 connectedToNextIds。key 带齐数据源：任一处数据变化都会重算。
    // 临近藤蔓只在数据变化/重组时由纯函数计算，无后台轮询（见 TimelineViewModel.uiState）。
    val order = remember(state.groups) {
        state.groups.flatMap { group -> group.items.map { it.id } }
    }
    val groupOf = remember(order, state.groupVines) {
        HashMap<String, String>().apply {
            for (id in order) {
                val info = state.groupVines[id]
                if (info != null) put(id, info.groupId)
            }
        }
    }
    val connectedNext = remember(order, groupOf) {
        connectedToNextIds(order, groupOf)
    }
    val connectedPrev = remember(order, connectedNext) {
        HashSet<String>().apply {
            for (i in 1 until order.size) {
                if (order[i - 1] in connectedNext) add(order[i])
            }
        }
    }

    // P14：多选态每次重组都拿 List 做 `in`（O(已选数)×可见行）。转成一个 HashSet 查 O(1)。
    // List 本身保持不变——顺序 = 点选顺序 = 组锚点语义（见 selectedIds 注释）。
    val selectedSet = remember(selectedIds) { selectedIds.toHashSet() }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.groups.forEach { group ->
            item(key = "header-${group.label}-${group.items.first().id}") {
                Text(
                    text = group.label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                )
            }
            items(group.items, key = { it.id }) { item ->
                val isSelected = selecting && item.id in selectedSet
                // P15：`Modifier.itemDragSource(...)` 是 `composed {}`，每次组合都返回一个
                // 没有 equals 的新实例 → 原来 ItemRow 的 modifier 参数恒不等 → 永远不能跳
                // 过重组 → 每次 uiState 变化都把整表藤蔓重画（审计 F2）。用 remember 把
                // 同一个实例留住（键含 id/标题/选择态），ItemRow 才能真正 skip。
                val base = remember(item.id, item.displayTitle, selecting, drag) {
                    if (selecting) {
                        Modifier
                    } else {
                        Modifier.itemDragSource(
                            itemId = item.id,
                            label = item.displayTitle,
                            controller = drag,
                        )
                    }
                }
                ItemRow(
                    item = item,
                    onClick = { if (selecting) onToggleSelect(item.id) else onOpenItem(item.id) },
                    modifier = base,
                    onClassify = if (selecting) null else { { onClassify(item) } },
                    linkedCount = state.linkCounts[item.id] ?: 0,
                    selected = isSelected,
                    groupVine = state.groupVines[item.id],
                    connectedToNext = item.id in connectedNext,
                    connectedFromPrev = item.id in connectedPrev,
                )
            }
        }
    }
}

/** P9：多选状态条（已选 N 条 · 关联 · 取消）。 */
@Composable
private fun SelectionBar(count: Int, onCancel: () -> Unit, onLink: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "已选 $count 条",
                style = MaterialTheme.typography.labelSmall,
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onCancel) {
                Text("取消", style = MaterialTheme.typography.labelSmall)
            }
            TextButton(onClick = onLink, enabled = count >= 2) {
                Text(
                    text = "关联",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (count >= 2) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                )
            }
        }
    }
}

/**
 * 跟手的幽灵卡片。
 *
 * 只画一小块、紧贴手指左上：全尺寸卡片会把落点整片盖住，用户看不见自己要放到哪。
 * 宽度上限 160dp——长标题在这里没有信息价值，它已经写在下面那行里了。
 */
@Composable
private fun DragGhost(drag: ItemDragController, rootOrigin: Offset) {
    val dragged = drag.dragging ?: return
    Surface(
        modifier = Modifier
            // P13：手指位置只在布局阶段读（offset lambda），拖拽移动不再触发本 Composable 重组；
            // 幽灵卡片仍跟手，根原点变化时由父屏传入新的 rootOrigin。
            .offset {
                val local = drag.position - rootOrigin
                IntOffset(local.x.roundToInt() - 32, local.y.roundToInt() - 64)
            }
            .widthIn(max = 160.dp),
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onPrimary,
        shadowElevation = 4.dp,
    ) {
        Text(
            text = dragged.label,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

/**
 * 进入删除区时的提示（P13）。
 *
 * [ItemDragController.dragging] / [ItemDragController.hoveredKey] 只在这个小叶子读，
 * 不再让拖拽 hover 的变化重组整个 TimelineScreen。位置仍由调用方传入的
 * `Modifier.align(Alignment.TopCenter)` 决定，视觉与语义不变。
 */
@Composable
private fun DeleteZoneHint(drag: ItemDragController, modifier: Modifier = Modifier) {
    if (drag.dragging != null && drag.hoveredKey == DELETE_ZONE_KEY) {
        Surface(
            modifier = modifier.padding(top = 12.dp),
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ) {
            Text(
                text = "松手移进回收站",
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * 空状态。三种情况文案不同，混用会让用户看不懂「为什么这里什么都没有」。
 *
 * [query] 优先于 [filtered]：搜索没结果时，最可能的解释是「关键词不对」，
 * 而不是「这个盒子里没东西」——后者会把用户引去拖拽，而他要的是改关键词。
 */
@Composable
private fun EmptyState(filtered: Boolean, query: String, onNewNote: () -> Unit) {
    val searching = query.isNotBlank()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = when {
                searching -> "没搜到「$query」"
                filtered -> "这个盒子里还没有东西"
                else -> "还没有东西进来"
            },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            text = when {
                searching -> "只搜标题、正文与链接，不搜回收站。换个词试试。"
                filtered -> "把条目拖到这个盒子上，或点条目里的「移入盒子」。"
                else -> "点右下角丢一条，或用其他应用的分享把文字和链接送进来。"
            },
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
        // 搜索无结果时不给「写便签」：用户此刻的意图是找个已有的东西，
        // 给他一个新建入口只会让他更困惑。
        if (!searching) {
            Row(modifier = Modifier.padding(top = 16.dp)) {
                TextButton(onClick = onNewNote) {
                    Text(
                        text = if (filtered) "写一条便签" else "写第一条便签",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

/** 「未分类」芯片的 key。用不可能与 UUID 撞上的字符串，避免误判。 */
private const val CHIP_UNC = "\u0000uncategorized"

/** 1.1.0：一次拖出删除的动画参数（松手窗口坐标 + 开始时刻）。 */
private data class RabitDrop(
    val windowPoint: Offset,
    val startedAt: Long,
)

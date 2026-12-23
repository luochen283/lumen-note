package dev.lumen.note.feature.timeline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.lumen.note.core.design.BoxChip
import dev.lumen.note.core.design.ItemDragController
import dev.lumen.note.core.design.ItemRow
import dev.lumen.note.core.design.boxColorOf
import dev.lumen.note.core.design.boxDropTarget
import dev.lumen.note.core.design.itemDragSource
import dev.lumen.note.core.model.Item
import dev.lumen.note.feature.menu.GlassDoorMenu
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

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
    val snackbarHostState = remember { SnackbarHostState() }
    var showCapture by remember { mutableStateOf(false) }
    /** 正在归类的那一条。null 表示对话框关闭。 */
    var classifyTarget by remember { mutableStateOf<Item?>(null) }

    /**
     * P10 关联多选：右向左滑进选择模式，再点其余条目加选。
     * 选满后点「关联」→ ViewModel.joinItems(selectedIds) 把这几条并进同一个组。
     *
     * **没有锚点**：组是集合，不是星形 —— 选 3 条就是 3 条同组互认，
     * 不会出现「b 与 c 互认不上」的边语义，也没有成环的可能（[[D-006]] K53）。
     */
    var selecting by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf(emptySet<String>()) }
    val newNoteCategoryId = (state.filter as? TimelineFilter.Box)?.id

    // 左侧玻璃门菜单：ModalNavigationDrawer 的默认（LTR）起始边就是左边，
    // 不用 P6 那个 RTL 翻转的招了；「半屏」由 ModalDrawerSheet 的 fillMaxWidth(0.5f) 给。
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()

    /**
     * 拖拽状态机。**整个屏幕共用一份**：拖拽源与落点通过它通信，
     * 而不是走系统的窗口级 `DragEvent`（P6 换掉的原因见 `DragAndDrop.kt` 顶部）。
     */
    val drag = remember { ItemDragController() }

    /** 根容器的窗口位置。幽灵卡片按「窗口坐标 − 根位置」定位，否则会整体偏一个状态栏。 */
    var rootOrigin by remember { mutableStateOf(Offset.Zero) }

    /**
     * 门铃上的鸟要按秒看时间（`BirdVisit.perchAt`）。1 秒一跳足够：
     * 彩蛋窗口 8 秒，最多晚 1 秒看到鸟落下来，人感觉不到。
     * 不要用 `withFrameNanos` 每帧算——那是 60 次/秒的无谓重组。
     */
    var doorbellClock by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            doorbellClock = System.currentTimeMillis()
        }
    }

    // 一次性提示：显示完立刻清空，否则转屏或重组时会再弹一次。
    LaunchedEffect(state.message) {
        val msg = state.message ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.consumeMessage()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier.fillMaxWidth(0.5f),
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
                .onGloballyPositioned { rootOrigin = it.positionInWindow() },
        ) {
            Scaffold(
                containerColor = MaterialTheme.colorScheme.background,
                snackbarHost = { SnackbarHost(snackbarHostState) },
                topBar = {
                    TopAppBar(
                        navigationIcon = {
                            // 轴 + 铃（P7）：点它开左侧玻璃门菜单。
                            DoorbellBell(
                                nowMillis = doorbellClock,
                                onOpen = { scope.launch { drawerState.open() } },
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
                            // 只剩「写便签」：盒子与设置都在玻璃门菜单里。
                            TextButton(onClick = { onNewNote(newNoteCategoryId) }) {
                                Text("写便签", style = MaterialTheme.typography.bodyMedium)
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
                        hoveredChip = drag.hoveredKey,
                        onSelect = viewModel::selectFilter,
                        onDrop = viewModel::moveTo,
                        drag = drag,
                    )

                    if (selecting) {
                        SelectionBar(
                            count = selectedIds.size,
                            onCancel = {
                                selecting = false
                                selectedIds = emptySet()
                            },
                            onLink = {
                                viewModel.joinItems(selectedIds.toList())
                                selecting = false
                                selectedIds = emptySet()
                            },
                        )
                    }

                    Box(modifier = Modifier.fillMaxSize()) {
                        when {
                            // 首帧不画骨架屏：加载通常在一帧内完成，闪一下反而更脏。
                            state.loading -> Unit
                            state.total == 0 -> EmptyState(
                                filtered = state.filter !is TimelineFilter.All,
                                query = state.query,
                                onNewNote = { onNewNote(newNoteCategoryId) },
                            )
                            else -> TimelineList(
                                state = state,
                                onOpenItem = onOpenItem,
                                onClassify = { classifyTarget = it },
                                drag = drag,
                                selecting = selecting,
                                selectedIds = selectedIds,
                                onToggleSelect = { id ->
                                    selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
                                },
                                onSwipeSelect = { id ->
                                    selecting = true
                                    selectedIds = selectedIds + id
                                },
                            )
                        }
                    }
                }
            }

            // 幽灵卡片画在所有内容之上，且自己不接收任何指针事件（Surface 无 onClick），
            // 否则手指压着它时命中测试会先落到卡片上，落点就永远高亮不了。
            DragGhost(drag = drag, rootOrigin = rootOrigin)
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
 */
@Composable
private fun BoxChipRow(
    state: TimelineUiState,
    hoveredChip: String?,
    onSelect: (TimelineFilter) -> Unit,
    onDrop: (itemId: String, categoryId: String?, boxName: String?) -> Unit,
    drag: ItemDragController,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "chip-all") {
            BoxChip(
                name = "全部",
                count = state.boxes.sumOf { it.count } + state.uncategorizedCount,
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
    selectedIds: Set<String>,
    onToggleSelect: (String) -> Unit,
    onSwipeSelect: (String) -> Unit,
) {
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
                val isSelected = selecting && item.id in selectedIds
                val base = if (selecting) {
                    Modifier
                } else {
                    Modifier
                        .swipeLeftToSelect { onSwipeSelect(item.id) }
                        // 拖拽源。长按起拖，落点在上方的盒子横条。
                        .itemDragSource(
                            itemId = item.id,
                            label = item.displayTitle,
                            controller = drag,
                        )
                }
                ItemRow(
                    item = item,
                    onClick = { if (selecting) onToggleSelect(item.id) else onOpenItem(item.id) },
                    modifier = base,
                    onClassify = if (selecting) null else { { onClassify(item) } },
                    linkedCount = state.linkCounts[item.id] ?: 0,
                    selected = isSelected,
                )
            }
        }
    }
}

/** P9：右向左滑过这个阈值 ⇒ 进入关联多选。抽成纯函数，测试能钉住阈值。 */
internal fun isSelectSwipe(totalDx: Float): Boolean = totalDx <= -SWIPE_SELECT_THRESHOLD_PX

internal const val SWIPE_SELECT_THRESHOLD_PX = 64f

/** 右向左滑动选定。水平拖拽累计超过阈值（负方向）才触发，避免轻扫就误选。 */
internal fun Modifier.swipeLeftToSelect(onSelect: () -> Unit): Modifier = pointerInput(Unit) {
    var total = 0f
    detectHorizontalDragGestures(
        onDragStart = { total = 0f },
        onHorizontalDrag = { change, amount ->
            total += amount
            change.consume()
        },
        onDragEnd = { if (isSelectSwipe(total)) onSelect() },
    )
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
    val local = drag.position - rootOrigin
    Surface(
        modifier = Modifier
            .offset { IntOffset(local.x.roundToInt() - 32, local.y.roundToInt() - 64) }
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

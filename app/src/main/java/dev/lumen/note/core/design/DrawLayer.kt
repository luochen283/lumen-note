package dev.lumen.note.core.design

import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer

/**
 * P14：自绘节点的「图层隔离」修饰符。
 *
 * 背景：Compose 的 `invalidateDraw()` 会一路冒到最近的 layer；如果节点链上没有任何
 * `graphicsLayer` 边界，就会冒到整屏根 layer，把整棵树（所有可见卡片上的 Canvas 回调）
 * 重新录一遍。1.3.0 的顶栏灯呼吸 60ms 一 tick（深色）、门铃时钟 1s 一 tick、摇铃 30ms、
 * 兔子 16ms——每次 tick 都成了「全屏重绘」的扳机；同屏卡片越多，每次重录越贵，
 * 帧率就越低（用户线索：「同屏文档元素越多，帧率越少」）。
 *
 * 给昂贵自绘节点（卡片藤蔓覆盖、时光轴藤、门铃灯、兔子层……）各挂一个 `graphicsLayer`，
 * 它们的 invalidateDraw 就只重录自己这一层：灯呼吸只重录 64×52dp 的小层，不再连带
 * 整屏几十张卡片重跑 `drawGroupIvyCoverage`（每卡最多 27 片叶 × 多层 Path）。
 *
 * 这个 Modifier 没有参数、不读任何 state：同一个实例可在任意位置 `then` 复用（常量），
 * 不会因为重组产生新的 GraphicsLayerElement 比较问题。默认属性全为 1/0，只起
 * 「独立图层」作用；不改变布局尺寸、位置，不裁剪（clip=false）。
 */
private val IsolatedDrawLayer: Modifier = Modifier.graphicsLayer { }

/** 见 [IsolatedDrawLayer]。返回的 Modifier 复用一个常量实例，可安全 `then`。 */
fun Modifier.isolatedDrawLayer(): Modifier = this.then(IsolatedDrawLayer)

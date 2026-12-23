package dev.lumen.note.core.design

/**
 * 盒子芯片的显示数据。
 *
 * 这是 UI 模型，不是领域模型：它把「盒子」与「这个盒子里有几条」合成一个东西，
 * 因为界面永远是两者一起出现。领域层的 `Category` 不带计数——
 * 计数是 `items` 表的聚合结果，塞进 `Category` 会让它在不同场景下含义不一致。
 *
 * 放 `core/design` 而不是 `feature/timeline`：盒子页与时光流顶部横条都要用它，
 * 放某个 feature 包里会让另一个 feature 反向依赖（[[D-005]] §2 的依赖方向）。
 */
data class BoxChipUi(
    val id: String,
    val name: String,
    val colorKey: String,
    val count: Int,
)

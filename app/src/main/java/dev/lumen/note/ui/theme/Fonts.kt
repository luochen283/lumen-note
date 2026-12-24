package dev.lumen.note.ui.theme

import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import dev.lumen.note.R

/**
 * 拾光打包字族（1.1.0 新增）。
 *
 * 字体是 LXGW WenKai TC Regular（霞鶩文楷，复古楷体，SIL Open Font License 1.1），
 * 文件在 `res/font/lxgw_wenkai_tc_regular.ttf`，授权全文随工程放在
 * `assets/fonts/ofl-lxgw-wenkai-tc.txt`。
 *
 * 为什么打包：此前标题用 `FontFamily.Serif` 走系统衬线，真机上回落成系统无衬线或缺字，
 * 门的黑板字（GlassDoorMenu 用 `MaterialTheme.typography` 的标题样式）尤其明显。
 * 打包后门、页面标题与 Markdown 标题都从 [Display] 拿同一份字。
 *
 * 简体覆盖：已核过字体 cmap——GB2312 一级 3755/3755、二级 3008/3008，共 6763 个常用
 * 简体字全部有字形（总码位 22401 个）。虽然字体名叫 TC、字形按繁体书写规范，但简体字
 * 是有的，不会出现缺字方框。
 *
 * 只有一个字重文件（Regular，OS/2 weight=400），所以全部标题样式都请求 FontWeight.Normal：
 * 字体族里没有 Medium/Bold 档，请求 Medium 只会让排版器去找不存在的字重或触发合成粗体。
 * 用户要「先看到字体正常显示」，字重让位。
 */
object ShiguangFonts {
    /** 标题/门牌/Markdown 标题共用的打包楷体族。 */
    val Display: FontFamily = FontFamily(
        Font(R.font.lxgw_wenkai_tc_regular, FontWeight.Normal),
    )
}

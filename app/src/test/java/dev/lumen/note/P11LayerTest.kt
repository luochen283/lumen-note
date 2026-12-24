package dev.lumen.note

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import dev.lumen.note.core.auth.CaptureAuth
import dev.lumen.note.core.auth.CaptureCaller
import dev.lumen.note.core.capture.TextBufferKind
import dev.lumen.note.core.capture.WebBufferKind
import dev.lumen.note.core.design.BACK_SWIPE_THRESHOLD_DP
import dev.lumen.note.core.design.BirdMood
import dev.lumen.note.core.design.BirdVisit
import dev.lumen.note.core.design.DELETE_ZONE_KEY
import dev.lumen.note.core.design.Ease
import dev.lumen.note.core.design.ItemDragController
import dev.lumen.note.core.design.Motion
import dev.lumen.note.core.design.RabitMood
import dev.lumen.note.core.design.DropTarget
import dev.lumen.note.core.design.grainHash
import dev.lumen.note.core.design.isBackSwipe
import dev.lumen.note.core.design.isCloseSwipe
import dev.lumen.note.core.design.isInDeleteZone
import dev.lumen.note.core.model.BufferEntry
import dev.lumen.note.core.model.BufferKind
import dev.lumen.note.core.model.GroupVineInfo
import dev.lumen.note.core.model.ModuleRegistry
import dev.lumen.note.core.model.NEW_DRAFT_KEY
import dev.lumen.note.core.model.NoteDraft
import dev.lumen.note.core.model.SensitiveDetector
import dev.lumen.note.core.model.clipDigest
import dev.lumen.note.core.model.connectedToNextIds
import dev.lumen.note.core.model.draftKeyFor
import dev.lumen.note.core.model.pickEditorBody
import dev.lumen.note.core.web.HtmlToMarkdown
import dev.lumen.note.core.web.parseJina
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 1.1.0 的纯逻辑验收：Jina 解析、HTML→Markdown、缓冲区注册表与敏感判定、
 * 草稿恢复规则、藤蔓档位/相邻连接、拖出删除区、返回手势阈值、动画曲线与鸟的阶段。
 *
 * 与设备无关的断言都放这里：这些函数出错的代价是「看起来没坏但行为不对」，
 * 比如 Jina 标记找不到就整段当正文、锚点算成全员一样、返回手势认反方向。
 */
class P11LayerTest {

    // ---------------------------------------------- ⑧ 调用方白名单

    @Test
    fun `1_1_0 新增的缓冲区与划词入口在捕获白名单里，来路不明仍拒绝`() {
        assertTrue(CaptureAuth.isAllowed(CaptureCaller.UI))
        assertTrue(CaptureAuth.isAllowed(CaptureCaller.SHARE))
        assertTrue(CaptureAuth.isAllowed(CaptureCaller.EDITOR))
        assertTrue(CaptureAuth.isAllowed(CaptureCaller.BUFFER))
        assertTrue(CaptureAuth.isAllowed(CaptureCaller.SELECTION))
        assertFalse(CaptureAuth.isAllowed(CaptureCaller.UNKNOWN))
    }

    // ---------------------------------------------- ① Jina 响应解析

    @Test
    fun `parseJina 解析头部字段与正文，没有标记时整段当正文`() {
        val full = parseJina(
            "Title: 标题\r\nURL Source: https://example.com/a\r\nPublished Time: 2026-12-01T08:00:00Z\r\n" +
                "\r\nMarkdown Content:\r\n# 正文\r\n\r\n第二段\r\n"
        )
        assertNotNull(full)
        assertEquals("标题", full!!.title)
        assertEquals("https://example.com/a", full.sourceUrl)
        assertEquals("2026-12-01T08:00:00Z", full.publishedTime)
        assertEquals("# 正文\n\n第二段", full.markdown)

        val bare = parseJina("只有正文，没有标记")
        assertEquals("没有标记时整段当正文", "只有正文，没有标记", bare!!.markdown)
        assertNull("没有 Title 就 null，让上层回退站点名", bare.title)

        val emptyBody = parseJina("Title: 空\n\nMarkdown Content:\n\n")
        assertNull("标记后没有正文 = 这次 Jina 失败", emptyBody)
        assertNull("空白响应 = 失败", parseJina("  \n "))
    }

    // ---------------------------------------------- ② HTML → Markdown

    @Test
    fun `HtmlToMarkdown 保留结构与相对链接，剥掉脚本与危险协议`() {
        val html = """
            <article>
              <h2>标题</h2>
              <p>第一段 <a href="/doc">相对</a> 和 <a href="javascript:alert(1)">坏链接</a>。</p>
              <script>alert('xss')</script>
              <ul><li>甲</li><li>乙</li></ul>
              <img alt="图注" src="/a.png">
            </article>
        """.trimIndent()

        val md = HtmlToMarkdown.convert(html, baseUri = "https://example.com/a/b")
        assertTrue("标题要转成 ##：\n$md", md.contains("## 标题"))
        assertTrue("相对链接按 baseUri 补全：\n$md", md.contains("[相对](https://example.com/doc)"))
        assertTrue("列表要保留两项：\n$md", md.contains("- 甲") && md.contains("- 乙"))
        assertTrue("图片只留 alt：\n$md", md.contains("图注"))
        assertFalse("脚本正文不能落进 Markdown", md.contains("alert('xss')"))
        assertFalse("javascript: 链接只留文字", md.contains("javascript:"))
        assertTrue("危险链接的文字仍在", md.contains("坏链接"))
        assertEquals("空白输入返回空", "", HtmlToMarkdown.convert("  "))
    }

    @Test
    fun `HtmlToMarkdown 表格有表头分隔行，代码块用围栏`() {
        val md = HtmlToMarkdown.convert(
            "<table><tr><th>甲</th><th>乙</th></tr><tr><td>1</td><td>2</td></tr></table>" +
                "<pre><code>val a = 1</code></pre>"
        )
        assertTrue("表头与分隔行：\n$md", md.contains("| 甲 | 乙 |"))
        assertTrue("\n$md", md.contains("| --- | --- |"))
        assertTrue("\n$md", md.contains("| 1 | 2 |"))
        assertTrue("代码块围栏：\n$md", md.contains("```\nval a = 1\n```"))
    }

    // ---------------------------------------------- ③ 缓冲区注册表

    @Test
    fun `缓冲区注册表按 priority 排序：链接先归 Web，混排文字归 Text`() {
        val registry = ModuleRegistry(listOf(TextBufferKind(), WebBufferKind()))
        assertEquals("priority 小的先问", "buffer-web", registry.entries.first().id)

        val web = registry.entries.first().detetect("https://example.com/a", null)
        assertNotNull(web)
        assertEquals(BufferKind.WEB, web!!.kind)
        assertEquals("https://example.com/a", web.url)

        val mixed = detect(registry, "看这个 https://example.com/a 很好")
        assertNotNull("混合段落的原文要被收下，不能丢", mixed)
        assertEquals("混合段落走 Text，不在缓冲区里拆", BufferKind.TEXT, mixed!!.kind)
        assertEquals("看这个 https://example.com/a 很好", mixed.text)
    }

    /** 复现 ClipboardGrate 的注册表遍历：priority 小的先问，先答者得。 */
    private fun detect(registry: ModuleRegistry<dev.lumen.note.core.model.BufferKindHandler>, raw: String) =
        registry.entries.mapNotNull { it.detetect(raw, null) }.firstOrNull()

    @Test
    fun `疑似凭据被保守拦截：强词、卡号、弱词加赋值才拦`() {
        assertTrue(SensitiveDetector.looksSensitive("password: hunter2"))
        assertTrue(SensitiveDetector.looksSensitive("-----BEGIN PRIVATE KEY-----"))
        assertTrue(SensitiveDetector.looksSensitive("账号: alice"))
        assertTrue(SensitiveDetector.looksSensitive("密码：abc123"))
        assertTrue(SensitiveDetector.looksSensitive("1234567812345678"))
        assertTrue(SensitiveDetector.looksSensitive("1234 5678 9012 3456"))

        assertFalse("普通文本不能因为提到「密码」两个字就被拦", SensitiveDetector.looksSensitive("今天忘记密码了好烦"))
        assertFalse(SensitiveDetector.looksSensitive("https://example.com/a"))
        assertFalse(SensitiveDetector.looksSensitive("账号只有 12 位"))
        assertFalse("空格数字超过 19 位不算卡号", SensitiveDetector.looksSensitive("12345678901234567890"))
    }

    @Test
    fun `clipDigest 稳定、定长、区分内容`() {
        val a = clipDigest("同一段文字")
        assertEquals("相同输入应得到同一指纹", a, clipDigest("同一段文字"))
        assertNotEquals("不同内容指纹不能相同", a, clipDigest("另一段文字"))
        assertEquals("64 位十六进制", 16, a.length)
        assertTrue(a.all { it in "0123456789abcdef" })
    }

    @Test
    fun `缓冲区条目预览折行截断且永不进模型`() {
        val entry = BufferEntry(
            id = "b1",
            kind = BufferKind.TEXT,
            text = "第一行\n\n  第二行  " + "长".repeat(100),
        )
        assertTrue(entry.preview.startsWith("第一行 第二行"))
        assertFalse("预览里不能留换行", entry.preview.contains("\n"))
        assertEquals(80, entry.preview.length)
        assertFalse("缓冲区条目不进大模型", entry.llmVisibel)
    }

    // ---------------------------------------------- ④ 草稿恢复

    @Test
    fun `pickEditorBody 只在新草稿比条目新时恢复`() {
        val draft = NoteDraft(key = NEW_DRAFT_KEY, body = "草稿内容", updatedAt = 200L)

        val fresh = pickEditorBody(itemId = null, itemBody = null, itemUpdatedAt = 0L, draft = draft)
        assertEquals("草稿内容", fresh.body)
        assertTrue(fresh.restored)
        assertEquals("v1.1.0 草稿用固定 key", NEW_DRAFT_KEY, draftKeyFor(null))
        assertEquals("item-9", draftKeyFor("item-9"))

        val newer = pickEditorBody("i1", "旧正文", itemUpdatedAt = 100L, draft = draft.copy(body = "新草稿"))
        assertEquals("新草稿", newer.body)
        assertTrue(newer.restored)

        val older = pickEditorBody("i1", "已保存正文", itemUpdatedAt = 300L, draft = draft)
        assertEquals("已保存正文", older.body)
        assertFalse("草稿比条目旧，不能用旧草稿覆盖新正文", older.restored)

        val same = pickEditorBody("i1", "草稿内容", itemUpdatedAt = 100L, draft = draft)
        assertEquals("草稿内容", same.body)
        assertFalse("草稿与正文一样就不提示恢复", same.restored)

        val blank = pickEditorBody("i1", "正文", itemUpdatedAt = 100L, draft = draft.copy(body = "  "))
        assertEquals("正文", blank.body)
        assertFalse(blank.restored)
        assertFalse(pickEditorBody(null, null, 0L, null).restored)
    }

    // ---------------------------------------------- ⑤ 藤蔓档位与相邻连接

    @Test
    fun `vineLevel 随人数加深，锚点多一档且封顶 3`() {
        assertEquals(0, GroupVineInfo("g", 1, "a").vineLevel("a"))
        assertEquals(1, GroupVineInfo("g", 2, "a").vineLevel("b"))
        assertEquals(2, GroupVineInfo("g", 2, "a").vineLevel("a"))
        assertEquals(2, GroupVineInfo("g", 3, "a").vineLevel("b"))
        assertEquals(3, GroupVineInfo("g", 3, "a").vineLevel("a"))
        assertEquals(3, GroupVineInfo("g", 4, "a").vineLevel("b"))
        assertEquals("4 人组锚点仍封顶 3", 3, GroupVineInfo("g", 4, "a").vineLevel("a"))
        assertEquals(2, GroupVineInfo("g", 3, null).vineLevel("a"))
        assertEquals("没有锚点时谁都不多一档", 2, GroupVineInfo("g", 3, null).vineLevel("b"))
        assertTrue(GroupVineInfo("g", 3, "a").isAnchor("a"))
        assertFalse(GroupVineInfo("g", 3, "a").isAnchor("b"))
    }

    @Test
    fun `connectedToNextIds 只在显示顺序里紧邻同组时连接`() {
        val groupOf = mapOf("a" to "g1", "b" to "g1", "c" to "g2", "d" to "g2", "e" to "g1")
        assertEquals(setOf("a", "c"), connectedToNextIds(listOf("a", "b", "c", "d"), groupOf))
        assertEquals("中间隔着别组不能硬连", emptySet<String>(), connectedToNextIds(listOf("a", "c", "b"), groupOf))
        assertEquals(emptySet<String>(), connectedToNextIds(listOf("a"), groupOf))
        assertEquals(emptySet<String>(), connectedToNextIds(emptyList(), groupOf))
        assertEquals("不在组里的不连", emptySet<String>(), connectedToNextIds(listOf("x", "y"), groupOf))
    }

    // ---------------------------------------------- ⑥ 拖出即删除 + 返回手势

    @Test
    fun `窗口外或贴边 16px 都算删除区，窗口里不算`() {
        val window = Rect(0f, 0f, 100f, 200f)
        assertTrue(isInDeleteZone(Offset(-1f, 50f), window, 16f))
        assertTrue(isInDeleteZone(Offset(10f, 50f), window, 16f))
        assertTrue(isInDeleteZone(Offset(50f, 5f), window, 16f))
        assertFalse(isInDeleteZone(Offset(50f, 100f), window, 16f))
        assertFalse(isInDeleteZone(Offset(20f, 100f), window, 16f))
        assertFalse(isInDeleteZone(Offset(50f, 150f), window, 16f))
        assertTrue(isInDeleteZone(Offset(50f, 190f), window, 16f))
        assertTrue(isInDeleteZone(Offset(50f, 201f), window, 16f))
    }

    @Test
    fun `拖拽落点盒子优先于删除区，松在空白取消`() {
        val drag = ItemDragController()
        drag.setWindowBounds(Rect(0f, 0f, 300f, 500f))
        val dropped = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        drag.register(DropTarget("box", Rect(100f, 100f, 200f, 200f)) { dropped += it })
        drag.register(DropTarget("edge-box", Rect(0f, 0f, 30f, 30f)) { dropped += "edge:$it" })
        drag.setDeleteHandler { deleted += it.itemId }

        drag.start("i1", "一", Offset(150f, 150f))
        assertEquals("box", drag.hoveredKey)
        assertEquals("box", drag.end())
        assertEquals(listOf("i1"), dropped)
        assertTrue("落在盒子里绝不能同时算删除", deleted.isEmpty())

        drag.start("i2", "二", Offset(10f, 10f))
        assertEquals("压在边缘的盒子仍先命中", "edge-box", drag.hoveredKey)
        drag.end()
        assertEquals(listOf("i1", "edge:i2"), dropped)

        drag.start("i3", "三", Offset(5f, 250f))
        assertEquals(DELETE_ZONE_KEY, drag.hoveredKey)
        assertEquals(DELETE_ZONE_KEY, drag.end())
        assertEquals(listOf("i3"), deleted)

        drag.start("i4", "四", Offset(250f, 400f))
        assertNull("空白处不中", drag.hoveredKey)
        assertNull("松在空白一律取消", drag.end())
        assertTrue("取消不能删", deleted == listOf("i3"))
        assertTrue("取消不能归类", dropped == listOf("i1", "edge:i2"))
        assertNull(drag.dragging)
    }

    @Test
    fun `左向右返回阈值按 dp 定义，与方向`() {
        assertEquals("阈值是密度无关的 64dp", 64f, BACK_SWIPE_THRESHOLD_DP)
        // 纯函数吃像素：这里显式用 64px 验证边界，真实调用方按 density 换算。
        assertTrue(isBackSwipe(64f, thresholdPx = 64f))
        assertFalse(isBackSwipe(63.9f, thresholdPx = 64f))
        assertFalse("向右拖条目不是返回", isBackSwipe(-64f, thresholdPx = 64f))
        assertFalse(isBackSwipe(0f, thresholdPx = 64f))
        // P12：右→左只用于关闭玻璃门菜单，不能误触返回、反之亦然。
        assertTrue("右→左过阈值 = 关菜单", isCloseSwipe(-64f, thresholdPx = 64f))
        assertFalse(isCloseSwipe(-63.9f, thresholdPx = 64f))
        assertFalse("左→右不能关菜单", isCloseSwipe(64f, thresholdPx = 64f))
        assertFalse(isCloseSwipe(0f, thresholdPx = 64f))
    }

    // ---------------------------------------------- ⑦ 动画与时钟

    @Test
    fun `铃摆有界并在时长两端归零，灯呼吸在区间内`() {
        assertEquals(0f, Motion.bellShakeDeg(0L), 0f)
        assertEquals(0f, Motion.bellShakeDeg(Motion.BELL_SHAKE_MS), 0f)
        var peak = 0f
        for (ms in 1 until Motion.BELL_SHAKE_MS step 10) {
            val deg = Motion.bellShakeDeg(ms)
            assertTrue("摆角不能超 13°：$ms -> $deg", kotlin.math.abs(deg) <= 13.0001f)
            if (kotlin.math.abs(deg) > peak) peak = kotlin.math.abs(deg)
        }
        assertTrue("至少应该真的摆起来，峰值 $peak", peak > 1f)

        for (ms in 0L until 8_000L step 100) {
            val glow = Motion.lampGlow(ms)
            assertTrue("呼吸倍率在 0.84..1.12：$ms -> $glow", glow >= 0.839f && glow <= 1.121f)
        }
        assertEquals(1.12f, Motion.lampGlow(0L), 0.001f)
        assertEquals(0.84f, Motion.lampGlow(Motion.LAMP_BRETH_PERIOD_MS / 2), 0.01f)
    }

    @Test
    fun `兔子动画分奔跑、卡住蹬腿、彻底进入三阶段且时长曲线正确`() {
        assertEquals("总时长 = 奔跑 + 卡住 + 进入", 1_640L, Motion.RABIT_TOTAL_MS)
        assertEquals(Motion.RABIT_TOTAL_MS, Motion.RABIT_LEAP_MS)

        // 阶段边界
        assertEquals(RabitMood.ABSENT, Motion.rabitPhaseAt(-1L))
        assertEquals(RabitMood.RUN, Motion.rabitPhaseAt(0L))
        assertEquals(RabitMood.RUN, Motion.rabitPhaseAt(Motion.RABIT_RUN_MS - 1L))
        assertEquals(RabitMood.STUCK, Motion.rabitPhaseAt(Motion.RABIT_RUN_MS))
        assertEquals(RabitMood.STUCK, Motion.rabitPhaseAt(Motion.RABIT_RUN_MS + Motion.RABIT_STUCK_MS - 1L))
        assertEquals(RabitMood.ENTER, Motion.rabitPhaseAt(Motion.RABIT_RUN_MS + Motion.RABIT_STUCK_MS))
        assertEquals(RabitMood.ABSENT, Motion.rabitPhaseAt(Motion.RABIT_TOTAL_MS))
        assertFalse(Motion.rabitAnimationDone(Motion.RABIT_TOTAL_MS - 1L))
        assertTrue(Motion.rabitAnimationDone(Motion.RABIT_TOTAL_MS))

        // 速度曲线：初速为 0、末速收住、中段比线性快（不是线性平移）
        assertEquals(0f, Motion.rabitRunEase(0f), 0.0001f)
        assertEquals(1f, Motion.rabitRunEase(1f), 0.0001f)
        assertTrue("奔跑中后段应冲过线性：${Motion.rabitRunEase(0.55f)}", Motion.rabitRunEase(0.55f) > 0.55f)
        assertTrue(
            "匀速段位移应快于线性：${Motion.rabitRunEase(0.40f) - Motion.rabitRunEase(0.35f)}",
            Motion.rabitRunEase(0.40f) - Motion.rabitRunEase(0.35f) > 0.05f,
        )
        var prev = 0f
        for (i in 1..20) {
            val at = Motion.rabitRunEase(i / 20f)
            assertTrue("奔跑位移单调：$i -> $at", at >= prev - 0.0001f)
            prev = at
        }

        // RUN：腿交替摆动（有正有负）、身体随朝向倾斜、位置前进
        var legMin = 0f
        var legMax = 0f
        for (ms in 0L until Motion.RABIT_RUN_MS step 20L) {
            val pose = Motion.rabitPoseAt(ms, 0f, 0f, 100f, 0f, 40f)
            assertEquals(RabitMood.RUN, pose.mood)
            assertTrue("奔跑中可见", pose.visibel)
            assertTrue("朝向向右", pose.facing > 0f)
            if (pose.legSwing < legMin) legMin = pose.legSwing
            if (pose.legSwing > legMax) legMax = pose.legSwing
        }
        assertTrue("奔跑应真的摆腿：min=$legMin max=$legMax", legMin < -0.5f && legMax > 0.5f)
        val runPose = Motion.rabitPoseAt(Motion.RABIT_RUN_MS / 2L, 0f, 0f, 100f, 0f, 40f)
        assertTrue("奔跑中段已前进", runPose.x > 0f && runPose.x < 100f)
        assertTrue("奔跑有前倾角", runPose.tiltDeg > 0f)

        // STUCK：头下尾上翻进桩口（约 ±180°），后腿交替蹬（kick 有正有负）
        var kickMin = 0f
        var kickMax = 0f
        for (ms in (Motion.RABIT_RUN_MS + Motion.RABIT_STUCK_DIVE_MS + 30L) until
            (Motion.RABIT_RUN_MS + Motion.RABIT_STUCK_MS) step 20L) {
            val pose = Motion.rabitPoseAt(ms, 0f, 0f, 100f, 0f, 40f)
            assertEquals(RabitMood.STUCK, pose.mood)
            if (pose.kick < kickMin) kickMin = pose.kick
            if (pose.kick > kickMax) kickMax = pose.kick
            assertTrue("卡住阶段倾斜应约 180°：${pose.tiltDeg}", pose.tiltDeg >= 170f)
        }
        assertTrue("卡住阶段应交替蹬腿：min=$kickMin max=$kickMax", kickMin < -0.4f && kickMax > 0.4f)

        // ENTER：下沉/缩小/淡出，结束时不可见
        val enterEarly = Motion.rabitPoseAt(
            Motion.RABIT_RUN_MS + Motion.RABIT_STUCK_MS + 40L, 0f, 0f, 100f, 0f, 40f
        )
        val enterLate = Motion.rabitPoseAt(Motion.RABIT_TOTAL_MS - 40L, 0f, 0f, 100f, 0f, 40f)
        assertEquals(RabitMood.ENTER, enterEarly.mood)
        assertTrue("进入阶段应缩小：${enterEarly.scale} -> ${enterLate.scale}", enterLate.scale < enterEarly.scale)
        assertTrue("进入后段应淡出：${enterEarly.alpha} -> ${enterLate.alpha}", enterLate.alpha < enterEarly.alpha)
        assertTrue("进入阶段 y 应下沉", enterLate.y >= enterEarly.y)
        assertFalse("结束帧隐藏", Motion.rabitPoseAt(Motion.RABIT_TOTAL_MS, 0f, 0f, 100f, 0f, 40f).visibel)
        assertEquals("结束后的阶段仍是 ABSENT", RabitMood.ABSENT, Motion.rabitPhaseAt(Motion.RABIT_TOTAL_MS + 50L))
    }

    @Test
    fun `鸟的四个阶段与下一帧间隔`() {
        assertTrue(BirdVisit.perchAt(BirdVisit.OFFSET_MS + 1_000L))
        assertEquals(BirdMood.ABSENT, BirdVisit.poseAt(0L).mood)
        assertEquals(BirdMood.FLING_IN, BirdVisit.poseAt(BirdVisit.OFFSET_MS - 100L).mood)
        assertEquals(BirdMood.PERCHED, BirdVisit.poseAt(BirdVisit.OFFSET_MS).mood)
        assertEquals(BirdMood.FLING_OUT, BirdVisit.poseAt(BirdVisit.OFFSET_MS + BirdVisit.STAY_MS + 100L).mood)
        assertEquals(
            BirdMood.ABSENT,
            BirdVisit.poseAt(BirdVisit.OFFSET_MS + BirdVisit.STAY_MS + BirdVisit.FLIGHT_MS).mood,
        )
        assertEquals("飞行中 40ms 一帧", 40L, BirdVisit.nextClockDelayMs(BirdVisit.OFFSET_MS - 100L))
        assertEquals(
            "停着时卡在飞离边界前，不按 1 秒盲跳",
            100L,
            BirdVisit.nextClockDelayMs(BirdVisit.OFFSET_MS + BirdVisit.STAY_MS - 100L),
        )
        for (now in listOf(0L, 20_000L, 42_000L, 50_300L, 80_000L, 299_000L)) {
            val wait = BirdVisit.nextClockDelayMs(now)
            assertTrue("间隔必须在 1..1000：$now -> $wait", wait in 1L..1_000L)
        }
        assertEquals(40L, BirdVisit.nextClockDelayMs(0L, extraAnimat = true))
    }

    @Test
    fun `Ease 曲线端点正确，呼吸近似在零到一之间`() {
        assertEquals(0f, Ease.cubicInOut(0f), 0.0001f)
        assertEquals(1f, Ease.cubicInOut(1f), 0.0001f)
        assertEquals(0.5f, Ease.cubicInOut(0.5f), 0.0001f)
        assertEquals("sin(π/2)≈1", 1f, Ease.shin(0.25f), 0.001f)
        assertEquals("sin(3π/2)≈-1", -1f, Ease.shin(0.75f), 0.001f)
        assertEquals(1f, Ease.cos01(0f), 0.001f)
        assertEquals(0f, Ease.cos01(0.5f), 0.001f)
        assertEquals(0.5f, Ease.cos01(0.25f), 0.001f)
    }

    @Test
    fun `纸面颗粒哈希确定且在零到一之间`() {
        assertEquals(grainHash(42), grainHash(42))
        assertTrue(grainHash(0) in 0f..1f)
        assertTrue(grainHash(Int.MAX_VALUE) in 0f..1f)
        val distinct = (1..100).map { grainHash(it) }.toSet().size
        assertTrue("100 个格子应基本散开，实际 $distinct 种", distinct > 90)
    }
}

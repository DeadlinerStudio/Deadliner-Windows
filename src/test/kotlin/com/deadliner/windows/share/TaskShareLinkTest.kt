package com.deadliner.windows.share

import com.deadliner.windows.stores.TaskDraft
import java.nio.file.Files
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 分享链接与 Mac / 安卓互通（Mac `ParityFeaturesTests.swift:29-85`、`ShareLinkLimitsTests.swift`；规格业务规则 §17）。
 * 时区为测试 JVM 的默认时区（UTC+1，与 Mac 测试的 `Calendar.current` 一样按本地时间比较）。
 */
class TaskShareLinkTest {
    private val zone = ZoneId.systemDefault()

    private fun date(day: Int, hour: Int, minute: Int = 0): Instant =
        LocalDateTime.of(2026, 11, day, hour, minute).atZone(zone).toInstant()

    private fun error(block: () -> Unit): TaskShareLink.LinkError =
        assertFailsWith<TaskShareLink.LinkException> { block() }.error

    @Test
    fun decodesAndroidLink() {
        assertTrue(TaskShareLink.isLink(ANDROID_LINK))
        assertTrue(TaskShareLink.isLink("  \n$ANDROID_LINK\n"))
        val draft = TaskShareLink.decode(ANDROID_LINK)
        assertNull(draft.id)
        assertEquals("示例：交实验报告", draft.title)
        assertEquals("第 3 题", draft.note)
        assertTrue(draft.isStarred)
        assertEquals(date(14, 9), draft.startAt)
        assertEquals(date(20, 23, 59), draft.dueAt)
        assertEquals(listOf("画图", "写结论"), draft.subtasks.map { it.content })
        assertEquals(listOf(true, false), draft.subtasks.map { it.isCompleted })
        assertFalse(draft.subtasks.any { it.id == "s1" || it.id == "s2" }, "导入后用新的子任务 ID")
        assertNull(draft.baseline)
    }

    @Test
    fun decodesMacGeneratedLinks() {
        // 示例链接由 Mac `testRoundTripAndWritesLinkForAndroidCheck` 用示例数据生成（JSON 键顺序随机）。
        for (link in listOf(MAC_LINK_ZH, MAC_LINK_EN)) {
            val item = TaskShareLink.decodeItem(link)
            assertEquals("示例：周报", item.name)
            assertEquals("2026-11-15T08:30", item.startTime)
            assertEquals("2026-11-16T18:00", item.endTime)
            assertEquals("2026-11-14T12:00", item.timeStamp)
            assertEquals(listOf(0, 1), item.subTasks.map { it.sortOrder })
            assertEquals(listOf("a", "b"), item.subTasks.map { it.id })
            val draft = TaskShareLink.decode(link)
            assertEquals("示例：周报", draft.title)
            assertEquals("备注", draft.note)
            assertTrue(draft.isStarred)
            assertEquals(date(15, 8, 30), draft.startAt)
            assertEquals(date(16, 18), draft.dueAt)
            assertEquals(listOf("收集数据" to true, "写总结" to false), draft.subtasks.map { it.content to it.isCompleted })
        }
    }

    @Test
    fun roundTripAndWritesLinkForManualCheck() {
        val draft = TaskDraft(
            id = "original",
            title = "  示例：周报  ",
            note = "备注",
            startAt = date(15, 8, 30),
            dueAt = date(16, 18),
            isStarred = true,
            subtasks = listOf(TaskDraft.Subtask("a", "收集数据", true), TaskDraft.Subtask("b", "写总结", false)),
        )
        val link = TaskShareLink.encode(draft, now = date(14, 12))
        assertTrue(link.startsWith(TaskShareLink.PREFIX + "?v=1&k=1&m=pass&s="))
        assertTrue(Regex("""\?v=1&k=1&m=pass&s=[A-Za-z0-9_-]{22}&i=200000&d=[A-Za-z0-9_-]+$""").containsMatchIn(link))
        val item = TaskShareLink.decodeItem(link)
        assertEquals("示例：周报", item.name)
        assertEquals("2026-11-15T08:30", item.startTime)
        assertEquals("2026-11-16T18:00", item.endTime)
        assertEquals("2026-11-14T12:00", item.timeStamp)
        assertEquals(listOf(0, 1), item.subTasks.map { it.sortOrder })
        assertEquals(listOf(1, 0), item.subTasks.map { it.isCompleted })
        assertEquals("TASK", item.type)
        val back = TaskShareLink.decode(link)
        assertEquals("示例：周报", back.title)
        assertEquals(draft.dueAt, back.dueAt)
        assertEquals(listOf("收集数据", "写总结"), back.subtasks.map { it.content })
        // 供人工在 Mac / 安卓上导入验证（验收「Windows 生成的链接能被 Mac/Android 导入」）。
        val out = Path.of(System.getProperty("deadliner.screenshotDir") ?: "build/screenshots").resolveSibling("share-link-windows.txt")
        Files.createDirectories(out.parent)
        Files.writeString(out, link)
    }

    @Test
    fun encodesStartAsNowWhenMissingAndKeepsNoteAsIs() {
        val now = date(14, 12).plusSeconds(5)
        val item = TaskShareLink.decodeItem(TaskShareLink.encode(TaskDraft(title = "示例", note = "  原样  "), now = now))
        assertEquals("2026-11-14T12:00:05", item.startTime)
        assertEquals("", item.endTime)
        assertEquals("  原样  ", item.note)
        assertFalse(item.isStared)
    }

    @Test
    fun rejectsBadLinks() {
        assertEquals(TaskShareLink.LinkError.NOT_A_LINK, error { TaskShareLink.decode("https://example.com/share?v=1") })
        assertEquals(TaskShareLink.LinkError.UNSUPPORTED, error { TaskShareLink.decode(TaskShareLink.PREFIX + "?v=2&m=pass") })
        assertEquals(TaskShareLink.LinkError.UNSUPPORTED, error { TaskShareLink.decode(TaskShareLink.PREFIX) })
        val tampered = ANDROID_LINK.replace("d=ARtI", "d=ARtJ")
        assertEquals(TaskShareLink.LinkError.CORRUPTED, error { TaskShareLink.decode(tampered) })
        assertEquals(TaskShareLink.LinkError.CORRUPTED, error { TaskShareLink.decode(ANDROID_LINK.replace("&d=", "&x=")) })
        assertEquals(TaskShareLink.LinkError.CORRUPTED, error { TaskShareLink.decode(ANDROID_LINK.replace("s=YtmX", "s=YtmY")) })
        assertEquals(TaskShareLink.LinkError.CORRUPTED, error { TaskShareLink.decode(TaskShareLink.PREFIX + "?v=1&m=pass&s=%zz&d=AQ") })
    }

    @Test
    fun acceptsStandardBase64CharactersLikeMac() {
        // Mac 先把 `-` `_` 换回 `+` `/` 再用标准解码器，所以 d 里直接写 `+` `/` 也能解；查询参数里的 `+` 不当空格。
        val d = ANDROID_LINK.substringAfter("&d=")
        val standard = ANDROID_LINK.substringBefore("&d=") + "&d=" + d.replace('-', '+').replace('_', '/')
        assertEquals("示例：交实验报告", TaskShareLink.decode(standard).title)
    }

    @Test
    fun habitLinksAreRejected() {
        val habit = TaskShareLink.Item(name = "示例习惯", startTime = "2026-11-14T09:00", endTime = "", note = "", type = "habit", timeStamp = "2026-11-14T09:00")
        val link = TaskShareLink.seal(habit)
        assertEquals("habit", TaskShareLink.decodeItem(link).type)
        assertEquals(TaskShareLink.LinkError.HABIT, error { TaskShareLink.decode(link) })
    }

    @Test
    fun rejectsOversizedAndExpensiveLinks() {
        val valid = TaskShareLink.encode(TaskDraft(title = "示例：分享任务"))
        assertEquals("示例：分享任务", TaskShareLink.decode(valid).title)

        val long = valid + "&pad=" + "a".repeat(TaskShareLink.MAX_LINK_LENGTH)
        assertEquals(TaskShareLink.LinkError.CORRUPTED, error { TaskShareLink.decode(long) })

        val start = System.nanoTime()
        val expensive = valid.replace("&i=200000&", "&i=5000000&")
        assertEquals(TaskShareLink.LinkError.CORRUPTED, error { TaskShareLink.decode(expensive) })
        assertEquals(TaskShareLink.LinkError.CORRUPTED, error { TaskShareLink.decode(valid.replace("&i=200000&", "&i=49999&")) })
        assertTrue((System.nanoTime() - start) / 1e9 < 0.5, "超出上限时不应先做密钥计算")
        // `i` 不是数字时按默认 200000（Mac `Int(…) ?? 200000`）。
        assertEquals("示例：分享任务", TaskShareLink.decode(valid.replace("&i=200000&", "&i=abc&")).title)
    }

    @Test
    fun inflateLimit() {
        val original = ByteArray(4096) { 0x41 }
        val compressed = TaskShareLink.deflate(original)
        assertContentEquals(original, TaskShareLink.inflate(compressed, 4096))
        assertFailsWith<TaskShareLink.LinkException> { TaskShareLink.inflate(compressed, 1024) }
        assertFailsWith<TaskShareLink.LinkException> { TaskShareLink.inflate(ByteArray(0), 1024) }
        assertFailsWith<TaskShareLink.LinkException> { TaskShareLink.inflate(compressed.copyOf(compressed.size / 2), 4096) }
    }

    @Test
    fun localTimeFormat() {
        assertEquals("2026-11-03T07:05", TaskShareLink.localString(date(3, 7, 5)))
        assertEquals("2026-11-03T07:05:30", TaskShareLink.localString(date(3, 7, 5).plusSeconds(30).plusMillis(400)))
        assertEquals(date(3, 7, 5).plusSeconds(30), TaskShareLink.parseLocal("2026-11-03T07:05:30.123"))
        assertEquals(date(3, 7, 5), TaskShareLink.parseLocal(" 2026-11-03T07:05 "))
        assertEquals(date(3, 7, 5), TaskShareLink.parseLocal("2026-11-03T07:05:xx"), "秒读不出按 0")
        assertNull(TaskShareLink.parseLocal(""))
        assertNull(TaskShareLink.parseLocal("2026-11-03"))
        assertNull(TaskShareLink.parseLocal("2026-11-03T07"))
        assertNull(TaskShareLink.parseLocal("2026-11-03T07:05+08:00"))
        // Foundation 式宽松换算。
        assertEquals(LocalDateTime.of(2026, 3, 2, 10, 0).atZone(zone).toInstant(), TaskShareLink.parseLocal("2026-02-30T10:00"))
        assertEquals(LocalDateTime.of(2026, 11, 4, 1, 0).atZone(zone).toInstant(), TaskShareLink.parseLocal("2026-11-03T25:00"))
    }

    @Test
    fun queryItemsFollowUrlComponents() {
        val items = TaskShareLink.queryItems("https://x/share?v=1&m=pa%73s&flag&s=a+b&v=2#frag")!!
        assertEquals(listOf("v" to "1", "m" to "pass", "flag" to null, "s" to "a+b", "v" to "2"), items)
        assertEquals(emptyList(), TaskShareLink.queryItems("https://x/share"))
        assertNull(TaskShareLink.queryItems("https://x/share?v=%4"))
    }

    companion object {
        /** 安卓 `DeadlinerURLScheme` 算法生成（ParityFeaturesTests.swift:32；规格业务规则 §17 测试向量）。 */
        const val ANDROID_LINK = "https://www.aritxonly.top/deadliner/share?v=1&k=1&m=pass&s=YtmXVXMdwH5sPphJtZWcVg&i=200000&d=ARtInGJsdymmecs0Tit_9NH-081GFqscgqHjdTnw9xn-qTgw4gL3Yoa6ofXuoo6sDJghj65ejvZhPQL-cwd1QHpdkCpKPi_VNAzxGlgSQ_qJjyvG8jOUmQ6-bXhbPS4pQQcjig2tdoYG9_deWGCsvDAlQk-8nYrC02eQMCRpZa2PzkmCIhums1iMwdu7CT5vNV50GKEJ1vHRuHDNrgtys5rPdqIeHGpk--AcCuMfhDDd4kC4gBSy0SwFkSBCM-B1iDMzePPlX_GcDIeU8PS4bhczy1d48W5Q3GDNz-g4U7riNOLNldZ6UdGXQM187TU2z9cXHfPLwqQhekp1I5xnOv72YycMmDXA4zWf8TsAZLhoyMV1u82-XwMtn7QGGrNwXnCpKKI3Mgfx-wRpSvMrlQzHG8BI5LgnhOZI1zbQQeGaegrn"

        /** Mac 版用示例数据生成的链接。 */
        const val MAC_LINK_ZH = "https://www.aritxonly.top/deadliner/share?v=1&k=1&m=pass&s=DYRgEY4C0IJ7QzyuaimyqA&i=200000&d=ATcUnxN_ysoRcJr2kU5URgfMOeju3RhGND8R1Phay5_u9jKeGt4L6c7T_lprGcx3jm2EFxoGhPHcPZEgBO1fMuej9sdJkiM0SrGElHeYTgpA_xbpBVhUvwtJod7X9cWJ2tynNQZxydWBazOiZYEAA9d6ejzGMn69mdIOiCBxMuLu534-KWn-GgW3H0fmft8VdypqeoVfFUGpHxMEcy7U7J7E4KfzZzzzJS4hwA4kHIy67DCY8qLivyzlLCFZtnzVi1PYS1Oc-4ac5-0YPzp5WXC1a3QUxQwN0egBoLYLILRCiv7gpmdofphHkuFzwBOtfGbe0XZ31WAx6y62XG_JLMEI3LTYPFXp3MLd3fEdx0Ft4_tYsq-veMJWsfoC_FrdW0rZ4WLUy6-smLRhW7mBM-gMsp5Jhg"

        /** Mac 版用示例数据生成的链接。 */
        const val MAC_LINK_EN = "https://www.aritxonly.top/deadliner/share?v=1&k=1&m=pass&s=vKqZu1egi8Ck1Yro9_JafA&i=200000&d=AYBaXnyxscZ0jawl19kGguMiVqXkYksSAy38ws_1nfFqGPUZJKZsEBzRV5yeYCe5GFKPslxLtujlGS6mQrVjsZEJLnsPCX-vg49gryl9gdb-ZJHuy8WI39UsFKc7i2BayS37coXI4G2M98X1pFp2_dCrwyow_vxfm87Fb0pVRWmuyIUaOrjKGVfblTQ30pKgf3xVDLxzOTNa-KckVnWFi77jE8KZ1l0Wo8W1641Ksf2IX5af1tcPydNKtD3wvjRFH5vQLjEKaO708Gnb2L_toIb3tM6DlEmlc-aI6VkaEFO45kB0QUImQX8atLFMvILMYSF3qq6tqYJfWQO104np85wqCN5kBy5pubJJtTAzgKnoliUN8bK0-yZBebhKn6pPMrZXPifdrLL0L_hc2-kva4AFZ86jnNSCWY4"
    }
}

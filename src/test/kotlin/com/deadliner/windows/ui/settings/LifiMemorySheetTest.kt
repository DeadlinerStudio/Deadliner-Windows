package com.deadliner.windows.ui.settings

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import androidx.compose.ui.unit.dp
import com.deadliner.domain.memory.MemoryFragment
import com.deadliner.windows.ReferenceShots
import com.deadliner.windows.TestCore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.stores.LifiMemoryStore
import com.deadliner.windows.theme.*
import com.deadliner.windows.ui.components.*
import kotlinx.coroutines.runBlocking
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class LifiMemorySheetTest {
    private val core = TestCore.open()
    private val memory = core.database.memory
    private val store = LifiMemoryStore(core)
    private val previous = Strings.language
    private val fragment = MemoryFragment("test-lifi-fragment-one", "Prefers morning sessions.", "preference", "2026-12-01T10:00:00.000Z", 5, "2026-12-01T10:00:00.000Z", false)

    @BeforeTest fun prepare() { Strings.language = AppLanguage.ZH_HANS }
    @AfterTest fun finish() { core.close(); Strings.language = previous }

    @Test
    fun editsPreserveFragmentMetadataAndDeletesUseSyncTombstones() = runBlocking {
        memory.create(fragment)
        assertEquals("profile", store.saveProfile("  profile\n").profile)
        assertEquals(fragment, store.edit(fragment.uid, "   ").fragments.single())
        val edited = store.edit(fragment.uid, "  New value\n").fragments.single()
        assertTrue(edited.updatedAt > fragment.updatedAt)
        assertEquals(fragment.copy(content = "New value", updatedAt = edited.updatedAt), edited)
        assertTrue(store.delete(fragment.uid).fragments.isEmpty())
        assertTrue(core.database.backups.export().contains(fragment.uid))
        assertTrue(store.edit(fragment.uid, "stale").fragments.isEmpty())
        val next = fragment.copy(uid = "two")
        memory.create(next)
        val ids = listOf(next.uid)
        val cleared = store.clear(ids)
        assertTrue(cleared.fragments.isEmpty())
        assertEquals("", cleared.profile)
        assertEquals(cleared, store.clear(ids))
    }

    @Test
    fun failedClearRollsBackCoreTombstonesAndChangeLogAndCanBeRetried() = runBlocking {
        val other = fragment.copy(uid = "second")
        memory.create(fragment)
        memory.create(other)
        memory.updateUserProfile("original")
        java.sql.DriverManager.getConnection("jdbc:sqlite:" + core.databasePath.toUri().toASCIIString()).use { db ->
            db.createStatement().use { sql ->
                fun logCount() = sql.executeQuery("SELECT count(*) FROM changelog").use { rows -> rows.next(); rows.getLong(1) }
                val visible = listOf(fragment.uid, other.uid)
                val before = store.load()
                val count = logCount()
                // 第一个墓碑及其 changelog 已由 Core 写入，第二个触发 SQLite 错误。
                sql.execute("CREATE TRIGGER reject_test_delete BEFORE UPDATE ON memory_fragment WHEN NEW.uid = 'second' AND NEW.is_deleted = 1 BEGIN SELECT RAISE(ABORT, 'test failure'); END")
                assertFails { store.clear(visible) }
                assertEquals(before, store.load())
                assertEquals(count, logCount())
                sql.execute("DROP TRIGGER reject_test_delete")
                memory.create(fragment.copy(uid = "merged-later"))
                val after = store.clear(visible)
                assertEquals(listOf("merged-later"), after.fragments.map { it.uid })
                assertEquals("", after.profile)
            }
        }
    }

    @Test
    fun editingAndClearingUseNestedModalsAndEscapeClosesOnlyTheEditor() = runDesktopComposeUiTest(780, 720) {
        memory.create(fragment)
        memory.updateUserProfile("original")
        var open by mutableStateOf(true)
        setContent {
            DeadlinerTheme(AppearancePrefs(), reduceMotion = true) {
                ModalLayer(remember { SheetHostState() }) {
                    if (open) LifiMemorySheet(store, onDismiss = { open = false })
                }
            }
        }
        waitUntil(timeoutMillis = 4000) { onAllNodesWithText(fragment.content).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("用户画像").performTextReplacement("unsaved")
        onNodeWithText("编辑").performClick()
        onNodeWithContentDescription("编辑碎片记忆").performTextReplacement("new value")
        onNodeWithContentDescription("编辑碎片记忆").performKeyInput { pressKey(Key.Escape) }
        onNodeWithContentDescription("编辑碎片记忆").assertDoesNotExist()
        onNodeWithContentDescription("用户画像").assertTextEquals("unsaved")
        assertTrue(open)
        onNodeWithText("编辑").performClick()
        onNodeWithContentDescription("编辑碎片记忆").performTextReplacement(" changed ")
        onNodeWithText("保存").performClick()
        waitUntil(timeoutMillis = 4000) { onAllNodesWithText("changed").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("用户画像").assertTextEquals("original")
        onNodeWithContentDescription("用户画像").performTextReplacement("  new profile  ")
        onNodeWithText("保存画像").performClick()
        waitUntil(timeoutMillis = 4000) { memory.getUserProfile() == "new profile" }
        onNodeWithText("清空所有记忆").performClick()
        onNodeWithText("确认清空所有记忆？").assertExists()
        onNodeWithText("取消").performClick()
        assertEquals("new profile", memory.getUserProfile())
        onNodeWithText("清空所有记忆").performClick()
        onNodeWithText("清空").performClick()
        waitUntil(timeoutMillis = 4000) { onAllNodesWithText("暂无碎片记忆").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("清空所有记忆").assertIsNotEnabled()
        assertEquals("", memory.getUserProfile())
    }

    // Spec 06 §8 / checklist: 「完成」 is the dialog's confirmation button at the bottom right (spec 08 §0), as in the
    // other sheets that port Mac's ToolbarItem(.confirmationAction) (CategoryManagerSheet, CategoryBrowserSheet).
    @Test
    fun doneIsTheFooterButtonAtTheBottomRight() = runDesktopComposeUiTest(780, 720) {
        var open by mutableStateOf(true)
        setContent {
            DeadlinerTheme(AppearancePrefs(), reduceMotion = true) {
                ModalLayer(remember { SheetHostState() }) {
                    if (open) LifiMemorySheet(store, onDismiss = { open = false })
                }
            }
        }
        waitUntil(timeoutMillis = 4000) { onAllNodesWithText("暂无碎片记忆").fetchSemanticsNodes().isNotEmpty() }
        val title = onNodeWithText("记忆管理").getBoundsInRoot()
        val done = onNodeWithText("完成").assertIsEnabled().getBoundsInRoot()
        val sheetLeft = title.left - 20.dp
        val sheetRight = sheetLeft + 500.dp
        val sheetBottom = title.top + (title.bottom - title.top) / 2 - 24.dp + 560.dp
        // Footer row: 55 dp high under a 1 dp separator, 20 dp end padding, button vertically centred.
        assertEquals((sheetRight - 20.dp).value, done.right.value, 1f, "done=$done title=$title")
        assertEquals((sheetBottom - 27.5.dp).value, ((done.top + done.bottom) / 2).value, 1.5f, "done=$done title=$title")
        assertTrue(done.right - done.left >= DialogButtonMinWidth, "done=$done")
        onNodeWithText("完成").performClick()
        waitUntil(timeoutMillis = 4000) { !open }
    }

    @Test
    fun rendersMemorySheetsInBothLanguagesAndSchemes() {
        memory.create(fragment)
        memory.create(fragment.copy(uid = "two", content = "When suggesting study times, leave enough room for the journey home from the campus library.", createdAt = "2026-12-03T10:00:00.000Z"))
        memory.updateUserProfile("Plans classes and exercise a week at a time.")
        val full = runBlocking { store.load() }
        val empty = LifiMemoryStore.Snapshot("", emptyList())
        for ((file, snapshot, confirm) in listOf(Triple("frame-lifi-memory", full, false), Triple("frame-lifi-memory-empty", empty, false),
            Triple("frame-lifi-memory-clear", full, true))) {
            ReferenceShots.renderAll(file, 500, 560) {
                ModalLayer(remember { SheetHostState() }) {
                    LifiMemoryFrame({}, enabled = true) {
                        GroupedForm(Modifier.fillMaxSize()) { LifiMemoryGroups(snapshot, snapshot.profile, {}, true, {}, {}, {}, {}) }
                    }
                    if (confirm) LifiClearDialog({}, {})
                }
            }
        }
        ReferenceShots.renderAll("frame-lifi-memory-edit", 420, 260) {
            ModalLayer(remember { SheetHostState() }) { LifiFragmentEditor(fragment, false, null, {}, {}) }
        }
    }
}


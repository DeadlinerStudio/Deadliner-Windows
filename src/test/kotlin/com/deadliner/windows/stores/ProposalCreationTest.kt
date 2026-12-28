package com.deadliner.windows.stores

import com.deadliner.windows.TestCore
import com.deadliner.windows.core.CoreTimestamps
import com.deadliner.windows.lifi.LifiException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.time.Instant
import kotlin.test.*

class ProposalCreationTest {
    @Test fun failedConfirmationRollsBackItsWriteAndClosesItsDedicatedThread() = runBlocking {
        TestCore.open().use { core ->
            val tasks = TaskCommands(core.database) {}
            val creation = tasks.createProposal(TaskDraft(title = "example", note = "keep this"), core)
            val original = assertNotNull(core.database.tasks.find(creation.uid))
            lateinit var owner: Thread
            assertFailsWith<IllegalStateException> {
                creation.confirm {
                    owner = Thread.currentThread()
                    core.database.tasks.delete(creation.uid, CoreTimestamps.instant(Instant.now()))
                    delay(5)
                    assertSame(owner, Thread.currentThread())
                    assertTrue(core.database.tasks.find(creation.uid)?.isDeleted == true)
                    error("fixture rollback")
                }
            }
            owner.join(2_000)
            assertFalse(owner.isAlive)
            assertEquals(original, core.database.tasks.find(creation.uid))
            assertTrue(tasks.undoProposal(creation))
            assertNull(tasks.item(creation.uid))
        }
    }

    @Test fun changedChildAndUnrelatedTaskAreNotDeletedWhenAnOldProposalIsWithdrawn() = runBlocking {
        TestCore.open().use { core ->
            val commands = TaskCommands(core.database) {}
            val creation = commands.createProposal(TaskDraft(title = "example"), core)
            val unrelated = commands.save(TaskDraft(title = "example"))
            val draft = assertNotNull(commands.draft(creation.uid))
            commands.save(draft.copy(subtasks = listOf(TaskDraft.Subtask("new-child", "new item", false))))
            assertFailsWith<LifiException> { commands.undoProposal(creation) }
            assertEquals("new item", commands.draft(creation.uid)?.subtasks?.single()?.content)
            assertEquals("example", commands.item(unrelated)?.title)
        }
    }
}

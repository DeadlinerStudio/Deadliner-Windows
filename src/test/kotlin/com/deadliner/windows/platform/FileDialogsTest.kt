package com.deadliner.windows.platform

import com.deadliner.windows.TestDirs
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 文件对话框的过滤器、扩展名与原子写入。系统对话框本身不在测试里打开。 */
class FileDialogsTest {
    @Test
    fun filtersMatchExtensionsIgnoringCase() {
        assertTrue(FileFilter.png().accepts("a.PNG"))
        assertFalse(FileFilter.png().accepts("a.jpg"))
        assertTrue(FileFilter.images().accepts("照片.JPeG"))
        assertFalse(FileFilter.images().accepts("a.txt"))
        assertTrue(FileFilter("all", listOf("*.*")).accepts("README"))
        val previous = Strings.language
        try {
            Strings.language = AppLanguage.ZH_HANS
            assertEquals("PNG 图片" to "图片", FileFilter.png().label to FileFilter.images().label)
            Strings.language = AppLanguage.EN
            assertEquals("PNG image" to "Images", FileFilter.png().label to FileFilter.images().label)
        } finally {
            Strings.language = previous
        }
    }

    @Test
    fun missingExtensionIsAdded() {
        fun name(value: String) = AwtFileDialogs.withExtension(Path.of(value), "png").fileName.toString()
        assertEquals("a.png", name("a"))
        assertEquals("a.PNG", name("a.PNG"))
        assertEquals("a.b.png", name("a.b"))
        assertEquals(Path.of("dir", "a.png"), AwtFileDialogs.withExtension(Path.of("dir", "a"), "png"))
    }

    @Test
    fun atomicWriteReplacesAndLeavesNoTemporaryFiles() {
        val dir = TestDirs.newTempDir("files")
        val target = dir.resolve("a.png")
        writeFileAtomically(target, byteArrayOf(1, 2))
        writeFileAtomically(target, byteArrayOf(3))
        assertContentEquals(byteArrayOf(3), Files.readAllBytes(target))
        assertFailsWith<java.io.IOException> { writeFileAtomically(dir.resolve("missing").resolve("a.png"), byteArrayOf(1)) }
        assertEquals(listOf("a.png"), Files.list(dir).use { files -> files.map { it.fileName.toString() }.toList() })
    }
}

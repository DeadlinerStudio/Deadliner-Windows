package com.deadliner.windows

import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import java.net.URI
import java.nio.channels.SeekableByteChannel
import java.nio.file.AccessDeniedException
import java.nio.file.AccessMode
import java.nio.file.CopyOption
import java.nio.file.DirectoryStream
import java.nio.file.FileAlreadyExistsException
import java.nio.file.FileStore
import java.nio.file.FileSystem
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.NotDirectoryException
import java.nio.file.OpenOption
import java.nio.file.Path
import java.nio.file.PathMatcher
import java.nio.file.WatchEvent
import java.nio.file.WatchKey
import java.nio.file.WatchService
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.FileAttribute
import java.nio.file.attribute.FileAttributeView
import java.nio.file.attribute.UserPrincipalLookupService
import java.nio.file.spi.FileSystemProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** 启动失败时错误窗口里的原因（`Main.kt`）。 */
class StartupErrorTest {
    @Test
    fun reasonIsReadableForEveryKindOfFailure() {
        val previous = Strings.language
        Strings.language = AppLanguage.ZH_HANS
        try {
            assertEquals("SQLITE_CANTOPEN", startupErrorReason(IllegalStateException("SQLITE_CANTOPEN")))
            assertEquals("未知错误", startupErrorReason(IllegalStateException(" ")))
            assertEquals("没有权限访问 settings.json", startupErrorReason(AccessDeniedException("settings.json")))
            // 复检 01-frame/1：没有系统说明的文件异常只有路径，补成一句话；有系统说明时照用。
            assertEquals("找不到 /d/Deadliner", startupErrorReason(NoSuchFileException("/d/Deadliner")))
            assertEquals("已存在同名文件 /d/plain-file", startupErrorReason(FileAlreadyExistsException("/d/plain-file")))
            assertEquals("/d/file 不是文件夹", startupErrorReason(NotDirectoryException("/d/file")))
            assertEquals("无法访问 /d", startupErrorReason(FileSystemException("/d")))
            assertEquals("/d: The device is not ready.", startupErrorReason(FileSystemException("/d", null, "The device is not ready.")))
            assertEquals("路径 \"D:\\Data\" 无效", startupErrorReason(InvalidPathException("\"D:\\Data\"", "Illegal char <\"> at index 0")))
            assertEquals("找不到 /d", startupErrorReason(ExceptionInInitializerError(NoSuchFileException("/d"))))
            Strings.language = AppLanguage.EN
            assertEquals("A file named /d/plain-file already exists", startupErrorReason(FileAlreadyExistsException("/d/plain-file")))
            assertEquals("The path D: isn’t valid", startupErrorReason(InvalidPathException("D:", "x")))
        } finally {
            Strings.language = previous
        }
    }

    /**
     * 复审 lifecycle/0：数据文件夹所在的盘不在了（盘符没有映射、U 盘拔掉）。`Files.createDirectories` 向上找已有的文件夹，连盘的根
     * 也是 NoSuchFileException 时抛的不是 NoSuchFileException，而是 JDK 自己写死的英文 `FileSystemException(<路径>, null,
     * "Unable to determine if root directory exists")`。以前错误窗口照原样显示这句英文；现在同样是「找不到 <路径>」。
     * 异常由真实的 JDK 代码产生（替身文件系统里每个路径，包括 `X:\`，都不存在）。
     */
    @Test
    fun missingDriveUsesTheNotFoundSentence() {
        val error = assertFailsWith<FileSystemException> { Files.createDirectories(MissingDrive.path("X:\\", "Deadliner")) }
        val previous = Strings.language
        try {
            Strings.language = AppLanguage.ZH_HANS
            assertEquals("找不到 X:\\Deadliner", startupErrorReason(error))
            Strings.language = AppLanguage.EN
            assertEquals("X:\\Deadliner can’t be found", startupErrorReason(error))
        } finally {
            Strings.language = previous
        }
    }
}

/**
 * 像 Windows 上没有映射的盘符：每个路径（包括根 `X:\`）都不存在。只实现 `Files.createDirectories` 用到的部分，
 * 让测试拿到 JDK 真正抛出的异常（Windows 的 checkAccess 把 ERROR_FILE_NOT_FOUND / ERROR_PATH_NOT_FOUND 转成 NoSuchFileException）。
 */
internal object MissingDrive {
    fun path(root: String, vararg names: String): Path = DrivePath(root, names.toList())

    private val fakeProvider = object : FileSystemProvider() {
        override fun getScheme() = "missing-drive"
        override fun newFileSystem(uri: URI?, env: MutableMap<String, *>?): FileSystem = throw UnsupportedOperationException()
        override fun getFileSystem(uri: URI?): FileSystem = fakeFileSystem
        override fun getPath(uri: URI): Path = throw UnsupportedOperationException()
        override fun newByteChannel(path: Path, options: MutableSet<out OpenOption>?, vararg attrs: FileAttribute<*>?): SeekableByteChannel =
            throw NoSuchFileException(path.toString())
        override fun newDirectoryStream(dir: Path, filter: DirectoryStream.Filter<in Path>?): DirectoryStream<Path> = throw NoSuchFileException(dir.toString())
        override fun createDirectory(dir: Path, vararg attrs: FileAttribute<*>?) = throw NoSuchFileException(dir.toString())
        override fun delete(path: Path) = throw NoSuchFileException(path.toString())
        override fun copy(source: Path?, target: Path?, vararg options: CopyOption?) = throw UnsupportedOperationException()
        override fun move(source: Path?, target: Path?, vararg options: CopyOption?) = throw UnsupportedOperationException()
        override fun isSameFile(path: Path?, path2: Path?): Boolean = path == path2
        override fun isHidden(path: Path?): Boolean = false
        override fun getFileStore(path: Path): FileStore = throw NoSuchFileException(path.toString())
        override fun checkAccess(path: Path, vararg modes: AccessMode?) = throw NoSuchFileException(path.toString())
        override fun <V : FileAttributeView?> getFileAttributeView(path: Path?, type: Class<V>?, vararg options: LinkOption?): V? = null
        override fun <A : BasicFileAttributes?> readAttributes(path: Path, type: Class<A>?, vararg options: LinkOption?): A =
            throw NoSuchFileException(path.toString())
        override fun readAttributes(path: Path, attributes: String?, vararg options: LinkOption?): MutableMap<String, Any> =
            throw NoSuchFileException(path.toString())
        override fun setAttribute(path: Path, attribute: String?, value: Any?, vararg options: LinkOption?) = throw NoSuchFileException(path.toString())
    }

    private val fakeFileSystem: FileSystem = object : FileSystem() {
        override fun provider() = fakeProvider
        override fun close() {}
        override fun isOpen() = true
        override fun isReadOnly() = false
        override fun getSeparator() = "\\"
        override fun getRootDirectories(): MutableIterable<Path> = mutableListOf()
        override fun getFileStores(): MutableIterable<FileStore> = mutableListOf()
        override fun supportedFileAttributeViews(): MutableSet<String> = mutableSetOf("basic")
        override fun getPath(first: String, vararg more: String): Path = throw UnsupportedOperationException()
        override fun getPathMatcher(syntaxAndPattern: String?): PathMatcher = throw UnsupportedOperationException()
        override fun getUserPrincipalLookupService(): UserPrincipalLookupService = throw UnsupportedOperationException()
        override fun newWatchService(): WatchService = throw UnsupportedOperationException()
    }

    /** 绝对路径是 `X:\` 加名字；相对路径（[root] 为空）只用于 relativize / resolve。 */
    private data class DrivePath(val root: String, val names: List<String>) : Path {
        override fun getFileSystem(): FileSystem = fakeFileSystem
        override fun isAbsolute() = root.isNotEmpty()
        override fun getRoot(): Path? = if (root.isEmpty()) null else DrivePath(root, emptyList())
        override fun getFileName(): Path? = names.lastOrNull()?.let { DrivePath("", listOf(it)) }
        override fun getParent(): Path? = if (names.isEmpty() || root.isEmpty() && names.size == 1) null else DrivePath(root, names.dropLast(1))
        override fun getNameCount() = names.size
        override fun getName(index: Int): Path = DrivePath("", listOf(names[index]))
        override fun subpath(beginIndex: Int, endIndex: Int): Path = DrivePath("", names.subList(beginIndex, endIndex))
        override fun startsWith(other: Path): Boolean = other is DrivePath && other.root == root && names.take(other.names.size) == other.names
        override fun endsWith(other: Path): Boolean = other is DrivePath && other.root.isEmpty() && names.takeLast(other.names.size) == other.names
        override fun normalize(): Path = this
        override fun resolve(other: Path): Path = if (other.isAbsolute) other else DrivePath(root, names + (other as DrivePath).names)
        override fun relativize(other: Path): Path = DrivePath("", (other as DrivePath).names.drop(names.size))
        override fun toUri(): URI = throw UnsupportedOperationException()
        override fun toAbsolutePath(): Path = if (isAbsolute) this else throw UnsupportedOperationException()
        override fun toRealPath(vararg options: LinkOption?): Path = throw NoSuchFileException(toString())
        override fun register(watcher: WatchService?, events: Array<out WatchEvent.Kind<*>>?, vararg modifiers: WatchEvent.Modifier?): WatchKey =
            throw UnsupportedOperationException()
        override fun compareTo(other: Path): Int = toString().compareTo(other.toString())
        override fun iterator(): MutableIterator<Path> = names.map { DrivePath("", listOf(it)) as Path }.toMutableList().iterator()
        override fun toString() = root + names.joinToString("\\")
    }
}

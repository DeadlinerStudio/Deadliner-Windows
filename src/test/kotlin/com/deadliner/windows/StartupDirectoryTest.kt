package com.deadliner.windows

import com.deadliner.windows.core.AppPaths
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import org.junit.Assume
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * 启动第一步（数据目录 → 单实例锁 → 诊断日志，`Main.kt` 的 [prepareStartup]）失败时不抛出 `main`，而是交给错误窗口
 * （「数据库打开失败：<原因>」，同 Mac）。修复前这三步在 try 之外，javaw 下进程静默退出，既没有窗口也没有日志。
 *
 * 数据目录用真实的 [AppPaths.startupRoot]；它会改进程级的数据目录覆盖，每个用例结束时用不带参数的 `startupRoot` 恢复成
 * 测试环境的 `DEADLINER_DATA_DIR`（与 [AppPaths.customRoot] 的初始值相同）。
 */
class StartupDirectoryTest {
    private val previousLanguage = Strings.language
    private val base = TestDirs.newTempDir("startup")
    private val log = base.resolve(STARTUP_FAILURE_LOG)
    private val initialRoot = AppPaths.customRoot

    @BeforeTest fun pinLanguage() { Strings.language = AppLanguage.ZH_HANS }

    @AfterTest fun restore() {
        Strings.language = previousLanguage
        AppPaths.startupRoot(emptyArray())
        assertEquals(initialRoot, AppPaths.customRoot)
    }

    private fun readOnlyDirectory(): Path {
        Assume.assumeTrue("POSIX permissions", "posix" in FileSystems.getDefault().supportedFileAttributeViews())
        val dir = Files.createDirectories(base.resolve("read-only"))
        Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("r-xr-xr-x"))
        Assume.assumeTrue("running as a user that the permissions apply to", !Files.isWritable(dir))
        return dir
    }

    private fun <T> withReadOnly(body: (Path) -> T): T {
        val dir = readOnlyDirectory()
        try {
            return body(dir)
        } finally {
            Files.setPosixFilePermissions(dir, PosixFilePermissions.fromString("rwxr-xr-x"))
        }
    }

    private fun failed(args: Array<String>, configureLog: (Path) -> Unit = { error("must not reach the diagnostics log") }) =
        assertIs<StartupPrelude.Failed>(prepareStartup(args, fallbackLog = log, configureLog = configureLog))

    private fun logged(): String = Files.readString(log)

    /**
     * 参数由应用自己生成（独立数据目录的快捷方式、COM 登记），坏了只可能是快捷方式或登记被改坏。复审 lifecycle/1：以前错误窗口照原样显示
     * JDK 或代码里的英文（`Illegal base64 character 21`、`Input length = 1`、`Invalid Deadliner data directory`），现在是字符串表里的一句。
     */
    @Test
    fun invalidLaunchArgumentIsReportedWithoutFallingBackToTheDefaultDirectory() {
        fun encoded(bytes: ByteArray) = "--deadliner-data-dir=" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        val corrupt = failed(arrayOf("--deadliner-data-dir=!!!"))
        assertEquals("启动参数 --deadliner-data-dir 无效", corrupt.reason)
        assertEquals(initialRoot, AppPaths.customRoot)
        assertTrue(logged().contains("[ERROR][startup] data directory unavailable: com.deadliner.windows.core.InvalidLaunchArgumentException"), logged())
        assertTrue(logged().contains("Illegal base64 character 21"), "the log keeps the technical cause: ${logged()}")

        assertEquals("启动参数 --deadliner-data-dir 无效", failed(arrayOf(encoded("relative/dir".toByteArray()))).reason)
        assertEquals(initialRoot, AppPaths.customRoot)
        assertEquals("启动参数 --deadliner-data-dir 无效", failed(arrayOf(encoded(byteArrayOf(0xC3.toByte(), 0x28)))).reason, "not UTF-8")
        Strings.language = AppLanguage.EN
        assertEquals("The --deadliner-data-dir launch argument isn’t valid", failed(arrayOf("--deadliner-data-dir=!!!")).reason)
        assertEquals(initialRoot, AppPaths.customRoot)
    }

    /** 复审 lifecycle/0：数据文件夹所在的盘不在了，经真实的 `Files.createDirectories`（同 `AppPaths.root()`）落到「找不到 <路径>」。 */
    @Test
    fun missingDriveReachesTheErrorWindowAsNotFound() {
        val failure = assertIs<StartupPrelude.Failed>(
            prepareStartup(emptyArray(), fallbackLog = log, resolveRoot = { Files.createDirectories(MissingDrive.path("X:\\", "Deadliner")) }, configureLog = { error("unreachable") }),
        )
        assertEquals("找不到 X:\\Deadliner", failure.reason)
        assertTrue(logged().contains("Unable to determine if root directory exists"), logged())
    }

    @Test
    fun missingDirectoryUnderAReadOnlyParentShowsWhichPathIsDenied() = withReadOnly { parent ->
        val missing = parent.resolve("Deadliner")
        val failure = failed(arrayOf(AppPaths.launchArgument(missing)))
        assertEquals("没有权限访问 $missing", failure.reason)
        assertTrue(logged().contains("java.nio.file.AccessDeniedException: $missing"), logged())
    }

    @Test
    fun readOnlyDataDirectoryFailsAtTheInstanceLockAndCreatesNothing() = withReadOnly { dir ->
        val failure = failed(arrayOf(AppPaths.launchArgument(dir)))
        assertEquals("没有权限访问 ${dir.resolve("instance.lock")}", failure.reason)
        assertEquals(emptyList(), Files.list(dir).use { it.toList() })
    }

    /** 复检 01-frame/1：数据文件夹的位置上是普通文件时，原因是一句话，不只是路径。 */
    @Test
    fun dataDirectoryOccupiedByAFileIsExplained() {
        val file = Files.writeString(base.resolve("plain-file"), "")
        val failure = failed(arrayOf(AppPaths.launchArgument(file)))
        assertEquals("已存在同名文件 $file", failure.reason)
        assertTrue(logged().contains("java.nio.file.FileAlreadyExistsException: $file"), logged())
        assertTrue(Files.isRegularFile(file))
    }

    /**
     * 复检 01-frame/1：Windows 的 Path.of 不接受 `set X="D:\Data"` 留下的引号、`set X=D:\Data && …` 留下的尾随空格。
     * 以前 AppPaths 在类初始化里解析，抛出的 ExceptionInInitializerError 是 Error，`catch (e: Exception)` 接不住，javaw 下静默退出。
     * macOS 的 Path.of 只拒绝 NUL，用它走同一条路。
     */
    @Test
    fun invalidEnvironmentPathReachesTheErrorWindow() {
        val env = mapOf(AppPaths.DATA_DIR_ENV to "D:\\Data\u0000")
        assertNull(AppPaths.environmentOverride(env), "the AppPaths initializer must not throw")
        val failure = assertIs<StartupPrelude.Failed>(
            prepareStartup(emptyArray(), fallbackLog = log, resolveRoot = { AppPaths.resolveRoot(env, "Windows 11", "C:\\Users\\u") }, configureLog = { error("unreachable") }),
        )
        assertEquals("路径 D:\\Data\u0000 无效", failure.reason)
        assertTrue(logged().contains("java.nio.file.InvalidPathException"), logged())
    }

    /** 类初始化失败（Error）同样落到错误窗口，原因取其 cause；备用日志照写。 */
    @Test
    fun classInitializationFailureIsNotSilent() {
        val failure = assertIs<StartupPrelude.Failed>(
            prepareStartup(emptyArray(), fallbackLog = log, configureLog = { error("unreachable") }, resolveRoot = {
                throw ExceptionInInitializerError(java.nio.file.InvalidPathException("\"D:\\Data\"", "Illegal char <\"> at index 0"))
            }),
        )
        assertEquals("路径 \"D:\\Data\" 无效", failure.reason)
        assertTrue(logged().contains("[ERROR][startup] data directory unavailable: java.lang.ExceptionInInitializerError"), logged())
    }

    @Test
    fun diagnosticsFailureStillStartsLikeMacAndIsLoggedToTheFallback() {
        val root = Files.createDirectories(base.resolve("no-diagnostics"))
        // 诊断目录的位置被一个普通文件占着：建目录失败，stderr 不会被改走。Mac 在这里是 `try?`，照常启动。
        Files.writeString(root.resolve("Diagnostics"), "")
        val ready = assertIs<StartupPrelude.Ready>(
            prepareStartup(arrayOf(AppPaths.launchArgument(root)), fallbackLog = log) { com.deadliner.windows.core.Diagnostics.configureCoreLog(it) },
        )
        try {
            assertEquals(root, ready.root)
            assertTrue(logged().contains("[WARN][startup] diagnostics log unavailable: java.nio.file.FileAlreadyExistsException"), logged())
            // 锁照常生效：再次启动只激活这一个实例。
            var activations = 0
            ready.instance.onActivate = { activations++ }
            assertIs<StartupPrelude.AlreadyRunning>(prepareStartup(arrayOf(AppPaths.launchArgument(root)), fallbackLog = log, configureLog = {}))
            val deadline = System.nanoTime() + 5_000_000_000
            while (activations == 0 && System.nanoTime() < deadline) Thread.sleep(10)
            assertEquals(1, activations)
        } finally {
            ready.instance.close()
        }
    }

    @Test
    fun usableDirectoryIsReadyAndAnUnwritableFallbackLogIsIgnored() {
        val root = base.resolve("usable")
        var configured: Path? = null
        val ready = assertIs<StartupPrelude.Ready>(prepareStartup(arrayOf(AppPaths.launchArgument(root)), fallbackLog = log) { configured = it })
        ready.instance.close()
        assertEquals(root, ready.root)
        assertEquals(root, configured)
        assertTrue(Files.notExists(log))

        // 备用日志写不了（这里指向一个目录）：照样返回失败，由错误窗口显示。
        val failure = prepareStartup(arrayOf("--deadliner-data-dir=!!!"), fallbackLog = base, configureLog = {})
        assertIs<StartupPrelude.Failed>(failure)
    }
}

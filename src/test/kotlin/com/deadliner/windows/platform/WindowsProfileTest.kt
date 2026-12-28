package com.deadliner.windows.platform

import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.AppPaths
import java.nio.file.Files
import java.nio.file.Path
import java.util.UUID
import kotlin.test.*

/** 仅检查命名与启动参数，不读取凭据、不注册 COM、不写实际开始菜单。 */
class WindowsProfileTest {
    private val service = "com.deadliner.windows.webdav"
    private val account = "example@example.test"

    @Test fun defaultInstallKeepsExistingIdentityAndCommands() {
        val profile = WindowsProfile(null)
        assertEquals("com.deadliner.windows", profile.appId)
        assertEquals("62943AEE-98EA-4EF7-AE19-C88FABB95D3F", profile.clsid)
        assertEquals("$service/$account", profile.credentialTarget(service, account))
        assertNull(profile.launchArgument)
        val root = TestDirs.newTempDir("default-install")
        val exe = Files.createFile(root.resolve("Deadliner for Windows.exe"))
        val installed = assertNotNull(ToastRegistration.launchCommand(profile, packaged = exe))
        assertEquals("Deadliner for Windows.lnk", installed.shortcutName)
        assertEquals("\"$exe\"", installed.command)
        assertEquals("", installed.args)
        val portable = assertNotNull(ToastRegistration.launchCommand(profile, null, portableRuntime(root)))
        assertTrue(portable.args.endsWith(" com.deadliner.windows.MainKt"))
        assertFalse(portable.command.contains("--deadliner-data-dir"))
    }

    @Test fun eachCanonicalDirectorySeparatesAllCredentialAndToastIdentifiers() {
        val first = TestDirs.newTempDir("first-profile")
        val alias = Files.createDirectory(first.resolve("child")).resolve("..")
        val second = TestDirs.newTempDir("second-profile")
        val isolated = WindowsProfile(first)
        val equivalent = WindowsProfile(alias)
        assertEquals(isolated.appId, equivalent.appId)
        assertEquals(isolated.clsid, equivalent.clsid)
        assertEquals(isolated.credentialTarget(service, account), equivalent.credentialTarget(service, account))
        assertEquals(isolated.launchArgument, equivalent.launchArgument)
        assertTrue(isolated.appId.length <= 128)
        assertEquals(3, UUID.fromString(isolated.clsid).version())
        val profiles = listOf(WindowsProfile(null), isolated, WindowsProfile(second))
        assertEquals(3, profiles.map { it.appId }.distinct().size)
        assertEquals(3, profiles.map { it.clsid }.distinct().size)
        assertEquals(3, profiles.map { it.displayName }.distinct().size)
        for (name in listOf(service, "com.deadliner.windows.monthly-ai")) {
            assertEquals(3, profiles.map { it.credentialTarget(name, account) }.distinct().size)
        }
    }

    @Test fun installedAndPortableActivationsRestoreSameDirectoryWithoutOriginalEnvironment() {
        val root = TestDirs.newTempDir("portable app ")
        val directory = Files.createDirectory(root.resolve("数据目录 100% & 😀"))
        val profile = WindowsProfile(AppPaths.resolveOverride(emptyArray(), mapOf(AppPaths.DATA_DIR_ENV to directory.toString())))
        val exe = Files.createFile(root.resolve("Deadliner for Windows.exe"))
        val installed = assertNotNull(ToastRegistration.launchCommand(profile, packaged = exe))
        val portable = assertNotNull(ToastRegistration.launchCommand(profile, null, portableRuntime(root)))
        for (launch in listOf(installed, portable)) {
            assertNotEquals("Deadliner for Windows.lnk", launch.shortcutName)
            val argument = launch.args.substringAfterLast(' ')
            assertEquals(profile.launchArgument, argument)
            assertTrue(launch.command.endsWith(" $argument"))
            assertTrue(argument.matches(Regex("--deadliner-data-dir=[A-Za-z0-9_-]+")))
            for (env in listOf(emptyMap(), mapOf(AppPaths.DATA_DIR_ENV to root.toString()))) {
                val restored = AppPaths.resolveOverride(arrayOf(argument, "-Embedding"), env)
                assertEquals(directory.toRealPath(), restored)
                assertEquals(profile.clsid, WindowsProfile(restored).clsid)
                assertEquals(profile.appId, WindowsProfile(restored).appId)
            }
        }
    }

    @Test fun invalidReactivationArgumentNeverFallsBackToDefaultDirectory() {
        for (bad in listOf("", "!", "cmVsYXRpdmU")) {
            assertFailsWith<IllegalArgumentException> {
                AppPaths.resolveOverride(arrayOf("--deadliner-data-dir=$bad", "/Embedding"), emptyMap())
            }
        }
        assertNull(AppPaths.resolveOverride(arrayOf("-Embedding"), mapOf(AppPaths.DATA_DIR_ENV to "  ")))
    }

    private fun portableRuntime(root: Path): Path {
        val runtime = root.resolve("runtime")
        Files.createDirectories(runtime.resolve("bin"))
        Files.createFile(runtime.resolve("bin/javaw.exe"))
        Files.createDirectory(root.resolve("app"))
        Files.createFile(root.resolve("Deadliner.cmd"))
        Files.createFile(root.resolve("launch.args"))
        return runtime
    }
}

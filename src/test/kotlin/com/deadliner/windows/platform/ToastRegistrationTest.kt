package com.deadliner.windows.platform

import com.deadliner.windows.TestDirs
import com.deadliner.windows.core.AppIdentity
import java.nio.file.Files
import java.nio.file.Path

import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Full check 01-frame/2, windows-native-packaging/1 and /2: one Start-menu entry for the MSI, nothing permanent for throwaway
 * DEADLINER_DATA_DIR runs, and a way to remove what the app registered. Registry, Start-menu folder and toast queue are fakes.
 */
class ToastRegistrationTest {
    private val host = FakeRegistrationHost(TestDirs.newTempDir("start-menu"))
    private val classes = ToastRegistration.CLASSES

    /** MSI: jpackage already installs `Programs\Deadliner\Deadliner for Windows.lnk`; the app must not add a second entry. */
    @Test fun msiInstallAddsNoSecondStartEntry() {
        val install = TestDirs.newTempDir("msi install")
        val exe = Files.createFile(install.resolve("Deadliner for Windows.exe"))
        val ico = Files.createFile(install.resolve("Deadliner for Windows.ico"))
        val launch = ToastRegistration.launchCommand(WindowsProfile(null), packaged = exe)!!
        Files.writeString(host.programs.resolve("Deadliner for Windows.lnk"), "created by an earlier build next to the MSI's")
        ToastRegistration.ensure(launch, host)
        assertEquals(emptyList(), host.programs.listDirectoryEntries().map { it.name }, "no app-created shortcut; an earlier duplicate is removed")
        val app = "$classes\\AppUserModelId\\${AppIdentity.APP_USER_MODEL_ID}"
        assertEquals(AppIdentity.DISPLAY_NAME, host.readString(app, "DisplayName"))
        assertEquals(ico.toString(), host.readString(app, "IconUri"), "toast icon without a shortcut")
        assertEquals("{${WindowsToastActivation.CLSID}}", host.readString(app, "CustomActivator"))
        assertEquals("\"$exe\"", host.readString("$classes\\CLSID\\{${WindowsToastActivation.CLSID}}\\LocalServer32", null))
        assertNull(host.processId, "the window keeps the exe's own identity, so it groups with the MSI shortcut and its pins")
        // The MSI keeps its own Start-menu shortcut (build.gradle.kts): together exactly one entry.
        val windows = Path.of("build.gradle.kts").toFile().readText().substringAfter("windows {").substringBefore("}")
        assertTrue(Regex("""\bmenu\s*=\s*true""").containsMatchIn(windows), windows)
    }

    /** Portable ZIP with the default data folder: the same shortcut register-shortcut.ps1 creates. */
    @Test fun portableDefaultKeepsItsShortcut() {
        val launch = ToastRegistration.launchCommand(WindowsProfile(null), null, portableRuntime(TestDirs.newTempDir("portable")))!!
        ToastRegistration.ensure(launch, host)
        assertEquals(listOf("Deadliner for Windows.lnk"), host.programs.listDirectoryEntries().map { it.name })
        assertEquals(AppIdentity.APP_USER_MODEL_ID, host.processId)
        assertEquals(launch.iconFile.toString(), host.readString("$classes\\AppUserModelId\\${AppIdentity.APP_USER_MODEL_ID}", "IconUri"))
    }

    /** DEADLINER_DATA_DIR: toasts still work (registry), but no Start-menu entry; one left by an earlier build is removed. */
    @Test fun isolatedDirectoryLeavesNoShortcut() {
        val data = TestDirs.newTempDir("preview-data")
        val profile = WindowsProfile(data)
        val launch = ToastRegistration.launchCommand(profile, null, portableRuntime(TestDirs.newTempDir("preview")))!!
        Files.writeString(host.programs.resolve(launch.shortcutName), "earlier build")
        ToastRegistration.ensure(launch, host)
        assertEquals(emptyList(), host.programs.listDirectoryEntries().map { it.name })
        assertEquals(profile.appId, host.processId)
        assertEquals(profile.displayName, host.readString("$classes\\AppUserModelId\\${profile.appId}", "DisplayName"))
        assertTrue(host.readString("$classes\\CLSID\\{${profile.clsid}}\\LocalServer32", null)!!.endsWith(profile.launchArgument!!))
    }

    /** Registrations of isolated directories that were deleted, or whose launcher was deleted, are removed at the next start. */
    @Test fun staleIsolatedRegistrationsAreRemoved() {
        val gone = TestDirs.newTempDir("deleted-data")
        val kept = TestDirs.newTempDir("kept-data")
        val moved = TestDirs.newTempDir("moved-launcher-data")
        val goneProfile = register(gone)
        val keptProfile = register(kept)
        val movedRuntime = TestDirs.newTempDir("moved-preview")
        val movedProfile = register(moved, movedRuntime)
        listOf(goneProfile, movedProfile).forEach { Files.writeString(host.programs.resolve("${it.displayName}.lnk"), "earlier build") }
        gone.toFile().deleteRecursively()
        movedRuntime.toFile().deleteRecursively()
        host.writeString("$classes\\AppUserModelId\\Other.App", "DisplayName", "Other")
        Files.writeString(host.programs.resolve("Other.lnk"), "other")

        ToastRegistration.ensure(ToastRegistration.launchCommand(WindowsProfile(null), null, portableRuntime(TestDirs.newTempDir("default")))!!, host)

        assertEquals(setOf(AppIdentity.APP_USER_MODEL_ID, keptProfile.appId, "Other.App"), host.subkeys("$classes\\AppUserModelId").toSet())
        for (profile in listOf(goneProfile, movedProfile)) {
            assertNull(host.readString("$classes\\CLSID\\{${profile.clsid}}\\LocalServer32", null))
        }
        assertEquals(setOf("Deadliner for Windows.lnk", "Other.lnk"), host.programs.listDirectoryEntries().map { it.name }.toSet())
        assertTrue(Files.isDirectory(kept))
        // Reminders queued under a removed identity would otherwise still fire with no registration or activator behind them.
        assertEquals(setOf(goneProfile.appId, movedProfile.appId), host.clearedToasts.toSet(), "pending scheduled toasts of removed identities")
    }

    /** A failure to clear the toast queue must not keep the stale registration. */
    @Test fun staleCleanupSurvivesAToastQueueFailure() {
        val gone = TestDirs.newTempDir("deleted-data-2")
        val profile = register(gone)
        gone.toFile().deleteRecursively()
        val failing = object : RegistrationHost by host {
            override fun removeScheduledToasts(appId: String) = throw IllegalStateException("toast queue unavailable")
        }
        assertEquals(listOf(profile.appId), ToastRegistration.removeStale(failing))
        assertNull(host.readString("$classes\\AppUserModelId\\${profile.appId}", "DisplayName"))
    }

    /** `--unregister` / register-shortcut.ps1 -Remove: everything Deadliner added for this user, nothing else. */
    @Test fun unregisterAllRemovesEverythingTheAppRegistered() {
        ToastRegistration.ensure(ToastRegistration.launchCommand(WindowsProfile(null), null, portableRuntime(TestDirs.newTempDir("default")))!!, host)
        val first = register(TestDirs.newTempDir("first"))
        val second = register(TestDirs.newTempDir("second"))
        Files.writeString(host.programs.resolve("${second.displayName}.lnk"), "earlier build")
        host.writeString("$classes\\AppUserModelId\\Other.App", "CustomActivator", "{00000000-0000-0000-0000-000000000001}")
        host.writeString("$classes\\CLSID\\{00000000-0000-0000-0000-000000000001}\\LocalServer32", null, "other.exe")
        Files.writeString(host.programs.resolve("Other.lnk"), "other")

        ToastRegistration.unregisterAll(host)

        assertEquals(listOf("Other.App"), host.subkeys("$classes\\AppUserModelId"))
        assertEquals(listOf("{00000000-0000-0000-0000-000000000001}"), host.subkeys("$classes\\CLSID"))
        assertEquals(listOf("Other.lnk"), host.programs.listDirectoryEntries().map { it.name })
        assertEquals(setOf(AppIdentity.APP_USER_MODEL_ID, first.appId, second.appId), host.clearedToasts.toSet(), "no reminder fires afterwards")
    }

    /** The PowerShell removal script uses the same names as the app. */
    @Test fun removalScriptMatchesTheAppIdentity() {
        val script = Path.of("packaging/windows/register-shortcut.ps1").toFile().readText()
        assertTrue(Regex("""param\s*\(\s*\[switch]\s*\${'$'}Remove\s*\)""", RegexOption.IGNORE_CASE).containsMatchIn(script))
        for (value in listOf(AppIdentity.APP_USER_MODEL_ID, ToastRegistration.PREVIEW_PREFIX, WindowsToastActivation.CLSID, AppIdentity.DISPLAY_NAME)) {
            assertTrue(value in script, value)
        }
        // -Remove must work while DEADLINER_DATA_DIR is set (that is how the preview is run).
        assertTrue(script.indexOf("if (\$Remove)") in 0 until script.indexOf("DEADLINER_DATA_DIR"))
    }

    private fun register(data: Path, runtimeRoot: Path = TestDirs.newTempDir("preview")): WindowsProfile {
        val profile = WindowsProfile(data)
        ToastRegistration.ensure(ToastRegistration.launchCommand(profile, null, portableRuntime(runtimeRoot))!!, host)
        return profile
    }

    private fun portableRuntime(root: Path): Path {
        val runtime = root.resolve("runtime")
        Files.createDirectories(runtime.resolve("bin"))
        Files.createFile(runtime.resolve("bin/javaw.exe"))
        Files.createDirectory(root.resolve("app"))
        Files.createFile(root.resolve("Deadliner.cmd"))
        Files.createFile(root.resolve("launch.args"))
        Files.createFile(root.resolve("deadliner.ico"))
        return runtime
    }
}

/** HKCU, the per-user Programs folder and the toast schedule, in memory and in a temporary folder. */
internal class FakeRegistrationHost(val programs: Path) : RegistrationHost {
    private val keys = sortedMapOf<String, MutableMap<String?, String>>(String.CASE_INSENSITIVE_ORDER)
    var processId: String? = null
    val clearedToasts = mutableListOf<String>()

    override fun setProcessAppId(id: String) { processId = id }
    override fun writeString(key: String, name: String?, value: String) {
        var path = ""
        for (part in key.split('\\')) { path = if (path.isEmpty()) part else "$path\\$part"; keys.getOrPut(path) { mutableMapOf() } }
        keys.getValue(key)[name] = value
    }
    override fun readString(key: String, name: String?): String? = keys[key]?.get(name)
    override fun subkeys(key: String): List<String> =
        keys.keys.filter { it.startsWith("$key\\", ignoreCase = true) }.map { it.substring(key.length + 1).substringBefore('\\') }.distinct()
    override fun deleteTree(key: String) { keys.keys.removeIf { it.equals(key, true) || it.startsWith("$key\\", true) } }
    override fun programsDirectory(): Path = programs
    override fun writeShortcut(launch: ToastRegistration.Launch, destination: Path) { Files.writeString(destination, launch.command) }
    override fun removeScheduledToasts(appId: String) { clearedToasts += appId }
}


class RegistrationCommandTest {
    @Test fun unregisterArgumentRunsTheRemovalAndStopsStartup() {
        var calls = 0
        assertFalse(RegistrationCommand.handle(arrayOf("-Embedding"), onWindows = true) { calls++; emptyList() })
        assertEquals(0, calls)
        assertTrue(RegistrationCommand.handle(arrayOf("--unregister"), onWindows = true) { calls++; emptyList() })
        assertEquals(1, calls)
        assertTrue(RegistrationCommand.handle(arrayOf("--UNREGISTER"), onWindows = false) { calls++; emptyList() }, "off Windows: exits, touches nothing")
        assertEquals(1, calls)
        assertTrue(RegistrationCommand.handle(arrayOf("--unregister"), onWindows = true) { error("registry denied") }, "a failure still ends startup")
        assertFalse(RegistrationCommand.handle(emptyArray()), "the real entry point is inert without the argument")
    }
}

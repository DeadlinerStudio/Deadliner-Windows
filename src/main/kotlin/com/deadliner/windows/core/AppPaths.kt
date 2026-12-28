package com.deadliner.windows.core

import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64

/**
 * 应用数据目录（A4，2026-12-08 决定）：
 * - 环境变量 `DEADLINER_DATA_DIR` 优先：单元测试、离屏截图、冒烟任务一律指向临时目录；
 * - Windows：`%LOCALAPPDATA%\Deadliner`（数据库、settings.json、备份、头像、Diagnostics 都在下面）；
 * - Mac 开发机：`~/Library/Application Support/Deadliner-Windows-Dev`，不能碰 Mac 正式版的数据目录。
 */
object AppPaths {
    const val DATA_DIR_ENV = "DEADLINER_DATA_DIR"
    const val WINDOWS_DIR_NAME = "Deadliner"
    const val DEV_DIR_NAME = "Deadliner-Windows-Dev"
    private const val ROOT_ARGUMENT = "--deadliner-data-dir="

    /**
     * COM 和开始菜单不会继承启动便携版时的环境。必须在拿单实例锁前恢复，并供后续 root() 调用共用。
     * 初始化不能抛出：Windows 的 Path.of 不接受带引号或尾随空格的 `DEADLINER_DATA_DIR`（cmd 的 `set X="…"`、`set X=… &&`），
     * 类初始化失败是 Error，启动时接不住，javaw 下既没有窗口也没有日志。这里先当没有设置，[startupRoot] 会重新解析并抛出普通异常，
     * 由 `prepareStartup` 显示「数据库打开失败：<原因>」。
     */
    @Volatile internal var customRoot: Path? = environmentOverride(System.getenv())
        private set

    /** [customRoot] 的初始值：环境变量无效时为 null，不抛出（见上）。 */
    internal fun environmentOverride(env: Map<String, String>): Path? = runCatching { resolveOverride(emptyArray(), env) }.getOrNull()

    internal fun startupRoot(args: Array<String>): Path {
        customRoot = resolveOverride(args, System.getenv())
        return root()
    }

    fun root(): Path = (customRoot ?: resolveRoot(System.getenv(), System.getProperty("os.name").orEmpty(), System.getProperty("user.home")))
        .also { Files.createDirectories(it) }

    /** 一个不含空格及引号的参数，兼容 javaw 和 jpackage。 */
    internal fun launchArgument(directory: Path): String =
        ROOT_ARGUMENT + Base64.getUrlEncoder().withoutPadding().encodeToString(directory.toAbsolutePath().toString().toByteArray())

    internal fun resolveOverride(args: Array<String>, env: Map<String, String>): Path? {
        val argument = args.firstOrNull { it.startsWith(ROOT_ARGUMENT) }
        if (argument != null) {
            // 无效的重启参数不能回退至正式数据目录。
            val text = try {
                Base64.getUrlDecoder().decode(argument.removePrefix(ROOT_ARGUMENT)).decodeToString(throwOnInvalidSequence = true)
            } catch (e: IllegalArgumentException) {
                throw InvalidLaunchArgumentException(e)
            } catch (e: CharacterCodingException) {
                throw InvalidLaunchArgumentException(e)
            }
            val path = Path.of(text)
            if (!path.isAbsolute) throw InvalidLaunchArgumentException(null)
            return path
        }
        return env[DATA_DIR_ENV]?.takeIf { it.isNotBlank() }?.let { Path.of(it).toAbsolutePath() }
    }

    internal fun resolveRoot(env: Map<String, String>, osName: String, userHome: String): Path {
        resolveOverride(emptyArray(), env)?.let { return it }
        return when {
            osName.startsWith("Windows") -> {
                val localAppData = env["LOCALAPPDATA"]?.takeIf { it.isNotBlank() }
                    ?: Path.of(userHome, "AppData", "Local").toString()
                Path.of(localAppData, WINDOWS_DIR_NAME)
            }
            osName.startsWith("Mac") -> Path.of(userHome, "Library", "Application Support", DEV_DIR_NAME)
            else -> Path.of(userHome, ".local", "share", DEV_DIR_NAME)
        }
    }
}

/**
 * `--deadliner-data-dir=` 解不出绝对路径（不是 Base64、不是 UTF-8，或是相对路径）。参数由应用自己生成，只有快捷方式或 COM 登记被改坏时
 * 才会出现；错误窗口显示 `file.invalidLaunchArgument`，技术原因（[cause]）只进日志。
 */
internal class InvalidLaunchArgumentException(cause: Throwable?) :
    IllegalArgumentException("Invalid --deadliner-data-dir argument" + (cause?.let { ": ${it.javaClass.simpleName}: ${it.message}" } ?: ": not an absolute path"), cause)

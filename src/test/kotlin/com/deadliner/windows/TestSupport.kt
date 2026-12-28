package com.deadliner.windows

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.core.AppPaths
import com.deadliner.windows.core.DesktopCoreContainer
import com.deadliner.windows.core.DeviceIdentity
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.HourCycle
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.TimeFormats
import com.deadliner.windows.theme.AppearancePrefs
import com.deadliner.windows.theme.DeadlinerTheme
import org.jetbrains.skia.EncodedImageFormat
import org.junit.rules.ExternalResource
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

/** 测试一律在 DEADLINER_DATA_DIR（build/test-data）下的临时目录里，不碰真实数据。 */
object TestDirs {
    fun newTempDir(prefix: String): Path {
        val base = System.getenv(AppPaths.DATA_DIR_ENV)?.let(Path::of)
            ?: error("${AppPaths.DATA_DIR_ENV} must point to a temporary directory in tests")
        Files.createDirectories(base)
        return Files.createTempDirectory(base, prefix)
    }
}

/**
 * `PlatformIdentity` 是 JVM 全局单例，同一进程里不能用两个设备 ID，
 * 所以所有测试共用一个固定的测试设备 ID。
 */
object TestCore {
    const val DEVICE_ID = "windows-00000000-0000-4000-8000-000000000001"

    fun open(root: Path = TestDirs.newTempDir("core")): DesktopCoreContainer {
        val settings = SettingsStore(root.resolve(SettingsStore.FILE_NAME))
        settings.putString(DeviceIdentity.KEY, DEVICE_ID)
        return DesktopCoreContainer.open(root, settings)
    }
}

/**
 * 把系统的时间格式设置固定成参考图的样子：没有 12/24 小时制偏好（中文 24 小时制、英文 12 小时制）、区域格式 en_US。
 * Windows 上 [TimeFormats] 读用户的「短时间」格式和区域格式，不固定的话，断言默认格式的测试和截图会随这台电脑的设置变。
 * 测试类里写 `@get:Rule val formats = PinnedSystemFormats()`；离屏渲染（[OffscreenRenderer]）自己用 [pinned]。
 */
class PinnedSystemFormats : ExternalResource() {
    private var saved: Pair<() -> HourCycle?, () -> Locale>? = null

    public override fun before() {
        saved = TimeFormats.systemPreference to TimeFormats.systemFormatLocale
        TimeFormats.systemPreference = { null }
        TimeFormats.systemFormatLocale = { Locale.US }
    }

    public override fun after() {
        saved?.let { (preference, formatLocale) ->
            TimeFormats.systemPreference = preference
            TimeFormats.systemFormatLocale = formatLocale
        }
        saved = null
    }

    companion object {
        /** 在固定的设置下执行 [block]，结束后恢复。 */
        fun <T> pinned(block: () -> T): T {
            val rule = PinnedSystemFormats()
            rule.before()
            try {
                return block()
            } finally {
                rule.after()
            }
        }
    }
}

/**
 * 离屏渲染成 PNG，与 reference/ 里的同名图并排比对。
 * 尺寸按 pt（= dp，A6）给，density 2 得到 2 倍图；share-* 用 density 1。时间格式按 [PinnedSystemFormats] 固定。
 */
object OffscreenRenderer {
    val outputDir: Path = Path.of(System.getProperty("deadliner.screenshotDir") ?: "build/screenshots")

    fun render(name: String, widthDp: Int, heightDp: Int, density: Float = 2f, content: @Composable () -> Unit): Path =
        PinnedSystemFormats.pinned { renderPinned(name, widthDp, heightDp, density, content) }

    private fun renderPinned(name: String, widthDp: Int, heightDp: Int, density: Float, content: @Composable () -> Unit): Path {
        val scene = ImageComposeScene(
            width = (widthDp * density).toInt(),
            height = (heightDp * density).toInt(),
            density = Density(density),
            content = content,
        )
        try {
            // 先渲染一帧：组合时注册的效果（如窗口内模态经 ModalPortal 挂到 ModalLayer）要到下一帧才画出来。
            scene.render().close()
            val file = outputDir.resolve("$name.png")
            Files.createDirectories(file.parent)
            scene.render().use { image ->
                requireNotNull(image.encodeToData(EncodedImageFormat.PNG)) { "PNG encoding failed" }.use { data ->
                    Files.write(file, data.bytes)
                }
            }
            return file
        } finally {
            scene.close()
        }
    }
}

/**
 * 参考图的渲染参数：两种语言 × 浅色/深色，时区 UTC+1。
 * 用「真实时间」的参考图（window-*、sidebar-* 等）是 Mac 2026-12-14 下午重新导出的（中文约 14:52、英文约 14:54 生成），
 * 这里固定到两者之间的 14:53，问候语、日期和「今天到期」的分组与参考图一致。
 */
object ReferenceShots {
    val exportClock: Clock = Clock.fixed(Instant.parse("2026-12-14T13:53:00Z"), ZoneOffset.ofHours(1))

    /** 固定① = 时间戳 1 800 000 000（2027-01-15 08:00Z）。 */
    val fixedClock1: Clock = Clock.fixed(Instant.ofEpochSecond(1_800_000_000), ZoneOffset.ofHours(1))

    /**
     * 纯白 / 纯黑底：Mac 用没有窗口的离屏视图画的图（`focus-running-*`、`focus-result-*`、`focus-panel-row-*`）底是这样的，不是页面底色。
     */
    val plainBackground: (dark: Boolean) -> Color = { dark -> if (dark) Color.Black else Color.White }

    fun dirName(language: AppLanguage) = if (language.isEnglish) "en" else "zh-Hans"

    /**
     * 渲染 `<语言>/<name>-<light|dark>.png`；渲染时切换界面语言，结束后恢复。减少动态效果固定为开（画动画的最终状态）。
     * [schemes] 选要渲染的配色（false 浅色、true 深色），默认两种；[suffix] 为 false 时文件名不带配色后缀（`<name>.png`，
     * 对应参考图里只有浅色、没有后缀的 6 张：`today-full-few-tasks`、`today-full-long-top` 等），此时 [schemes] 只能有一项。
     * [background] 非空时先铺满这个底色，如 [plainBackground]；为 null 时底是透明的（内容自己画底）。
     */
    fun renderAll(
        name: String,
        widthDp: Int,
        heightDp: Int,
        clock: Clock = exportClock,
        prefs: AppearancePrefs = AppearancePrefs(),
        schemes: List<Boolean> = listOf(false, true),
        suffix: Boolean = true,
        background: ((dark: Boolean) -> Color)? = null,
        content: @Composable () -> Unit,
    ): List<Path> {
        require(suffix || schemes.size == 1) { "without a scheme suffix only one scheme can be rendered: $name" }
        val previous = Strings.language
        try {
            return AppLanguage.entries.flatMap { language ->
                Strings.language = language
                schemes.map { dark ->
                    val file = if (suffix) "$name-${if (dark) "dark" else "light"}" else name
                    OffscreenRenderer.render("${dirName(language)}/$file", widthDp, heightDp) {
                        CompositionLocalProvider(LocalClock provides clock) {
                            DeadlinerTheme(prefs, systemDark = dark, reduceMotion = true) {
                                if (background == null) content() else Box(Modifier.fillMaxSize().background(background(dark))) { content() }
                            }
                        }
                    }
                }
            }
        } finally {
            Strings.language = previous
        }
    }
}

package com.deadliner.windows.ui.settings

import androidx.compose.foundation.background
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.v2.runDesktopComposeUiTest
import com.deadliner.windows.*
import com.deadliner.windows.app.LocalClock
import com.deadliner.windows.app.SettingsCategory
import com.deadliner.windows.app.SettingsWindowBody
import com.deadliner.windows.core.DateRange
import com.deadliner.windows.core.SettingsStore
import com.deadliner.windows.i18n.AppLanguage
import com.deadliner.windows.i18n.Strings
import com.deadliner.windows.i18n.tr
import com.deadliner.windows.notifications.NotificationSettings
import com.deadliner.windows.stores.ProfileStore
import com.deadliner.windows.stores.TaskDisplaySettings
import com.deadliner.windows.stores.TaskStatus
import com.deadliner.windows.theme.*
import com.deadliner.windows.ui.components.GroupedForm
import com.deadliner.windows.ui.components.ModalLayer
import com.deadliner.windows.ui.components.SheetHostState
import com.deadliner.windows.ui.datepicker.DateRangeSheetContent
import com.deadliner.windows.ui.datepicker.DateRangeSheetState
import com.deadliner.windows.platform.ChooseColorParameters
import com.deadliner.windows.platform.colorFromRef
import com.deadliner.windows.platform.colorToRef
import com.deadliner.windows.tray.*
import com.deadliner.windows.ui.profile.ProfileSheetHost
import com.sun.jna.Native
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import javax.imageio.ImageIO
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class SettingsSectionsTest {
    private val core = TestCore.open()
    private val settings = SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME))
    private val notifications = FakeNotificationPort(authorized = false)
    private val colors = FakeColorDialogs(Color(0xFF12AB34))
    private val files = FakeFileDialogs()
    private val model = TestAppModels.create(settings, core, notifications = notifications, colorDialogs = colors, fileDialogs = files)
    private val previous = Strings.language

    @BeforeTest fun prepare() { Strings.language = AppLanguage.ZH_HANS }
    @AfterTest fun finish() { model.close(); core.close(); Strings.language = previous }

    @Test
    fun rejectedPermissionAndSuccessfulRetryKeepDailySummaryAndTaskPreferences() = runDesktopComposeUiTest(820, 720) {
        setContent { DeadlinerTheme(AppearancePrefs()) { GroupedForm { NotificationSettingsSection(model, rememberSettingsScreenState(model)) } } }
        onNodeWithContentDescription("每日摘要通知").assertIsNotEnabled()
        onNodeWithContentDescription("启用通知").performClick()
        waitForIdle()
        onNodeWithText("Windows 设置中没有允许 Deadliner 发送通知。").assertExists()
        assertFalse(NotificationSettings.enabled(settings))
        notifications.authorized = true
        onNodeWithContentDescription("启用通知").performClick()
        waitForIdle()
        onNodeWithText("Windows 设置中没有允许 Deadliner 发送通知。").assertDoesNotExist()
        onNodeWithContentDescription("任务临近到期提醒").performClick()
        onNodeWithContentDescription("每日摘要通知").performClick()
        onNodeWithContentDescription("启用通知").performClick()
        waitForIdle()
        onNodeWithContentDescription("每日摘要通知").assertIsOn().assertIsNotEnabled()
        val saved = NotificationSettings.read(SettingsStore(core.databasePath.resolveSibling(SettingsStore.FILE_NAME)))
        assertFalse(saved.taskNearby)
        assertTrue(saved.dailySummary)
        assertFalse(saved.enabled)
        assertEquals(2, notifications.calls.count { it == "authorize" })
    }

    @Test
    fun appearanceAccentAndTaskCardTogglesPersist() = runDesktopComposeUiTest(820, 720) {
        var category by androidx.compose.runtime.mutableStateOf(SettingsCategory.APPEARANCE)
        setContent {
            val prefs = rememberAppearancePrefs(settings)
            DeadlinerTheme(prefs) { SettingsDetail(category, model, rememberSettingsScreenState(model)) }
        }
        onNodeWithContentDescription("主题色 薄荷").performClick()
        onNodeWithContentDescription("衬线字体").performClick()
        assertEquals(ThemeAccent.MINT, AppearancePrefs.read(settings).accent)
        assertTrue(AppearancePrefs.read(settings).fontSerif)
        runOnIdle { category = SettingsCategory.TASK_CARD }
        onNodeWithContentDescription("正向进度条").performClick()
        waitForIdle()
        assertTrue(settings.boolean(TaskDisplaySettings.FORWARD_PROGRESS_KEY, false))
    }

    @Test
    fun statusColorSelectionRoundTripsThroughWin32AndResetControls() = runDesktopComposeUiTest(820, 720) {
        setContent { DeadlinerTheme(AppearancePrefs()) { GroupedForm { TaskCardSettingsSection(model) } } }
        val swatch = onNodeWithContentDescription(IndicatorStatus.PASSED.title)
        swatch.performScrollTo().performClick()
        assertEquals("passed=#12AB34", settings.string(StatusColorSettings.STORAGE_KEY))
        assertEquals(1, colors.picks.size)
        onNodeWithText("全部恢复默认").assertExists()
        onNodeWithText("恢复默认").performClick()
        onNodeWithText("全部恢复默认").assertDoesNotExist()
        onNodeWithText("恢复默认").assertDoesNotExist()
        assertEquals("", settings.string(StatusColorSettings.STORAGE_KEY))
        assertEquals(0x34AB12, colorToRef(Color(0x7F12AB34)))
        assertEquals(Color(0xFF12AB34), colorFromRef(0x34AB12))
        assertEquals(if (Native.POINTER_SIZE == 8) 72 else 36, ChooseColorParameters().size())
    }

    @Test
    fun trayRetainsAFieldHonorsTheStatLimitAndRestoresRangeOnCancel() = runDesktopComposeUiTest(860, 850) {
        settings.putString(TraySettings.STYLE_KEY, StatusItemStyle.STATS.rawValue)
        setContent {
            DeadlinerTheme(AppearancePrefs(), reduceMotion = true) {
                ModalLayer(remember { SheetHostState() }) { GroupedForm { TraySettingsSection(model) } }
            }
        }
        for (field in StatusField.DEFAULTS) onNodeWithContentDescription(field.title).performClick()
        onNodeWithContentDescription(StatusField.DEFAULTS.last().title).assertIsOn()
        assertEquals(listOf(StatusField.DEFAULTS.last()), TraySettings.read(settings).fields)

        onNodeWithText("概况数据（最多 4 项，已选 4）").performClick()
        onNodeWithContentDescription(PanelStat.DUE_TOMORROW.title).assertIsNotEnabled()
        onNodeWithContentDescription(PanelStat.DUE_TODAY.title).performClick()
        onNodeWithContentDescription(PanelStat.DUE_TOMORROW.title).performClick()
        assertEquals(4, TraySettings.read(settings).stats.size)
        assertTrue(PanelStat.DUE_TOMORROW in TraySettings.read(settings).stats)

        onNodeWithText("自定义").performScrollTo().performClick()
        onNodeWithText("选择时间范围").assertExists()
        onNodeWithText("取消").performClick()
        assertEquals(UpcomingRange.ALL, TraySettings.read(settings).upcomingRange)
        onNodeWithText("自定义").performClick()
        onNodeWithText("最近 7 天").performClick()
        onNodeWithText("确定").performClick()
        assertEquals(7, TraySettings.read(settings).upcomingCustomRange?.dayCount)
        onNodeWithText("自定义范围").assertExists()
        onNodeWithContentDescription("在托盘显示 Deadliner").performScrollTo().performClick()
        onNodeWithText("自定义范围").assertDoesNotExist()
    }

    @Test
    fun profileSheetPersistsPhotosImmediatelyAndNicknamesOnlyOnSave() = runDesktopComposeUiTest(820, 720) {
        val picture = core.databasePath.resolveSibling("portrait.png")
        ImageIO.write(BufferedImage(40, 20, BufferedImage.TYPE_INT_RGB), "png", picture.toFile())
        model.editProfile()
        setContent { DeadlinerTheme(AppearancePrefs(), reduceMotion = true) {
            ModalLayer(remember { SheetHostState() }) { ProfileSheetHost(model) }
        } }
        files.openPath = core.databasePath.resolveSibling("missing.png")
        onNodeWithText("选择头像…").performClick()
        waitUntil(timeoutMillis = 4000) { onAllNodesWithText("无法读取这张图片").fetchSemanticsNodes().isNotEmpty() }
        files.openPath = picture
        onNodeWithText("选择头像…").performClick()
        waitUntil(timeoutMillis = 4000) { runCatching { onNodeWithText("移除头像").assertIsEnabled() }.isSuccess }
        onNodeWithContentDescription("昵称").performTextReplacement("discarded")
        onNodeWithText("取消").performClick()
        assertFalse(model.profileSheetOpen)
        assertNotNull(model.profile.avatar.value)
        assertEquals("", model.profile.nickname.value)
        runOnIdle { model.editProfile() }
        onNodeWithContentDescription("昵称").performTextReplacement("  示例昵称  ")
        onNodeWithText("保存").performClick()
        waitUntil(timeoutMillis = 4000) { !model.profileSheetOpen }
        assertEquals("示例昵称", model.profile.nickname.value)
        assertEquals("示", ProfileStore.initial(model.profile.nickname.value))
        assertEquals(1, core.database.profiles.list().count { !it.isDeleted })
    }

    @Test
    fun changingAnAvatarCropsTheCenterAndNeverFollowsForeignFileNames() {
        val store = model.profile
        val root = core.databasePath.parent
        val src = root.resolve("input.png")
        val image = BufferedImage(12, 4, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until 12) for (y in 0 until 4) image.setRGB(x, y, if (x in 4..7) 0x14A53E else 0xFF0033)
        ImageIO.write(image, "png", src.toFile())
        store.setNickname("  Ada\n")
        store.setAvatar(src)
        val profile = core.database.profiles.list().single { !it.isDeleted }
        assertEquals("Ada", profile.nickname)
        val avatar = root.resolve("avatars").resolve(assertNotNull(profile.avatarFileName))
        val png = ImageIO.read(avatar.toFile())
        assertEquals(ProfileStore.AVATAR_PIXELS, png.width)
        assertEquals(png.width, png.height)
        assertEquals(0x14A53E, png.getRGB(256, 256) and 0xffffff)
        assertNotNull(store.avatar.value)
        store.removeAvatar()
        assertNull(store.avatar.value)
        assertTrue(Files.exists(avatar))
        core.database.profiles.update(profile.copy(avatarFileName = "../input.png"))
        store.refresh()
        assertNull(store.avatar.value)
        assertFailsWith<ProfileStore.ProfileException> { store.setAvatar(core.databasePath) }
        assertEquals("../input.png", core.database.profiles.find(profile.uid)?.avatarFileName)
    }

    @Test
    fun datesSelectBothOrdersAndPresetsResetTheFirstClick() {
        val start = LocalDate.of(2026, 12, 8)
        val state = DateRangeSheetState(DateRange.fallback(start))
        state.pick(start)
        assertTrue(state.pickingEnd)
        state.pick(start.minusDays(3))
        assertEquals(DateRange(start.minusDays(3), start), state.range)
        assertFalse(state.pickingEnd)
        state.pick(start)
        state.pick(start.plusDays(3659))
        assertTrue(state.canConfirm)
        state.pick(start)
        state.pick(start.plusDays(3660))
        assertFalse(state.canConfirm)
        state.pick(start)
        val older = DateRange.fallback(start.minusMonths(4))
        state.select(older)
        assertFalse(state.pickingEnd)
        assertEquals(YearMonth.from(older.start), state.month)
    }

    @Test
    fun previewRowsReflectAllEightTaskStates() {
        val now = ReferenceShots.fixedClock1.instant()
        IndicatorStatus.entries.forEach { status ->
            assertEquals(status, TaskStatus.indicator(previewTask(status, now), now, ZoneOffset.UTC))
        }
    }

    @Test
    fun aboutShowsBothVersionsAndReopensTheMainWindowOnboarding() = runDesktopComposeUiTest(820, 720) {
        settings.putBoolean("onboarding.done", true)
        setContent { DeadlinerTheme(AppearancePrefs()) { GroupedForm { AboutSettingsSection(model) } } }
        onNodeWithText(com.deadliner.windows.core.AppIdentity.VERSION).assertExists()
        onNodeWithText(com.deadliner.windows.core.DesktopCoreContainer.coreVersion).assertExists()
        onNodeWithText("检查更新").assertDoesNotExist()
        onNodeWithText("重新显示").performClick()
        assertFalse(settings.boolean("onboarding.done", true))
    }

    @Test
    fun rendersExpandedPreferencesAndBothProfileStates() {
        settings.edit {
            putString(StatusColorSettings.STORAGE_KEY, "passed=#12AB34")
            putBoolean(NotificationSettings.ENABLED_KEY, true)
            putBoolean(NotificationSettings.DAILY_SUMMARY_KEY, true)
        }
        notifications.denied = true
        ReferenceShots.renderAll("frame-settings-taskcard-full", 629, 1700) {
            GroupedForm { TaskCardSettingsSection(model) }
        }
        ReferenceShots.renderAll("frame-settings-notifications-on", 629, 900) {
            GroupedForm { NotificationSettingsSection(model, rememberSettingsScreenState(model)) }
        }
        model.editProfile()
        model.profile.setNickname("Ada")
        fun profileShot(name: String) {
            ReferenceShots.renderAll(name, 440, 360) {
                Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg)) {
                    ModalLayer(remember { SheetHostState() }) { ProfileSheetHost(model) }
                }
            }
        }
        profileShot("frame-settings-profile")
        val photo = core.databasePath.resolveSibling("sample.png")
        val sample = BufferedImage(80, 40, BufferedImage.TYPE_INT_RGB)
        for (x in 0 until sample.width) for (y in 0 until sample.height) {
            sample.setRGB(x, y, java.awt.Color(40 + x, 80 + 2 * y, 150 + y).rgb)
        }
        ImageIO.write(sample, "png", photo.toFile())
        model.profile.setAvatar(photo)
        profileShot("frame-settings-profile-avatar")
    }

    @Test
    fun rendersExpandedTrayThroughTheDisclosureControl() {
        val today = LocalDate.now(ReferenceShots.exportClock)
        settings.edit {
            putString(TraySettings.STYLE_KEY, StatusItemStyle.STATS.rawValue)
            putString(TraySettings.UPCOMING_RANGE_KEY, UpcomingRange.CUSTOM.rawValue)
            putString(TraySettings.UPCOMING_CUSTOM_RANGE_KEY, DateRange.fallback(today).encoded)
        }
        for (language in AppLanguage.entries) for (dark in listOf(false, true)) {
            Strings.language = language
            runDesktopComposeUiTest(1258, 2600) {
                setContent {
                    CompositionLocalProvider(LocalDensity provides Density(2f), LocalClock provides ReferenceShots.exportClock) {
                        DeadlinerTheme(AppearancePrefs(), systemDark = dark, reduceMotion = true) {
                            GroupedForm { TraySettingsSection(model) }
                        }
                    }
                }
                onNodeWithText(tr("概况数据（最多 %lld 项，已选 %lld）", 4, 4)).performClick()
                onNodeWithContentDescription(PanelStat.DUE_TOMORROW.title).assertIsNotEnabled()
                val image = onRoot().captureToImage().toPixelMap()
                val bitmap = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
                for (y in 0 until image.height) for (x in 0 until image.width) bitmap.setRGB(x, y, image[x, y].toArgb())
                val root = OffscreenRenderer.outputDir.resolve(ReferenceShots.dirName(language))
                Files.createDirectories(root)
                ImageIO.write(bitmap, "png", root.resolve("frame-settings-tray-stats-" + (if (dark) "dark" else "light") + ".png").toFile())
            }
        }
    }

    /**
     * 复检 screenshots：Mac 的 `LabeledContent { Button }` 行是 40（SettingsView.swift:697-701 导出 / 导入备份、:781 新手引导、
     * :429 托盘自定义范围），不是 `HStack { 文字; 按钮 }` 的 44。行距 = 行高 40 + 分隔线 1（参考图 settings-backup-*：
     * 两行文字相距 41pt）。
     */
    @Test
    fun labeledButtonRowsAreFortyHighLikeMac() = runDesktopComposeUiTest(820, 900) {
        setContent { DeadlinerTheme(AppearancePrefs()) { GroupedForm { BackupSettingsSection(model, rememberSettingsScreenState(model)); AboutSettingsSection(model) } } }
        fun centerY(text: String) = onNodeWithText(text, useUnmergedTree = true).getBoundsInRoot().let { (it.top + it.bottom).value / 2 }
        assertEquals(41f, centerY("导入备份") - centerY("导出备份"), 0.01f, "导出备份 → 导入备份")
        // 「新手引导」夹在两行 36 高的文字行之间：版本 18 + 1 + 40 + 1 + 18 Core（44 时是 82）；文字行框取整，容差半点。
        assertEquals(78f, centerY("Core") - centerY("版本"), 0.5f, "版本 → 新手引导 → Core")
        // 内容中线在行顶下方 18（不是 20），与分段控件行相同：版本中线 18 + 1 + 18。
        assertEquals(37f, centerY("新手引导") - centerY("版本"), 0.5f, "版本 → 新手引导")
        assertEquals(37f, centerY("重新显示") - centerY("版本"), 0.5f, "版本 → 重新显示 button")
        assertEquals(FormLabeledButtonRowHeight, SettingsRowMetrics.segmentedRowHeight)
    }

    @Test
    fun rendersSettingsSectionsAndDateRangeInBothLanguagesAndSchemes() {
        for (category in listOf(SettingsCategory.NOTIFICATIONS, SettingsCategory.TODAY, SettingsCategory.TASK_CARD, SettingsCategory.MENU_BAR,
            SettingsCategory.APPEARANCE, SettingsCategory.ABOUT)) {
            settings.putString(SettingsCategory.STORAGE_KEY, category.storageValue)
            ReferenceShots.renderAll("settings-" + category.storageValue, 820, 720) { SettingsWindowBody(model) }
        }
        val today = LocalDate.now(ReferenceShots.exportClock)
        ReferenceShots.renderAll("datepicker-range", 640, 421) {
            Box(Modifier.fillMaxSize().background(LocalPalette.current.pageBg), contentAlignment = androidx.compose.ui.Alignment.Center) {
                DateRangeSheetContent(DateRangeSheetState(DateRange(today.minusDays(12), today.plusDays(3))), today, {}, {})
            }
        }
    }
}


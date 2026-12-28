package com.deadliner.windows.i18n

import com.deadliner.windows.PinnedSystemFormats
import com.deadliner.windows.platform.WindowsNative
import com.deadliner.windows.platform.isWindows
import com.deadliner.windows.stores.TaskDraft
import com.deadliner.windows.ui.quickadd.QuickAddLogic
import com.deadliner.windows.ui.share.ShareImportText
import com.deadliner.windows.ui.sidebar.SidebarLogic
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneOffset
import java.util.Locale
import org.junit.Rule
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 时分格式随系统 12/24 小时制（[TimeFormats]）。期望值是 Mac 实测（2026-12-09，`zh_CN` / `en_US` 加 `@hours=h12|h23`，
 * `Date.FormatStyle(date: .omitted, time: .shortened)` 与 `.dateTime…hour().minute()`）。
 */
class TimeFormatsTest {
    /** 每个测试开始时没有系统偏好、区域格式 en_US，结束后恢复（测试里改的 [TimeFormats.systemPreference] 也一并恢复）。 */
    @get:Rule
    val formats = PinnedSystemFormats()

    private val zone = ZoneOffset.ofHours(1)
    private val previousLanguage = Strings.language

    /** 2026-12-09 的本地时分。 */
    private fun at(hour: Int, minute: Int): Instant = Instant.parse("2026-12-09T00:00:00Z").plusSeconds(hour * 3600L + minute * 60L - 3600)

    @AfterTest
    fun tearDown() {
        Strings.language = previousLanguage
    }

    @Test
    fun withoutSystemPreferenceChineseIs24HourAndEnglishIs12Hour() {
        assertEquals(HourCycle.H23, TimeFormats.hourCycle(AppLanguage.ZH_HANS, preference = null))
        assertEquals(HourCycle.H12, TimeFormats.hourCycle(AppLanguage.EN, preference = null))
        assertEquals(HourCycle.H12, TimeFormats.hourCycle(AppLanguage.ZH_HANS, preference = HourCycle.H12))
        assertEquals(HourCycle.H23, TimeFormats.hourCycle(AppLanguage.EN, preference = HourCycle.H23))
        // Mac 上没有系统偏好（Windows 上读用户的「短时间」格式，不断言），测试里固定成没有偏好，原来的格式不变。
        if (!isWindows) assertNull(WindowsNative.userUses24HourClock())
        assertEquals("H:mm", TimeFormats.shortTimePattern(AppLanguage.ZH_HANS))
        assertEquals("h:mm\u202Fa", TimeFormats.shortTimePattern(AppLanguage.EN))
        assertEquals("HH:mm", TimeFormats.hourMinutePattern(AppLanguage.ZH_HANS))
        assertEquals("h:mm\u202Fa", TimeFormats.hourMinutePattern(AppLanguage.EN))
    }

    @Test
    fun patternsForEachLanguageAndHourCycle() {
        val zh = AppLanguage.ZH_HANS
        val en = AppLanguage.EN
        assertEquals("H:mm", TimeFormats.shortTimePattern(zh, HourCycle.H23))
        assertEquals("Bh:mm", TimeFormats.shortTimePattern(zh, HourCycle.H12))
        assertEquals("h:mm\u202Fa", TimeFormats.shortTimePattern(en, HourCycle.H12))
        assertEquals("HH:mm", TimeFormats.shortTimePattern(en, HourCycle.H23))
        assertEquals("HH:mm", TimeFormats.hourMinutePattern(zh, HourCycle.H23))
        assertEquals("Bh:mm", TimeFormats.hourMinutePattern(zh, HourCycle.H12))
        assertEquals("h:mm\u202Fa", TimeFormats.hourMinutePattern(en, HourCycle.H12))
        assertEquals("HH:mm", TimeFormats.hourMinutePattern(en, HourCycle.H23))
    }

    @Test
    fun chatProposalsOmitYearAndKeepSystemRegionAndHourCycle() {
        val date = java.time.LocalDateTime.of(2026, 12, 8, 15, 5)
        fun format(language: AppLanguage, cycle: HourCycle, region: Locale) =
            TimeFormats.dateTime(date, weekday = true, language, cycle, region, year = false)
        assertEquals("12月8日 周二 15:05", format(AppLanguage.ZH_HANS, HourCycle.H23, Locale.CHINA))
        assertEquals("12月8日 周二 下午3:05", format(AppLanguage.ZH_HANS, HourCycle.H12, Locale.CHINA))
        assertEquals("Tue, Dec 8 at 3:05\u202FPM", format(AppLanguage.EN, HourCycle.H12, Locale.US))
        assertEquals("Tue, Dec 8 at 15:05", format(AppLanguage.EN, HourCycle.H23, Locale.US))
        assertEquals("Tue, 8 Dec at 15:05", format(AppLanguage.EN, HourCycle.H23, Locale.UK))
    }

    @Test
    fun shortTimeMatchesMac() {
        fun row(language: AppLanguage, cycle: HourCycle) =
            listOf(at(9, 5), at(21, 30), at(0, 15)).map { SidebarLogic.shortTime(it, zone, language, cycle) }
        assertEquals(listOf("9:05", "21:30", "0:15"), row(AppLanguage.ZH_HANS, HourCycle.H23))
        assertEquals(listOf("上午9:05", "晚上9:30", "凌晨12:15"), row(AppLanguage.ZH_HANS, HourCycle.H12))
        assertEquals(listOf("9:05\u202FAM", "9:30\u202FPM", "12:15\u202FAM"), row(AppLanguage.EN, HourCycle.H12))
        assertEquals(listOf("09:05", "21:30", "00:15"), row(AppLanguage.EN, HourCycle.H23))
    }

    @Test
    fun hourMinuteMatchesMac() {
        fun row(language: AppLanguage, cycle: HourCycle) =
            listOf(LocalTime.of(9, 5), LocalTime.of(21, 30), LocalTime.of(0, 15)).map { QuickAddLogic.time(it, language, cycle) }
        assertEquals(listOf("09:05", "21:30", "00:15"), row(AppLanguage.ZH_HANS, HourCycle.H23))
        assertEquals(listOf("上午9:05", "晚上9:30", "凌晨12:15"), row(AppLanguage.ZH_HANS, HourCycle.H12))
        assertEquals(listOf("9:05\u202FAM", "9:30\u202FPM", "12:15\u202FAM"), row(AppLanguage.EN, HourCycle.H12))
        assertEquals(listOf("09:05", "21:30", "00:15"), row(AppLanguage.EN, HourCycle.H23))
    }

    /** 中文 12 小时制逐半小时与 Mac 相同（0:00 是「凌晨12:00」，不是 JDK `B` 的「午夜」）。 */
    @Test
    fun chineseDayPeriodsMatchMac() {
        val mac = "凌晨12:00 凌晨12:30 凌晨1:00 凌晨1:30 凌晨2:00 凌晨2:30 凌晨3:00 凌晨3:30 凌晨4:00 凌晨4:30 " +
            "早上5:00 早上5:30 早上6:00 早上6:30 早上7:00 早上7:30 上午8:00 上午8:30 上午9:00 上午9:30 上午10:00 上午10:30 " +
            "上午11:00 上午11:30 中午12:00 中午12:30 下午1:00 下午1:30 下午2:00 下午2:30 下午3:00 下午3:30 下午4:00 下午4:30 " +
            "下午5:00 下午5:30 下午6:00 下午6:30 晚上7:00 晚上7:30 晚上8:00 晚上8:30 晚上9:00 晚上9:30 晚上10:00 晚上10:30 " +
            "晚上11:00 晚上11:30"
        val windows = (0 until 48).joinToString(" ") {
            TimeFormats.hourMinute(LocalTime.of(it / 2, it % 2 * 30), AppLanguage.ZH_HANS, HourCycle.H12)
        }
        assertEquals(mac, windows)
    }

    /** 带日期的格式（详情、快速添加预览、分享导入）：日期部分不变，时分随小时制。 */
    @Test
    fun dateAndTimeFollowHourCycle() {
        val due = at(21, 30)
        assertEquals("2026年12月9日 周三 21:30", QuickAddLogic.due(due, zone, AppLanguage.ZH_HANS, HourCycle.H23))
        assertEquals("2026年12月9日 周三 晚上9:30", QuickAddLogic.due(due, zone, AppLanguage.ZH_HANS, HourCycle.H12))
        assertEquals("Wed, Dec 9, 2026 at 9:30\u202FPM", QuickAddLogic.due(due, zone, AppLanguage.EN, HourCycle.H12))
        assertEquals("Wed, Dec 9, 2026 at 21:30", QuickAddLogic.due(due, zone, AppLanguage.EN, HourCycle.H23))
        assertEquals("2026年12月9日 21:30", ShareImportText.due(due, zone, AppLanguage.ZH_HANS, HourCycle.H23))
        assertEquals("2026年12月9日 晚上9:30", ShareImportText.due(due, zone, AppLanguage.ZH_HANS, HourCycle.H12))
        assertEquals("Dec 9, 2026 at 9:30\u202FPM", ShareImportText.due(due, zone, AppLanguage.EN, HourCycle.H12))
        assertEquals("Dec 9, 2026 at 21:30", ShareImportText.due(due, zone, AppLanguage.EN, HourCycle.H23))
    }

    /** 调用处不传小时制时读 [TimeFormats.systemPreference]（Windows 上是用户的「短时间」格式）。 */
    @Test
    fun callSitesReadTheSystemPreference() {
        TimeFormats.systemPreference = { HourCycle.H12 }
        assertEquals("晚上9:30", SidebarLogic.shortTime(at(21, 30), zone, AppLanguage.ZH_HANS))
        assertEquals("下午6:00", QuickAddLogic.time(LocalTime.of(18, 0), AppLanguage.ZH_HANS))
        Strings.language = AppLanguage.ZH_HANS
        assertEquals("「交报告」\n截止：2026年12月9日 晚上9:30\n添加后会打开编辑窗口，保存后才会写入。", ShareImportText.summary(TaskDraft(title = "交报告", dueAt = at(21, 30)), zone, AppLanguage.ZH_HANS))
        TimeFormats.systemPreference = { HourCycle.H23 }
        assertEquals("21:30", SidebarLogic.shortTime(at(21, 30), zone, AppLanguage.EN))
        assertEquals("Dec 9, 2026 at 21:30", ShareImportText.due(at(21, 30), zone, AppLanguage.EN))
    }

    /**
     * 英文界面的日期按「英语 + 系统地区」（Mac 实测 2026-12-09，`.dateTime.year().month().day()[.weekday(.abbreviated)].hour().minute()`
     * 在 en_US / en_GB / en_AU / en_IE / en_CA / en_CN 下的日期部分）；中文界面不随地区变。
     */
    @Test
    fun englishDatesFollowTheSystemRegion() {
        val due = at(21, 30)
        fun en(region: String, weekday: Boolean, cycle: HourCycle = HourCycle.H23) =
            TimeFormats.dateTime(due.atZone(zone), weekday, AppLanguage.EN, cycle, Locale.forLanguageTag(region))
        assertEquals("Wed, Dec 9, 2026 at 9:30\u202FPM", en("en-US", weekday = true, HourCycle.H12))
        assertEquals("Wed, 9 Dec 2026 at 21:30", en("en-GB", weekday = true))
        assertEquals("9 Dec 2026 at 21:30", en("en-GB", weekday = false))
        assertEquals("Wed, 9 Dec 2026 at 21:30", en("en-AU", weekday = true))
        assertEquals("Wed 9 Dec 2026 at 21:30", en("en-IE", weekday = true))
        assertEquals("Wed, Dec 9, 2026 at 21:30", en("en-CA", weekday = true))
        // 区域格式是中文（中国）时英文界面按 en_CN，与 en_US 同样是「月 日, 年」。
        assertEquals("Wed, Dec 9, 2026 at 21:30", en("zh-CN", weekday = true))
        assertEquals("Dec 9, 2026 at 21:30", en("zh-CN", weekday = false))
        assertEquals(Locale.US, TimeFormats.englishLocale(Locale.ENGLISH))
        assertEquals(
            "2026年12月9日 周三 21:30",
            TimeFormats.dateTime(due.atZone(zone), weekday = true, AppLanguage.ZH_HANS, HourCycle.H23, Locale.UK),
        )
    }

    /** 调用处不传地区时读 [TimeFormats.systemFormatLocale]（Windows 的「区域格式」）。 */
    @Test
    fun callSitesReadTheSystemRegion() {
        TimeFormats.systemFormatLocale = { Locale.UK }
        assertEquals("Wed, 9 Dec 2026 at 9:30\u202FPM", QuickAddLogic.due(at(21, 30), zone, AppLanguage.EN, HourCycle.H12))
        assertEquals("9 Dec 2026 at 21:30", ShareImportText.due(at(21, 30), zone, AppLanguage.EN, HourCycle.H23))
        assertEquals("2026年12月9日 21:30", ShareImportText.due(at(21, 30), zone, AppLanguage.ZH_HANS, HourCycle.H23))
    }

    /** Windows「短时间」格式串：`H` 为 24 小时制，`h` 为 12 小时制，单引号里的文字不算。 */
    @Test
    fun windowsShortTimeFormatParsing() {
        assertEquals(true, WindowsNative.uses24HourClock("HH:mm"))
        assertEquals(true, WindowsNative.uses24HourClock("H:mm"))
        assertEquals(false, WindowsNative.uses24HourClock("h:mm tt"))
        assertEquals(false, WindowsNative.uses24HourClock("tt h:mm"))
        assertEquals(true, WindowsNative.uses24HourClock("'h'HH:mm"))
        assertEquals(false, WindowsNative.uses24HourClock("hh'H'mm"))
        assertNull(WindowsNative.uses24HourClock("mm"))
    }

    /** 07「同步日志」：`.formatted(date: .abbreviated, time: .standard)`（Mac 实测，见 [TimeFormats.dateTimeWithSeconds]）。 */
    @Test
    fun dateTimeWithSecondsMatchesMac() {
        val time = at(21, 30).plusSeconds(5).atZone(zone)
        fun row(language: AppLanguage, cycle: HourCycle) = TimeFormats.dateTimeWithSeconds(time, language, cycle)
        assertEquals("2026年12月9日 21:30:05", row(AppLanguage.ZH_HANS, HourCycle.H23))
        assertEquals("2026年12月9日 晚上9:30:05", row(AppLanguage.ZH_HANS, HourCycle.H12))
        assertEquals("Dec 9, 2026 at 9:30:05\u202FPM", row(AppLanguage.EN, HourCycle.H12))
        assertEquals("Dec 9, 2026 at 21:30:05", row(AppLanguage.EN, HourCycle.H23))
        assertEquals("9 Dec 2026 at 21:30:05", TimeFormats.dateTimeWithSeconds(time, AppLanguage.EN, HourCycle.H23, Locale.UK))
    }
}

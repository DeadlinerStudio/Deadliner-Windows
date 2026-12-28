package com.deadliner.windows.i18n

import java.text.Collator
import java.text.RuleBasedCollator
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * 标题排序与 Mac `localizedCaseInsensitiveCompare` 对照（规格 02 业务规则 §5、待确认问题 17；汇总 C9）。
 *
 * 期望值是 2026-12-09 在 Mac（macOS 27.2）上用 `compare(_, options: .caseInsensitive, locale:)` 实测的结果，
 * 相等时保持输入顺序（与 [TaskListStoreTest] 里的稳定排序一致）。[KNOWN_ALL] 是已知仍不一致的标题，比较前从两边去掉。
 */
class TitleCollationTest {
    @Test
    fun simplifiedChineseMatchesMacOrder() {
        assertMatchesMac(Locale.SIMPLIFIED_CHINESE, MAC_ZH_CN, KNOWN_ALL)
    }

    /**
     * 以词组开头的标题与词组的首字（Mac 前缀总在前）：「沈」「藏」与 Mac 一致；「重」「秘」按本字读音排在「重庆」「秘鲁」后，
     * 这是唯一与 Mac 相反的一类（KNOWN_ISSUES「标题排序」）。比较器必须可传递。
     */
    @Test
    fun incompletePhrasesKeepATransitiveOrdering() {
        val order = TitleCollation.comparator(Locale.SIMPLIFIED_CHINESE)
        for (prefix in listOf("", "旅途", "行程📍 ")) {
            for (word in listOf("沈阳", "藏文", "藏语")) {
                assertTrue(order.compare(prefix + word.first(), prefix + word) < 0, prefix + word)
            }
            for (word in listOf("重庆", "秘鲁")) {
                assertTrue(order.compare(prefix + word.first(), prefix + word) > 0, prefix + word)
            }
            for (word in listOf("重庆", "沈阳", "秘鲁", "藏文", "藏语")) {
                assertTrue(order.compare(prefix + word, prefix + word + "计划") < 0)
            }
        }
        // Foundation 的三对比较构成环（重 < 重庆 < 上海 < 重），不能作为 Java 排序的比较器。Windows 只把「重」与「重庆」反过来。
        val cycle = listOf("重庆", "上海", "重")
        for ((a, b) in cycle.zipWithNext()) assertTrue(order.compare(a, b) < 0, "$a < $b")
        assertTrue(order.compare(cycle.first(), cycle.last()) < 0)
        val samples = cycle + listOf(
            "重新", "重阳", "体重", "体育", "体重计", "沈", "沈阳", "沈阿", "审核", "秘", "秘鲁", "秘密", "便秘", "便利", "藏", "藏文",
            "西藏", "é", "e", "éa", "ea", "e\u0301a",
        )
        for (a in samples) for (b in samples) for (c in samples) {
            if (order.compare(a, b) <= 0 && order.compare(b, c) <= 0) {
                assertTrue(order.compare(a, c) <= 0, "$a ≤ $b ≤ $c")
            }
        }
    }

    /**
     * 词末的多音字按本字的读音与其他标题比较（Mac 2026-12-13 实测，`scripts/parity/main.swift` 生成的 mac.tsv 行）：
     * 「重」读 zhòng、「秘」读 mì，不能借「重庆」「秘鲁」的词组读音（chóng、bì），否则「体重」会排到「体育」前。
     */
    @Test
    fun wordFinalPolyphonesKeepTheirOwnReading() {
        val order = TitleCollation.comparator(Locale.SIMPLIFIED_CHINESE)
        val macGreater = listOf(
            "体重" to "体育", "体重" to "体检", "重" to "打卡", "重" to "其他", "重" to "沙发", "重" to "上海",
            "重" to "早起", "尊重" to "尊敬", "注重" to "注意", "便秘" to "便利", "秘" to "米饭", "秘" to "笔记",
        )
        for ((a, b) in macGreater) {
            assertTrue(order.compare(a, b) > 0, "$a > $b")
            assertTrue(order.compare(b, a) < 0, "$b < $a")
        }
        // 「沈」与词组「沈阳」的锚点（弞）在 Mac 的汉字表里相邻，词末仍借用词组位置：Mac「沈 < 沈阳」，与其他词的先后不变。
        assertTrue(order.compare("沈", "沈阳") < 0)
        assertTrue(order.compare("沈", "审核") < 0)
        assertTrue(order.compare("上海", "沈") < 0)
    }

    @Test
    fun pinyinToneOrderDependsOnPositionAndLocale() {
        val zh = TitleCollation.comparator(Locale.SIMPLIFIED_CHINESE)
        val tones = listOf("māo", "máo", "mǎo", "mào", "mao")
        assertEquals(tones, tones.reversed().sortedWith(zh))
        assertTrue(zh.compare("éclair", "eclair") < 0)
        assertTrue(zh.compare("é", "e") > 0)
        assertTrue(zh.compare("café", "cafe") > 0)
        assertTrue(zh.compare("ǘa", "üa") < 0)
        assertTrue(zh.compare("Zürich", "Zurich") > 0)
        assertEquals(0, zh.compare("éclair", "e\u0301clair"))
        for (locale in listOf(Locale.US, Locale.GERMANY, Locale.forLanguageTag("tr-TR"))) {
            val order = TitleCollation.comparator(locale)
            assertTrue(order.compare("éclair", "eclair") > 0)
            assertEquals(0, order.compare("ß", "ss"))
            assertEquals(0, order.compare("Straße", "STRASSE"))
            assertEquals(0, order.compare("ẞ", "SS"))
        }
    }

    @Test
    fun pinyinRecognizesWholeWordsWithoutChangingTheirIndividualCharacters() {
        val order = TitleCollation.comparator(Locale.SIMPLIFIED_CHINESE)
        val mac = listOf(
            "笔记", "秘鲁", "秘鲁文", "藏区", "藏书", "成都", "虫子", "重庆", "重庆酒店", "重庆旅游",
            "崇拜", "秘密", "上海", "申报", "沈阳", "沈阳日报", "西藏", "赞助", "藏文", "藏语", "早起",
            "中国", "重新", "重阳", "重要",
        )
        assertEquals(mac, mac.reversed().sortedWith(order))
        assertTrue(order.compare("旅行重庆酒店", "旅行上海酒店") < 0)
        assertTrue(order.compare("旅行重阳节", "旅行上海酒店") > 0)
        assertTrue(TitleCollation.comparator(Locale.US).compare("重庆", "上海") > 0)
    }

    @Test
    fun englishMatchesMacOrder() {
        assertMatchesMac(Locale.US, MAC_EN_US, KNOWN_ALL)
    }

    /** 用户的实际区域可能带文字和别的地区（如 zh-Hans-DE）：仍按简体中文规则。繁体中文区域不走拼音数据。 */
    @Test
    fun simplifiedChineseDetection() {
        listOf("zh-CN", "zh-Hans-DE", "zh-SG", "zh", "zh-Hans-HK").forEach {
            assertTrue(TitleCollation.isSimplifiedChinese(Locale.forLanguageTag(it)), it)
        }
        listOf("zh-TW", "zh-HK", "zh-MO", "zh-Hant", "zh-Hant-CN", "en-US", "ja-JP").forEach {
            assertFalse(TitleCollation.isSimplifiedChinese(Locale.forLanguageTag(it)), it)
        }
        val de = TitleCollation.comparator(Locale.forLanguageTag("zh-Hans-DE"))
        assertTrue(de.compare("中文", "Apple") < 0)
        assertTrue(de.compare("阿姨", "中文") < 0)
    }

    /**
     * 其他区域在 JDK 自己的规则上追加同样的符号数据，不能退回 JDK 原样的 Collator：空格不可忽略、emoji 在数字前、全角与半角相等、
     * 大小写相等、重音有别。
     */
    @Test
    fun otherLocalesKeepTheirRulesPlusMacSymbols() {
        listOf("en-GB", "de-DE", "fr-FR", "ja-JP", "ko-KR", "zh-TW", "und").forEach { tag ->
            val c = TitleCollation.comparator(Locale.forLanguageTag(tag))
            assertTrue(c.compare("Project review", "Projection") < 0, tag)
            assertTrue(c.compare("😀 开心", "0点") < 0, tag)
            assertTrue(c.compare("…省略", ".hidden") < 0, tag)
            assertEquals(0, c.compare("Ａpple", "apple"), tag)
            assertEquals(0, c.compare("README", "readme"), tag)
            assertTrue(c.compare("naive", "naïve") < 0, tag)
        }
    }

    /**
     * 兼容字符、各文字的数字、〇、键帽、Æ Œ ð þ、希腊与西里尔等字母（汇总 C9 第二轮）：与 Mac 实测顺序完全一致，没有已知差别。
     * Mac 把兼容字符按兼容分解比较（㈠甲 = (一)甲、⑩ = 10、Ⅻ = XII），各文字的数字与 ASCII 数字相等，〇 在中文下读 líng、
     * 英文下等于 0，希腊、西里尔等字母排在拉丁字母后且不区分大小写。
     */
    @Test
    fun compatibilityCharactersAndOtherScriptsMatchMacOrder() {
        assertEquals(MAC_ZH_CN_2, SAMPLE_2.sortedWith(TitleCollation.comparator(Locale.SIMPLIFIED_CHINESE)))
        assertEquals(MAC_EN_US_2, SAMPLE_2.sortedWith(TitleCollation.comparator(Locale.US)))
    }

    /**
     * 第三组：常见多音字词、版本号与数字、ß 与 ss、İ、带重音的拉丁字母、符号、emoji 组合、其他文字、注音、兼容汉字（豈）、
     * 二合字母（Ǆ）。2026-12-09 与验证时的 261 个标题一起在 Mac 上实测。
     */
    @Test
    fun broaderSampleMatchesMacOrder() {
        fun check(locale: Locale, mac: List<String>) =
            assertEquals(mac, SAMPLE_3.sortedWith(TitleCollation.comparator(locale)), locale.toLanguageTag())
        check(Locale.SIMPLIFIED_CHINESE, MAC_ZH_CN_3)
        check(Locale.US, MAC_EN_US_3)
    }

    /**
     * 希腊、西里尔字母不区分大小写（Mac 各区域都是），包括 JDK 规则里区分大小写的韩语、繁体中文，以及自带这些字母的区域。
     * 字母之间的先后不查繁体中文：它的 JDK 规则把 А Б В Г Н О П Р С Т 放在西里尔字母表以外（已知差别，按 JDK 规则）。
     */
    @Test
    fun greekAndCyrillicIgnoreCase() {
        listOf("zh-CN", "en-US", "de-DE", "ja-JP", "ko-KR", "zh-TW", "ru-RU", "el-GR").forEach { tag ->
            val c = TitleCollation.comparator(Locale.forLanguageTag(tag))
            assertEquals(0, c.compare("Москва", "москва"), tag)
            assertEquals(0, c.compare("\u03A3", "\u03C3"), tag)
            assertEquals(0, c.compare("\u03C2", "\u03C3"), tag)
            if (tag == "zh-TW") return@forEach
            assertTrue(c.compare("арбуз", "Бета") < 0, tag)
            assertTrue(c.compare("Бета", "москва") < 0, tag)
            assertTrue(c.compare("Москва", "Яблоко") < 0, tag)
            assertTrue(c.compare("σ", "Ω") < 0, tag)
        }
    }

    /** 比较前的替换：兼容分解、各文字的数字换成数值；〇 只在简体中文以外换成 0（中文在拼音数据里）。 */
    @Test
    fun foldReplacesCompatibilityCharactersAndDigits() {
        assertEquals("1fi10(一)XII°C1⁄2", TitleCollation.fold("①\uFB01⑩㈠Ⅻ℃½", simplifiedChinese = true))
        assertEquals("123 1 11 0号", TitleCollation.fold("١٢٣ ❶ ⓫ 〇号", simplifiedChinese = false))
        assertEquals("123 1 11 〇号", TitleCollation.fold("١٢٣ ❶ ⓫ 〇号", simplifiedChinese = true))
        val plain = "示例任务 abc"
        assertTrue(plain === TitleCollation.fold(plain, simplifiedChinese = true))
    }

    /**
     * 每一套 JDK 区域规则加上 Mac 数据都要建得起来（建不起来会退回 JDK 原样的 Collator：空格可忽略、emoji 在最后）。
     * 日语规则以扩展 B 区汉字结尾，曾因 JDK 规范化的缺陷越界（[TitleCollation] 的 padForJdkNormalizer）。
     */
    @Test
    fun everyJdkRuleSetBuildsWithMacData() {
        val distinct = Collator.getAvailableLocales().associateBy { (Collator.getInstance(it) as RuleBasedCollator).rules }.values
        distinct.forEach { locale ->
            val collator = TitleCollation.collator(locale) as RuleBasedCollator
            assertTrue(collator.rules != (Collator.getInstance(locale) as RuleBasedCollator).rules, locale.toLanguageTag())
        }
    }

    /** 区域规则里本来就有的字母不改：丹麦语的 ø、æ 是 z 之后的字母（Mac da 也是），根规则的 Æ 改成 AE 的重音变体只用于根规则区域。 */
    @Test
    fun localeTailoringsKeepTheirOwnLetters() {
        val da = TitleCollation.comparator(Locale.forLanguageTag("da-DK"))
        assertTrue(da.compare("zebra", "øl") < 0)
        assertTrue(da.compare("zebra", "æble") < 0)
        val en = TitleCollation.comparator(Locale.US)
        assertTrue(en.compare("Aesir", "Æsir") < 0)
        assertTrue(en.compare("Æsir", "Af") < 0)
        assertEquals(0, en.compare("æsir", "Æsir"))
    }

    /** 预热（[TitleCollation.warmUp]，启动时在后台调用）建好的规则留在缓存里，之后排序不再建；同一区域并发取到同一个。 */
    @Test
    fun warmUpBuildsOnceAndCaches() {
        val locale = Locale.forLanguageTag("fr-CA")
        val built = (1..4).map { Thread { TitleCollation.warmUp(locale) }.apply { start() } }
        built.forEach { it.join() }
        val first = TitleCollation.collator(locale)
        assertTrue(first === TitleCollation.collator(locale))
        assertTrue(first is RuleBasedCollator && first.rules != (Collator.getInstance(locale) as RuleBasedCollator).rules)
    }

    private fun assertMatchesMac(locale: Locale, mac: List<String>, known: Set<String>) {
        val comparator = TitleCollation.comparator(locale)
        val windows = SAMPLE.filter { it !in known }.sortedWith(comparator)
        assertEquals(mac.filter { it !in known }, windows)
    }

    companion object {
        /** 输入（原始顺序）。 */
        val SAMPLE = listOf(
            "示例任务 b", "Apple", "apple", "阿姨", "报告", "Zebra", "中文", "éclair", "10号", "2号", "示例任务 A", "示例任务 a", "_备注", "Écrire",
            "word", "Word", "早", "安排", "1", "100", "9", "0点", "3D打印", "-减号", "#标签", "(括号)", "!重要", "@home", ".hidden", "~波浪",
            "*星号", "\"引号\"", "[x] 方括号", "+加号", "/斜杠", "&和", "%百分", "ABC", "abc", "Abc", "zebra", "Zoo", "eclair", "Ecrire",
            "Øre", "Äpfel", "Œuvre", "Ñandú", "重要", "重新", "长城", "长大", "行动", "银行", "行业", "啊", "爸爸", "吃饭", "你好", "周报", "作业", "下午",
            "测试", "一", "二", "乙", "🎉派对", "📚读书", "😀", "✅完成", "⭐️星标", "Ａpple", "１号", "（括号）", "！注意", "＃井号", "あいう", "カタカナ", "ひらがな",
            "ア", "한글", "αβγ", "Привет", "مرحبا", " 空格开头", "　全角空格", "Project review", "Projection", "Task 2", "Task10", "e-mail",
            "email", "co-op", "coop", "Łódź", "Lodz", "Đà Nẵng", "Da Nang", "naïve", "naive", "C++", "C#", "1.5 版本", "1,000",
            "#1", "😀 开心", "（全角）括号", "【重要】会议", "「引用」", "《书名》", "“引号”", "…省略", "——破折号", "￥100", "\$100", "100%", "下午3点", "3点",
            "中文English", "English中文", "阿里巴巴", "长沙", "重庆", "厦门", "行长", "银行卡", "iPhone", "IPHONE 15", "iphone 14", "README",
            "Readme", "réunion", "Reunion", "Ørsted", "Orange",
        )

        /** Mac zh_CN。 */
        val MAC_ZH_CN = listOf(
            " 空格开头", "　全角空格", "_备注", "-减号", "——破折号", "!重要", "！注意", "…省略", ".hidden", "\"引号\"", "“引号”", "(括号)", "（括号）", "（全角）括号",
            "[x] 方括号", "《书名》", "「引用」", "【重要】会议", "@home", "*星号", "/斜杠", "&和", "#1", "#标签", "＃井号", "%百分", "+加号", "~波浪", "✅完成",
            "⭐️星标", "🎉派对", "📚读书", "😀", "😀 开心", "\$100", "￥100", "0点", "1", "1,000", "1.5 版本", "100", "100%", "10号", "１号", "2号",
            "3点", "3D打印", "9", "阿里巴巴", "阿姨", "啊", "安排", "爸爸", "报告", "测试", "吃饭", "重庆", "二", "你好", "厦门", "示例任务 A", "示例任务 a",
            "示例任务 b", "下午", "下午3点", "行动", "行业", "行长", "一", "乙", "银行", "银行卡", "早", "长城", "长大", "长沙", "中文", "中文English", "重新",
            "重要", "周报", "作业", "ABC", "abc", "Abc", "Äpfel", "Apple", "apple", "Ａpple", "C#", "C++", "co-op", "coop", "Da Nang",
            "Đà Nẵng", "e-mail", "éclair", "eclair", "Écrire", "Ecrire", "email", "English中文", "iPhone", "iphone 14",
            "IPHONE 15", "Lodz", "Łódź", "naive", "naïve", "Ñandú", "Œuvre", "Orange", "Øre", "Ørsted", "Project review",
            "Projection", "README", "Readme", "réunion", "Reunion", "Task 2", "Task10", "word", "Word", "Zebra", "zebra", "Zoo",
            "αβγ", "Привет", "مرحبا", "한글", "ア", "あいう", "カタカナ", "ひらがな",
        )

        /** Mac en_US。 */
        val MAC_EN_US = listOf(
            "　全角空格", " 空格开头", "_备注", "-减号", "——破折号", "！注意", "!重要", "…省略", ".hidden", "\"引号\"", "“引号”", "（全角）括号", "(括号)", "（括号）",
            "[x] 方括号", "《书名》", "「引用」", "【重要】会议", "@home", "*星号", "/斜杠", "&和", "#1", "＃井号", "#标签", "%百分", "+加号", "~波浪", "✅完成",
            "⭐️星标", "🎉派对", "📚读书", "😀", "😀 开心", "\$100", "￥100", "0点", "1", "1,000", "1.5 版本", "100", "100%", "10号", "１号", "2号",
            "3D打印", "3点", "9", "ABC", "abc", "Abc", "Äpfel", "Apple", "apple", "Ａpple", "C#", "C++", "co-op", "coop", "Da Nang",
            "Đà Nẵng", "e-mail", "eclair", "éclair", "Ecrire", "Écrire", "email", "English中文", "iPhone", "iphone 14",
            "IPHONE 15", "Lodz", "Łódź", "naive", "naïve", "Ñandú", "Œuvre", "Orange", "Øre", "Ørsted", "Project review",
            "Projection", "README", "Readme", "Reunion", "réunion", "Task 2", "Task10", "word", "Word", "Zebra", "zebra", "Zoo",
            "αβγ", "Привет", "مرحبا", "한글", "ア", "あいう", "カタカナ", "ひらがな", "一", "下午", "下午3点", "中文", "中文English", "乙", "二", "作业",
            "你好", "厦门", "吃饭", "周报", "啊", "安排", "报告", "早", "测试", "爸爸", "示例任务 A", "示例任务 a", "示例任务 b", "行业", "行动", "行长", "重庆", "重新",
            "重要", "银行", "银行卡", "长城", "长大", "长沙", "阿姨", "阿里巴巴",
        )

        /** 假名：Mac 片假名与平假名只差第三级（ア = あ），按五十音排在谚文之后；Windows 按码位。 */
        val KNOWN_ALL = setOf("ア", "あいう", "カタカナ", "ひらがな")

        /** 第二组输入（2026-12-09，兼容字符、数字、〇、键帽、Æ Œ ð þ、希腊/西里尔/格鲁吉亚/亚美尼亚字母）。 */
        val SAMPLE_2 = listOf(
            "①号", "②号", "⑩月", "2期", "3号", "㈠甲", "(一)乙", "Ⅱ期", "II期", "Ⅻ月", "XII月", "№5", "No5", "℃温度", "°C温度", "™标志", "TM标志", "\uFB01nal",
            "final", "³次方", "3次方", "½杯", "1⁄2杯", "〇号", "0号", "零号", "伶俐", "١٢٣", "123", "❶号", "1号", "⓫号", "11号", "1\uFE0F\u20E3第一", "1第一", "1e3",
            "Æsir", "Aesir", "Aesir2", "Ærø", "æther", "aether", "Œuvre", "Oeuvre", "ðe", "de", "đe", "df", "þorn", "thorn", "zebra",
            "Москва", "москва", "Яблоко", "арбуз", "Бета", "альфа", "Σίσυφος", "σ", "ς", "Σ", "Ω", "ω", "Ωμέγα", "άλφα", "Βήτα", "Ⓐ计划",
            "A计划", "\u00B5m", "\u03BCm", "Ահա", "ահա", "Բարև", "ქართული", "Ქართული", "\u2F00横", "一横",
        )

        /** [SAMPLE_2] 在 Mac zh_CN 下的顺序。 */
        val MAC_ZH_CN_2 = listOf(
            "㈠甲", "(一)乙", "℃温度", "°C温度", "0号", "½杯", "1⁄2杯", "⑩月", "⓫号", "11号", "١٢٣", "123", "1第一", "1\uFE0F\u20E3第一", "①号", "❶号", "1号", "1e3",
            "②号", "2期", "³次方", "3次方", "3号", "〇号", "伶俐", "零号", "\u2F00横", "一横", "Ⓐ计划", "A计划", "Ærø", "Aesir", "Æsir", "Aesir2", "aether",
            "æther", "de", "đe", "ðe", "df", "\uFB01nal", "final", "Ⅱ期", "II期", "№5", "No5", "Oeuvre", "Œuvre", "thorn", "™标志", "TM标志", "Ⅻ月",
            "XII月", "zebra", "þorn", "άλφα", "Βήτα", "\u00B5m", "\u03BCm", "σ", "ς", "Σ", "Σίσυφος", "Ω", "ω", "Ωμέγα", "альфа", "арбуз", "Бета",
            "Москва", "москва", "Яблоко", "ქართული", "Ქართული", "Ահա", "ահա", "Բարև",
        )

        /** [SAMPLE_2] 在 Mac en_US 下的顺序（汉字在最后；〇 与 0 相等）。 */
        val MAC_EN_US_2 = listOf(
            "(一)乙", "㈠甲", "℃温度", "°C温度", "〇号", "0号", "½杯", "1⁄2杯", "⑩月", "⓫号", "11号", "١٢٣", "123", "1e3", "①号", "❶号", "1号", "1第一",
            "1\uFE0F\u20E3第一", "②号", "2期", "3号", "³次方", "3次方", "Ærø", "Aesir", "Æsir", "Aesir2", "aether", "æther", "Ⓐ计划", "A计划", "de", "đe", "ðe",
            "df", "\uFB01nal", "final", "Ⅱ期", "II期", "№5", "No5", "Oeuvre", "Œuvre", "thorn", "™标志", "TM标志", "Ⅻ月", "XII月", "zebra", "þorn",
            "άλφα", "Βήτα", "\u00B5m", "\u03BCm", "σ", "ς", "Σ", "Σίσυφος", "Ω", "ω", "Ωμέγα", "альфа", "арбуз", "Бета", "Москва", "москва",
            "Яблоко", "ქართული", "Ქართული", "Ահա", "ահա", "Բարև", "\u2F00横", "一横", "伶俐", "零号",
        )

        /** 第三组输入（2026-12-09，多音字词、数字与版本号、ß、İ、带重音的拉丁字母、符号、emoji 组合、其他文字、注音、兼容汉字、二合字母）。 */
        val SAMPLE_3 = listOf(
            "重量", "重复", "重阳节", "长江", "长辈", "音乐", "快乐", "乐山", "还有", "还款", "朝阳", "朝代", "曾经", "曾祖", "西藏", "宝藏", "调整", "调查", "单位", "单田芳", "会计",
            "开会", "率领", "效率", "便宜", "方便", "了解", "了不起", "都市", "都是", "薄荷", "薄饼", "差距", "出差", "传记", "传说", "解放", "解元", "弹琴", "子弹", "行李", "和平",
            "暖和", "仇人", "区别", "朴素", "朴先生", "地方", "的确", "目的", "着急", "睡着", "只是", "一只", "校对", "学校", "角色", "三角", "降落", "投降", "觉得", "睡觉", "大夫",
            "大家", "大厦", "Go语言", "语言Go", "Kotlin入门", "2024年计划", "二〇二四", "第1章", "第10章", "第2章", "第一章", "v1.10", "v1.9", "V2", "123abc",
            "abc123", "a1", "A10", "a2", "-5", "+5", "0.5", ".5", "５５", "Straße", "STRASSE", "strasse", "Strasse", "İstanbul", "istanbul",
            "ISTANBUL", "ﬁle", "file", "File", "aesir", "ß", "ss", "SS", "café", "cafe", "Café", "CAFE", "résumé", "resume", "Résumé",
            "Zürich", "Zurich", "Zuerich", "Ångström", "Angstrom", "Çiğ", "Cig", "mañana", "manana", "Ōsaka", "Osaka", "©2024", "®标", "™",
            "°C", "℃", "§1", "¶段", "•项目", "·点", "→箭头", "←左", "√根号", "∞", "≈约等", "♥爱", "★星", "☆空星", "⚡闪电", "🔥火", "👍好", "👍🏻好", "🇨🇳中国",
            "#\uFE0F\u20E3井", "Ελλάδα", "עברית", "हिन्दी", "ไทย", "日本語", "한국어", "Tiếng Việt", "豈兼容", "ㄅㄆㄇ", "〇零", "零", "壹", "一二三", "十", "百",
            "千", "万", "亿", "Apple Watch", "AppleTV", "apple-pie", "apple pie", "applepie", "Ｇｏ", "GO", "go", "Go", "x", "X", "ｘ", "Ｘ", "zz",
            "ZZ", "z", "Z", "Ǆ", "dž",
        )

        /** [SAMPLE_3] 在 Mac zh_CN 下的顺序。 */
        val MAC_ZH_CN_3 = listOf(
            "-5", ".5", "·点", "§1", "¶段", "#\uFE0F\u20E3井", "•项目", "°C", "℃", "©2024", "®标", "←左", "→箭头", "+5", "√根号", "∞", "≈约等", "★星",
            "☆空星", "♥爱", "⚡闪电", "🇨🇳中国", "👍🏻好", "👍好", "🔥火", "0.5", "123abc", "2024年计划", "５５", "百", "薄饼", "薄荷", "宝藏", "便宜", "曾经", "曾祖", "差距",
            "朝代", "朝阳", "仇人", "出差", "传记", "传说", "大夫", "大家", "大厦", "单田芳", "单位", "弹琴", "地方", "的确", "第10章", "第1章", "第2章", "第一章", "调查", "调整",
            "都市", "都是", "二〇二四", "方便", "还款", "还有", "和平", "会计", "降落", "角色", "解放", "解元", "觉得", "开会", "快乐", "乐山", "了不起", "了解", "〇零", "零", "率领",
            "目的", "暖和", "朴素", "朴先生", "豈兼容", "千", "区别", "日本語", "三角", "十", "睡觉", "睡着", "投降", "万", "西藏", "效率", "校对", "行李", "学校", "一二三", "一只",
            "壹", "亿", "音乐", "语言Go", "长辈", "长江", "着急", "只是", "重复", "重量", "重阳节", "子弹", "a1", "A10", "a2", "abc123", "aesir", "Angstrom",
            "Ångström", "apple pie", "Apple Watch", "apple-pie", "applepie", "AppleTV", "cafe", "CAFE", "café", "Café", "Cig", "Çiğ", "Ǆ",
            "dž", "ﬁle", "file", "File", "Ｇｏ", "GO", "go", "Go", "Go语言", "istanbul", "ISTANBUL", "İstanbul", "Kotlin入门", "manana", "mañana",
            "Ōsaka", "Osaka", "résumé", "Résumé", "resume", "ß", "ss", "SS", "Straße", "STRASSE", "strasse", "Strasse", "Tiếng Việt", "™",
            "v1.10", "v1.9", "V2", "x", "X", "ｘ", "Ｘ", "z", "Z", "Zuerich", "Zurich", "Zürich", "zz", "ZZ", "Ελλάδα", "עברית", "हिन्दी",
            "ไทย", "한국어", "ㄅㄆㄇ",
        )

        /** [SAMPLE_3] 在 Mac en_US 下的顺序。 */
        val MAC_EN_US_3 = listOf(
            "-5", ".5", "·点", "§1", "¶段", "#\uFE0F\u20E3井", "•项目", "°C", "℃", "©2024", "®标", "←左", "→箭头", "+5", "√根号", "∞", "≈约等", "★星",
            "☆空星", "♥爱", "⚡闪电", "🇨🇳中国", "👍🏻好", "👍好", "🔥火", "0.5", "〇零", "123abc", "2024年计划", "５５", "a1", "A10", "a2", "abc123", "aesir",
            "Angstrom", "Ångström", "apple pie", "Apple Watch", "apple-pie", "applepie", "AppleTV", "cafe", "CAFE", "café", "Café", "Cig",
            "Çiğ", "Ǆ", "dž", "ﬁle", "file", "File", "Ｇｏ", "GO", "go", "Go", "Go语言", "istanbul", "ISTANBUL", "İstanbul", "Kotlin入门",
            "manana", "mañana", "Osaka", "Ōsaka", "resume", "résumé", "Résumé", "ß", "ss", "SS", "Straße", "STRASSE", "strasse", "Strasse",
            "Tiếng Việt", "™", "v1.10", "v1.9", "V2", "x", "X", "ｘ", "Ｘ", "z", "Z", "Zuerich", "Zurich", "Zürich", "zz", "ZZ", "Ελλάδα",
            "עברית", "हिन्दी", "ไทย", "한국어", "ㄅㄆㄇ", "一二三", "一只", "万", "三角", "乐山", "了不起", "了解", "二〇二四", "亿", "仇人", "会计", "传记", "传说", "便宜",
            "出差", "区别", "十", "千", "单位", "单田芳", "只是", "和平", "地方", "壹", "大厦", "大夫", "大家", "子弹", "学校", "宝藏", "差距", "开会", "弹琴", "快乐", "投降",
            "效率", "方便", "日本語", "暖和", "曾祖", "曾经", "朝代", "朝阳", "朴先生", "朴素", "校对", "率领", "百", "的确", "目的", "着急", "睡着", "睡觉", "第10章", "第1章",
            "第2章", "第一章", "薄荷", "薄饼", "行李", "西藏", "觉得", "角色", "解元", "解放", "语言Go", "调整", "调查", "豈兼容", "还有", "还款", "都市", "都是", "重复", "重量",
            "重阳节", "长江", "长辈", "降落", "零", "音乐",
        )

    }
}

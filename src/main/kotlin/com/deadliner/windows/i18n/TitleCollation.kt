package com.deadliner.windows.i18n

import java.text.CollationElementIterator
import java.text.Collator
import java.text.Normalizer
import java.text.RuleBasedCollator
import java.util.BitSet
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * 任务标题的比较：Mac `TaskListStore.sorted(.title)` 用 `localizedCaseInsensitiveCompare`（`Stores/TaskListStore.swift:145`）。
 *
 * **区域**：Mac 实测（2026-12-09），这个比较跟随「首选语言」（`AppleLanguages` 第一项：系统语言，或在系统设置里给 Deadliner
 * 单独选的语言），不跟随「地区」——地区为 en_US、语言为中文时按中文规则，地区为 zh_CN、语言为英文时按英文规则。
 * Windows 没有按应用选语言，对应的是 Windows 显示语言，即 JVM 的 `Locale.getDefault()`（DISPLAY；`Locale.Category.FORMAT`
 * 是「区域格式」，不用它）。界面语言 [AppLanguage] 也由它推出，中英文系统下两者一致；其他语言的系统（如日语）界面是中文，
 * 排序仍按该语言的规则，与 Mac 相同。
 *
 * **规则**：JDK `RuleBasedCollator`，强度 SECONDARY（不区分大小写和全半角，区分重音），比较前做标准分解。在 JDK 规则后面追加
 * Mac 实测的数据（`scripts/measure_mac_collation.swift` 生成，`collation/`）：
 * 1. 所有区域：空白、标点、符号、emoji 按 Mac 的顺序排在数字前（`mac-root-symbols.txt`）。JDK 把空格和连字符当成
 *    可忽略字符（「Project review」排到「Projection」后面）、把 emoji 排在最后；`…` 这类兼容字符按展开后的 `...` 比较；
 *    全角字母、数字与半角相同；变体选择符 U+FE0E/U+FE0F 可忽略；ø đ ł ħ 是 o d l h 的重音变体（JDK 根规则没有这几个字母；
 *    区域规则里已有的，如丹麦语的 ø，不动）；U+20E2–20F0（如键帽 U+20E3）与 U+20D0–20E1 一样是重音（1️⃣ 只比 1 多一个重音）。
 * 2. 简体中文（zh，且不是 Hant 或台港澳）：用根规则（JDK 的 zh 规则按 GB2312 排，拉丁字母在汉字前，多音字和同音字的先后也与
 *    Mac 不同），把基本区汉字与 〇 按 Mac zh_CN 的拼音顺序插在数字之后、拉丁字母之前，再追加有独立读音的词组。
 * 3. 希腊、科普特、西里尔、格拉哥里、格鲁吉亚、亚美尼亚字母按 Mac 的顺序接在拉丁字母之后，大小写相等（`mac-root-letters.txt`；
 *    JDK 根规则没有它们，按码位排在最后，大写全在小写前：Москва 与 москва、Σ 与 σ 不相等）。区域规则里已有的（俄语的西里尔字母、
 *    希腊语的希腊字母、日语的两者）不动，只把 Mac 相等的大小写改成相等（韩语、繁体中文的 JDK 规则区分它们的大小写）。
 * 4. 用 JDK 根规则的区域（简体中文、英语、德语、法语等）：Æ Œ 是 AE OE 的重音变体（Aesir < Æsir），ð 是 d 的重音变体（在 đ 后），
 *    þ 是排在 z 之后的字母（根规则把 Æ Œ þ 当成 AE OE TH 的第三级变体、ð 当成 d 后面的字母）。
 * 5. 比较前替换（[fold]，`mac-compat-fold.txt`）：Mac 把兼容字符按兼容分解比较（① = 1、⑩ = 10、ﬁ = fi、™ = TM、Ⅻ = XII、
 *    ³ = 3、½ = 1⁄2、℃ = °C、㈠ = (一)），把各文字的数字当成同值的数字（١٢٣ = 123、❶ = 1），〇 在中文下读 líng、其他区域等于 0。
 *    JDK 根规则没有这些字符，全排在最后。替换后的文字在本区域的位置由规则决定（㈠ 在中文下随「(一)」按拼音、英文下随「(」）。
 *
 * 已知仍与 Mac 不同（都是边角情况，见规格 02 待确认问题 17；2026-12-09 用 261 个标题在 Mac zh_CN、en_US 下逐对比较，
 * 2026-12-13 又用 36 个以多音字结尾或开头的标题在 zh_CN 下两两比较，其余全部一致）：
 * - Mac 的部分比较不可传递：例如重 < 重庆 < 上海 < 重（Mac 把「重」排在以它开头的「重庆」前，但「重」读 zhòng、「重庆」读
 *   chóng）。Windows 保持比较器可传递：词末的「重」「秘」按本字读音（zhòng、mì）比较，「P重」与「P重庆…」、「P秘」与
 *   「P秘鲁…」（P 是相同的前缀，可为空）与 Mac 相反，Windows 把词组排在前面；「P沈」与「P沈阳…」一致（见 [MacData.firstReading]），
 *   但前缀只在全半角、兼容写法、空格种类或重音上不同时（「Ａ沈」与「a沈阳」、「①沈」与「1沈阳」、「旅途 沈」与「旅途　沈阳」、
 *   「É沈」与「e沈阳」）与 Mac 相反：Mac 只在前缀不分大小写完全相同时把「沈」排在前，否则「沈阳」在前，Windows 都是「沈」在前；
 *   连字也有类似情况：Mac 的 ﬁnal = final、final > file，但 ﬁnal < file，Windows 按 final 比较；
 * - 扩展 A 区及以后的汉字与部首（⺀）排在最后（Java 的主权重上限放不下），Mac 在中文下按拼音、在英文下按部首笔画；
 * - 英文等区域的基本区汉字按码位，Mac 按部首笔画：20,992 字里约 1,500 个先后不同（Mac「丌 < 亐 < 卄 < 不」，Windows
 *   「丌 < 不 < 亐 < 卄」；Mac 的扩展 B 区「𠀀」在「七」与「万」之间）；
 * - 假名与谚文的先后、片假名与平假名相等；JDK 根规则没有的其他拉丁字母（ŋ、ʒ、ǝ 等）和其他文字（阿拉伯、希伯来、天城文、
 *   泰文等）排在最后、按码位；
 * - 日语、俄语、希腊语、韩语等区域里各文字的先后按 JDK 的区域规则（Mac 日语为拉丁 < 假名 < 汉字 < 希腊 < 西里尔，俄语西里尔
 *   在拉丁前，希腊语希腊在拉丁前，韩语谚文 < 汉字 < 拉丁）；
 * - 繁体中文区域仍是 JDK 规则（拉丁字母在前，汉字顺序也不同；А Б В 等几个西里尔字母不在它的西里尔字母表里）。
 */
object TitleCollation {
    private val cache = ConcurrentHashMap<Locale, Collator>()

    /**
     * 标题比较器：先按 [fold] 替换，再用 [collator] 比较。第一次比较时才建 Collator（JVM 冷启动实测：中文、英文 70–90 ms，
     * 日文、韩文、繁体中文 160–210 ms），同一区域共用（`RuleBasedCollator.compare` 自带同步）。启动时由 [warmUp] 在后台先建好
     * （`AppModel.start`），界面第一次按标题排序时只读缓存。
     */
    fun comparator(locale: Locale = Locale.getDefault()): Comparator<String> {
        val collator by lazy { collator(locale) }
        val hans = isSimplifiedChinese(locale)
        return Comparator { a, b ->
            val left = fold(a, hans)
            val right = fold(b, hans)
            if (hans) comparePinyin(pinyinKey(left), pinyinKey(right), collator) else collator.compare(left, right)
        }
    }

    /**
     * 不能对「其中一个恰为另一个的前缀」单独改判：与第三个词比较时会成环，JVM 排序可能抛异常。
     * 为每个标题独立生成排序键。最后一个字在 [MacData.firstReading] 里时（词组锚点紧挨在本字前），借用词组位置，
     * 再把短标题排在该词组之前。完整词组和其他普通词的读音不变。
     */
    private class PinyinKey(val text: String, val abbreviated: Boolean, val tones: String)

    private fun pinyinKey(text: String): PinyinKey {
        val reading = text.lastOrNull()?.let { MacData.firstReading[it] }
        val word = if (reading == null) text else text.dropLast(1) + reading
        if (word.none { it in '\u00C0'..'\u036F' || it in '\u1E00'..'\u1EFF' }) {
            return PinyinKey(word, reading != null, "")
        }
        // Mac zh-Hans 只对可标声调的拼音字母应用四声顺序。词中声调在轻声前，末尾轻声在前。
        // 按标准分解识别，如 é 与 e + U+0301、ǚ 与 ü + U+030C 得到相同的键。其余重音照常处理。
        val nfd = Normalizer.normalize(word, Normalizer.Form.NFD)
        val base = StringBuilder(nfd.length)
        val tones = StringBuilder()
        for ((i, c) in nfd.withIndex()) {
            val tone = PINYIN_TONES.indexOf(c)
            if (tone >= 0 && isPinyinTone(nfd, i)) {
                while (tones.length < base.length - 1) tones.append(UNMARKED)
                tones.append((if (i == nfd.lastIndex) '5' else '0') + tone)
            } else {
                base.append(c)
            }
        }
        return PinyinKey(base.toString(), reading != null, tones.toString())
    }

    private fun comparePinyin(a: PinyinKey, b: PinyinKey, collator: Collator): Int {
        val order = collator.compare(a.text, b.text)
        if (order != 0) return order
        if (a.abbreviated != b.abbreviated) return if (a.abbreviated) -1 else 1
        for (i in 0 until maxOf(a.tones.length, b.tones.length)) {
            val left = a.tones.getOrNull(i) ?: UNMARKED
            val right = b.tones.getOrNull(i) ?: UNMARKED
            if (left != right) return left.compareTo(right)
        }
        return 0
    }

    private const val PINYIN_TONES = "\u0304\u0301\u030C\u0300"
    private const val PINYIN_BASES = "aeimnouAEIMNOU"
    private const val UNMARKED = '4'

    private fun isPinyinTone(nfd: String, i: Int): Boolean =
        (i > 0 && nfd[i - 1] in PINYIN_BASES) || (i >= 2 && nfd[i - 1] == '\u0308' && nfd[i - 2] in "Uu")

    /** 在后台线程预先建好 [locale] 的 Collator 并读入替换数据，界面第一次按标题排序时不卡顿。 */
    fun warmUp(locale: Locale = Locale.getDefault()) {
        comparator(locale).compare("①", "a")
    }

    /**
     * [locale] 对应的 Collator（缓存；另一个线程正在建同一区域时等它建完，不重复建）。
     * 规则建不起来时退回 JDK 的 Collator（SECONDARY），并写一条警告。
     */
    fun collator(locale: Locale): Collator = cache.computeIfAbsent(locale) {
        runCatching { build(locale) }.getOrElse { e ->
            System.err.println("[WARN][collation] ${locale.toLanguageTag()}: ${e.javaClass.simpleName}: ${e.message}")
            Collator.getInstance(locale).apply { strength = Collator.SECONDARY }
        }
    }

    /** 简体中文：语言 zh，文字不是 Hant；没写文字时地区不是台湾、香港、澳门。 */
    fun isSimplifiedChinese(locale: Locale): Boolean {
        if (locale.language != "zh") return false
        return when (locale.script) {
            "Hans" -> true
            "Hant" -> false
            else -> locale.country !in setOf("TW", "HK", "MO")
        }
    }

    /**
     * 比较前的替换（规则第 5 条，`collation/mac-compat-fold.txt`）：兼容字符换成兼容分解，各文字的数字换成数值，
     * 简体中文以外的区域 〇 换成 0。没有要换的字符时原样返回（绝大多数标题）。
     */
    internal fun fold(text: String, simplifiedChinese: Boolean): String {
        val data = MacData.fold
        var start = 0
        while (start < text.length && (text[start].code < 0xA0 || !data.folds(text.codePointAt(start), simplifiedChinese))) start++
        if (start == text.length) return text
        val out = StringBuilder(text.length + 8).append(text, 0, start)
        var i = start
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            val replacement = compatibility(cp, simplifiedChinese)
            if (replacement == null) out.appendCodePoint(cp) else out.append(replacement)
        }
        return out.toString()
    }

    /** 排序与数字开头的搜索共用 Mac 实测的兼容映射。逐码位返回，便于搜索保留原字符边界。 */
    internal fun compatibility(cp: Int, simplifiedChinese: Boolean): String? {
        if (cp < 0xA0) return null
        if (isSharpS(cp)) return "ss" // ß、ẞ 在土耳其语等 JDK 区域规则里也按 ss 比较。
        val data = MacData.fold
        if (!data.folds(cp, simplifiedChinese)) return null
        if (data.compat[cp]) return Normalizer.normalize(String(Character.toChars(cp)), Normalizer.Form.NFKD)
        return Character.getNumericValue(cp).takeIf { it >= 0 }?.toString()
    }

    private fun isSharpS(cp: Int) = cp == 0xDF || cp == 0x1E9E

    /** 拼出完整的规则（JDK 规则 + Mac 数据）。 */
    internal fun rules(locale: Locale): String {
        val hans = isSimplifiedChinese(locale)
        val baseCollator = RegionalFormats.baseCollator(if (hans) Locale.ROOT else locale)
        val base = baseCollator.rules
        val tokens = tokenize(base)
        /** JDK 规则里已有的字符（单个码位）。 */
        val mapped = tokens.filter { it.relation != '&' }.mapTo(HashSet()) { unquote(it.text) }
        /** 没有区域规则、用根规则的区域（JDK 对英语、德语、法语等都直接用根规则）。 */
        val rootLike = hans || base == (Collator.getInstance(Locale.ROOT) as RuleBasedCollator).rules
        val firstPrimary = tokens.indexOfFirst { it.relation == '<' }
        require(firstPrimary > 0) { "no primary in base rules" }
        // 插入点：第一个主权重之前、最后一个仍可忽略的字符（根规则里是 U+2212；JDK 的 ja 规则把 U+2212 挪成了普通符号，往前找）。
        val anchor = tokens.subList(0, firstPrimary).asReversed().firstOrNull { token ->
            val text = unquote(token.text)
            text.isNotEmpty() && CollationElementIterator.primaryOrder(baseCollator.getCollationElementIterator(text).next()) == 0
        } ?: error("no ignorable anchor in base rules")
        // 表里排在最后的字符（希腊等字母接在它后面）：同样最大时取规则里靠后的一个，不把新字母插进一组相等的字符中间。
        var last = ""
        for (token in tokens) {
            if (token.relation == '&') continue
            val text = unquote(token.text)
            if (text.codePointCount(0, text.length) == 1 && (last.isEmpty() || baseCollator.compare(text, last) >= 0)) last = text
        }
        return buildString(base.length + if (hans) 60_000 else 26_000) {
            append(base)
            // 1. 空白、标点、符号：接在可忽略字符之后、第一个主权重之前（JDK 根规则里是 U+2212 之后、'_' 之前）。
            append('&').append(anchor.text)
            val symbols = MacData.symbols
            symbols.chain.forEachIndexed { index, (relation, text) -> append(if (index == 0) '<' else relation).append(quote(text)) }
            // 数字紧接在符号之后（Mac 各区域都是如此；JDK 的 ja 规则把数字排在标点前）。
            for (c in '0'..'9') append('<').append(c)
            symbols.expansions.forEach { (char, expanded) ->
                append('&').append(quote(expanded.take(expanded.offsetByCodePoints(0, 1))))
                append(',').append(quote(char)).append('/').append(quote(expanded.substring(expanded.offsetByCodePoints(0, 1))))
            }
            // 全角字母、数字与半角只差宽度（SECONDARY 下相等）。
            for (c in '0'..'9') append('&').append(c).append(',').append(c + FULLWIDTH_OFFSET)
            for (c in 'a'..'z') {
                append('&').append(c).append(',').append(c + FULLWIDTH_OFFSET)
                append('&').append(c.uppercaseChar()).append(',').append(c.uppercaseChar() + FULLWIDTH_OFFSET)
            }
            // JDK 根规则没有的几个拉丁字母：Mac 实测是对应字母的重音变体（d ; đ、h ; ħ、l ; ł、o ; ø）。区域规则里已有的不动。
            // Mac 的 ð 也是 d 的重音变体，排在 đ 后（da < ďa < đa < ða < db）；根规则里它是 d 后面的字母，改掉。
            for ((letter, variants) in ACCENT_VARIANTS) {
                if (variants.any { it.toString() in mapped }) continue
                append('&').append(letter).append(';').append(variants[0]).append(',').append(variants[1])
                if (letter == 'D' && rootLike) append(";ð,Ð")
            }
            // 变体选择符（⭐️ = ⭐）。
            append("&'​'=︎=️")
            // 组合用附加符号 U+20E2–20F0（键帽 1️⃣ 等）：Mac 与 U+20D0–20E1 一样是重音（1⃣ 在 1 之后、1a 之前）；JDK 根规则只到 U+20E1。
            if ("⃡" in mapped) {
                append("&'⃡'")
                for (c in '⃢'..'⃰') if (c.toString() !in mapped) append(';').append(quote(c.toString()))
            }
            // 4. 根规则的 Æ Œ þ（Mac：Ad < Ærø < Aesir < Æsir < Af；z < ʒ < þ < α）。
            if (rootLike) {
                append("&AE;Æ&Æ,æ/E&OE;Œ&Œ,œ/E")
                append('&').append(quote(last)).append("<þ,Þ")
                last = "Þ"
            }
            // 2. 汉字：插在数字（含 ¼ ½ ¾）之后、拉丁字母之前。插入点之后只剩拉丁字母，建表快。
            if (hans) {
                val letterA = tokens.indexOfFirst { it.relation == '<' && it.text == "a" }
                require(letterA > 0) { "no letter a in base rules" }
                append('&').append(tokens[letterA - 1].text)
                MacData.han.forEach { (equal, char) -> append(if (equal) '=' else '<').append(char) }
                // 整个词组匹配时才改变首字的权重，后续字和任意前后缀仍按普通拼音顺序比较。
                for (group in MacData.phrases) {
                    append('&').append(group.first())
                    for (word in group.drop(1)) append('<').append(word).append('/').append(word.drop(1))
                }
            }
            // 3. 希腊、西里尔等字母：区域规则里没有的，按 Mac 的顺序接在表的最后（在汉字之后追加，建表时一直是追加在末尾）；
            // 已有的只把 Mac 相等的（大小写）改成相等。
            val secondary = (baseCollator.clone() as Collator).apply {
                strength = Collator.SECONDARY
                decomposition = Collator.CANONICAL_DECOMPOSITION
            }
            var appending = false
            var groupHead = ""
            var previous = ""
            for ((relation, letter) in MacData.letters) {
                if (relation != ',') groupHead = letter
                when {
                    letter in mapped -> {
                        appending = false
                        if (relation == ',' && groupHead in mapped && secondary.compare(groupHead, letter) != 0) {
                            append('&').append(quote(groupHead)).append(',').append(quote(letter))
                        }
                    }
                    appending -> {
                        append(relation).append(quote(letter))
                        last = letter
                    }
                    // 区域规则里有前一个字母、没有这一个（日语规则有 σ Σ、没有 ς）：按 Mac 的关系挂在前一个字母后面。
                    relation != '<' && previous.isNotEmpty() ->
                        append('&').append(quote(previous)).append(relation).append(quote(letter))
                    else -> {
                        append('&').append(quote(last)).append('<').append(quote(letter))
                        last = letter
                        appending = true
                    }
                }
                previous = letter
            }
            padForJdkNormalizer(this)
        }
    }

    /**
     * 绕开 JDK 的一个缺陷：`RuleBasedCollator` 建表前用 `NormalizerImpl.canonicalDecomposeWithSingleQuotation` 对规则做标准分解，
     * 它扫描时 U+00C0 以下的字符沿用上一个检查过的字符的步长：检查到增补字符（emoji、扩展 B 区汉字）后步长是 2，直到再检查到
     * 一个 BMP 字符才恢复为 1。到结尾时如果仍是步长 2、又剩奇数个字符，就越过结尾抛 ArrayIndexOutOfBoundsException
     * （2026-12-09 实测：日语规则以扩展 B 区汉字结尾，后面追加的字母每项都是 4 个字符，奇偶不变，一直走到结尾）。
     * 照它的走法模拟一遍，会越界时在末尾补一个空格（引号外的空白不影响规则）。
     */
    private fun padForJdkNormalizer(rules: StringBuilder) {
        var i = 0
        var step = 1
        while (i < rules.length) {
            if (rules[i].code >= 0xC0) step = Character.charCount(Character.codePointAt(rules, i))
            i += step
        }
        if (i > rules.length) rules.append(' ')
    }

    private fun build(locale: Locale): Collator {
        val collator = RuleBasedCollator(rules(locale)).apply {
            strength = Collator.SECONDARY
            decomposition = Collator.CANONICAL_DECOMPOSITION
        }
        // 主权重超过上限时 JDK 建表不报错、比较时才数组越界；先比一遍各段的首尾，有问题就退回 JDK 的 Collator。
        val probes = buildList {
            add(MacData.symbols.chain.first().second)
            add(MacData.symbols.chain.last().second)
            add("0")
            if (isSimplifiedChinese(locale)) {
                add(MacData.han.first().second)
                add(MacData.han.last().second)
            }
            add("a")
            add("z")
        }
        probes.zipWithNext().forEach { (a, b) -> check(collator.compare(a, b) < 0) { "probe order: $a !< $b" } }
        // 最后追加的字母主权重最大（各区域里的位置不同，只确认比较不出错、与拉丁字母不相等）。
        listOf(MacData.letters.first().second, MacData.letters.last().second).forEach {
            check(collator.compare("a", it) != 0) { "probe letter: $it" }
        }
        return collator
    }

    /** 规则里的一项：关系（`= ; , < &`）与原样的文字（含引号）。 */
    private data class Token(val relation: Char, val text: String)

    /**
     * 按 JDK `PatternEntry` 的写法切分规则：引号外的 `= ; , < &` 开始新的一项；遇到引号时紧跟的一个字符照原样收（`'''` 是引号本身），
     * 之后到下一个引号为止都照原样收；引号外的空白忽略。
     */
    private fun tokenize(rules: String): List<Token> {
        val tokens = ArrayList<Token>()
        var relation: Char? = null
        val text = StringBuilder()
        var i = 0
        fun flush() {
            relation?.let { tokens += Token(it, text.toString()) }
            text.setLength(0)
        }
        while (i < rules.length) {
            val c = rules[i]
            when {
                c == '\'' -> {
                    val end = rules.indexOf('\'', i + 2).let { if (it < 0) rules.length - 1 else it }
                    text.append(rules, i, end + 1)
                    i = end
                }
                c in RELATIONS -> {
                    flush()
                    relation = c
                }
                c in " \t\n\r\u000C" -> Unit
                else -> text.append(c)
            }
            i++
        }
        flush()
        return tokens
    }

    /** 去掉规则文字里的引号（与 [tokenize] 相同的写法）。 */
    private fun unquote(text: String): String = buildString {
        var i = 0
        while (i < text.length) {
            if (text[i] == '\'') {
                val end = text.indexOf('\'', i + 2).let { if (it < 0) text.length else it }
                append(text, i + 1, end)
                i = end + 1
            } else {
                append(text[i])
                i++
            }
        }
    }

    /** 规则里的文字一律加引号（第一个字符照原样，`'` 本身写成 `'''`）。 */
    private fun quote(text: String): String = "'$text'"

    private const val RELATIONS = "=;,<&"
    private const val FULLWIDTH_OFFSET = 0xFEE0

    /** JDK 根规则没有、Mac 当成重音变体的拉丁字母：基字母 → 小写、大写。 */
    private val ACCENT_VARIANTS = listOf('D' to "đĐ", 'H' to "ħĦ", 'L' to "łŁ", 'O' to "øØ")

    /** 资源里的 Mac 实测数据（只读一次）。 */
    private object MacData {
        class Symbols(val chain: List<Pair<Char, String>>, val expansions: List<Pair<String, String>>)

        /** 比较前要换掉的字符：[compat] 换成兼容分解，[number] 换成数值，[numberOutsideZhHans] 只在简体中文以外换成数值。 */
        class Fold(val compat: BitSet, val number: BitSet, val numberOutsideZhHans: BitSet) {
            fun folds(cp: Int, simplifiedChinese: Boolean): Boolean =
                isSharpS(cp) || compat[cp] || number[cp] || (!simplifiedChinese && numberOutsideZhHans[cp])
        }

        /** 空白、标点、符号：顺序（关系, 字符）与展开（字符, 展开后的字符串）。 */
        val symbols: Symbols by lazy {
            val expansions = ArrayList<Pair<String, String>>()
            val chain = chain(lines("collation/mac-root-symbols.txt").filter { line ->
                if (!line.startsWith("* ")) return@filter true
                val parts = line.split(' ')
                val eq = parts.indexOf("=")
                expansions += codePoints(parts.subList(1, eq)) to codePoints(parts.subList(eq + 1, parts.size))
                false
            })
            Symbols(chain, expansions)
        }

        /** 希腊、西里尔等字母：顺序（关系, 字母），第一项的关系记为 '<'。 */
        val letters: List<Pair<Char, String>> by lazy { chain(lines("collation/mac-root-letters.txt")) }

        /** 汉字顺序：(与前一个相等, 字)。 */
        val han: List<Pair<Boolean, String>> by lazy {
            val result = ArrayList<Pair<Boolean, String>>(21_000)
            var equal = false
            for (line in lines("collation/mac-zh-hans-han.txt")) {
                var i = 0
                while (i < line.length) {
                    val cp = line.codePointAt(i)
                    if (cp == '='.code) {
                        equal = true
                    } else {
                        result += equal to String(Character.toChars(cp))
                        equal = false
                    }
                    i += Character.charCount(cp)
                }
            }
            result
        }

        val phrases by lazy { lines("collation/mac-zh-hans-phrases.txt").map { it.split(' ') } }

        /**
         * 词末的字借用词组位置（排在词组前）的表：只收锚点紧挨在本字前面、且这一组词组都以本字开头的（现在只有「沈」→「沈阳」）。
         * 这时锚点与本字之间只有这几个词组，借用后只改变本字与以它开头的词组的先后（Mac 在前缀不分大小写相同时把前缀排在前面：
         * 沈 < 沈阳）。比较器在其他部分相等时总把本字排在词组前，所以前缀只在全半角、兼容写法、空格种类或重音上不同时
         * （Ａ沈 与 a沈阳）与 Mac 相反（Mac 这时按词组在前，见文件开头「已知仍与 Mac 不同」）。锚点离得远的（重 → 重庆 隔 18,372 字、秘 → 秘鲁 隔 9,679 字）不借用：否则「体重」「便秘」
         * 会按 chóng、bì 跨过大半个字表（Mac「体重 > 体育」「便秘 > 便利」），只留下「重 / 重庆」这类前缀对与 Mac 不同。
         * 本字读音在锚点前的（藏 cáng、藏文 zàng）本来就排在词组前，不用借。
         */
        val firstReading by lazy {
            val position = HashMap<String, Int>(han.size * 2).apply { han.forEachIndexed { i, (_, c) -> put(c, i) } }
            buildMap {
                for (group in phrases) {
                    val anchor = position[group.first()] ?: continue
                    val words = group.drop(1)
                    val initial = words.firstOrNull()?.take(1) ?: continue
                    if (position[initial] == anchor + 1 && !han[anchor + 1].first && words.all { it.startsWith(initial) }) {
                        putIfAbsent(initial.single(), words.first())
                    }
                }
            }
        }

        val fold: Fold by lazy {
            val sets = mapOf("K" to BitSet(), "N" to BitSet(), "R" to BitSet())
            for (line in lines("collation/mac-compat-fold.txt")) {
                val (kind, range) = line.split(' ')
                val bounds = range.split('-').map { it.toInt(16) }
                requireNotNull(sets[kind]) { "unknown fold kind $kind" }.set(bounds.first(), bounds.last() + 1)
            }
            Fold(sets.getValue("K"), sets.getValue("N"), sets.getValue("R"))
        }

        /** 顺序行（`关系 码位…`，第一行没有关系）。 */
        private fun chain(lines: List<String>): List<Pair<Char, String>> = lines.map { line ->
            val parts = line.split(' ')
            if (parts[0].length == 1 && parts[0][0] in "<;,") parts[0][0] to codePoints(parts.drop(1)) else '<' to codePoints(parts)
        }

        private fun codePoints(hex: List<String>): String =
            buildString { hex.forEach { appendCodePoint(it.toInt(16)) } }

        private fun lines(path: String): List<String> =
            (TitleCollation::class.java.classLoader.getResourceAsStream(path) ?: error("missing resource $path"))
                .use { String(it.readBytes(), Charsets.UTF_8) }
                .lines()
                .filter { it.isNotBlank() && !it.startsWith("#") }
    }
}

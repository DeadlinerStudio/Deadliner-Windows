package com.deadliner.windows.today

import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Lifi 回复的 Markdown 与 Mac 逐例对照（Mac `LifiMarkdown.attributed`，`Features/Today/TodayExtras.swift:764-782`）。
 *
 * 期望值是 2026-12-09 在本机用 Swift 6.4 直接运行 Mac 原代码（`AttributedString(markdown:, .inlineOnlyPreservingWhitespace)`）
 * 得到的结果，按 Windows 的样式段换算：只比较粗体 B、斜体 I、代码 C、删除线 S 和链接；Mac 单独成段的硬换行、HTML 标记
 * 合并进相邻的文字；图片只取替代文字。链接地址写 Windows 的原始值（Mac 把非 ASCII 字符编码成 `%XX`，解码后相同）。
 */
class LifiMarkdownParityTest {
    /** 与生成期望值的脚本相同的写法：`"文字"{B,I;u=地址}`，段之间一个空格。 */
    private fun encode(runs: List<LifiMarkdown.Run>): String = runs.joinToString(" ") { run ->
        val flags = listOfNotNull("B".takeIf { run.bold }, "I".takeIf { run.italic }, "C".takeIf { run.code }, "S".takeIf { run.strikethrough })
        val extra = flags.joinToString(",").let { if (it.isEmpty()) emptyList() else listOf(it) } + listOfNotNull(run.url?.let { "u=$it" })
        json(run.text) + if (extra.isEmpty()) "" else extra.joinToString(";", "{", "}")
    }

    /** Python `json.dumps(ensure_ascii=False)`。 */
    private fun json(text: String): String = buildString {
        append('"')
        for (c in text) {
            when {
                c == '"' -> append("\\\"")
                c == '\\' -> append("\\\\")
                c == '\n' -> append("\\n")
                c == '\r' -> append("\\r")
                c == '\t' -> append("\\t")
                c == '\b' -> append("\\b")
                c == '\u000C' -> append("\\f")
                c.code < 0x20 -> append(String.format(Locale.ROOT, "\\u%04x", c.code))
                else -> append(c)
            }
        }
        append('"')
    }

    @Test
    fun matchesMacOnEveryProbe() {
        val failures = cases.mapNotNull { (input, expected) ->
            val actual = encode(LifiMarkdown.runs(input))
            if (actual == expected) null else "${json(input)}\n  mac: $expected\n  win: $actual"
        }
        assertEquals("", failures.joinToString("\n"), "${failures.size} / ${cases.size} 与 Mac 不同")
    }

    @Test
    fun reviewProbesReadable() {
        val r = LifiMarkdown::runs
        // 斜体里的粗体：不留多余的星号。
        assertEquals(
            listOf(LifiMarkdown.Run("斜 ", italic = true), LifiMarkdown.Run("粗", bold = true, italic = true), LifiMarkdown.Run(" 斜", italic = true)),
            r("*斜 **粗** 斜*"),
        )
        // 标点规则：结尾的 `**` 前是标点、后面紧跟文字时不能结束（Mac 原样显示）。
        assertEquals(listOf(LifiMarkdown.Run("**注意：**后面")), r("**注意：**后面"))
        assertEquals(listOf(LifiMarkdown.Run("这是"), LifiMarkdown.Run("重要", bold = true), LifiMarkdown.Run("的")), r("这是**重要**的"))
        // 网址自动成为链接；尖括号形式去掉括号；括号配对；单个 `~` 删除线；实体；图片只留替代文字。
        assertEquals(listOf(LifiMarkdown.Run("https://example.com", url = "https://example.com")), r("https://example.com"))
        assertEquals(listOf(LifiMarkdown.Run("https://example.com", url = "https://example.com")), r("<https://example.com>"))
        assertEquals(listOf(LifiMarkdown.Run("a", url = "https://x.com/foo_(bar)")), r("[a](https://x.com/foo_(bar))"))
        assertEquals(listOf(LifiMarkdown.Run("a", url = "https://x.com")), r("[a](https://x.com \"title\")"))
        assertEquals(listOf(LifiMarkdown.Run("删除", strikethrough = true)), r("~删除~"))
        assertEquals(listOf(LifiMarkdown.Run("& <b> '")), r("&amp; &lt;b&gt; &#39;"))
        assertEquals(listOf(LifiMarkdown.Run("反斜杠换行\n下一行")), r("反斜杠换行\\\n下一行"))
        assertEquals(listOf(LifiMarkdown.Run("图")), r("![图](url)"))
        assertEquals(listOf(LifiMarkdown.Run("空")), r("[空]()"))
        // 全角空格、不换行空格也算标题后的空白。
        assertEquals(listOf(LifiMarkdown.Run("全角空格标题", bold = true)), r("#\u3000全角空格标题"))
        assertEquals(listOf(LifiMarkdown.Run("标题", bold = true)), r("#\u00A0标题"))
        assertEquals(listOf(LifiMarkdown.Run("_"), LifiMarkdown.Run("粗__与_斜", italic = true)), r("__粗__与_斜_"))
    }

    @Test
    fun deliberateDifferences() {
        // 罕见的命名实体原样显示（Mac 认全部 HTML5 实体）。
        assertEquals("&HilbertSpace; ©", LifiMarkdown.plain("&HilbertSpace; &copy;"))
        // 替代文字为空的图片不显示（Mac 显示 U+FFFC）。
        assertEquals("a  b", LifiMarkdown.plain("a ![](u) b"))
    }

    @Test
    fun onlyWebAndMailLinksAreClickable() {
        assertEquals("https://example.com/a%20b", LifiMarkdown.openableUrl("https://example.com/a b"))
        assertEquals("http://www.example.com/%E8%B7%AF%E5%BE%84", LifiMarkdown.openableUrl("http://www.example.com/路径"))
        assertEquals("https://xn--fsqu00a.com/x", LifiMarkdown.openableUrl("https://例子.com/x"))
        assertEquals("mailto:a@b.com", LifiMarkdown.openableUrl("mailto:a@b.com"))
        assertNull(LifiMarkdown.openableUrl("/relative"))
        assertNull(LifiMarkdown.openableUrl("#fragment"))
        assertNull(LifiMarkdown.openableUrl("file:///C:/Windows/System32"))
        assertNull(LifiMarkdown.openableUrl("javascript:alert(1)"))
        assertNull(LifiMarkdown.openableUrl("ms-settings:"))
        assertNull(LifiMarkdown.openableUrl("http://"))
        val text = LifiMarkdown.attributed("[站内](/a) [文件](file:///C:/x) https://example.com")
        assertEquals("站内 文件 https://example.com", text.text)
        assertEquals(1, text.getLinkAnnotations(0, text.length).size)
    }

    private val cases: List<Pair<String, String>> = listOf(
        "*斜 **粗** 斜*" to "\"斜 \"{I} \"粗\"{B,I} \" 斜\"{I}",
        "**注意：**后面" to "\"**注意：**后面\"",
        "**「重要」**的" to "\"**「重要」**的\"",
        "这是**重要**的" to "\"这是\" \"重要\"{B} \"的\"",
        "先做**A（报告）**，再做B" to "\"先做\" \"A（报告）\"{B} \"，再做B\"",
        "2**3 和 4**5" to "\"2\" \"3 和 4\"{B} \"5\"",
        "https://example.com" to "\"https://example.com\"{u=https://example.com}",
        "<https://example.com>" to "\"https://example.com\"{u=https://example.com}",
        "[a](https://x.com/foo_(bar))" to "\"a\"{u=https://x.com/foo_(bar)}",
        "[a](https://x.com \"title\")" to "\"a\"{u=https://x.com}",
        "~删除~" to "\"删除\"{S}",
        "~~删除~~" to "\"删除\"{S}",
        "&amp; &lt;b&gt; &#39;" to "\"& <b> '\"",
        "反斜杠换行\\\n下一行" to "\"反斜杠换行\\n下一行\"",
        "![图](url)" to "\"图\"",
        "[空]()" to "\"空\"",
        "#\u3000全角空格标题" to "\"全角空格标题\"{B}",
        "# 标题" to "\"标题\"{B}",
        "#\t制表" to "\"制表\"{B}",
        "#\u00A0不换行空格" to "\"不换行空格\"{B}",
        "__粗__与_斜_" to "\"_\" \"粗__与_斜\"{I}",
        "_a __b__ c_" to "\"a \"{I} \"b\"{B,I} \" c\"{I}",
        "a\nb" to "\"a\\nb\"",
        "两个空格  \n换行" to "\"两个空格  \\n换行\"",
        "<b>粗</b>" to "\"<b>粗</b>\"",
        "`code`" to "\"code\"{C}",
        "snake_case_word" to "\"snake_case_word\"",
        "www.example.com/路径。" to "\"www.example.com/路径。\"{u=http://www.example.com/路径。}",
        "访问 https://example.com/a.b, 然后" to "\"访问 \" \"https://example.com/a.b\"{u=https://example.com/a.b} \", 然后\"",
        "邮件 a@b.com" to "\"邮件 \" \"a@b.com\"{u=mailto:a@b.com}",
        "***粗斜***" to "\"粗斜\"{B,I}",
        "**粗*斜***" to "\"粗\"{B} \"斜\"{B,I}",
        "a\n   b" to "\"a\\n   b\"",
        "  a" to "\"  a\"",
        "a  " to "\"a  \"",
        "a\n\nb" to "\"a\\n\\nb\"",
        "a\n\n\nb" to "\"a\\n\\n\\nb\"",
        "a\tb" to "\"a\\tb\"",
        "`a\nb`" to "\"a b\"{C}",
        "*a\nb*" to "\"a\\nb\"{I}",
        "[a\nb](u)" to "\"a\\nb\"{u=u}",
        "**a\n\nb**" to "\"a\\n\\nb\"{B}",
        "    code" to "\"    code\"",
        "> 引用" to "\"> 引用\"",
        "1. 列表" to "\"1. 列表\"",
        "---" to "\"---\"",
        "```\ncode\n```" to "\"code\"{C}",
        "| a | b |" to "\"| a | b |\"",
        "**¥100**元" to "\"¥100\"{B} \"元\"",
        "**©**x" to "\"©\"{B} \"x\"",
        "**→**a" to "\"→\"{B} \"a\"",
        "a**→**" to "\"a\" \"→\"{B}",
        "**😀**x" to "\"😀\"{B} \"x\"",
        "x**😀**" to "\"x\" \"😀\"{B}",
        "**中**文" to "\"中\"{B} \"文\"",
        "**「a」**" to "\"「a」\"{B}",
        "「**a**」" to "\"「\" \"a\"{B} \"」\"",
        "xw@qq.com" to "\"xw@qq.com\"{u=mailto:xw@qq.com}",
        "Mr. wang@a.com" to "\"Mr. \" \"wang@a.com\"{u=mailto:wang@a.com}",
        "a@b.c" to "\"a@b.c\"{u=mailto:a@b.c}",
        "a.b@c.d." to "\"a.b@c.d\"{u=mailto:a.b@c.d} \".\"",
        "http://a" to "\"http://a\"{u=http://a}",
        "https://x.com/a_b_c" to "\"https://x.com/a_b_c\"{u=https://x.com/a_b_c}",
        "https://x.com/(a)" to "\"https://x.com/(a)\"{u=https://x.com/(a)}",
        "(https://x.com/a)" to "\"(\" \"https://x.com/a\"{u=https://x.com/a} \")\"",
        "https://x.com/a)." to "\"https://x.com/a\"{u=https://x.com/a} \").\"",
        "https://x.com?q=1&amp;" to "\"https://x.com?q=1\"{u=https://x.com?q=1} \"&\"",
        "https://x.com/a&amp;b" to "\"https://x.com/a&amp;b\"{u=https://x.com/a&amp;b}",
        "ftp://x.com" to "\"ftp://x.com\"{u=ftp://x.com}",
        "mailto:a@b.com" to "\"mailto:a@b.com\"{u=mailto:a@b.com}",
        "<mailto:a@b.com>" to "\"mailto:a@b.com\"{u=mailto:a@b.com}",
        "<a@b.com>" to "\"a@b.com\"{u=mailto:a@b.com}",
        "<https://x.com/a b>" to "\"<\" \"https://x.com/a\"{u=https://x.com/a} \" b>\"",
        "<foo:bar>" to "\"foo:bar\"{u=foo:bar}",
        "<a1+.-:x>" to "\"a1+.-:x\"{u=a1+.-:x}",
        "xhttps://x.com" to "\"xhttps://x.com\"",
        "访问https://x.com" to "\"访问\" \"https://x.com\"{u=https://x.com}",
        "：www.x.com" to "\"：www.x.com\"",
        " www.x.com" to "\" \" \"www.x.com\"{u=http://www.x.com}",
        "(www.x.com)" to "\"(\" \"www.x.com\"{u=http://www.x.com} \")\"",
        "*www.x.com*" to "\"www.x.com\"{I;u=http://www.x.com}",
        "www.x_y.com" to "\"www.x_y.com\"",
        "www.x.com/a_b" to "\"www.x.com/a_b\"{u=http://www.x.com/a_b}",
        "*foo bar*" to "\"foo bar\"{I}",
        "a * foo bar*" to "\"a * foo bar*\"",
        "foo*bar*" to "\"foo\" \"bar\"{I}",
        "5*6*78" to "\"5\" \"6\"{I} \"78\"",
        "_foo bar_" to "\"foo bar\"{I}",
        "foo_bar_" to "\"foo_bar_\"",
        "5_6_78" to "\"5_6_78\"",
        "foo-_(bar)_" to "\"foo-\" \"(bar)\"{I}",
        "*(*foo*)*" to "\"(foo\"{I} \")\"",
        "_foo_bar_baz_" to "\"foo_bar_baz\"{I}",
        "**foo bar**" to "\"foo bar\"{B}",
        "foo**bar**" to "\"foo\" \"bar\"{B}",
        "__foo bar__" to "\"foo bar\"{B}",
        "foo__bar__" to "\"foo__bar__\"",
        "__foo, __bar__, baz__" to "\"foo, bar\"{B} \", baz\"",
        "*(**foo**)*" to "\"(\"{I} \"foo\"{B,I} \")\"{I}",
        "**foo \"*bar*\" foo**" to "\"foo \\\"\"{B} \"bar\"{B,I} \"\\\" foo\"{B}",
        "*foo [bar](/url)*" to "\"foo \"{I} \"bar\"{I;u=/url}",
        "_foo __bar__ baz_" to "\"foo \"{I} \"bar\"{B,I} \" baz\"{I}",
        "_foo _bar_ baz_" to "\"foo bar\"{I} \" baz\"",
        "*foo *bar**" to "\"foo bar\"{I}",
        "*foo **bar** baz*" to "\"foo \"{I} \"bar\"{B,I} \" baz\"{I}",
        "*foo**bar**baz*" to "\"foo\"{I} \"bar\"{B,I} \"baz\"{I}",
        "*foo**bar*" to "\"foo**bar\"{I}",
        "***foo** bar*" to "\"foo\"{B,I} \" bar\"{I}",
        "*foo **bar***" to "\"foo \"{I} \"bar\"{B,I}",
        "foo***bar***baz" to "\"foo\" \"bar\"{B,I} \"baz\"",
        "foo******bar*********baz" to "\"foo\" \"bar\"{B} \"***baz\"",
        "*foo **bar *baz* bim** bop*" to "\"foo \"{I} \"bar baz\"{B,I} \" bim\"{B} \" bop\"",
        "**foo *bar **baz**\nbim* bop**" to "\"foo \"{B} \"bar baz\"{B,I} \"\\nbim\"{I} \" bop\"",
        "**foo*" to "\"*\" \"foo\"{I}",
        "*foo**" to "\"foo\"{I} \"*\"",
        "***foo**" to "\"*\" \"foo\"{B}",
        "__foo_" to "\"_\" \"foo\"{I}",
        "*foo _bar* baz_" to "\"foo _bar\"{I} \" baz_\"",
        "**foo **bar baz**" to "\"**foo \" \"bar baz\"{B}",
        "*[bar*](/url)" to "\"*\" \"bar*\"{u=/url}",
        "*a `*`*" to "\"a \"{I} \"*\"{I,C}",
        "**a<http://foo.bar/?q=**>" to "\"**a\" \"http://foo.bar/?q=**\"{u=http://foo.bar/?q=**}",
        "[link](/uri \"title\")" to "\"link\"{u=/uri}",
        "[link]()" to "\"link\"",
        "[link](</my uri>)" to "\"link\"{u=/my uri}",
        "[a](<b)c>)" to "\"a\"{u=b)c}",
        "[link](foo(and(bar)))" to "\"link\"{u=foo(and(bar))}",
        "[link](/url \"title \"and\" title\")" to "\"[link](/url \\\"title \\\"and\\\" title\\\")\"",
        "[link](   /uri\n  \"title\"  )" to "\"link\"{u=/uri}",
        "[link] (/uri)" to "\"[link] (/uri)\"",
        "[link [bar](/uri)" to "\"[link \" \"bar\"{u=/uri}",
        "[link *foo **bar** `#`*](/uri)" to "\"link foo bar #\"{u=/uri}",
        "[foo [bar](/uri)](/uri)" to "\"[foo \" \"bar\"{u=/uri} \"](/uri)\"",
        "[foo *bar](baz*)" to "\"foo *bar\"{u=baz*}",
        "[foo`](/uri)`" to "\"[foo\" \"](/uri)\"{C}",
        "![foo *bar*](/url)" to "\"foo bar\"",
        "[![moon](moon.jpg)](/uri)" to "\"moon\"{u=/uri}",
        "[注意 https://x.com" to "\"[注意 https://x.com\"",
        "<http://foo.bar.baz>" to "\"http://foo.bar.baz\"{u=http://foo.bar.baz}",
        "<MAILTO:FOO@BAR.BAZ>" to "\"MAILTO:FOO@BAR.BAZ\"{u=MAILTO:FOO@BAR.BAZ}",
        "<http://foo.bar/baz bim>" to "\"<\" \"http://foo.bar/baz\"{u=http://foo.bar/baz} \" bim>\"",
        "<foo@bar.example.com>" to "\"foo@bar.example.com\"{u=mailto:foo@bar.example.com}",
        "<foo\\+@bar.example.com>" to "\"<\" \"foo+@bar.example.com\"{u=mailto:foo+@bar.example.com} \">\"",
        "<m:abc>" to "\"<m:abc>\"",
        "www.commonmark.org" to "\"www.commonmark.org\"{u=http://www.commonmark.org}",
        "Visit www.commonmark.org." to "\"Visit \" \"www.commonmark.org\"{u=http://www.commonmark.org} \".\"",
        "www.google.com/search?q=Markup+(business)))" to "\"www.google.com/search?q=Markup+(business)\"{u=http://www.google.com/search?q=Markup+(business)} \"))\"",
        "(www.google.com/search?q=Markup+(business)" to "\"(\" \"www.google.com/search?q=Markup+(business)\"{u=http://www.google.com/search?q=Markup+(business)}",
        "www.google.com/search?q=commonmark&hl;" to "\"www.google.com/search?q=commonmark\"{u=http://www.google.com/search?q=commonmark} \"&hl;\"",
        "www.commonmark.org/he<lp" to "\"www.commonmark.org/he\"{u=http://www.commonmark.org/he} \"<lp\"",
        "hello@mail+xyz.example isn't valid, but hello+xyz@mail.example is." to "\"hello@mail+xyz.example isn't valid, but \" \"hello+xyz@mail.example\"{u=mailto:hello+xyz@mail.example} \" is.\"",
        "a.b-c_d@a.b." to "\"a.b-c_d@a.b\"{u=mailto:a.b-c_d@a.b} \".\"",
        "a.b-c_d@a.b_" to "\"a.b-c_d@a.b_\"",
        "https://x.com/路径" to "\"https://x.com/路径\"{u=https://x.com/路径}",
        "看这里：https://x.com/a。然后" to "\"看这里：\" \"https://x.com/a。然后\"{u=https://x.com/a。然后}",
        "链接（https://x.com/a）后" to "\"链接（\" \"https://x.com/a）后\"{u=https://x.com/a）后}",
        "https://x.com/a，下一句" to "\"https://x.com/a，下一句\"{u=https://x.com/a，下一句}",
        "&#35; &#1234; &#992; &#0;" to "\"# Ӓ Ϡ �\"",
        "&#X22; &#XD06; &#xcab;" to "\"\\\" ആ ಫ\"",
        "&nbsp &x; &#; &#x; &#87654321; &#abcdef0; &ThisIsNotDefined; &hi?;" to "\"&nbsp &x; &#; &#x; � &#abcdef0; &ThisIsNotDefined; &hi?;\"",
        "\\*not emphasized*" to "\"*not emphasized*\"",
        "\\\\*emphasis*" to "\"\\\\\" \"emphasis\"{I}",
        "foo\\\nbar" to "\"foo\\nbar\"",
        "`hi`lo`" to "\"hi\"{C} \"lo`\"",
        "` `` `" to "\"``\"{C}",
        "`  ``  `" to "\" `` \"{C}",
        "` `\n`  `" to "\" \"{C} \"\\n\" \"  \"{C}",
        "``\nfoo\nbar  \nbaz\n``" to "\"foo bar   baz\"{C}",
        "`foo\\`bar`" to "\"foo\\\\\"{C} \"bar`\"",
        "~~Hi~~ Hello, ~there~ world!" to "\"Hi\"{S} \" Hello, \" \"there\"{S} \" world!\"",
        "This ~~has a\n\nnew paragraph~~." to "\"This \" \"has a\\n\\nnew paragraph\"{S} \".\"",
        "This will ~~~not~~~ strike." to "\"This will ~~~not~~~ strike.\"",
        "~a~~" to "\"~a~~\"",
        "a~b~c" to "\"a\" \"b\"{S} \"c\"",
        "**~a~**" to "\"a\"{B,S}",
        "~删除~文字" to "\"删除\"{S} \"文字\"",
        "文字~删除~" to "\"文字\" \"删除\"{S}",
        "~~删除~~，后面" to "\"删除\"{S} \"，后面\"",
        "价格~~100~~80元" to "\"价格\" \"100\"{S} \"80元\"",
        "约~5~分钟" to "\"约\" \"5\"{S} \"分钟\"",
        "<a><bab><c2c>" to "\"<a><bab><c2c>\"",
        "<33> <__>" to "\"<33> <__>\"",
        "foo <!-- this is a\ncomment - with hyphen -->" to "\"foo <!-- this is a\\ncomment - with hyphen -->\"",
        "foo <?php echo \$a; ?>" to "\"foo <?php echo \$a; ?>\"",
        "<a href=\"\\\"\">" to "\"<a href=\\\"\\\"\\\">\"",
        "<br>换行" to "\"<br>换行\"",
        "<b>*粗*</b>" to "\"<b>\" \"粗\"{I} \"</b>\"",
        "<span style=\"x_y_z\">a_b_c</span>" to "\"<span style=\\\"x_y_z\\\">a_b_c</span>\"",
        "**今天**要做：\n1. **写报告**（截止 18:00）\n2. *复习* 英语" to "\"今天\"{B} \"要做：\\n1. \" \"写报告\"{B} \"（截止 18:00）\\n2. \" \"复习\"{I} \" 英语\"",
        "- **任务A**：完成\n- ~~任务B~~ 已取消" to "\"• \" \"任务A\"{B} \"：完成\\n• \" \"任务B\"{S} \" 已取消\"",
        "## 安排\n先做**高优先级**的事。" to "\"安排\"{B} \"\\n先做\" \"高优先级\"{B} \"的事。\"",
        "**注意**：请在*明天*之前完成" to "\"注意\"{B} \"：请在\" \"明天\"{I} \"之前完成\"",
        "建议：**先**处理「紧急」任务，**再**处理其他。" to "\"建议：\" \"先\"{B} \"处理「紧急」任务，\" \"再\"{B} \"处理其他。\"",
        "「**重要**」" to "\"「\" \"重要\"{B} \"」\"",
        "（**重要**）" to "\"（\" \"重要\"{B} \"）\"",
        "**（重要）**" to "\"（重要）\"{B}",
        "**重要：**" to "\"重要：\"{B}",
        "**重要**：" to "\"重要\"{B} \"：\"",
        "他说“**好**”" to "\"他说“\" \"好\"{B} \"”\"",
        "**“好”**他说" to "\"**“好”**他说\"",
        "*注意*：" to "\"注意\"{I} \"：\"",
        "_注意_：" to "\"注意\"{I} \"：\"",
        "**A**、**B**和**C**" to "\"A\"{B} \"、\" \"B\"{B} \"和\" \"C\"{B}",
        "第**1**步" to "\"第\" \"1\"{B} \"步\"",
        "**1.** 第一步" to "\"1.\"{B} \" 第一步\"",
        "*斜体*和**粗体**和***粗斜***" to "\"斜体\"{I} \"和\" \"粗体\"{B} \"和\" \"粗斜\"{B,I}",
        "`npm install`然后**重启**" to "\"npm install\"{C} \"然后\" \"重启\"{B}",
        "看[文档](https://x.com/doc)。" to "\"看\" \"文档\"{u=https://x.com/doc} \"。\"",
        "[文档](https://x.com/doc \"标题\")" to "\"文档\"{u=https://x.com/doc}",
        "[文档](<https://x.com/a b>)" to "\"文档\"{u=https://x.com/a b}",
        "# 标题 #" to "\"标题 #\"{B}",
        "#标题" to "\"#标题\"",
        "####### 七级" to "\"####### 七级\"",
        "  # 缩进标题" to "\"  \" \"缩进标题\"{B}",
        "   - 缩进列表" to "\"   • 缩进列表\"",
        "-不是列表" to "\"-不是列表\"",
        "* 列表 *斜*" to "\"• 列表 \" \"斜\"{I}",
        "+ 加号" to "\"• 加号\"",
        "# **粗**标题" to "\"粗标题\"{B}",
        "## 标题  " to "\"标题\"{B}",
        "#\u3000" to "",
        "#\u3000\u3000标题\u3000" to "\"标题\"{B}",
        "#\u00A0标题" to "\"标题\"{B}",
        "#\u2003标题" to "\"标题\"{B}",
        "#\u000B标题" to "\"标题\"{B}",
        "#\u0085标题" to "\"标题\"{B}",
        "#\u200B标题" to "\"#\u200B标题\"",
        "😀*强调*😀" to "\"😀\" \"强调\"{I} \"😀\"",
        "**😀**中" to "\"😀\"{B} \"中\"",
        "中*文*字" to "\"中\" \"文\"{I} \"字\"",
        "中**文**字" to "\"中\" \"文\"{B} \"字\"",
        "中_文_字" to "\"中_文_字\"",
        "中__文__字" to "\"中__文__字\"",
        "a_文_b" to "\"a_文_b\"",
        "*a [b *c* d](u) e*" to "\"a \"{I} \"b c d\"{I;u=u} \" e\"{I}",
        "**a [b](u) c**" to "\"a \"{B} \"b\"{B;u=u} \" c\"{B}",
        "*a ![b *c*](u) d*" to "\"a b c d\"{I}",
        "[`code`](u)" to "\"code\"{u=u}",
        "[a<br>b](u)" to "\"a<br>b\"{u=u}",
        "[a\\\nb](u)" to "\"ab\"{u=u}",
        "[*a*]()" to "\"a\"",
        "[*a*](<>)" to "\"a\"",
        "~~a ~b~ c~~" to "\"a b\"{S} \" c\"",
        "*a ![](u) b*" to "\"a  b\"{I}",
        "[![](i)](u)" to "",
        "[a ![b](i) c](u)" to "\"a b c\"{u=u}",
        "[a&amp;b](u)" to "\"a&b\"{u=u}",
        "[www.x.com](u)" to "\"www.x.com\"{u=u}",
        "[a@b.com](u)" to "\"a@b.com\"{u=u}",
        "![a@b.com](u)" to "\"a@b.com\"",
        "*a@b.com*" to "\"a@b.com\"{I;u=mailto:a@b.com}",
        "`a@b.com`" to "\"a@b.com\"{C}",
        "x <a@b.com> y" to "\"x \" \"a@b.com\"{u=mailto:a@b.com} \" y\"",
        "a@b.com." to "\"a@b.com\"{u=mailto:a@b.com} \".\"",
        "a@b.com_" to "\"a@b.com_\"",
        "(a@b.com)" to "\"(\" \"a@b.com\"{u=mailto:a@b.com} \")\"",
        "mailto:a@b.com." to "\"mailto:a@b.com\"{u=mailto:a@b.com} \".\"",
        "xmpp:a@b.com/res" to "\"xmpp:a@b.com/res\"{u=xmpp:a@b.com/res}",
        "我的邮箱是a@b.com。" to "\"我的邮箱是\" \"a@b.com\"{u=mailto:a@b.com} \"。\"",
        "a\rb" to "\"a\\nb\"",
        "`a\r\nb`" to "\"a b\"{C}",
        "*a\r\nb*" to "\"a\\nb\"{I}",
        "a\\\r\nb" to "\"a\\nb\"",
        "**a**\r\n**b**" to "\"a\"{B} \"\\n\" \"b\"{B}",
        "https://x.com/a\nb" to "\"https://x.com/a\"{u=https://x.com/a} \"\\nb\"",
        "https://x.com/a\tb" to "\"https://x.com/a\"{u=https://x.com/a} \"\\tb\"",
        "https://x.com/a&amp;" to "\"https://x.com/a\"{u=https://x.com/a} \"&\"",
        "https://x.com/&lt;" to "\"https://x.com/\"{u=https://x.com/} \"<\"",
        "https://x.com/a)" to "\"https://x.com/a\"{u=https://x.com/a} \")\"",
        "https://x.com/(a))" to "\"https://x.com/(a)\"{u=https://x.com/(a)} \")\"",
        "https://x.com/a;" to "\"https://x.com/a\"{u=https://x.com/a} \";\"",
        "https://x.com/a&b;" to "\"https://x.com/a\"{u=https://x.com/a} \"&b;\"",
        "https://x.com/a.,:;" to "\"https://x.com/a\"{u=https://x.com/a} \".,:;\"",
        "www.x.com/a?" to "\"www.x.com/a\"{u=http://www.x.com/a} \"?\"",
        "www.x.com/a!" to "\"www.x.com/a\"{u=http://www.x.com/a} \"!\"",
        "https://x.com/a~" to "\"https://x.com/a\"{u=https://x.com/a} \"~\"",
        "https://x.com/a_" to "\"https://x.com/a\"{u=https://x.com/a} \"_\"",
        "x:https://x.com" to "\"x:\" \"https://x.com\"{u=https://x.com}",
        "1https://x.com" to "\"1\" \"https://x.com\"{u=https://x.com}",
        "_https://x.com" to "\"_\" \"https://x.com\"{u=https://x.com}",
        "看 www.x.com 吧" to "\"看 \" \"www.x.com\"{u=http://www.x.com} \" 吧\"",
        "看www.x.com吧" to "\"看www.x.com吧\"",
        "(https://x.com)" to "\"(\" \"https://x.com\"{u=https://x.com} \")\"",
        "*https://x.com*" to "\"https://x.com\"{I;u=https://x.com}",
        "https://x.com/**a**" to "\"https://x.com/**a\"{u=https://x.com/**a} \"**\"",
        "https://x.com/*a*" to "\"https://x.com/*a\"{u=https://x.com/*a} \"*\"",
        "https://x.com/a<b" to "\"https://x.com/a\"{u=https://x.com/a} \"<b\"",
        "[a](https://x.com/a b)" to "\"[a](\" \"https://x.com/a\"{u=https://x.com/a} \" b)\"",
        "[a]( https://x.com )" to "\"a\"{u=https://x.com}",
        "[a](https://x.com 'b')" to "\"a\"{u=https://x.com}",
        "[a](https://x.com \"b\"c)" to "\"[a](\" \"https://x.com\"{u=https://x.com} \" \\\"b\\\"c)\"",
        "[a](<https://x.com>)" to "\"a\"{u=https://x.com}",
        "[a](<https://x.com> \"t\")" to "\"a\"{u=https://x.com}",
        "[a](https://x.com\\))" to "\"a\"{u=https://x.com)}",
        "[a](https://x.com?a=(b)" to "\"[a](\" \"https://x.com?a=(b)\"{u=https://x.com?a=(b)}",
        "[a]\n(https://x.com)" to "\"[a]\\n(\" \"https://x.com\"{u=https://x.com} \")\"",
        "[a](\nhttps://x.com\n)" to "\"a\"{u=https://x.com}",
        "[a](https://x.com\n\"t\")" to "\"a\"{u=https://x.com}",
        "[[a]](u)" to "\"[a]\"{u=u}",
        "[a](u)[b](v)" to "\"a\"{u=u} \"b\"{u=v}",
        "[a](u)(v)" to "\"a\"{u=u} \"(v)\"",
        "a [b] c" to "\"a [b] c\"",
        "[a][b]" to "\"[a][b]\"",
        "[a]: u" to "\"[a]: u\"",
        "[^1]" to "\"[^1]\"",
        "!" to "\"!\"",
        "a!" to "\"a!\"",
        "![" to "\"![\"",
        "![a]" to "\"![a]\"",
        "![a](" to "\"![a](\"",
        "![a](u" to "\"![a](u\"",
        "]" to "\"]\"",
        "a]b" to "\"a]b\"",
        "[a" to "\"[a\"",
        "\\[a](u)" to "\"[a](u)\"",
        "[a\\](u)" to "\"[a](u)\"",
        "[a](u\\)" to "\"[a](u)\"",
        "&#x1F600; &#128512;" to "\"😀 😀\"",
        "&#xD800;" to "\"�\"",
        "&#x110000;" to "\"�\"",
        "&#1234567;" to "\"�\"",
        "&#12345678;" to "\"�\"",
        "&#123456789;" to "\"&#123456789;\"",
        "&#xFFFFFFFF;" to "\"�\"",
        "&amp" to "\"&amp\"",
        "&AMP;" to "\"&\"",
        "&Amp;" to "\"&Amp;\"",
        "&nbsp;x" to "\"\u00A0x\"",
        "&ensp;&emsp;&thinsp;" to "\" \u2003 \"",
        "&apos;" to "\"'\"",
        "&quot;" to "\"\\\"\"",
        "&lowast;" to "\"∗\"",
        "&ast;" to "\"*\"",
        "&num;" to "\"#\"",
        "&excl;" to "\"!\"",
        "&sol;" to "\"/\"",
    )
}

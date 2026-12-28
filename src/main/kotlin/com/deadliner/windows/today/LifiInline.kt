// Ported from cmark-gfm. Copyright (c) 2014 John MacFarlane and contributors, BSD-2-Clause and MIT;
// the full notices are in packaging/resources/common/licenses/cmark-gfm.txt.
package com.deadliner.windows.today

/**
 * [LifiMarkdown] 的行内解析：移植 Mac `AttributedString(markdown:, .inlineOnlyPreservingWhitespace)` 用的 cmark-gfm
 * （`inlines.c`，加 GFM 的删除线、自动链接扩展），只保留 Lifi 回复用得到的部分。
 *
 * 与普通 CommonMark 渲染器的不同之处都按 Mac 实测（2026-12-09，本机 Swift 6.4 跑 Mac 原代码）：
 * - 整段文字当作一个段落，空白全部保留：行首缩进、行尾空格、空行都不去掉；`\r\n` / `\r` 换行输出为 `\n`；
 *   两个空格加换行**不是**硬换行，只有反斜杠加换行是（输出 `\n`，去掉反斜杠）。
 * - 「标点」只含 ASCII 标点和 Unicode P 类（cmark-gfm 0.29 的 `cmark_utf8proc_is_punctuation`），不含 S 类
 *   （`**©**x`、`a**→**` 是粗体）；「空白」是 Zs 类加 `\t \n \f \r`。
 * - 嵌套的同种强调按「进入时加上、退出时去掉」展开：`_a _b_ c_` 的 ` c` 不是斜体（AttributedString 的转换方式）。
 * - 链接、图片里的文字只取纯文字（里面的粗体、代码、硬换行都去掉），外层样式照旧；图片只显示替代文字。
 * - 自动链接：`<scheme:…>`、`<邮件地址>`，以及 GFM 的 `http://`、`https://`、`ftp://`、`www.` 和邮件地址
 *   （去掉结尾的标点、多出来的右括号；在未闭合的 `[` 之后不识别）。
 * - HTML 标签、注释等原样显示为文字（Mac 标为 inlineHTML，同样显示原文）。
 *
 * 有意不同：命名字符实体只认常用的一部分（[NAMED_ENTITIES]），其余原样显示；替代文字为空的图片不显示
 * （Mac 显示 U+FFFC 占位符）。
 */
internal class LifiInline private constructor(private val s: String) {
    private enum class Type { ROOT, TEXT, CODE, HTML, LINE_BREAK, EMPH, STRONG, STRIKE, LINK, IMAGE }

    /** cmark 的节点：子节点是双向链表，强调处理时整段搬进新节点。 */
    private class Node(val type: Type, var literal: String = "", val url: String = "") {
        var parent: Node? = null
        var prev: Node? = null
        var next: Node? = null
        var first: Node? = null
        var last: Node? = null

        fun append(child: Node) {
            child.unlink()
            child.parent = this
            child.prev = last
            last?.next = child
            last = child
            if (first == null) first = child
        }

        fun insertBefore(sibling: Node) {
            sibling.unlink()
            val p = parent ?: return
            sibling.parent = p
            sibling.prev = prev
            sibling.next = this
            prev?.next = sibling
            prev = sibling
            if (p.first === this) p.first = sibling
        }

        fun insertAfter(sibling: Node) {
            sibling.unlink()
            val p = parent ?: return
            sibling.parent = p
            sibling.next = next
            sibling.prev = this
            next?.prev = sibling
            next = sibling
            if (p.last === this) p.last = sibling
        }

        fun unlink() {
            val p = parent ?: return
            prev?.next = next
            next?.prev = prev
            if (p.first === this) p.first = next
            if (p.last === this) p.last = prev
            parent = null
            prev = null
            next = null
        }

        fun children(): List<Node> = generateSequence(first) { it.next }.toList()
    }

    /** 强调 / 删除线分隔符（cmark `delimiter`）。[length] 是整段原始长度，「三的倍数」规则用它。 */
    private class Delimiter(
        val char: Char,
        val canOpen: Boolean,
        val canClose: Boolean,
        val node: Node,
        val position: Int,
        val length: Int,
    ) {
        var prev: Delimiter? = null
        var next: Delimiter? = null
    }

    /** `[` / `![`（cmark `bracket`）。 */
    private class Bracket(val image: Boolean, val node: Node, val position: Int, val previous: Bracket?) {
        var active = true
    }

    private val root = Node(Type.ROOT)
    private var pos = 0
    private var lastDelim: Delimiter? = null
    private var lastBracket: Bracket? = null

    private fun parse(): List<LifiMarkdown.Run> {
        while (pos < s.length) parseInline()?.let(root::append)
        processEmphasis(0)
        linkEmails(root)
        return flatten()
    }

    // MARK: - 逐个字符（cmark `parse_inline`）

    private fun parseInline(): Node? = when (val c = s[pos]) {
        '\r', '\n' -> lineEnding()
        '`' -> backticks()
        '\\' -> backslash()
        '&' -> entity()
        '<' -> pointyBrace()
        '*', '_' -> delimiterRun(c)
        '~' -> tildeRun()
        '[' -> {
            pos += 1
            text("[").also { pushBracket(image = false, node = it) }
        }
        '!' -> if (pos + 1 < s.length && s[pos + 1] == '[') {
            pos += 2
            text("![").also { pushBracket(image = true, node = it) }
        } else {
            pos += 1
            text("!")
        }
        ']' -> closeBracket()
        ':' -> urlAutolink() ?: plainText()
        'w' -> wwwAutolink() ?: plainText()
        else -> plainText()
    }

    private fun text(literal: String) = Node(Type.TEXT, literal)

    /** 到下一个特殊字符为止的普通文字（cmark `subject_find_special_char`，含扩展登记的 `~ : w`）。 */
    private fun plainText(): Node {
        var end = pos + 1
        while (end < s.length && s[end] !in SPECIAL) end += 1
        return text(s.substring(pos, end)).also { pos = end }
    }

    /** 换行原样保留，统一成 `\n`（Mac 实测：`\r\n`、`\r` 都输出 `\n`）。 */
    private fun lineEnding(): Node {
        pos += if (s[pos] == '\r' && pos + 1 < s.length && s[pos + 1] == '\n') 2 else 1
        return text("\n")
    }

    private fun skipLineEnd(): Boolean {
        if (pos >= s.length) return false
        return when (s[pos]) {
            '\r' -> {
                pos += if (pos + 1 < s.length && s[pos + 1] == '\n') 2 else 1
                true
            }
            '\n' -> {
                pos += 1
                true
            }
            else -> false
        }
    }

    /** 反斜杠：ASCII 标点 → 该字符；换行 → 硬换行；其他 → 反斜杠本身（cmark `handle_backslash`）。 */
    private fun backslash(): Node {
        pos += 1
        if (pos < s.length && isAsciiPunct(s[pos])) {
            pos += 1
            return text(s[pos - 1].toString())
        }
        if (skipLineEnd()) return Node(Type.LINE_BREAK)
        return text("\\")
    }

    /** 行内代码：找长度相同的反引号串；内容里的换行变空格，两端各有空格且不全是空格时各去一个（cmark `handle_backticks`）。 */
    private fun backticks(): Node {
        val n = runLength(pos, '`')
        val start = pos + n
        var j = start
        while (j < s.length) {
            if (s[j] == '`') {
                val m = runLength(j, '`')
                if (m == n) {
                    pos = j + n
                    return Node(Type.CODE, normalizeCode(s.substring(start, j)))
                }
                j += m
            } else {
                j += 1
            }
        }
        pos = start
        return text("`".repeat(n))
    }

    private fun normalizeCode(raw: String): String {
        val code = raw.replace("\r\n", " ").replace('\r', ' ').replace('\n', ' ')
        return if (code.any { it != ' ' } && code.first() == ' ' && code.last() == ' ') code.substring(1, code.length - 1) else code
    }

    /** `&名称;`、`&#十进制;`、`&#x十六进制;`（cmark `houdini_unescape_ent`）；认不出时 `&` 原样。 */
    private fun entity(): Node {
        pos += 1
        val (decoded, length) = decodeEntity(s, pos) ?: return text("&")
        pos += length
        return text(decoded)
    }

    /** `<` 开头：网址自动链接、邮件自动链接、HTML 标签，都不是就是 `<` 本身（cmark `handle_pointy_brace`）。 */
    private fun pointyBrace(): Node {
        pos += 1
        AUTOLINK_URI.lookingAt(pos)?.let { end ->
            val contents = s.substring(pos, end - 1)
            pos = end
            return link(cleanAutolink(contents), unescapeEntities(contents))
        }
        AUTOLINK_EMAIL.lookingAt(pos)?.let { end ->
            val contents = s.substring(pos, end - 1)
            pos = end
            return link("mailto:" + cleanAutolink(contents), unescapeEntities(contents))
        }
        HTML_TAG.lookingAt(pos)?.let { end ->
            val html = s.substring(pos - 1, end)
            pos = end
            return Node(Type.HTML, html)
        }
        return text("<")
    }

    private fun Regex.lookingAt(at: Int): Int? {
        val m = toPattern().matcher(s).region(at, s.length)
        return if (m.lookingAt()) m.end() else null
    }

    private fun link(url: String, label: String) = Node(Type.LINK, url = url).also { it.append(text(label)) }

    // MARK: - 强调与删除线（cmark `scan_delims` / `handle_delim`、GFM `strikethrough.c`）

    private class Flanking(val left: Boolean, val right: Boolean, val punctBefore: Boolean, val punctAfter: Boolean)

    /** 左右侧翼：前后字符取原文（开头、结尾当作换行）。 */
    private fun flanking(start: Int, end: Int): Flanking {
        val before = if (start == 0) '\n'.code else s.codePointBefore(start)
        val after = if (end >= s.length) '\n'.code else s.codePointAt(end)
        val spaceBefore = isSpace(before)
        val spaceAfter = isSpace(after)
        val punctBefore = isPunct(before)
        val punctAfter = isPunct(after)
        return Flanking(
            left = !spaceAfter && (!punctAfter || spaceBefore || punctBefore),
            right = !spaceBefore && (!punctBefore || spaceAfter || punctAfter),
            punctBefore = punctBefore,
            punctAfter = punctAfter,
        )
    }

    private fun delimiterRun(c: Char): Node {
        val start = pos
        val n = runLength(pos, c)
        pos += n
        val f = flanking(start, pos)
        // `_` 在词中间不能起止（规则 2、4、6、8）。
        val canOpen = if (c == '_') f.left && (!f.right || f.punctBefore) else f.left
        val canClose = if (c == '_') f.right && (!f.left || f.punctAfter) else f.right
        val node = text(c.toString().repeat(n))
        if (canOpen || canClose) pushDelimiter(c, canOpen, canClose, node, n)
        return node
    }

    /** GFM 删除线：`~` 或 `~~`（Mac 默认也认单个 `~`），起止长度必须相同。 */
    private fun tildeRun(): Node {
        val start = pos
        val n = runLength(pos, '~')
        pos += n
        val f = flanking(start, pos)
        val node = text("~".repeat(n))
        if ((f.left || f.right) && (n == 1 || n == 2)) pushDelimiter('~', f.left, f.right, node, n)
        return node
    }

    private fun pushDelimiter(c: Char, canOpen: Boolean, canClose: Boolean, node: Node, length: Int) {
        val d = Delimiter(c, canOpen, canClose, node, pos, length)
        d.prev = lastDelim
        lastDelim?.next = d
        lastDelim = d
    }

    private fun removeDelimiter(d: Delimiter) {
        d.next?.prev = d.prev
        d.prev?.next = d.next
        if (lastDelim === d) lastDelim = d.prev
        d.prev = null
        d.next = null
    }

    /** cmark-gfm `process_emphasis`：从左到右找结尾分隔符，向左找能配对的开头分隔符。[stackBottom] 之前的不动。 */
    private fun processEmphasis(stackBottom: Int) {
        val openersBottom = HashMap<Pair<Int, Char>, Int>()
        var closer: Delimiter? = null
        var candidate = lastDelim
        while (candidate != null && candidate.position >= stackBottom) {
            closer = candidate
            candidate = candidate.prev
        }
        while (closer != null) {
            if (!closer.canClose) {
                closer = closer.next
                continue
            }
            val bottomKey = (closer.length % 3) to closer.char
            val bottom = maxOf(stackBottom, openersBottom[bottomKey] ?: stackBottom)
            var opener = closer.prev
            var found = false
            while (opener != null && opener.position >= bottom) {
                if (opener.canOpen && opener.char == closer.char) {
                    // 能起也能止的一方参与时，两段长度之和不能是 3 的倍数（除非都是 3 的倍数）。
                    if (!(closer.canOpen || opener.canClose) || closer.length % 3 == 0 || (opener.length + closer.length) % 3 != 0) {
                        found = true
                        break
                    }
                }
                opener = opener.prev
            }
            val oldCloser: Delimiter = closer
            closer = when {
                !found -> closer.next
                closer.char == '~' -> insertStrikethrough(opener!!, closer)
                else -> insertEmphasis(opener!!, closer)
            }
            if (!found) {
                openersBottom[bottomKey] = oldCloser.position
                if (!oldCloser.canOpen) removeDelimiter(oldCloser)
            }
        }
        while (lastDelim != null && lastDelim!!.position >= stackBottom) removeDelimiter(lastDelim!!)
    }

    /** cmark `S_insert_emph`：两边都至少两个时用两个（粗体），否则一个（斜体）；用完的分隔符去掉。 */
    private fun insertEmphasis(opener: Delimiter, closer: Delimiter): Delimiter? {
        val openerNode = opener.node
        val closerNode = closer.node
        val use = if (openerNode.literal.length >= 2 && closerNode.literal.length >= 2) 2 else 1
        openerNode.literal = openerNode.literal.dropLast(use)
        closerNode.literal = closerNode.literal.dropLast(use)
        var d = closer.prev
        while (d != null && d !== opener) {
            val p = d.prev
            removeDelimiter(d)
            d = p
        }
        val emph = Node(if (use == 1) Type.EMPH else Type.STRONG)
        var tmp = openerNode.next
        while (tmp != null && tmp !== closerNode) {
            val nx = tmp.next
            emph.append(tmp)
            tmp = nx
        }
        openerNode.insertAfter(emph)
        if (openerNode.literal.isEmpty()) {
            openerNode.unlink()
            removeDelimiter(opener)
        }
        if (closerNode.literal.isEmpty()) {
            closerNode.unlink()
            val nx = closer.next
            removeDelimiter(closer)
            return nx
        }
        return closer
    }

    /** GFM `strikethrough.c` 的 `insert`：长度相同才成为删除线；不管成不成，中间的分隔符都去掉。 */
    private fun insertStrikethrough(opener: Delimiter, closer: Delimiter): Delimiter? {
        val result = closer.next
        if (opener.node.literal.length == closer.node.literal.length) {
            val strike = Node(Type.STRIKE)
            opener.node.insertBefore(strike)
            var tmp = opener.node.next
            while (tmp != null && tmp !== closer.node) {
                val nx = tmp.next
                strike.append(tmp)
                tmp = nx
            }
            opener.node.unlink()
            closer.node.unlink()
        }
        var d: Delimiter? = closer
        while (d != null && d !== opener) {
            val p = d.prev
            removeDelimiter(d)
            d = p
        }
        removeDelimiter(opener)
        return result
    }

    // MARK: - 链接与图片（cmark `handle_close_bracket`）

    private fun pushBracket(image: Boolean, node: Node) {
        lastBracket = Bracket(image, node, pos, lastBracket)
    }

    private fun closeBracket(): Node? {
        pos += 1
        val initial = pos
        val opener = lastBracket ?: return text("]")
        if (!opener.active) {
            lastBracket = opener.previous
            return text("]")
        }
        val destination = inlineDestination()
        if (destination == null) {
            // 没有引用定义（只解析行内），`[文字]` 原样。
            lastBracket = opener.previous
            pos = initial
            return text("]")
        }
        val inl = Node(if (opener.image) Type.IMAGE else Type.LINK, url = destination)
        opener.node.insertBefore(inl)
        var tmp = opener.node.next
        while (tmp != null) {
            val nx = tmp.next
            inl.append(tmp)
            tmp = nx
        }
        opener.node.unlink()
        processEmphasis(opener.position)
        lastBracket = opener.previous
        // 链接里不能再有链接：更早的 `[` 失效（图片不影响）。
        if (!opener.image) {
            var b = lastBracket
            while (b != null) {
                if (!b.image) {
                    if (!b.active) break
                    b.active = false
                }
                b = b.previous
            }
        }
        return null
    }

    /** `](目标 "标题")`：成功时移到 `)` 之后并返回整理过的目标（可能为空字符串），失败返回 null、位置不变。 */
    private fun inlineDestination(): String? {
        if (pos >= s.length || s[pos] != '(') return null
        val urlStart = skipSpaces(pos + 1)
        val (raw, urlEnd) = scanDestination(urlStart) ?: return null
        val titleStart = skipSpaces(urlEnd)
        val titleEnd = if (titleStart == urlEnd) titleStart else titleStart + scanTitle(titleStart)
        val end = skipSpaces(titleEnd)
        if (end >= s.length || s[end] != ')') return null
        pos = end + 1
        return cleanUrl(raw)
    }

    private fun skipSpaces(from: Int): Int {
        var i = from
        while (i < s.length && s[i] in " \t\u000B\u000C\r\n") i += 1
        return i
    }

    /** cmark `manual_scan_link_url`：`<…>` 形式，或括号配对、不含空白的形式（可以为空）。 */
    private fun scanDestination(from: Int): Pair<String, Int>? {
        var i = from
        if (i < s.length && s[i] == '<') {
            i += 1
            while (i < s.length) {
                when (s[i]) {
                    '>' -> return if (i + 1 >= s.length) null else s.substring(from + 1, i) to i + 1
                    '\\' -> i += 2
                    '\n', '<' -> return null
                    else -> i += 1
                }
            }
            return null
        }
        var depth = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\\' && i + 1 < s.length && isAsciiPunct(s[i + 1]) -> i += 2
                c == '(' -> {
                    depth += 1
                    i += 1
                    if (depth > 32) return null
                }
                c == ')' -> {
                    if (depth == 0) break
                    depth -= 1
                    i += 1
                }
                isAsciiSpace(c) -> {
                    if (i == from) return null
                    break
                }
                else -> i += 1
            }
        }
        if (i >= s.length || depth != 0) return null
        return s.substring(from, i) to i
    }

    /**
     * 标题 `"…"`、`'…'`、`(…)`：返回长度，不是标题为 0（标题本身不显示）。cmark 的 re2c 规则取最长匹配，
     * 所以前面紧挨反斜杠的引号既可以算内容也可以算结尾，取最远的那个。
     */
    private fun scanTitle(from: Int): Int {
        if (from >= s.length) return 0
        val close = when (s[from]) {
            '"' -> '"'
            '\'' -> '\''
            '(' -> ')'
            else -> return 0
        }
        var longest = 0
        var i = from + 1
        while (i < s.length) {
            val c = s[i]
            val escaped = i - 1 > from && s[i - 1] == '\\'
            when {
                c == close -> {
                    if (!escaped) return i + 1 - from
                    longest = i + 1 - from
                }
                c == '\u0000' || (close == ')' && c == '(' && !escaped) -> return longest
            }
            i += 1
        }
        return longest
    }

    // MARK: - GFM 自动链接（`autolink.c`）

    /** 未闭合的 `[` / `![` 之后不识别网址（`cmark_inline_parser_in_bracket`）。 */
    private val inBracket: Boolean get() = lastBracket != null

    /** `http://`、`https://`、`ftp://`：在 `:` 处触发，往回取紧挨着的字母作为协议。 */
    private fun urlAutolink(): Node? {
        if (inBracket) return null
        val size = s.length - pos
        if (size < 4 || s[pos + 1] != '/' || s[pos + 2] != '/') return null
        var rewind = 0
        while (rewind < pos && isAsciiAlpha(s[pos - rewind - 1])) rewind += 1
        val start = pos - rewind
        if (!isSafeUrl(start)) return null
        val domain = checkDomain(pos + 3, allowShort = true)
        if (domain == 0) return null
        var end = 3 + domain
        while (pos + end < s.length && !isAsciiSpace(s[pos + end]) && s[pos + end] != '<') end += 1
        end = trimAutolink(s, pos, end)
        if (end == 0) return null
        unput(rewind)
        val url = s.substring(start, pos + end)
        pos += end
        return link(url, url)
    }

    private fun isSafeUrl(start: Int): Boolean = SAFE_SCHEMES.any { scheme ->
        val after = start + scheme.length
        s.length > after && s.regionMatches(start, scheme, 0, scheme.length, ignoreCase = true) && isHostChar(s.codePointAt(after))
    }

    /** `www.`：前一个字符必须是空白或 `* _ ~ (`。 */
    private fun wwwAutolink(): Node? {
        if (inBracket) return null
        if (pos > 0 && s[pos - 1] !in "*_~(" && !isAsciiSpace(s[pos - 1])) return null
        if (!s.startsWith("www.", pos)) return null
        var end = checkDomain(pos, allowShort = false)
        if (end == 0) return null
        while (pos + end < s.length && !isAsciiSpace(s[pos + end]) && s[pos + end] != '<') end += 1
        end = trimAutolink(s, pos, end)
        if (end == 0) return null
        val label = s.substring(pos, pos + end)
        pos += end
        return link("http://$label", label)
    }

    /**
     * 域名检查（`check_domain`）：最后两段不能有下划线；`www.` 要求至少一个点。
     * cmark 按字节扫描，遇到非 ASCII 字符就停（之后仍会延伸到空白为止），这里在同一处停下。
     */
    private fun checkDomain(start: Int, allowShort: Boolean): Int {
        val size = s.length - start
        var i = 1
        var dots = 0
        var underscores1 = 0
        var underscores2 = 0
        while (i < size - 1) {
            if (s[start + i] == '\\' && i < size - 2) i += 1
            val c = s[start + i]
            if (c == '_') {
                underscores2 += 1
            } else if (c == '.') {
                underscores1 = underscores2
                underscores2 = 0
                dots += 1
            } else if (c.code >= 0x80) {
                if (isHostChar(s.codePointAt(start + i))) i += 1
                break
            } else if (!isHostChar(c.code) && c != '-') {
                break
            }
            i += 1
        }
        if (underscores1 > 0 || underscores2 > 0) return 0
        return if (allowShort || dots > 0) i else 0
    }

    /** 把已经当作文字的协议字母收回来（`cmark_node_unput`）。 */
    private fun unput(count: Int) {
        var n = count
        var node = root.last
        while (n > 0 && node != null && node.type == Type.TEXT) {
            val take = minOf(n, node.literal.length)
            node.literal = node.literal.dropLast(take)
            n -= take
            node = node.prev
        }
    }

    /** 邮件地址（`autolink.c` 的 `postprocess`）：在链接之外、相邻文字合并之后查找。 */
    private fun linkEmails(parent: Node) {
        var child = parent.first
        while (child != null) {
            if (child.type == Type.TEXT) {
                // 合并相邻文字（cmark_consolidate_text_nodes）。
                while (child.next?.type == Type.TEXT) {
                    val nx = child.next!!
                    child.literal += nx.literal
                    nx.unlink()
                }
                child = splitEmails(child).next
                continue
            }
            if (child.type != Type.LINK) linkEmails(child)
            child = child.next
        }
    }

    /** 在 [node] 的文字里找邮件地址并拆成「文字、链接、文字」；返回最后一段文字。 */
    private fun splitEmails(node: Node): Node {
        var current = node
        val data = node.literal
        var start = 0
        var offset = 0
        var remaining = data.length
        outer@ while (offset < remaining) {
            val at = data.indexOf('@', start + offset)
            if (at < 0 || at >= start + remaining) break
            var maxRewind = at - (start + offset)
            // 与 C 的 `goto found_at` 相同：重新找时这三个不重置。
            var autoMailto = true
            var isXmpp = false
            var dots = 0
            var rewind: Int
            var linkEnd: Int
            while (true) {
                rewind = 0
                while (rewind < maxRewind) {
                    val c = data[start + offset + maxRewind - rewind - 1]
                    if (isAsciiAlnum(c) || c in ".+-_") {
                        rewind += 1
                        continue
                    }
                    if (c == ':') {
                        val atIndex = start + offset + maxRewind
                        if (validProtocol("mailto:", data, atIndex, rewind, maxRewind)) {
                            autoMailto = false
                            rewind += 1
                            continue
                        }
                        if (validProtocol("xmpp:", data, atIndex, rewind, maxRewind)) {
                            autoMailto = false
                            isXmpp = true
                            rewind += 1
                            continue
                        }
                    }
                    break
                }
                if (rewind == 0) {
                    offset += maxRewind + 1
                    continue@outer
                }
                linkEnd = 1
                var again = false
                while (linkEnd < remaining - offset - maxRewind) {
                    val c = data[start + offset + maxRewind + linkEnd]
                    if (isAsciiAlnum(c)) {
                        linkEnd += 1
                        continue
                    }
                    if (c == '@') {
                        // 又一个 @：从这里重新找。
                        offset += maxRewind + 1
                        maxRewind = linkEnd - 1
                        again = true
                        break
                    } else if (c == '.' && linkEnd < remaining - offset - maxRewind - 1 &&
                        isAsciiAlnum(data[start + offset + maxRewind + linkEnd + 1])
                    ) {
                        dots += 1
                    } else if (c == '/' && isXmpp) {
                        linkEnd += 1
                        continue
                    } else if (c != '-' && c != '_') {
                        break
                    }
                    linkEnd += 1
                }
                if (!again) break
            }
            val last = data[start + offset + maxRewind + linkEnd - 1]
            if (linkEnd < 2 || dots == 0 || (!isAsciiAlpha(last) && last != '.')) {
                offset += maxRewind + linkEnd
                continue
            }
            linkEnd = trimAutolink(data, start + offset + maxRewind, linkEnd)
            if (linkEnd == 0) {
                offset += maxRewind + 1
                continue
            }
            val emailStart = start + offset + maxRewind - rewind
            val email = data.substring(emailStart, emailStart + linkEnd + rewind)
            val linkNode = link(if (autoMailto) "mailto:$email" else email, email)
            current.literal = data.substring(start, emailStart)
            current.insertAfter(linkNode)
            val post = text(data.substring(start + offset + maxRewind + linkEnd, start + remaining))
            linkNode.insertAfter(post)
            current = post
            val consumed = offset + maxRewind + linkEnd
            start += consumed
            remaining -= consumed
            offset = 0
        }
        return current
    }

    /** `validate_protocol`：`:` 前面正好是 [protocol]，且再往前不是字母数字。 */
    private fun validProtocol(protocol: String, data: String, at: Int, rewind: Int, maxRewind: Int): Boolean {
        val len = protocol.length
        if (len > maxRewind - rewind) return false
        val from = at - rewind - len
        if (!data.startsWith(protocol, from)) return false
        if (len == maxRewind - rewind) return true
        return !isAsciiAlnum(data[from - 1])
    }

    // MARK: - 展开成样式段（Mac AttributedString 的转换方式）

    private fun flatten(): List<LifiMarkdown.Run> {
        val out = mutableListOf<LifiMarkdown.Run>()
        var bold = false
        var italic = false
        var strike = false
        fun emit(text: String, code: Boolean = false, url: String? = null) {
            if (text.isEmpty()) return
            out += LifiMarkdown.Run(text, bold = bold, italic = italic, code = code, strikethrough = strike, url = url)
        }
        fun visit(node: Node) {
            when (node.type) {
                Type.ROOT -> node.children().forEach(::visit)
                Type.TEXT, Type.HTML -> emit(node.literal)
                Type.CODE -> emit(node.literal, code = true)
                Type.LINE_BREAK -> emit("\n")
                Type.EMPH -> {
                    italic = true
                    node.children().forEach(::visit)
                    italic = false
                }
                Type.STRONG -> {
                    bold = true
                    node.children().forEach(::visit)
                    bold = false
                }
                Type.STRIKE -> {
                    strike = true
                    node.children().forEach(::visit)
                    strike = false
                }
                Type.LINK -> emit(plainText(node), url = node.url.ifEmpty { null })
                Type.IMAGE -> emit(plainText(node))
            }
        }
        visit(root)
        return merge(out)
    }

    /** 链接、图片里只取文字：代码、HTML 取原文，硬换行去掉（Mac 实测 `[a\\\nb](u)` → `ab`）。 */
    private fun plainText(node: Node): String = buildString {
        fun walk(n: Node) {
            when (n.type) {
                Type.TEXT, Type.HTML, Type.CODE -> append(n.literal)
                Type.LINE_BREAK -> Unit
                else -> n.children().forEach(::walk)
            }
        }
        node.children().forEach(::walk)
    }

    private fun merge(runs: List<LifiMarkdown.Run>): List<LifiMarkdown.Run> {
        val merged = mutableListOf<LifiMarkdown.Run>()
        for (run in runs) {
            val last = merged.lastOrNull()
            if (last != null && last.copy(text = "") == run.copy(text = "")) {
                merged[merged.size - 1] = last.copy(text = last.text + run.text)
            } else {
                merged += run
            }
        }
        return merged
    }

    private fun runLength(i: Int, c: Char): Int {
        var j = i
        while (j < s.length && s[j] == c) j += 1
        return j - i
    }

    companion object {
        fun runs(text: String): List<LifiMarkdown.Run> = LifiInline(text).parse()

        private const val SPECIAL = "\r\n\\`&_*[]<!~:w"
        private val SAFE_SCHEMES = listOf("http://", "https://", "ftp://")

        private val AUTOLINK_URI = Regex("[A-Za-z][A-Za-z0-9.+-]{1,31}:[^\\x00-\\x20<>]*>")
        private val AUTOLINK_EMAIL = Regex(
            "[a-zA-Z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?(?:\\.[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)*>",
        )

        /** `<` 之后的 HTML：开始标签、结束标签、注释、处理指令、声明、CDATA（cmark `scan_html_tag`）。 */
        private val HTML_TAG: Regex = run {
            val sp = "[ \\t\\n\\r\\f\\u000B]"
            val attribute = "$sp+[A-Za-z_:][A-Za-z0-9_.:-]*(?:$sp*=$sp*(?:[^ \\t\\n\\r\\f\\u000B\"'=<>`\\u0000]+|'[^'\\u0000]*'|\"[^\"\\u0000]*\"))?"
            val open = "[A-Za-z][A-Za-z0-9-]*(?:$attribute)*$sp*/?>"
            val close = "/[A-Za-z][A-Za-z0-9-]*$sp*>"
            val comment = "!--(?:>|->|[\\s\\S]*?-->)"
            val instruction = "\\?[\\s\\S]*?\\?>"
            val declaration = "![A-Za-z][^>\\u0000]*>"
            val cdata = "!\\[CDATA\\[[\\s\\S]*?\\]\\]>"
            Regex("(?:$open|$close|$comment|$instruction|$declaration|$cdata)")
        }

        /** `autolink_delim`：到 `<` 为止；去掉结尾的 `?!.,:*_~'"`、多出来的 `)`、像实体的 `&xx;`。 */
        fun trimAutolink(s: String, start: Int, length: Int): Int {
            var end = length
            var opening = 0
            var closing = 0
            for (i in 0 until end) {
                when (s[start + i]) {
                    '<' -> {
                        end = i
                        break
                    }
                    '(' -> opening += 1
                    ')' -> closing += 1
                }
            }
            while (end > 0) {
                when (s[start + end - 1]) {
                    ')' -> {
                        if (closing <= opening) return end
                        closing -= 1
                        end -= 1
                    }
                    '?', '!', '.', ',', ':', '*', '_', '~', '\'', '"' -> end -= 1
                    ';' -> {
                        var newEnd = end - 2
                        while (newEnd > 0 && isAsciiAlpha(s[start + newEnd])) newEnd -= 1
                        end = if (newEnd >= 0 && newEnd < end - 2 && s[start + newEnd] == '&') newEnd else end - 1
                    }
                    else -> return end
                }
            }
            return end
        }

        fun isAsciiPunct(c: Char): Boolean = c.code in 33..47 || c.code in 58..64 || c.code in 91..96 || c.code in 123..126
        private fun isAsciiAlpha(c: Char): Boolean = c in 'a'..'z' || c in 'A'..'Z'
        private fun isAsciiAlnum(c: Char): Boolean = isAsciiAlpha(c) || c in '0'..'9'

        /** cmark `cmark_isspace`（ASCII）。 */
        private fun isAsciiSpace(c: Char): Boolean = c == ' ' || c in '\t'..'\r'

        /** cmark `cmark_utf8proc_is_space`：Zs 类加 `\t \n \f \r`。 */
        private fun isSpace(cp: Int): Boolean =
            cp == 9 || cp == 10 || cp == 12 || cp == 13 || Character.getType(cp) == Character.SPACE_SEPARATOR.toInt()

        /** cmark-gfm `cmark_utf8proc_is_punctuation`：ASCII 标点加 Unicode P 类（不含符号 S 类）。 */
        private fun isPunct(cp: Int): Boolean {
            if (cp < 128) return isAsciiPunct(cp.toChar())
            return when (Character.getType(cp).toByte()) {
                Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
                Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION,
                Character.OTHER_PUNCTUATION,
                -> true
                else -> false
            }
        }

        /** 域名里允许的字符（`is_valid_hostchar`）：不是空白、不是标点。 */
        private fun isHostChar(cp: Int): Boolean = !isSpace(cp) && !isPunct(cp)

        /** 链接目标：去掉首尾空白，解开实体和反斜杠转义（cmark `cmark_clean_url`）。 */
        private fun cleanUrl(raw: String): String {
            val trimmed = raw.trim { it == ' ' || it in '\t'..'\r' }
            if (trimmed.isEmpty()) return ""
            return unescapeBackslashes(unescapeEntities(trimmed))
        }

        private fun cleanAutolink(raw: String): String = unescapeEntities(raw.trim { it == ' ' || it in '\t'..'\r' })

        private fun unescapeBackslashes(text: String): String = buildString {
            var i = 0
            while (i < text.length) {
                if (text[i] == '\\' && i + 1 < text.length && isAsciiPunct(text[i + 1])) i += 1
                append(text[i])
                i += 1
            }
        }

        private fun unescapeEntities(text: String): String {
            if ('&' !in text) return text
            return buildString {
                var i = 0
                while (i < text.length) {
                    if (text[i] == '&') {
                        val decoded = decodeEntity(text, i + 1)
                        if (decoded != null) {
                            append(decoded.first)
                            i += 1 + decoded.second
                            continue
                        }
                    }
                    append(text[i])
                    i += 1
                }
            }
        }

        /** [from] 是 `&` 之后的位置；返回解出的文字和用掉的长度（含 `;`）。数字形式最多 8 位，无效码位为 U+FFFD。 */
        fun decodeEntity(text: String, from: Int): Pair<String, Int>? {
            if (from >= text.length) return null
            if (text[from] == '#') {
                val hex = from + 1 < text.length && (text[from + 1] == 'x' || text[from + 1] == 'X')
                var i = from + if (hex) 2 else 1
                val digitsStart = i
                var cp = 0L
                while (i < text.length && (if (hex) text[i].isAsciiHexDigit() else text[i] in '0'..'9')) {
                    cp = minOf(0x110000L, cp * (if (hex) 16 else 10) + text[i].digitToInt(if (hex) 16 else 10))
                    i += 1
                }
                val digits = i - digitsStart
                if (digits !in 1..8 || i >= text.length || text[i] != ';') return null
                val code = if (cp == 0L || cp in 0xD800L..0xDFFFL || cp >= 0x110000L) 0xFFFD else cp.toInt()
                return String(Character.toChars(code)) to (i + 1 - from)
            }
            val limit = minOf(text.length, from + MAX_ENTITY_LENGTH)
            var i = from + 2
            while (i < limit) {
                if (text[i] == ' ') return null
                if (text[i] == ';') {
                    val value = NAMED_ENTITIES[text.substring(from, i)] ?: return null
                    return value to (i + 1 - from)
                }
                i += 1
            }
            return null
        }

        private fun Char.isAsciiHexDigit(): Boolean = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

        private const val MAX_ENTITY_LENGTH = 32

        /** 常用的 HTML5 命名实体（cmark 认全部 2125 个；Lifi 回复里罕见，只收常用的）。 */
        private val NAMED_ENTITIES: Map<String, String> = mapOf(
            "amp" to "&", "AMP" to "&", "lt" to "<", "LT" to "<", "gt" to ">", "GT" to ">", "quot" to "\"", "QUOT" to "\"",
            "apos" to "'", "nbsp" to "\u00A0", "ensp" to "\u2002", "emsp" to "\u2003", "thinsp" to "\u2009",
            "zwnj" to "\u200C", "zwj" to "\u200D", "shy" to "\u00AD", "copy" to "©", "COPY" to "©", "reg" to "®", "REG" to "®",
            "trade" to "™", "TRADE" to "™", "hellip" to "…", "mldr" to "…", "mdash" to "—", "ndash" to "–", "minus" to "−",
            "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "sbquo" to "‚", "bdquo" to "„",
            "laquo" to "«", "raquo" to "»", "lsaquo" to "‹", "rsaquo" to "›", "middot" to "·", "centerdot" to "·", "bull" to "•",
            "deg" to "°", "plusmn" to "±", "pm" to "±", "times" to "×", "divide" to "÷", "div" to "÷", "frac12" to "½",
            "half" to "½", "frac14" to "¼", "frac34" to "¾", "sup1" to "¹", "sup2" to "²", "sup3" to "³", "micro" to "µ",
            "para" to "¶", "sect" to "§", "cent" to "¢", "pound" to "£", "yen" to "¥", "euro" to "€", "curren" to "¤",
            "iexcl" to "¡", "iquest" to "¿", "ordf" to "ª", "ordm" to "º", "not" to "¬", "macr" to "¯", "acute" to "´",
            "uml" to "¨", "cedil" to "¸", "brvbar" to "¦", "prime" to "′", "Prime" to "″", "dagger" to "†", "Dagger" to "‡",
            "larr" to "←", "rarr" to "→", "uarr" to "↑", "darr" to "↓", "harr" to "↔", "lArr" to "⇐", "rArr" to "⇒",
            "uArr" to "⇑", "dArr" to "⇓", "hArr" to "⇔", "crarr" to "↵", "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥",
            "ne" to "≠", "asymp" to "≈", "approx" to "≈", "equiv" to "≡", "infin" to "∞", "sum" to "∑", "prod" to "∏",
            "radic" to "√", "Sqrt" to "√", "part" to "∂", "int" to "∫", "isin" to "∈", "notin" to "∉", "cap" to "∩", "cup" to "∪",
            "sub" to "⊂", "sup" to "⊃", "and" to "∧", "or" to "∨", "forall" to "∀", "exist" to "∃", "empty" to "∅",
            "nabla" to "∇", "there4" to "∴", "lowast" to "∗", "ast" to "*", "num" to "#", "excl" to "!", "sol" to "/",
            "bsol" to "\\", "colon" to ":", "semi" to ";", "comma" to ",", "period" to ".", "quest" to "?", "commat" to "@",
            "dollar" to "$", "percnt" to "%", "plus" to "+", "equals" to "=", "lpar" to "(", "rpar" to ")", "lsqb" to "[",
            "lbrack" to "[", "rsqb" to "]", "rbrack" to "]", "lcub" to "{", "lbrace" to "{", "rcub" to "}", "rbrace" to "}",
            "verbar" to "|", "vert" to "|", "grave" to "`", "Hat" to "^", "lowbar" to "_", "UnderBar" to "_", "tilde" to "˜",
            "check" to "✓", "checkmark" to "✓", "cross" to "✗", "star" to "☆", "starf" to "★", "bigstar" to "★",
            "hearts" to "♥", "heartsuit" to "♥", "spades" to "♠", "clubs" to "♣", "diams" to "♦", "loz" to "◊",
            "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "theta" to "θ", "lambda" to "λ",
            "mu" to "μ", "pi" to "π", "sigma" to "σ", "tau" to "τ", "phi" to "φ", "omega" to "ω", "Delta" to "Δ",
            "Sigma" to "Σ", "Omega" to "Ω", "AElig" to "Æ", "aelig" to "æ", "auml" to "ä", "ouml" to "ö", "uuml" to "ü",
            "Auml" to "Ä", "Ouml" to "Ö", "Uuml" to "Ü", "szlig" to "ß", "eacute" to "é", "egrave" to "è", "aacute" to "á",
            "agrave" to "à", "ccedil" to "ç", "ntilde" to "ñ",
        )
    }
}

// 实测 Mac `localizedCaseInsensitiveCompare` 的排序（Mac `Sources/Stores/TaskListStore.swift:145` 标题排序），
// 生成 Windows 标题排序和搜索用的数据：
//
//   src/main/resources/collation/mac-zh-hans-han.txt  zh_CN 下基本区汉字（U+4E00–9FFF）与 〇（U+3007）的先后
//   src/main/resources/collation/mac-zh-hans-phrases.txt  简体中文有独立读音的词组
//   src/main/resources/collation/mac-search-fold.txt   Foundation 搜索用的 Unicode 大小写折叠
//   src/main/resources/collation/mac-root-symbols.txt  空白、标点、符号、emoji 中排在数字「0」之前的部分的先后（zh_CN 与 en_US 相同，脚本会核对）
//   src/main/resources/collation/mac-root-letters.txt  希腊、科普特、西里尔、格拉哥里、格鲁吉亚、亚美尼亚字母的先后（同上）
//   src/main/resources/collation/mac-compat-fold.txt   比较时与另一串文字相等的字符（① = 1、ﬁ = fi、١ = 1 等；同上）
//
// 用法（只能在 Mac 上跑）：swift scripts/measure_mac_collation.swift <仓库根目录>
// 比较方式与 localizedCaseInsensitiveCompare 相同：compare(_, options: .caseInsensitive, locale:)。
// 相邻两项的关系：'<' 不同（去掉重音后也不同，相当于主差异）；';' 只差重音（.diacriticInsensitive 下相等）；',' 相等（只差大小写或全半角）。
import Foundation

let root = CommandLine.arguments.count > 1 ? CommandLine.arguments[1] : FileManager.default.currentDirectoryPath
let outDir = URL(fileURLWithPath: root).appendingPathComponent("src/main/resources/collation")
try FileManager.default.createDirectory(at: outDir, withIntermediateDirectories: true)

func scalars(_ ranges: [ClosedRange<UInt32>], where keep: (Unicode.Scalar) -> Bool) -> [String] {
    ranges.flatMap { $0 }.compactMap(Unicode.Scalar.init).filter(keep).map { String(Character($0)) }
}

func relation(_ a: String, _ b: String, _ locale: Locale) -> Character {
    if a.compare(b, options: [.caseInsensitive], range: nil, locale: locale) == .orderedSame { return "," }
    if a.compare(b, options: [.caseInsensitive, .diacriticInsensitive], range: nil, locale: locale) == .orderedSame { return ";" }
    return "<"
}

/// 稳定排序（相等时按码位），返回 (关系, 元素)；第一项的关系为 nil。
func measure(_ items: [String], _ locale: Locale) -> [(Character?, String)] {
    let sorted = items.enumerated().sorted { a, b in
        let r = a.element.compare(b.element, options: [.caseInsensitive], range: nil, locale: locale)
        if r != .orderedSame { return r == .orderedAscending }
        return a.offset < b.offset
    }.map(\.element)
    return sorted.enumerated().map { i, s in (i == 0 ? nil : relation(sorted[i - 1], s, locale), s) }
}

let zh = Locale(identifier: "zh_CN")
let en = Locale(identifier: "en_US")

// 1. 汉字：只取基本区。Java RuleBasedCollator 的主权重不能超过 0x7DFF（再大会被当成扩展序号，比较时数组越界），
// 基本区 2 万多字加上符号约 2.6 万，再加扩展 A 区（6592 字）就超了；扩展 A 区的字在 Windows 上排在最后。
// 〇（U+3007，不是 Lo）在 zh_CN 下读 líng，排在汉字里（en_US 下与 0 相等，见第 4 部分的 R 行）。
let han = scalars([0x3007...0x3007, 0x4E00...0x9FFF]) { $0.value == 0x3007 || $0.properties.generalCategory == .otherLetter }
let hanOrder = measure(han, zh)
var hanText = "# Mac zh_CN 汉字顺序（scripts/measure_mac_collation.swift 生成，勿手改）。\n# 字符按顺序排列；两字之间默认是主差异，'=' 表示两者相等。换行无意义。\n"
var line = ""
for (rel, s) in hanOrder {
    if let rel, rel != "<" { line += "=" }
    line += s
    if line.count >= 80 { hanText += line + "\n"; line = "" }
}
if !line.isEmpty { hanText += line + "\n" }
try hanText.write(to: outDir.appendingPathComponent("mac-zh-hans-han.txt"), atomically: true, encoding: .utf8)
print("han: \(han.count) chars, equal pairs: \(hanOrder.filter { $0.0 == "," || $0.0 == ";" }.count)")

// 只在 Mac 上生成数据时使用系统 ICU。拼音规则会给多音字的某些词组单独分配权重。
// ICU 锚点可能是基本区外的字，改用 Foundation 在上面的字表中测量插入位置。
@_silgen_name("ucol_open")
func ucol_open(_ locale: UnsafePointer<CChar>, _ status: UnsafeMutablePointer<Int32>) -> OpaquePointer?
@_silgen_name("ucol_getRules")
func ucol_getRules(_ collator: OpaquePointer, _ length: UnsafeMutablePointer<Int32>) -> UnsafePointer<UInt16>
@_silgen_name("ucol_close")
func ucol_close(_ collator: OpaquePointer)

func pinyinContractions() throws -> [String] {
    var status: Int32 = 0
    guard let collator = ucol_open("zh_CN", &status) else { fatalError("zh_CN ICU error \(status)") }
    defer { ucol_close(collator) }
    var length: Int32 = 0
    let units = ucol_getRules(collator, &length)
    let rules = String(utf16CodeUnits: units, count: Int(length))
    let pattern = try Regex(#"<(\p{Han}{2,})/(\p{Han}+)"#)
    return rules.matches(of: pattern).map { match in
        let word = String(match.output[1].substring!)
        precondition(word.dropFirst() == match.output[2].substring!)
        return word
    }
}

let phrases = try pinyinContractions()
precondition(!phrases.isEmpty)
var phraseText = "# Mac zh_CN 拼音词组（scripts/measure_mac_collation.swift 生成）。每行是基本区锚点和依次排在其后的词组。\n"
var previousAnchor: String?
for (_, word) in measure(phrases, zh) {
    // 比较时两边都加后缀，避免 Foundation 把单字识别为同一词的前缀。
    let anchor = hanOrder.last { ($0.1 + "a").compare(word + "a", options: .caseInsensitive, locale: zh) == .orderedAscending }!.1
    if anchor != previousAnchor {
        if previousAnchor != nil { phraseText += "\n" }
        phraseText += anchor
        previousAnchor = anchor
    }
    phraseText += " " + word
}
try (phraseText + "\n").write(to: outDir.appendingPathComponent("mac-zh-hans-phrases.txt"), atomically: true, encoding: .utf8)

// 搜索保留宽度和重音。完整折叠允许一个字符对应多个字符，例如 ß → ss。
var searchText = "# Foundation 大小写折叠（scripts/measure_mac_collation.swift 生成）。每行是原码位和折叠后的 NFC 字符串。\n"
for value in UInt32(0)...0x10FFFF {
    guard let scalar = Unicode.Scalar(value),
          scalar.properties.changesWhenCaseFolded || scalar.properties.changesWhenLowercased else { continue }
    let text = String(scalar)
    let folded = text.folding(options: .caseInsensitive, locale: en).precomposedStringWithCanonicalMapping
    if !folded.unicodeScalars.elementsEqual(text.unicodeScalars) {
        searchText += String(value, radix: 16) + " " + folded + "\n"
    }
}
try searchText.write(to: outDir.appendingPathComponent("mac-search-fold.txt"), atomically: true, encoding: .utf8)

// 2. 数字之前的空白、标点、符号、emoji
let symbolCategories: Set<Unicode.GeneralCategory> = [
    .spaceSeparator, .connectorPunctuation, .dashPunctuation, .openPunctuation, .closePunctuation,
    .initialPunctuation, .finalPunctuation, .otherPunctuation, .mathSymbol, .currencySymbol,
    .modifierSymbol, .otherSymbol,
]
let symbolRanges: [ClosedRange<UInt32>] = [
    0x0020...0x007E, 0x00A0...0x00BF, 0x00D7...0x00D7, 0x00F7...0x00F7,
    0x2000...0x206F, 0x20A0...0x20C0, 0x2100...0x214F, 0x2190...0x2BFF,
    0x3000...0x303F, 0x30FB...0x30FB, 0xFE30...0xFE4F, 0xFF01...0xFF65, 0xFFE0...0xFFEE,
    0x1F000...0x1FAFF,
]
// 兼容分解里带字母、数字或汉字的符号（🄪 = 〔S〕、🈨 = 右、Ⓐ = A）按分解后的文字排序，各区域不同，不放进来；
// 有标准分解的（U+2329 〈 = U+3008 〈）比较时先规范化，等同于分解结果，也不放进来（Java 规则里两者相邻会报错）。
let symbols = scalars(symbolRanges) { scalar in
    guard symbolCategories.contains(scalar.properties.generalCategory) else { return false }
    let text = String(Character(scalar))
    guard text.decomposedStringWithCanonicalMapping.unicodeScalars.elementsEqual(text.unicodeScalars) else { return false }
    return !text.decomposedStringWithCompatibilityMapping.unicodeScalars.contains {
        $0.properties.isAlphabetic || $0.properties.numericType != nil
    }
}
func beforeDigits(_ locale: Locale) -> [(Character?, String)] {
    Array(measure(symbols + ["0"], locale).prefix { $0.1 != "0" })
}
let zhSymbols = beforeDigits(zh), enSymbols = beforeDigits(en)
let sameOrder = zhSymbols.map(\.1) == enSymbols.map(\.1) && zhSymbols.map { $0.0 } == enSymbols.map { $0.0 }
guard sameOrder else {
    print("zh_CN 与 en_US 的符号顺序不同，需要分别生成"); exit(1)
}
// 兼容分解为多个字符、而且比较时与分解结果相等的（… = ...、‼ = !!、∬ = ∫∫），Mac 按展开后的字符串比较，单独列出；
// 从顺序里拿掉时，把它与下一项之间的关系并到下一项上（取较强的一种），其余各项的相对关系不变。
func expansion(_ s: String) -> String? {
    let k = s.decomposedStringWithCompatibilityMapping
    guard k.unicodeScalars.count > 1 else { return nil }
    let equal = [zh, en].allSatisfy { s.compare(k, options: [.caseInsensitive], range: nil, locale: $0) == .orderedSame }
    return equal ? k : nil
}
func stronger(_ a: Character?, _ b: Character?) -> Character? {
    let rank: [Character: Int] = [",": 0, ";": 1, "<": 2]
    guard let a else { return b }
    guard let b else { return a }
    return rank[a]! >= rank[b]! ? a : b
}
func hex(_ s: String) -> String { s.unicodeScalars.map { String(format: "%04X", $0.value) }.joined(separator: " ") }
var symText = "# Mac 在数字 0 之前的空白、标点、符号与 emoji 的顺序（zh_CN 与 en_US 相同；scripts/measure_mac_collation.swift 生成，勿手改）。\n"
symText += "# 顺序行：关系 码位（关系：'<' 主差异，';' 只差重音，',' 相等；第一行没有关系）。\n"
symText += "# 展开行：* 码位 = 码位…（这个字符按右边的字符串比较，如 … = ...）。\n"
var expansions: [String] = []
var carried: Character? = nil
var first = true
for (rel, s) in zhSymbols {
    if let k = expansion(s) {
        expansions.append("* \(hex(s)) = \(hex(k))")
        carried = stronger(carried, rel)
        continue
    }
    let r = first ? nil : stronger(carried, rel)
    symText += (r.map { String($0) + " " } ?? "") + hex(s) + "\n"
    carried = nil
    first = false
}
symText += expansions.joined(separator: "\n") + "\n"
try symText.write(to: outDir.appendingPathComponent("mac-root-symbols.txt"), atomically: true, encoding: .utf8)
print("symbols: \(symbols.count) candidates, \(zhSymbols.count) before digits, \(expansions.count) expansions")

// 3. 拉丁字母之后的几种有大小写的文字：Mac 按 CLDR 根顺序排、大小写只差第三级（Москва = москва，σ = ς = Σ）。
// JDK 根规则里没有这些字母，按码位排在所有字符之后，大写全在小写前。只取没有分解的字母（ё = е + ̈ 比较时先分解；
// ϐ = β 这类兼容字符见第 4 部分）。
let letterRanges: [ClosedRange<UInt32>] = [
    0x0370...0x03FF, 0x0400...0x052F, 0x0531...0x058F, 0x10A0...0x10FF, 0x1C80...0x1C8F,
    0x1C90...0x1CBF, 0x2C00...0x2C5F, 0x2C80...0x2CFF, 0x2D00...0x2D2F, 0xA640...0xA69F,
]
let letterCategories: Set<Unicode.GeneralCategory> = [.uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .otherLetter]
let letters = scalars(letterRanges) { scalar in
    letterCategories.contains(scalar.properties.generalCategory)
        && String(Character(scalar)).decomposedStringWithCompatibilityMapping.unicodeScalars.elementsEqual([scalar])
}
let zhLetters = measure(letters, zh), enLetters = measure(letters, en)
let sameLetters = zhLetters.map(\.1) == enLetters.map(\.1) && zhLetters.map { $0.0 } == enLetters.map { $0.0 }
guard sameLetters else {
    print("zh_CN 与 en_US 的字母顺序不同，需要分别生成"); exit(1)
}
// Windows 把它们接在拉丁字母之后，所以都要排在 z 及其变体之后（Mac 的 þ、ʒ 也在 z 之后、希腊字母之前）。
guard let firstLetter = zhLetters.first?.1, [zh, en].allSatisfy({ "zz".compare(firstLetter, options: [.caseInsensitive], range: nil, locale: $0) == .orderedAscending }) else {
    print("字母没有全部排在拉丁字母之后"); exit(1)
}
var letterText = "# Mac 的希腊、科普特、西里尔、格拉哥里、格鲁吉亚、亚美尼亚字母顺序（zh_CN 与 en_US 相同，都在拉丁字母之后；scripts/measure_mac_collation.swift 生成，勿手改）。\n"
letterText += "# 顺序行：关系 码位（关系：'<' 主差异，';' 只差重音，',' 相等，如大小写；第一行没有关系）。\n"
for (rel, s) in zhLetters { letterText += (rel.map { String($0) + " " } ?? "") + hex(s) + "\n" }
try letterText.write(to: outDir.appendingPathComponent("mac-root-letters.txt"), atomically: true, encoding: .utf8)
print("letters: \(letters.count), case-equal pairs: \(zhLetters.filter { $0.0 == "," }.count)")

// 4. 比较时与另一串文字相等的字符（各区域相同的部分按 zh_CN 与 en_US 都相等来取）。Windows 比较前先换掉：
//   K：与兼容分解（NFKD）相等，如 ① = 1、⑩ = 10、ﬁ = fi、™ = TM、㈠ = (一)、℃ = °C、Ⅻ = XII、³ = 3、½ = 1⁄2；
//      不相等的（¨ = 空格 + ̈ 这类带空格的附加符号、部分阿拉伯文表现形式）不列。
//   N：没有兼容分解、与同值的 ASCII 数字相等的数字，如 ١ = 1（各文字的十进制数字）、❶ = 1、〡 = 1。
//   R：只在 en_US 下与同值的数字相等（〇：zh_CN 下读 líng，在汉字数据里）；Windows 在简体中文以外的区域换。
enum FoldKind: String { case compat = "K", number = "N", numberOutsideZhHans = "R" }
func foldKind(_ scalar: Unicode.Scalar) -> FoldKind? {
    let text = String(Character(scalar))
    let k = text.decomposedStringWithCompatibilityMapping
    if k != text.decomposedStringWithCanonicalMapping {
        return [zh, en].allSatisfy({ relation(text, k, $0) == "," }) ? .compat : nil
    }
    guard k.unicodeScalars.elementsEqual([scalar]), let value = scalar.properties.numericValue,
          value >= 0, value == value.rounded(), value < 1_000_000 else { return nil }
    let digits = String(Int(value))
    let enEqual = relation(text, digits, en) == ","
    let zhEqual = relation(text, digits, zh) == ","
    return enEqual ? (zhEqual ? .number : .numberOutsideZhHans) : nil
}
var foldText = "# Mac 比较时与另一串文字相等的字符（scripts/measure_mac_collation.swift 生成，勿手改）。Windows 比较前先换成那串文字。\n"
foldText += "# 每行：种类 起始码位[-结束码位]。K：换成兼容分解（NFKD），如 ① = 1、ﬁ = fi、㈠ = (一)；N：换成数值，如 ١ = 1、❶ = 1；\n"
foldText += "# R：同 N，但只在简体中文以外的区域换（〇 在 zh_CN 下读 líng，在 mac-zh-hans-han.txt 里）。\n"
var foldCounts: [FoldKind: Int] = [:]
var runStart: UInt32? = nil, runEnd: UInt32 = 0, runKind: FoldKind? = nil
func flushRun() {
    guard let start = runStart, let kind = runKind else { return }
    foldText += kind.rawValue + " " + String(format: "%04X", start) + (runEnd == start ? "" : String(format: "-%04X", runEnd)) + "\n"
}
var rootOnly: [String] = []
for v in UInt32(0x00A0)...UInt32(0x2FFFF) {
    let kind = Unicode.Scalar(v).flatMap(foldKind)
    if let kind { foldCounts[kind, default: 0] += 1 }
    if kind == .numberOutsideZhHans { rootOnly.append(String(format: "%04X", v)) }
    if kind != nil && kind == runKind && runEnd == v - 1 { runEnd = v; continue }
    flushRun()
    runStart = kind == nil ? nil : v; runEnd = v; runKind = kind
}
flushRun()
try foldText.write(to: outDir.appendingPathComponent("mac-compat-fold.txt"), atomically: true, encoding: .utf8)
print("fold: \(foldCounts.map { "\($0.key.rawValue)=\($0.value)" }.sorted().joined(separator: " ")), R: \(rootOnly)")

import Foundation

// Every row is fully specified, including explicit nulls. The JVM reads cases, never Swift code.
let locale = CommandLine.arguments.last!
precondition(Locale.current.identifier == locale, "Expected \(locale), found \(Locale.current.identifier)")
precondition(TimeZone.current.identifier == "Europe/Vienna")
let iso = ISO8601DateFormatter()
iso.formatOptions = [.withInternetDateTime, .withFractionalSeconds]

func emit(_ group: String, _ inputs: [String], _ output: String) {
    let fields = [group, locale] + inputs + [output]
    precondition(fields.allSatisfy { !$0.contains("\t") && !$0.contains("\n") && !$0.contains("\r") })
    print(fields.joined(separator: "\t"))
}

// Original 65 differential cases in each locale. Includes combining marks and variation selectors.
for value in [
    "2026-03-29T02:30:00", "2026-10-25T02:30:00", "2026-10-25T02:30:00+02:00",
    "2026-10-25T02:30:00+0200", "2026-12-11T03:05:00+0800", "2026-12-11T03:05:00.500+0800",
    "2026-12-11T03:05:00+08", "2026-02-29T12:00:00", "2026-04-31T12:00:00", "2026-2-8T1:2:3",
    "2026-12-15T24:00:00Z", "2026-12-15T23:59:60Z", "2026-01-02T03:00:00.987654Z"
] {
    emit("date", [value], CoreDates.parseLocal(value).map { iso.string(from: $0) } ?? "null")
}
for (text, query) in [
    ("任务１２","12"), ("任务０１","01"), ("任务１","1"), ("任务1","１"), ("Day ²","2"), ("①②","12"),
    ("0123","123"), ("汉字‌","字"), ("Straße","strase"), ("㍿","株式会社"), ("❤︎","❤"), ("①","①"),
    ("粪便가","가"), ("拍照📸","📸"), ("２月２日","2月2日"), ("é","é"), ("🧑🏻‍💻","🧑"), ("🧑🏻","🧑"),
    ("👩‍💻","💻"), ("1️⃣","1"), ("☕️","☕"), ("✈️ 航班","✈"), ("🇦🇹","🇦"), ("👍🏽 工作","👍"),
    ("⚙️ 设置","⚙"), ("Café","Café"), ("für Straße","FÜR STRASSE"), ("ﬁle","F"), ("ẞ","SS"),
    ("ßß","sss"), ("ßs","ss"), ("İ","i"), ("病历①","1"), ("é","e"), ("ậ","ậ"), ("風格Ａ","A")
] {
    emit("find", [text, query], String(text.localizedCaseInsensitiveContains(query)))
}
let collationPairs = [
    ("重","重庆"), ("重庆","上海"), ("沈","沈阳"), ("沈阳","沈阿"), ("秘","秘鲁"), ("旅途重","旅途重庆"),
    ("A","Az"), ("éclair","eclair"), ("重庆","重要"), ("重庆","重庆阿"), ("重阳","重庆"), ("银行","音乐"),
    ("语言","研发"), ("Θ","θ"), ("ß","ss"), ("备注2","备注10")
]
for (a, b) in collationPairs {
    emit("cmp", [a, b], String(a.localizedCaseInsensitiveCompare(b).rawValue))
}
if locale == "zh_CN" {
    // Titles ending in a polyphone whose phrase reading (重庆 chóng, 秘鲁 bì, 沈阳 shěn, 藏文 zàng) differs from the
    // character's own reading, every unordered pair against their phrases, prefixes and pinyin neighbours.
    let corpus = [
        "重", "体重", "尊重", "注重", "旅途重", "A重", "秘", "便秘", "沈", "藏", "西藏",
        "重庆", "重庆火锅", "a重庆", "旅途重庆", "秘鲁", "秘鲁文", "沈阳", "藏文",
        "打卡", "其他", "沙发", "上海", "体育", "体检", "尊敬", "注意", "便利", "米饭", "虫子", "重要", "秘密",
        "笔记", "审核", "早起", "中国",
    ]
    let seen = Set(collationPairs.flatMap { [$0.0 + "\t" + $0.1, $0.1 + "\t" + $0.0] })
    for i in corpus.indices {
        for j in corpus.indices where i < j && !seen.contains(corpus[i] + "\t" + corpus[j]) {
            let (a, b) = (corpus[i], corpus[j])
            emit("cmp", [a, b], String(a.localizedCaseInsensitiveCompare(b).rawValue))
        }
    }
}

if locale != "zh_CN" && locale != "en_US" { exit(0) }
precondition(AppLanguage.identifier == (locale == "en_US" ? "en" : "zh-Hans"),
             "Unexpected localization \(AppLanguage.identifier)")

let utc = ISO8601DateFormatter()
func date(_ text: String) -> Date { utc.date(from: text)! }
func stamp(_ value: Date?) -> String { value.map { utc.string(from: $0) } ?? "-" }
func number(_ value: Int?) -> String { value.map(String.init) ?? "-" }
func ratio(_ x: Double) -> String { String(Int((x * 1_000_000).rounded())) }

func task(_ state: TaskItem.State, start: Date? = nil, due: Date? = nil,
          created: Date? = nil, done: Date? = nil, id: String = "fixture") -> TaskItem {
    TaskItem(id: id, title: "", note: "", startAt: start, dueAt: due, state: state,
             isStarred: false, categoryId: nil, subtaskDone: 0, subtaskTotal: 0, createdAt: created,
             updatedAt: nil, completedAt: done)
}

let now = date("2026-03-28T22:59:59Z") // One second before local midnight, preceding the DST gap.
func after(_ seconds: Int) -> Date { now.addingTimeInterval(Double(seconds)) }
var cards: [TaskItem] = []

func card(_ item: TaskItem, at time: Date = now) {
    cards.append(item)
    let inputs = [stamp(time), item.state.rawValue, stamp(item.startAt), stamp(item.dueAt),
                  stamp(item.createdAt), stamp(item.completedAt)]
    let values = [TaskStatus.indicator(item, now: time).rawValue.lowercased(),
                  ratio(TaskStatus.displayedProgress(item, now: time, forward: false)),
                  ratio(TaskStatus.displayedProgress(item, now: time, forward: true)),
                  TaskStatus.remainingText(item, now: time),
                  TaskStatus.remainingText(item, now: time, detailed: false),
                  CompletionTiming.of(item)?.rawValue ?? "-", number(CompletionTiming.daysBeforeDue(item))]
    emit("card", inputs, values.joined(separator: "|"))
}

for seconds in [-90001, -1, 0, 1, 59, 60, 119, 120, 3599, 3600, 3660, 86399, 86400, 86401, 90000, 182400,
                4442400, 106617600, 106621200] {
    emit("span", [String(seconds)], TaskStatus.span(Double(seconds)))
    card(task(.active, start: after(-86400), due: after(seconds)))
    if seconds >= 0 {
        emit("focus", [String(seconds)], FocusTexts.compact(seconds) + "|" + FocusTexts.duration(seconds))
    }
}
card(task(.active))
card(task(.active, start: after(3600)))
card(task(.active, due: after(1800)))
card(task(.active, due: after(1800), created: after(-5400)))
card(task(.active, due: after(1800), created: after(2000)))
card(task(.active, start: after(0), due: after(3600)))
card(task(.active, start: after(1), due: after(3600)))
card(task(.active, start: after(90000), due: after(180000)))
card(task(.completed, due: after(106617600), done: now))
for state in [TaskItem.State.completed, .archived, .abandoned, .abandonedArchived] {
    card(task(state))
    card(task(state, start: after(1), done: now))
    card(task(state, due: now, done: now))
    card(task(state, due: after(-1), done: now))
    card(task(state, due: after(1), done: now))
    card(task(state, due: after(86400), done: now))
    card(task(state, due: after(86401), done: after(1)))
    card(task(state, due: date("2026-10-25T23:00:00Z"), done: date("2026-10-24T22:00:00Z")),
         at: date("2026-10-25T23:00:00Z"))
}

if locale == "zh_CN" {
    // Reuse every card above as one occurrence. Probe both edges of the half-open interval.
    for (start, end) in [(after(-1), now), (now, now), (now, after(1)), (now, after(2)), (after(1), after(2)),
                         (after(2), date("2026-10-25T23:00:00Z")), (now, date("2027-01-01T00:00:00Z"))] {
        let counts = CompletionTiming.counts(cards, from: start, to: end)
        let values = [CompletionTiming.ahead, .early, .onTime, .late].map { String(counts[$0, default: 0]) }
        emit("counts", [stamp(start), stamp(end)], values.joined(separator: "|"))
    }
    for days in [0] + AutoArchive.dayOptions {
        for delta in [-1, 0, 1] {
            let done = after(-(days + 1) * 86400 + delta)
            let items = [task(.completed, done: done, id: "done"), task(.archived, done: done, id: "archived"),
                         task(.completed, id: "missing"), task(.abandoned, done: done, id: "abandoned"),
                         task(.active, done: done, id: "active")]
            let ids = AutoArchive.due(items, days: days, now: now)
            emit("archive", [stamp(now), stamp(done), String(days)], ids.isEmpty ? "-" : ids.joined(separator: ","))
        }
    }
}

// Repeated deadlines keep the thousand-separator fixtures compact.
let bulkFire = DailySummary.nextFire(minutes: 540, now: now)
let bulkDates: [Date?] = [bulkFire, bulkFire.addingTimeInterval(-1), nil]
let bulkItems = bulkDates.flatMap { Array(repeating: task(.active, due: $0), count: 1234) }
let bulk = DailySummary.counts(bulkItems, at: bulkFire)
emit("bulk", [stamp(now), "540", bulkDates.map(stamp).joined(separator: ","), "1234"],
     [stamp(bulkFire), DailySummary.title(bulk), DailySummary.body(bulk)].joined(separator: "|"))

let instants = [
    "2024-02-29T11:00:00Z", "2025-12-31T23:00:00Z", "2026-03-28T22:59:59Z",
    "2026-03-29T00:02:00Z", "2026-03-29T01:00:00Z", "2026-03-31T22:00:00Z",
    "2026-10-24T22:00:00Z", "2026-10-25T00:30:00Z", "2026-10-25T01:30:00Z",
    "2026-10-25T23:00:00Z", "2026-12-31T22:59:59Z",
]
for instant in instants {
    let current = date(instant)
    if locale == "zh_CN" {
        let shifted = [-12, -1, 0, 1, 12].map { OverviewPeriod.key(OverviewPeriod.shift(current, months: $0)) }
        let days = [Calendar.Component.weekOfYear, .month].map { String(FocusTexts.elapsedDays(in: $0, now: current)) }
        emit("period", [instant], ([OverviewPeriod.key(current)] + shifted + days).joined(separator: "|"))
    }
    for minutes in [0, 150, 540, 1439] {
        let fire = DailySummary.nextFire(minutes: minutes, now: current)
        // Preserve the original deadline inputs even when the implementation changes the
        // reminder time at a DST transition. Derive test data independently from the result.
        let calendar = Calendar.current
        let wallTime = calendar.date(bySettingHour: minutes / 60, minute: minutes % 60,
                                     second: 0, of: current)!
        let anchor = wallTime > current ? wallTime : calendar.date(byAdding: .day, value: 1, to: wallTime)!
        let deadlines: [Date?] = [nil, anchor.addingTimeInterval(-1), anchor,
                                  anchor.addingTimeInterval(3600), anchor.addingTimeInterval(86400)]
        for due in [deadlines, [nil]] {
            let counts = DailySummary.counts(due.map { task(.active, due: $0) }, at: fire)
            let values = [stamp(fire), DailySummary.title(counts), DailySummary.body(counts)]
            emit("summary", [instant, String(minutes), due.map(stamp).joined(separator: ",")],
                 values.joined(separator: "|"))
        }
    }
}

for (current, previous) in [([1, 4, 2], [1, 2, 5]), ([2, 0], [3, 5, 1]), ([3, 4], [0, 0]),
                            ([0, 0], [1, 5]), ([17, 0], [16]), ([0], [0]), ([1234], [0])] {
    for day in [0, 1, 2, 31] {
        let inputs = [current.map(String.init).joined(separator: ","),
                      previous.map(String.init).joined(separator: ","), String(day)]
        emit("comparison", inputs, OverviewPeriod.comparison(current: current, previous: previous, day: day))
    }
}

let habit = HabitItem(id: "fixture", name: "", note: "", colorHex: nil, categoryId: nil, doneCount: 0,
                      targetCount: 1, isCompleted: false, canApplyPrimaryAction: true, actionKind: .checkOff,
                      actionAmount: 1, unit: nil, goalWindow: .scheduledDay, scheduleKind: .weeklyDays,
                      weekdaysMask: nil, isDue: true, dueReason: "DUE", hintKind: nil, daysUntil: nil)
for kind in [HabitItem.ScheduleKind.weeklyDays, .once, .algorithm] {
    var sample = habit
    sample.scheduleKind = kind
    let masks: [Int?] = kind == .weeklyDays ? [nil] + (0...127).map { $0 } : [nil]
    for mask in masks {
        sample.weekdaysMask = mask
        emit("schedule", [kind.rawValue, number(mask)], HabitTexts.side(sample))
    }
}

for window in [HabitItem.GoalWindow.scheduledDay, .week, .month, .lifetime] {
    for (done, target, amount, unit) in [(0, 0, 1, "-"), (1, 3, 1, "-"), (3, 3, 1, "-"),
                                         (500, 2000, 250, "ml"), (4, 3, 2, "kg"), (1, 2, 2, "-"),
                                         (0, 2000, 1234, "ml")] {
        var sample = habit
        sample.goalWindow = window
        sample.doneCount = done
        sample.targetCount = target
        sample.isCompleted = done >= target
        sample.actionAmount = amount
        sample.actionKind = amount == 1 ? .checkOff : .addQuantity
        sample.unit = unit == "-" ? nil : unit
        let inputs = [window.rawValue, String(done), String(target), String(amount), unit]
        let output = [ratio(sample.progress), HabitTexts.progress(sample), HabitTexts.actionHelp(sample)]
        emit("goal", inputs, output.joined(separator: "|"))
    }
}
for (reason, hint, days) in [("BEFORE_START", "STARTS_IN", 2), ("BEFORE_START", "STARTS_IN", -1),
                              ("BEFORE_START", "STARTS_IN", 1234), ("ALGORITHM_NOT_DUE", "NEXT_REVIEW_IN", 1234),
                              ("ALGORITHM_NOT_DUE", "NEXT_REVIEW_IN", 4), ("ALGORITHM_NOT_DUE", "NEXT_REVIEW_IN", -1),
                              ("ALGORITHM_NOT_DUE", "COMPLETED_CYCLE", -1), ("BEFORE_START", "-", -1),
                              ("AFTER_END", "-", -1), ("ALGORITHM_NOT_DUE", "-", -1), ("WEEKDAY_NOT_SELECTED", "-", -1)] {
    var sample = habit
    sample.isDue = false
    sample.canApplyPrimaryAction = false
    sample.dueReason = reason
    sample.hintKind = hint == "-" ? nil : hint
    sample.daysUntil = days == -1 ? nil : days
    emit("hint", [reason, hint, number(sample.daysUntil)], HabitTexts.side(sample) + "|" + HabitTexts.actionHelp(sample))
}
if locale == "zh_CN" {
    for argb in [-2147483648, -1234567, -1, 0, 255, 0x112233, 0x7700AB10] {
        emit("argb", [String(argb)], HabitItem.hex(fromArgb: argb))
    }
}

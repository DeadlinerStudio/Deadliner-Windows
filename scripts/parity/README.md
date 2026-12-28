# Windows 与 Mac 的离线行为对照

`src/test/resources/parity/mac.tsv` 保存合成输入和 Mac 参考输出。`MacBehaviorParityTest` 用这些输入调用 Windows 应用内的实际实现。每行是一条场景，部分场景一次核对多个字段。测试按领域汇总失败，列出基准行号、区域、输入和两端输出。

## 运行

在 Windows 工程根目录，用已缓存的 Gradle 工具链、JDK 21 和项目所需的 Core 包执行。JVM 回归无需 Swift 或 Mac 工作区。Gradle 的测试配置会设置隔离的数据目录。

```sh
./gradlew test --tests com.deadliner.windows.parity.MacBehaviorParityTest
```

Windows 终端使用 `.\gradlew.bat test --tests com.deadliner.windows.parity.MacBehaviorParityTest`。

在 macOS 上复核来源时，把 [Deadliner-macOS](https://github.com/DeadlinerStudio/Deadliner-macOS) 克隆到本仓库旁边。使用 Python 3 和支持这些 Mac 源码的 Swift 编译器。本轮生成使用 Swift 6.4.2。默认只核对差异，命令会输出 Swift 源文件、截取的声明和本地化目录文件的 SHA-256。编译和资源文件临时放在 `build/parity` 下，结束后清理。

```sh
python3 scripts/parity/generate.py
```

Mac 源码在别处时，用 `--mac <Deadliner-macOS 的路径>` 指定。

如果 Swift 业务规则、翻译、Foundation 版本或合成输入变化，先逐项查看差异。确认需要更新参考值时才运行 `python3 scripts/parity/generate.py --write`。检查 `mac.tsv` 的变更，增删场景时同步核对测试中每组的预期条数，再重跑两端。Windows 测试不会写入参考值。

## 基准来源

生成器只从 Deadliner-macOS 读取明确列出的文件。它编译独立的 Foundation 命令行程序，不启动应用，不访问数据库、系统通知或同步服务。

| 领域 | 场景数 | 参考来源和边界 |
| --- | ---: | --- |
| 日期、检索、排序 | 884 | `Core/CoreDates.swift` 和 `Stores/TaskListStore.swift` 使用的两种 Foundation 字符串 API。四个区域各 13 条日期、36 条检索、16 条排序；zh_CN 另有 36 个标题两两比较的 624 条（以「重」「秘」「沈」「藏」结尾或开头的标题、对应词组及拼音相邻的词，与前面 16 条重复的 6 对不再列） |
| 任务和时长 | 158 | `Features/Tasks/TaskStatus.swift` 和 `CompletionTiming.swift` 的卡片状态、正反进度、时长、简略与详细文字、完成时机和相差日数 |
| 完成统计和归档 | 31 | `CompletionTiming.counts` 的起止边界和 `AutoArchive.due` 的整天阈值及返回 ID |
| 专注与概览 | 101 | `Features/Focus/FocusView.swift` 中的 `FocusTexts` 纯函数和 `Features/Overview/OverviewPeriod.swift` 的周月、闰年、跨年及同期比较 |
| 习惯 | 347 | `Features/Habits/HabitTexts.swift` 与 `Models/HabitItem.swift` 的全部 128 种周掩码、空掩码、一次与复习计划、目标、进度、提示和颜色 |
| 每日摘要 | 178 | `Notifications/DailySummary.swift` 的推送时间、截止归类和文案，含夏令时缺口、重复时刻和四位数计数。只比较计划，不发送通知 |
| 合计 | 1,699 | 八组 JUnit 包含一组完整性和重复检查 |

`generate.py` 按声明边界提取依赖 SwiftUI 或 Shared 的文件中可单独编译的部分，保留原始方法体。日期和业务纯函数文件直接参与编译。检索与排序按 Mac 任务列表使用的 API 逐项调用，生成器会检查相应源码表达式。中英文译文来自 `Resources/Localizable.xcstrings`，由临时命令行资源提供。德语和土耳其语区域仅用于复现原日期、检索和排序输入。

TSV 列依次是操作、区域、若干输入、参考输出。编码为 UTF-8，保留原始组合字符。日期使用 UTC 或输入自带的偏移，业务时区固定为 `Europe/Vienna`。可空日期和数字以 `-` 表示，比例按百万分之一取整。`counts` 使用同一批中文区域 `card` 行作为统计集合。`bulk` 最后一列输入是每个截止时刻的重复次数。JVM 在每组结束后恢复应用语言和地区格式提供器。

## 已知边界

简中 Foundation 对「重、重庆、上海」的逐对结果形成循环：Mac 把「重」排在以它开头的「重庆」前，又按 zhòng 把它排在「上海」后。Windows 为保持排序传递性，词末的「重」「秘」按本字读音比较，因此「P重」与「P重庆…」、「P秘」与「P秘鲁…」（P 是不分大小写时相同的前缀，可为空）与 Mac 相反。另有一类不在 mac.tsv 里：以「沈」结尾的标题对以「沈阳」开头、前缀只在全半角、兼容写法、空格种类或重音上不同的标题（「Ａ沈」与「a沈阳」等），Windows「沈」在前，Mac「沈阳」在前。`MacBehaviorParityTest.KNOWN_COLLATION` 逐行列出 mac.tsv 里的这 6 条（第 50、54、55、76、236、267 行），并要求它们仍然不同；其余 682 条排序比较一致。`TitleCollationTest` 另外约束排序策略和传递性。行为对照也不覆盖整套界面、原生桌面交互、系统通知实际投递或真实跨端同步。

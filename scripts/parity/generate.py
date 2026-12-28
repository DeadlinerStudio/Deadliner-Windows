#!/usr/bin/env python3
"""Regenerate the synthetic Foundation oracle using only allowlisted Mac source files."""

import argparse
import difflib
import hashlib
import json
import os
from pathlib import Path
import plistlib
import subprocess
import tempfile

HERE = Path(__file__).resolve().parent
PROJECT = HERE.parents[1]
# The Deadliner-macOS checkout next to this repository. --mac overrides it for copies of this repository elsewhere.
MAC = PROJECT.parent / "Deadliner-macOS"
BASELINE = PROJECT / "src/test/resources/parity/mac.tsv"
LOCALES = {"zh_CN": "zh-Hans", "en_US": "en", "de_DE": "de", "tr_TR": "tr"}
SOURCES = (
    "Core/CoreDates.swift", "Core/AppLanguage.swift", "Features/Tasks/TaskStatus.swift",
    "Features/Tasks/CompletionTiming.swift", "Features/Tasks/AutoArchive.swift",
    "Features/Overview/OverviewPeriod.swift", "Features/Habits/HabitTexts.swift",
)


def allowlisted(relative):
    path = MAC / relative
    if path.resolve(strict=True) != path:
        raise ValueError(f"Refusing a redirected source: {relative}")
    return path


def source(relative):
    return allowlisted("Sources/" + relative)


def section(path, first, last):
    """Extract by declaration boundaries, rejecting renamed or ambiguous anchors."""
    swift = source(path).read_text(encoding="utf-8")
    if swift.count(first) != 1 or swift.count(last) != 1:
        raise ValueError(f"Review the Swift declarations in {path} before regenerating.")
    return swift[swift.index(first):swift.index(last, swift.index(first))]


def declarations():
    # Keep real model declarations, omitting shared-runtime mappers, SwiftUI and notification APIs.
    return "\n".join([
        "import Foundation",
        section("Models/TaskItem.swift", "struct TaskItem:", "extension TaskItem {"),
        section("Models/HabitItem.swift", "struct HabitItem:", "extension HabitItem {"),
        "extension HabitItem {",
        section("Models/HabitItem.swift", "    static func hex(fromArgb", "/// 一周概览中的一天"),
        section("Theme/DeadlinerPalette.swift", "enum IndicatorStatus:", "    var title: String {"),
        "}",
        section("Features/Focus/FocusView.swift", "enum FocusTexts {", "    static func tileAverage("),
        section("Features/Focus/FocusView.swift", "    static func compact(", "    static func timeRange("),
        "}",
        section("Notifications/DailySummary.swift", "enum LocalReminderTime {", "    /// 设置：是否开启"),
        "}",
    ])


def localizations(tmp, catalog_path):
    # Recreate the command-line executable's localized resources. No Mac app is built or started.
    catalog = json.loads(catalog_path.read_text(encoding="utf-8"))
    # Empty DE/TR bundles allow Foundation to honor those locales for search and collation only.
    for language in LOCALES.values():
        folder = tmp / f"{language}.lproj"
        folder.mkdir()
        if language not in ("zh-Hans", "en"):
            continue
        entries = {}
        for key, record in catalog["strings"].items():
            unit = record.get("localizations", {}).get(language, {}).get("stringUnit", {})
            entries[key] = unit.get("value", key)
        (folder / "Localizable.strings").write_bytes(plistlib.dumps(entries, fmt=plistlib.FMT_BINARY))


def generate(tmp):
    # These two APIs are called directly so that loading TaskListStore never touches the shared runtime.
    task_list = source("Stores/TaskListStore.swift")
    swift = task_list.read_text(encoding="utf-8")
    for expression in ("$0.title.localizedCaseInsensitiveContains(query)", "a.title.localizedCaseInsensitiveCompare(b.title)"):
        if expression not in swift:
            raise ValueError(f"Review the Foundation comparison used by TaskListStore: {expression}")
    catalog = allowlisted("Resources/Localizable.xcstrings")
    localizations(tmp, catalog)
    models = tmp / "Declarations.swift"
    models.write_text(declarations(), encoding="utf-8")
    executable = tmp / "reference"
    env = dict(os.environ, TZ="Europe/Vienna", DEADLINER_DATA_DIR=str(tmp / "empty-data"))
    sources = [source(name) for name in SOURCES] + [models, HERE / "main.swift"]
    for path in [*sources, task_list, catalog]:
        print(hashlib.sha256(path.read_bytes()).hexdigest(), path.name)
    subprocess.run(["swiftc", "-module-cache-path", tmp / "modules", *sources, "-o", executable],
                   env=env, check=True)
    results = []
    for locale, language in LOCALES.items():
        results.append(subprocess.check_output(
            [executable, "-AppleLanguages", f"({language})", "-AppleLocale", locale, locale],
            env=env,
        ).decode("utf-8"))
    result = "".join(results)
    inputs = set()
    for row in result.splitlines():
        fields = row.split("\t")
        key = tuple(fields[:-1])
        if len(fields) < 4 or fields[1] not in LOCALES or key in inputs:
            raise ValueError(f"Invalid or duplicate fixture: {row}")
        inputs.add(key)
    return result


def main():
    global MAC
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--write", action="store_true", help="replace mac.tsv (default only checks)")
    parser.add_argument("--work-dir", type=Path, default=PROJECT / "build/parity",
                        help="temporary compiler directory within the Windows build tree")
    parser.add_argument("--mac", type=Path, default=MAC,
                        help="read-only Deadliner-Mac checkout (default: ../Deadliner-macOS)")
    args = parser.parse_args()
    MAC = args.mac.resolve()
    args.work_dir.resolve().relative_to((PROJECT / "build").resolve())
    args.work_dir.mkdir(exist_ok=True, parents=True)
    with tempfile.TemporaryDirectory(dir=args.work_dir) as tmp:
        result = generate(Path(tmp))
    if args.write:
        BASELINE.parent.mkdir(parents=True, exist_ok=True)
        BASELINE.write_bytes(result.encode("utf-8"))
    else:
        expected = BASELINE.read_text(encoding="utf-8")
        if expected != result:
            print("".join(difflib.unified_diff(expected.splitlines(True), result.splitlines(True),
                                              fromfile="mac.tsv", tofile="Foundation")))
            raise SystemExit("Review the source, locale and toolchain differences before updating.")
    print("Wrote" if args.write else "Verified", len(result.splitlines()), "cases")


if __name__ == "__main__":
    main()

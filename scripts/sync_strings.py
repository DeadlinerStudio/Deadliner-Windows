#!/usr/bin/env python3
"""把 Mac 版导出的文案表复制到应用资源：reference/strings/strings.json → src/main/resources/strings/strings.json。

Mac 重新导出参考图和文案后运行一次。同时写 strings-source.json，记下导出文件的修改时间和摘要；
StringsTest 会比对这两份，不一致时提醒重新运行本脚本。
用法（在仓库根目录下）：python3 scripts/sync_strings.py
"""
import datetime
import hashlib
import json
import pathlib
import shutil

repo = pathlib.Path(__file__).resolve().parent.parent
source = repo / "reference" / "strings" / "strings.json"
target_dir = repo / "src" / "main" / "resources" / "strings"
target_dir.mkdir(parents=True, exist_ok=True)
target = target_dir / "strings.json"

data = source.read_bytes()
json.loads(data)  # 不是合法 JSON 时直接报错
shutil.copyfile(source, target)
exported = datetime.datetime.fromtimestamp(source.stat().st_mtime).astimezone().isoformat(timespec="seconds")
meta = {
    "copiedFrom": "reference/strings/strings.json",
    "exportedAt": exported,
    "sha256": hashlib.sha256(data).hexdigest(),
    "entries": len(json.loads(data)),
}
(target_dir / "strings-source.json").write_text(json.dumps(meta, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
print(f"copied {meta['entries']} entries, exported {exported}")

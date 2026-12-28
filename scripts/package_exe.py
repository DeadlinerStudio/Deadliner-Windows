#!/usr/bin/env python3
"""Build one Windows x64 .exe from the portable ZIP in build/portable (packaging/exe/launcher.c explains what it does).

Needs MinGW-w64 (brew install mingw-w64). The result contains closed Lifi, like the ZIP: never upload or publish it.
"""
import argparse
import hashlib
import re
import subprocess
import sys
import tempfile
import zipfile
from pathlib import Path

PROJECT = Path(__file__).resolve().parents[1]
SOURCE = PROJECT / "packaging/exe"
TOOL = "x86_64-w64-mingw32-"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--zip", type=Path, help="portable ZIP; default: the only one in build/portable")
    parser.add_argument("--output-dir", type=Path, default=PROJECT / "build/exe")
    options = parser.parse_args()
    found = [options.zip] if options.zip else sorted((PROJECT / "build/portable").glob("Deadliner-Windows-*-x64.zip"))
    if len(found) != 1:
        sys.exit("Expected exactly one ZIP in build/portable; run packagePortableWindows or pass --zip.")
    package = found[0]
    match = re.fullmatch(r"Deadliner-Windows-(\d+)\.(\d+)\.(\d+)-x64\.zip", package.name)
    if not match:
        sys.exit(f"Unexpected ZIP name: {package.name}")
    recorded = (package.parent / "SHA256.txt").read_text(encoding="utf-8").split()
    content = package.read_bytes()
    if recorded[:2] != [hashlib.sha256(content).hexdigest(), package.name]:
        sys.exit("The ZIP does not match its SHA256.txt.")
    version = ".".join(match.groups())
    options.output_dir.mkdir(parents=True, exist_ok=True)
    target = options.output_dir / f"Deadliner-Windows-{version}-x64.exe"
    with tempfile.TemporaryDirectory() as folder:
        resources, stub = Path(folder, "launcher.o"), Path(folder, "launcher.exe")
        subprocess.run([TOOL + "windres", "-DVERSION_NUMBERS=" + ",".join(match.groups()) + ",0", f'-DVERSION_TEXT=\\"{version}\\"',
                        "launcher.rc", str(resources)], cwd=SOURCE, check=True)
        subprocess.run([TOOL + "gcc", "-std=c11", "-O2", "-Wall", "-Wextra", "-Werror", "-municode", "-mwindows", "-static", "-s",
                        "-Wl,--dynamicbase,--nxcompat,--high-entropy-va,--no-insert-timestamp", "launcher.c", str(resources), "-o", str(stub),
                        "-lcomctl32", "-lshell32", "-lshlwapi", "-lole32", "-luuid"], cwd=SOURCE, check=True)
        temporary = target.with_suffix(".tmp")
        temporary.write_bytes(stub.read_bytes() + content)
    # The result is still a readable ZIP, so check every file against its CRC before it replaces an older build.
    with zipfile.ZipFile(temporary) as archive:
        damaged = archive.testzip()
        if damaged:
            sys.exit(f"Damaged entry in the result: {damaged}")
        longest = max(len(name.split("/", 1)[1]) for name in archive.namelist())
        if longest > 150:
            sys.exit(f"A file name of {longest} characters does not fit the 150 that launcher.c leaves for it.")
    temporary.replace(target)
    digest = hashlib.sha256(target.read_bytes()).hexdigest()
    (options.output_dir / "SHA256.txt").write_text(f"{digest}  {target.name}\n", encoding="utf-8")
    print(f"{target}\n{target.stat().st_size} bytes\nSHA-256 {digest}")


if __name__ == "__main__":
    main()

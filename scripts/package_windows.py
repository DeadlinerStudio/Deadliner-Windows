#!/usr/bin/env python3
"""Build a local Windows x64 portable ZIP from Gradle's resolved application jars."""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
from pathlib import Path, PurePosixPath
from zipfile import ZIP_DEFLATED, BadZipFile, ZipFile, ZipInfo

from core_package import ASSETS, digest

PROJECT = Path(__file__).resolve().parents[1]
PACKAGING = PROJECT / "packaging"
REQUIRED_MODULES = set((PACKAGING / "windows-runtime-modules.txt").read_text().split())
CORE_PREVIEW_LIMITATIONS = {"jdk.localedata", "jdk.accessibility", "jdk.crypto.mscapi"}
LANGUAGE_RESOURCES = (
    "strings/strings.json", "strings/platform-overrides.json",
    "locale/english-regions.tsv", "locale/collation.tsv",
    "collation/mac-compat-fold.txt", "collation/mac-root-letters.txt", "collation/mac-root-symbols.txt",
    "collation/mac-zh-hans-han.txt", "collation/mac-zh-hans-phrases.txt", "collation/mac-search-fold.txt",
)
WINDOWS_ARCHES = {"amd64", "x86_64", "x64"}
DEV_PACKAGE = "com/deadliner/windows/dev/"
NATIVE_JAR_ENTRIES = {"com/sun/jna/win32-x86-64/jnidispatch.dll", "org/sqlite/native/Windows/x86_64/sqlitejdbc.dll"}


class PackageError(Exception):
    pass


def jdk_tool(home: Path, name: str) -> str:
    file = home / "bin" / (name + (".exe" if os.name == "nt" else ""))
    if not file.is_file():
        raise PackageError(f"{name} missing in the host JDK: {home}")
    return str(file)


def check_pe_header(source, name: str) -> None:
    header = source.read(64)
    if len(header) == 64 and header.startswith(b"MZ"):
        source.seek(struct.unpack_from("<I", header, 60)[0])
        if source.read(6) == b"PE\x00\x00\x64\x86":
            return
    raise PackageError(f"Expected a Windows AMD64 PE binary: {name}")


def require_pe_x64(path: Path) -> None:
    with path.open("rb") as source:
        check_pe_header(source, path.name)


def validate_runtime(runtime: Path, host_jdk: Path, *, locked_preview: bool = False) -> set[str]:
    release = dict(re.findall(r'^([A-Z_]+)="([^"]*)"', (runtime / "release").read_text(encoding="utf-8"), re.M))
    if not re.match(r"^21(?:[.+-]|$)", release.get("JAVA_VERSION", "")):
        raise PackageError("The supplied runtime must be JDK 21.")
    if "OS_NAME" in release and not release["OS_NAME"].lower().startswith("windows"):
        raise PackageError(f"Windows runtime required, got {release['OS_NAME']}")
    if "OS_ARCH" in release and release["OS_ARCH"].lower() not in WINDOWS_ARCHES:
        raise PackageError(f"Windows x64 runtime required, got {release['OS_ARCH']}")
    for path in ["bin/java.exe", "bin/javaw.exe", "bin/server/jvm.dll", "bin/awt.dll"]:
        require_pe_x64(runtime / path)
    listing = subprocess.check_output([
        jdk_tool(host_jdk, "jimage"), "list", "--include", "glob:**/module-info.class", str(runtime / "lib/modules")
    ], text=True, encoding="utf-8")
    modules = set(re.findall(r"^Module: (\S+)", listing, re.M))
    required = REQUIRED_MODULES | {"java.desktop", "java.sql", "java.net.http", "java.management"}
    missing = required - modules
    if missing and (not locked_preview or not missing <= CORE_PREVIEW_LIMITATIONS):
        raise PackageError("Windows runtime is missing modules: " + ", ".join(sorted(missing)))
    for module in required - missing:
        if not (runtime / "legal" / module / "LICENSE").is_file():
            raise PackageError(f"Missing runtime license: legal/{module}/LICENSE")
    # These are used by AWT, the Windows certificate store and the Java Access Bridge.
    binaries = {p.name.casefold(): p for p in (runtime / "bin").iterdir() if p.is_file()}
    libraries = ["fontmanager.dll", "jawt.dll"]
    if "jdk.crypto.mscapi" in modules:
        libraries.append("sunmscapi.dll")
    if "jdk.accessibility" in modules:
        libraries.append("windowsaccessbridge-64.dll")
    for name in libraries:
        if name not in binaries:
            raise PackageError(f"Missing native library in Windows runtime: bin/{name}")
        require_pe_x64(binaries[name])
    return missing


def verified_blob(cache: Path, checksum: str) -> Path:
    if not re.fullmatch(r"sha256:[0-9a-f]{64}", checksum):
        raise PackageError("Invalid SHA-256 in Core lock or manifest")
    blob = cache / checksum.split(":")[1]
    if digest(blob) != checksum:
        raise PackageError(f"Cached Core blob does not match its SHA-256: {blob.name}")
    return blob


def stage_locked_core_runtime(project: Path, root: Path, host_jdk: Path) -> None:
    """Use only the Windows runtime inside the verified OCI layer, including every original license."""
    lock = json.loads((project / "core-package.lock.json").read_bytes())
    cache = project / ".deadliner-core/packages"
    manifest = json.loads(verified_blob(cache, lock["manifest"]).read_bytes())
    if manifest["annotations"]["org.opencontainers.image.version"] != lock["version"]:
        raise PackageError("Core manifest version does not match core-package.lock.json")
    layers = [layer for layer in manifest["layers"]
              if layer.get("annotations", {}).get("org.opencontainers.image.title") == ASSETS["cli-windows"]]
    if len(layers) != 1:
        raise PackageError("Expected exactly one Windows x64 CLI layer in the pinned Core manifest")
    layer = layers[0]
    archive = verified_blob(cache, layer["digest"])
    if archive.stat().st_size != layer["size"]:
        raise PackageError("Core Windows layer size differs from the pinned manifest")
    with ZipFile(archive) as bundle:
        for entry in bundle.infolist():
            if entry.is_dir() or not entry.filename.startswith("deadliner/runtime/"):
                continue
            relative = PurePosixPath(entry.filename).relative_to("deadliner")
            if ".." in relative.parts or "\\" in entry.filename or ":" in entry.filename:
                raise PackageError(f"Invalid path in the pinned runtime: {entry.filename}")
            dest = root / relative
            dest.parent.mkdir(parents=True, exist_ok=True)
            with bundle.open(entry) as source, dest.open("xb") as target:
                shutil.copyfileobj(source, target)
    missing = validate_runtime(root / "runtime", host_jdk, locked_preview=True)
    template = (PACKAGING / "technical-preview.txt").read_text(encoding="utf-8")
    notice = template.format(core_version=lock["version"], manifest=lock["manifest"], layer=layer["digest"],
                             missing_modules=", ".join(sorted(missing)) or "(none)")
    (root / "TECHNICAL-PREVIEW.txt").write_bytes(notice.replace("\n", "\r\n").encode("utf-8-sig"))


def write_portable_readme(root: Path, version: str, project: Path = PROJECT) -> None:
    """The portable ZIP's own usage notes (trial data folder, unregistering, start-up diagnostics), as the preview has."""
    release = dict(re.findall(r'^([A-Z_]+)="([^"]*)"', (root / "runtime/release").read_text(encoding="utf-8"), re.M))
    lock = json.loads((project / "core-package.lock.json").read_bytes())
    template = (PACKAGING / "portable-readme.txt").read_text(encoding="utf-8")
    notice = template.format(version=version, java_version=release.get("JAVA_VERSION", "21"),
                             module_count=len(release.get("MODULES", "").split()), core_version=lock["version"])
    (root / "README.txt").write_bytes(notice.replace("\n", "\r\n").encode("utf-8-sig"))


def link_runtime(jmods: Path, output: Path, host: Path) -> None:
    missing = [m for m in sorted(REQUIRED_MODULES | {"java.base"}) if not (jmods / (m + ".jmod")).is_file()]
    if missing:
        raise PackageError("Windows JDK is missing jmods: " + ", ".join(missing))
    info = subprocess.check_output([jdk_tool(host, "jmod"), "describe", str(jmods / "java.base.jmod")], text=True)
    if not re.search(r"^platform windows-(?:amd64|x86_64|x64)$", info, re.M | re.I):
        raise PackageError("Supply the jmods directory of a Windows x64 JDK 21.")
    subprocess.run([jdk_tool(host, "jlink"), "--module-path", str(jmods), "--add-modules",
                    ",".join(sorted(REQUIRED_MODULES)), "--endian", "little", "--no-header-files",
                    "--no-man-pages", "--strip-java-debug-attributes", "--compress", "zip-6",
                    "--output", str(output)], check=True)


def metadata_only(archive: ZipFile) -> bool:
    # Empty KMP facade jars contain only a manifest, Kotlin metadata and licenses.
    # META-INF/services, multi-release classes and other resources must survive.
    if "META-INF/MANIFEST.MF" in archive.namelist():
        manifest = archive.read("META-INF/MANIFEST.MF").strip()
        if manifest.lower() != b"manifest-version: 1.0":
            return False  # For example, Class-Path in an otherwise empty jar can affect loading.
    return all(
        item.is_dir() or item.filename == "META-INF/MANIFEST.MF" or (
            item.filename.startswith("META-INF/") and (
                item.filename.endswith(".kotlin_module")
                or re.fullmatch(r"(LICENSE|LICENCE|NOTICE)([._-].*)?", Path(item.filename).name, re.I)
            )
        ) for item in archive.infolist()
    )


def stage_jars(app_jar: Path, jars: list[Path], app: Path, main_class: str) -> None:
    entry = main_class.replace(".", "/") + ".class"
    with ZipFile(app_jar) as archive:
        for resource in [entry, "icons/app-256.png", "fonts/Nunito-wght.ttf", "fonts/OFL-Nunito.txt", *LANGUAGE_RESOURCES]:
            if resource not in archive.namelist() or not archive.getinfo(resource).file_size:
                raise PackageError(f"Application jar is missing {resource}")
        if archive.read(entry)[:4] != b"\xca\xfe\xba\xbe":
            raise PackageError(f"Invalid application entry class: {entry}")
        # coreSmoke writes sample tasks into whatever data folder it finds; it must not reach a user's computer.
        for name in archive.namelist():
            if name.startswith(DEV_PACKAGE) and name.endswith(".class"):
                raise PackageError(f"Application jar contains a development entry point: {name}")
    native = app / "native"
    native.mkdir(parents=True)
    used: dict[str, Path] = {}
    skiko_natives = False
    missing_native_jars = NATIVE_JAR_ENTRIES.copy()
    for jar in [app_jar, *jars]:
        with ZipFile(jar) as archive:
            if jar.name.startswith("skiko-awt-runtime-all-"):
                if skiko_natives:
                    raise PackageError("Multiple skiko runtime-all jars on the classpath.")
                # Fail on a new artifact layout instead of discarding classes, resources, or notices.
                for info in archive.infolist():
                    name = info.filename
                    if not (info.is_dir() or name in {"META-INF/MANIFEST.MF", "icudtl.dat"} or re.fullmatch(
                        r"(libskiko-[a-z]+-[a-z0-9]+\.(?:so|dylib)|skiko-windows-[a-z0-9]+\.dll)(?:\.sha256)?", name
                    )):
                        raise PackageError(f"Unrecognized resource in {jar.name}: {name}")
                for name in ["skiko-windows-x64.dll", "icudtl.dat"]:
                    with archive.open(name) as source, (native / name).open("wb") as target:
                        shutil.copyfileobj(source, target)
                require_pe_x64(native / "skiko-windows-x64.dll")
                if not (native / "icudtl.dat").stat().st_size:
                    raise PackageError("Skiko ICU data is empty.")
                skiko_natives = True
                continue
            for entry in missing_native_jars.intersection(archive.namelist()):
                with archive.open(entry) as library:
                    check_pe_header(library, entry)
                missing_native_jars.remove(entry)
            if metadata_only(archive):
                continue
            key = jar.name.casefold()
            if key in used:
                raise PackageError(f"Two functional jars have the same Windows filename: {jar} and {used[key]}")
            used[key] = jar
        shutil.copyfile(jar, app / jar.name)
    if not skiko_natives:
        raise PackageError("The resolved classpath is missing skiko Windows native libraries.")
    if missing_native_jars:
        raise PackageError("Missing Windows native libraries in runtime jars: " + ", ".join(sorted(missing_native_jars)))


def write_zip(root: Path, destination: Path) -> None:
    with ZipFile(destination, "w", compression=ZIP_DEFLATED, compresslevel=6) as out:
        for path in sorted(p for p in root.rglob("*") if p.is_file()):
            name = path.relative_to(root.parent).as_posix()
            entry = ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            entry.create_system = 0
            entry.external_attr = 0x20
            entry.compress_type = ZIP_DEFLATED
            with path.open("rb") as source, out.open(entry, "w") as target:
                shutil.copyfileobj(source, target)


def extra_licenses(project: Path = PROJECT) -> list[tuple[str, Path]]:
    """License texts shared with the MSI (Gradle task stageAppResources): (name under licenses/, source file)."""
    entries = []
    for line in (project / "packaging/extra-licenses.txt").read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and not line.startswith("#"):
            name, _, source = line.partition("=")
            if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._-]*", name.strip()) or not source.strip():
                raise PackageError(f"Invalid entry in packaging/extra-licenses.txt: {line}")
            entries.append((name.strip(), project / source.strip()))
    return entries


def stage_application(root: Path, args: argparse.Namespace) -> None:
    jars = [Path(p) for p in args.jar_list.read_text(encoding="utf-8").splitlines() if p]
    signature = subprocess.check_output([jdk_tool(args.host_jdk, "javap"), "-public", "-classpath",
                                         str(args.application_jar), args.main_class], text=True)
    if not re.search(r"\bpublic static (?:final )?void main\(java\.lang\.String(?:\[\]|\.\.\.)\);", signature):
        raise PackageError(f"{args.main_class} has no public static void main(String[]) entry point")
    stage_jars(args.application_jar, jars, root / "app", args.main_class)
    shutil.copytree(PACKAGING / "windows", root, dirs_exist_ok=True)
    for file in ["Deadliner.cmd", "register-shortcut.ps1"]:
        path = root / file
        path.write_bytes(path.read_text(encoding="ascii").replace("\n", "\r\n").encode("ascii"))
    launch = [*args.jvm_arg, "-Dcompose.application.configure.swing.globals=true", "-Dskiko.library.path=app/native",
              "-cp", "app/*", args.main_class]
    (root / "launch.args").write_bytes(("\r\n".join(launch) + "\r\n").encode("ascii"))
    legal = root / "licenses"
    shutil.copytree(PACKAGING / "resources/common/licenses", legal)
    for name, source in extra_licenses():
        shutil.copyfile(source, legal / name)
    # Give each jar its own directory so multiple notices named LICENSE coexist.
    for jar in jars:
        with ZipFile(jar) as archive:
            for file in archive.namelist():
                leaf = Path(file).name
                if file.startswith("META-INF/") and re.fullmatch(r"(LICENSE|LICENCE|NOTICE)([._-].*)?", leaf, re.I):
                    relative = PurePosixPath(file).relative_to("META-INF")
                    if ".." in relative.parts or any("\\" in p or ":" in p for p in relative.parts):
                        raise PackageError(f"Invalid notice path in {jar.name}: {file}")
                    target = legal / "dependencies" / jar.stem / relative
                    notice = archive.read(file)
                    if target.exists() and target.read_bytes() != notice:
                        target = target.with_name(leaf + "-" + hashlib.sha256(notice).hexdigest()[:12])
                    target.parent.mkdir(parents=True, exist_ok=True)
                    target.write_bytes(notice)


def build(args: argparse.Namespace) -> None:
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9._+-]*", args.version):
        raise PackageError("Invalid application version for the archive name.")
    name = f"Deadliner-Windows-{args.version}-x64"
    if args.locked_core_preview:
        name += "-technical-preview-core-runtime"
    args.output_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".staging-", dir=args.output_dir) as tmp:
        root = Path(tmp) / name
        root.mkdir()
        runtime = root / "runtime"
        if args.locked_core_preview:
            stage_locked_core_runtime(PROJECT, root, args.host_jdk)
        elif args.windows_runtime:
            validate_runtime(args.windows_runtime, args.host_jdk)
            shutil.copytree(args.windows_runtime, runtime)
        else:
            link_runtime(args.windows_jmods or (args.windows_jdk / "jmods"), runtime, args.host_jdk)
            validate_runtime(runtime, args.host_jdk)
        stage_application(root, args)
        if not args.locked_core_preview:
            write_portable_readme(root, args.version)
        archive = Path(tmp) / (name + ".zip")
        write_zip(root, archive)
        destination = args.output_dir / archive.name
        # The checksum file travels with the ZIP. A relative filename lets it be verified
        # after moving either package, including a technical preview, to another machine.
        checksum = Path(tmp) / "SHA256.txt"
        sha256 = digest(archive).removeprefix("sha256:")
        checksum.write_bytes(f"{sha256}  {archive.name}\n".encode("ascii"))
        os.replace(archive, destination)
        os.replace(checksum, args.output_dir / checksum.name)
        print(f"Built {destination} ({destination.stat().st_size:,} bytes, SHA-256 {sha256})")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    source = parser.add_mutually_exclusive_group(required=True)
    for option in ["--windows-jdk", "--windows-jmods", "--windows-runtime"]:
        source.add_argument(option, type=Path)
    source.add_argument("--locked-core-preview", action="store_true",
                        help="Build a separately labeled technical preview from the pinned local CLI package")
    parser.add_argument("--host-jdk", type=Path, required=True)
    parser.add_argument("--application-jar", type=Path, required=True)
    parser.add_argument("--jar-list", type=Path, required=True)
    parser.add_argument("--version", required=True)
    parser.add_argument("--output-dir", type=Path, required=True)
    parser.add_argument("--main-class", required=True)
    parser.add_argument("--jvm-arg", action="append", default=[])
    args = parser.parse_args()
    try:
        build(args)
    except (PackageError, ValueError, OSError, subprocess.CalledProcessError, BadZipFile, KeyError) as error:
        parser.exit(1, f"Windows packaging failed: {error}\n")


if __name__ == "__main__":
    main()

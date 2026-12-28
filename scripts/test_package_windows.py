"""Regression cases for Windows library selection and package validation."""
import argparse
import hashlib
import json
import struct
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch
from zipfile import ZipFile

import package_windows as pack


def write_jar(path, entries):
    path.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(path, "w") as archive:
        for name, value in entries.items():
            archive.writestr(name, value)
    return path


def native(machine=0x8664):
    header = bytearray(80)
    header[:2] = b"MZ"
    struct.pack_into("<I", header, 60, 64)
    header[64:68] = b"PE\0\0"
    struct.pack_into("<H", header, 68, machine)
    return header


class PortableWindowsTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.main = "com.deadliner.windows.MainKt"
        self.app = write_jar(self.root / "Deadliner.jar", {
            self.main.replace(".", "/") + ".class": b"\xca\xfe\xba\xbe",
            "icons/app-256.png": b"icon", "fonts/Nunito-wght.ttf": b"font",
            "fonts/OFL-Nunito.txt": b"license", **dict.fromkeys(pack.LANGUAGE_RESOURCES, b"data"),
        })
        self.skiko = write_jar(self.root / "skiko-awt-runtime-all-test.jar", {
            "skiko-windows-x64.dll": native(), "icudtl.dat": b"data", "libskiko-macos-arm64.dylib": b"macOS",
        })

    def test_functional_jar_survives_metadata_collision_and_only_x64_skiko_is_staged(self):
        empty = write_jar(self.root / "facade/runtime.jar", {"META-INF/abc.kotlin_module": b"x", "META-INF/LICENSE.txt": b"license"})
        full = write_jar(self.root / "actual/runtime.jar", {"androidx/compose/runtime/Composer.class": b"implementation"})
        target = self.root / "app"
        support = write_jar(self.root / "support.jar", {entry: native() for entry in pack.NATIVE_JAR_ENTRIES})
        pack.stage_jars(self.app, [empty, full, self.skiko, support], target, self.main)
        self.assertEqual(full.read_bytes(), (target / "runtime.jar").read_bytes())
        self.assertEqual({"skiko-windows-x64.dll", "icudtl.dat"}, {f.name for f in (target / "native").iterdir()})
        self.assertFalse((target / self.skiko.name).exists())

    def test_case_insensitive_collision_preserves_services_and_fails(self):
        service = write_jar(self.root / "service/SHARED.jar", {"META-INF/services/example.Api": b"example.Impl"})
        full = write_jar(self.root / "actual/shared.jar", {"example/Impl.class": b"class"})
        with self.assertRaisesRegex(pack.PackageError, "Two functional jars"):
            pack.stage_jars(self.app, [self.skiko, service, full], self.root / "app", self.main)

    def test_missing_entry_or_non_x64_pe_fails(self):
        with self.assertRaisesRegex(pack.PackageError, "missing.*Missing.class"):
            pack.stage_jars(self.app, [self.skiko], self.root / "app", "example.Missing")
        wrong = self.root / "javaw.exe"
        wrong.write_bytes(native(0xaa64))
        with self.assertRaisesRegex(pack.PackageError, "AMD64"):
            pack.require_pe_x64(wrong)

    def test_missing_or_empty_locale_and_search_data_blocks_packaging(self):
        with ZipFile(self.app) as app:
            entries = {name: app.read(name) for name in app.namelist()}
        for resource in ("locale/english-regions.tsv", "locale/collation.tsv",
                         "collation/mac-zh-hans-phrases.txt", "collation/mac-search-fold.txt"):
            for value in (None, b""):
                with self.subTest(resource=resource, value=value):
                    contents = dict(entries)
                    if value is None:
                        contents.pop(resource)
                    else:
                        contents[resource] = value
                    broken = write_jar(self.root / "broken.jar", contents)
                    with self.assertRaisesRegex(pack.PackageError, "missing " + resource):
                        pack.stage_jars(broken, [self.skiko], self.root / "app", self.main)

    def test_missing_database_dll_fails_before_zip_is_written(self):
        with self.assertRaisesRegex(pack.PackageError, "Missing Windows native libraries.*sqlitejdbc.dll"):
            pack.stage_jars(self.app, [self.skiko], self.root / "app", self.main)

    def test_build_writes_fresh_checksum_next_to_each_archive(self):
        for preview in (False, True):
            with self.subTest(preview=preview):
                output = self.root / ("preview" if preview else "portable")
                output.mkdir()
                (output / "SHA256.txt").write_text("stale", encoding="ascii")
                args = argparse.Namespace(version="0.1.0", locked_core_preview=preview, output_dir=output,
                                          windows_runtime=self.root / "runtime", host_jdk=self.root)
                args.windows_runtime.mkdir(exist_ok=True)
                def stage(root, _):
                    (root / "fixture.bin").write_bytes(b"synthetic release")
                with patch.object(pack, "stage_application", stage), patch.object(pack, "validate_runtime"), \
                        patch.object(pack, "stage_locked_core_runtime"), patch.object(pack, "write_portable_readme"):
                    pack.build(args)
                archive, = list(output.glob("*.zip"))
                sha = hashlib.sha256(archive.read_bytes()).hexdigest()
                self.assertEqual(f"{sha}  {archive.name}\n", (output / "SHA256.txt").read_text(encoding="ascii"))

    def test_dev_entry_points_are_not_packaged(self):
        """Full check windows-native-packaging/5: CoreSmokeKt writes sample tasks into the data folder it finds."""
        with ZipFile(self.app) as app:
            entries = {name: app.read(name) for name in app.namelist()}
        entries["com/deadliner/windows/dev/CoreSmokeKt.class"] = b"\xca\xfe\xba\xbe"
        leaky = write_jar(self.root / "leaky.jar", entries)
        support = write_jar(self.root / "support.jar", {entry: native() for entry in pack.NATIVE_JAR_ENTRIES})
        with self.assertRaisesRegex(pack.PackageError, "development entry point.*CoreSmokeKt"):
            pack.stage_jars(leaky, [self.skiko, support], self.root / "app", self.main)

    def test_zip_and_msi_share_the_extra_license_list(self):
        """Full check windows-native-packaging/4: the CLI's GPL text and the font license ship in both packages."""
        names = {name: source for name, source in pack.extra_licenses()}
        self.assertEqual({"CLI-GPL-3.0.txt", "OFL-Nunito.txt"}, set(names))
        self.assertEqual(pack.PROJECT / ".deadliner-core/cli-windows/CLI-LICENSE", names["CLI-GPL-3.0.txt"])
        gradle = (pack.PROJECT / "build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn('file("packaging/extra-licenses.txt")', gradle)
        self.assertIn("appResourcesRootDir.set(generatedAppResources)", gradle)

    def test_release_file_cannot_hide_missing_modules_in_image(self):
        runtime = self.root / "runtime"
        (runtime / "bin/server").mkdir(parents=True)
        for file in ("bin/java.exe", "bin/javaw.exe", "bin/awt.dll", "bin/server/jvm.dll"):
            (runtime / file).write_bytes(native())
        (runtime / "release").write_text('JAVA_VERSION="21.0.13"\nMODULES="' + " ".join(pack.REQUIRED_MODULES) + '"\n')
        host = self.root / "host/bin"
        host.mkdir(parents=True)
        (host / ("jimage.exe" if pack.os.name == "nt" else "jimage")).touch()
        with patch.object(pack.subprocess, "check_output", return_value="Module: java.desktop\n"):
            with self.assertRaisesRegex(pack.PackageError, "missing modules: .*jdk.accessibility"):
                pack.validate_runtime(runtime, host.parent)
            with self.assertRaisesRegex(pack.PackageError, "missing modules: .*jdk.unsupported"):
                pack.validate_runtime(runtime, host.parent, locked_preview=True)

    def make_preview_cache(self):
        cache = self.root / ".deadliner-core/packages"
        cache.mkdir(parents=True)
        raw = write_jar(self.root / "vendor.zip", {
            "deadliner/runtime/release": b"original release\n",
            "deadliner/runtime/lib/modules": b"original modules\x00",
            "deadliner/app/cli.jar": b"CLI code",
        }).read_bytes()

        def cache_bytes(data):
            sha = hashlib.sha256(data).hexdigest()
            path = cache / sha
            path.write_bytes(data)
            return "sha256:" + sha, path

        layer, layer_file = cache_bytes(raw)
        version = "test-version"
        manifest, manifest_file = cache_bytes(json.dumps({
            "annotations": {"org.opencontainers.image.version": version},
            "layers": [{"digest": layer, "size": len(raw),
                        "annotations": {"org.opencontainers.image.title": "deadliner-windows-x64.zip"}}],
        }).encode())
        (self.root / "core-package.lock.json").write_text(json.dumps({"version": version, "manifest": manifest}))
        return manifest_file, layer_file

    def test_preview_rejects_changes_to_either_pinned_blob(self):
        files = self.make_preview_cache()
        for file in files:
            with self.subTest(blob=file.name):
                original = file.read_bytes()
                file.write_bytes(original + b"modified")
                with self.assertRaisesRegex(pack.PackageError, "does not match its SHA-256"):
                    pack.stage_locked_core_runtime(self.root, self.root / "preview", self.root / "host")
                file.write_bytes(original)

    def test_preview_preserves_locked_runtime_and_marks_its_limitations(self):
        manifest, layer = self.make_preview_cache()
        preview = self.root / "preview"
        with patch.object(pack, "validate_runtime", return_value=pack.CORE_PREVIEW_LIMITATIONS) as validator:
            pack.stage_locked_core_runtime(self.root, preview, self.root / "host")
        validator.assert_called_once_with(preview / "runtime", self.root / "host", locked_preview=True)
        self.assertEqual((preview / "runtime/lib/modules").read_bytes(), b"original modules\x00")
        self.assertEqual((preview / "runtime/release").read_bytes(), b"original release\n")
        self.assertFalse((preview / "app").exists())
        notice = (preview / "TECHNICAL-PREVIEW.txt").read_text(encoding="utf-8-sig")
        for part in [manifest.name, layer.name, "test-version", *pack.CORE_PREVIEW_LIMITATIONS]:
            self.assertIn(part, notice)

    def test_portable_zip_explains_trial_folder_unregistering_and_diagnostics(self):
        portable = self.root / "portable"
        (portable / "runtime").mkdir(parents=True)
        (portable / "runtime/release").write_text('JAVA_VERSION="21.0.13"\nMODULES="java.base java.desktop jdk.crypto.mscapi"\n')
        (self.root / "core-package.lock.json").write_text(json.dumps({"version": "core-test-version"}))
        pack.write_portable_readme(portable, "9.8.7", project=self.root)
        raw = (portable / "README.txt").read_bytes()
        self.assertTrue(raw.startswith(b"\xef\xbb\xbf"))
        self.assertNotIn(b"\n", raw.replace(b"\r\n", b""))
        notice = raw.decode("utf-8-sig")
        for part in ["Deadliner for Windows 9.8.7", "Java 21.0.13，3 个模块", "core-test-version",
                     "Deadliner-Windows-9.8.7-x64.zip", "$env:DEADLINER_DATA_DIR", ".\\Deadliner.cmd",
                     "powershell -ExecutionPolicy Bypass -File .\\register-shortcut.ps1 -Remove",
                     ".\\runtime\\bin\\java.exe '@launch.args' --unregister", "chcp 65001", "$env:DEADLINER_LOG_CONSOLE", "com.deadliner.windows",
                     "%TEMP%\\Deadliner-startup-error.log", "Diagnostics\\deadliner-diagnostics.log"]:
            self.assertIn(part, notice)
        self.assertNotRegex(notice, r"[{}]")


if __name__ == "__main__":
    unittest.main()

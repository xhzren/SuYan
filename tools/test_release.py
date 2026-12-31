"""Offline release guards. Never contact GitHub, read secrets or publish a test release."""
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

from tools import release


class ReleaseTest(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.files = [Path(tmp.name) / name for name in ("SuYan-1.0.0.apk", "SuYan-1.0.0.apk.sha256")]
        for f in self.files:
            f.write_bytes(f.name.encode())
        self.assets = [
            dict(state="uploaded", name=f.name, size=f.stat().st_size, digest="sha256:" + release.digest(f))
            for f in self.files
        ]

    def check(self, assets):
        with patch.object(release, "output", return_value=json.dumps({"assets": assets})):
            return release.confirm_assets("v1.0.0", self.files, timeout=0)

    def test_transcription_requires_exact_model_and_all_engines(self):
        source = release.ROOT / "speech/src/main"
        with zipfile.ZipFile(self.files[0], "w") as apk:
            for folder, prefix in (("assets", "assets"), ("jniLibs", "lib")):
                for path in (source / folder).rglob("*"):
                    if path.is_file():
                        apk.write(path, prefix + "/" + path.relative_to(source / folder).as_posix())
            release.verify_speech_files(apk)
            with patch.object(apk, "read", return_value=b"truncated"), self.assertRaisesRegex(SystemExit, "silero_vad"):
                release.verify_speech_files(apk)
            with patch.object(apk, "namelist", return_value=[n for n in apk.namelist() if "x86/" not in n]), \
                    self.assertRaisesRegex(SystemExit, "x86/"):
                release.verify_speech_files(apk)

    def test_translation_requires_worker_and_does_not_ship_model(self):
        source = release.ROOT / "app/src/main"
        with zipfile.ZipFile(self.files[0], "w") as apk:
            apk.write(source / "assets/licenses/llama.cpp.txt", "assets/licenses/llama.cpp.txt")
            for path in (source / "assets/licenses/hy-mt").glob("*.txt"):
                apk.write(path, "assets/licenses/hy-mt/" + path.name)
            for path in (source / "jniLibs/arm64-v8a").glob("*.so"):
                apk.write(path, "lib/arm64-v8a/" + path.name)
            release.verify_translation_files(apk)
            with patch.object(apk, "namelist", return_value=[n for n in apk.namelist() if "subtitle" not in n]), self.assertRaisesRegex(SystemExit, "libsubtitle_mt"):
                release.verify_translation_files(apk)
            apk.writestr("test.gguf", b"")
            with self.assertRaisesRegex(SystemExit, "禁止"):
                release.verify_translation_files(apk)

    def test_both_assets_must_finish(self):
        self.assertEqual(self.check(self.assets)["assets"], self.assets)
        with self.assertRaises(SystemExit):
            self.check(self.assets[:1])
        self.assets[1]["state"] = "starter"
        with self.assertRaises(SystemExit):
            self.check(self.assets)

    def test_remote_file_cannot_differ(self):
        for changed in ({"size": 888}, {"digest": "sha256:wrong"}):
            with self.assertRaises(SystemExit):
                self.check([dict(self.assets[0], **changed), self.assets[1]])

    def test_existing_tag_stops_before_writes(self):
        with patch.object(release, "check_source"), patch.object(release, "output", return_value="existing"), \
                patch.object(release, "publish_files") as upload, patch.object(release.sp, "run") as command:
            with self.assertRaisesRegex(SystemExit, "同名标签"):
                release.publish("abcd", "1.0.0", 99, *self.files, "test")
            upload.assert_not_called()
            command.assert_not_called()

    def test_version_code_must_increase(self):
        with patch.object(release, "check_source"), \
                patch.object(release, "output", side_effect=["", "v0.9.0", "  versionCode 22"]), \
                patch.object(release, "publish_files") as upload, patch.object(release.sp, "run") as command:
            with self.assertRaisesRegex(SystemExit, "versionCode"):
                release.publish("abcd", "1.0.0", 22, *self.files, "test")
            upload.assert_not_called()
            self.assertEqual(command.call_args.args[0][:2], ["git", "fetch"])

    @patch("builtins.print")
    def test_release_links_to_verified_commit(self, _print):
        commit = "a" * 40
        base = f"https://raw.githubusercontent.com/{release.REPO}/{'b' * 40}"
        result = dict(draft=False, prerelease=False, body=base, html_url="release")
        with patch.object(release, "check_source") as source, \
                patch.object(release, "output", side_effect=["", "v0.9.0", "versionCode 22", commit]), \
                patch.object(release, "publish_files", return_value=base), \
                patch.object(release.sp, "run") as command, patch.object(release, "confirm_assets", return_value=result):
            release.publish(commit, "1.0.0", 23, *self.files, "test")
            self.assertEqual(source.call_count, 2)
            argv = command.call_args.args[0]
            self.assertEqual(argv[:4], ["gh", "release", "create", "v1.0.0"])
            self.assertEqual(argv[argv.index("--target") + 1], commit)
            for f in self.files:
                self.assertIn(f"{base}/{f.name}", command.call_args.kwargs["input"].decode())


if __name__ == "__main__":
    unittest.main()

import tempfile
import unittest
from pathlib import Path

from create_update_manifest import create_manifest, split_notes


NOTES = """## 繁體中文
更新內容。
## English
Added English support.
## 廣東話
更新咗。
## 简体中文
更新内容。
"""


class UpdateManifestTest(unittest.TestCase):
    def test_one_description_per_language_and_legacy_fallback(self):
        with tempfile.TemporaryDirectory() as tmp:
            apk = Path(tmp) / "tv.apk"
            apk.write_bytes(b"test")
            gradle = Path(tmp) / "build.gradle.kts"
            gradle.write_text('versionName = "4.1.0-beta.2"\nversionCode = 1055\n')
            result = create_manifest(apk, gradle, "owner/tv", "v4.1.0-beta.2", NOTES)
        self.assertEqual("更新內容。", result["notes"])
        self.assertEqual({
            "zh-Hant": "更新內容。", "en": "Added English support.",
            "yue-HK": "更新咗。", "zh-Hans": "更新内容。",
        }, result["notesI18n"])

    def test_legacy_notes_still_work(self):
        self.assertEqual({}, split_notes("## 今次更新\n修復部分問題。"))

    def test_missing_empty_or_duplicate_languages_are_rejected(self):
        for bad in (NOTES.split("## 简体中文")[0], NOTES.replace("Added English support.", ""),
                    NOTES + "## English\nAgain.", NOTES.replace("English", "Other")):
            with self.subTest(notes=bad), self.assertRaises(ValueError):
                split_notes(bad)


if __name__ == "__main__":
    unittest.main()

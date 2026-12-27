from datetime import date
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from tools import check_release_metadata as c


class ReleaseMetadataTests(unittest.TestCase):
    def test_source_changelog_layout_keeps_current_and_historical_language_identity(self):
        self.assertEqual((("CHANGELOG.md", "简体中文"), ("CHANGELOG_EN.md", "English")),
                         c.source_changelogs({"README.md", "CHANGELOG.md", "CHANGELOG_EN.md"}))
        self.assertEqual((("CHANGELOG_CN.md", "简体中文"), ("CHANGELOG.md", "English")),
                         c.source_changelogs({"CHANGELOG.md", "CHANGELOG_CN.md"}))
        for paths in (set(), {"CHANGELOG.md"}, {"CHANGELOG.md", "CHANGELOG_EN.md", "CHANGELOG_CN.md"}):
            with self.subTest(paths=paths), self.assertRaisesRegex(ValueError, "missing or ambiguous"):
                c.source_changelogs(paths)

    def test_current_tree_passes(self):
        errors = c.check(require_tag=False)
        self.assertEqual(errors, [], errors)

    def test_gradle_version_uses_calver_after_legacy_releases(self):
        code, name = c.parse_gradle_version()
        self.assertGreater(code, 316)
        self.assertIsNotNone(c.CALVER.fullmatch(name))

    def test_numeric_order_spans_legacy_corrections_rcs_months_and_years(self):
        tags = ["r14.27.11", "r14.27.11-313", "r14.27.13", "r2612.1",
                "r2612.9", "r2612.10-rc2", "r2612.10-rc10", "r2612.10", "r2701.1"]
        self.assertEqual(tags, sorted(reversed(tags), key=c.tag_order))
        for invalid in ("r2600.1", "r2613.1", "r2612.0", "r2612.01", "r2612.1-317", "r2612.1-rc0"):
            with self.subTest(tag=invalid), self.assertRaises(ValueError):
                c.tag_order(invalid)

    def test_only_stable_releases_advance_the_monthly_sequence(self):
        for previous, version, day in (
            ("r14.27.13", "r2612.1", date(2026, 12, 2)),
            ("r2612.9", "r2612.10-rc2", date(2026, 12, 15)),
            ("r2612.9", "r2612.10", date(2026, 12, 31)),
            ("r2612.10", "r2701.1", date(2027, 1, 1)),
            ("r2701.1", "r2702.1", date(2027, 2, 1)),
        ):
            c.check_release_sequence(version, previous, day)
        for version in ("r2612.11", "r2701.2", "r2611.1"):
            with self.subTest(version=version), self.assertRaises(ValueError):
                c.check_release_sequence(version, "r2612.9", date(2027, 1, 1))

    def check_fixture(self, changelog: str) -> list[str]:
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            for name in ("README.md", "README_EN.md"):
                (root / name).write_text("Current release: `r14.22.7` (versionCode 230)", encoding="utf-8")
            for name in ("CHANGELOG_EN.md", "CHANGELOG.md"):
                (root / name).write_text(changelog, encoding="utf-8")
            with patch.object(c, "REPO_ROOT", root), patch.object(c, "parse_gradle_version", return_value=(230, "r14.22.7")):
                return c.check()

    def test_current_section_and_older_versions_pass(self):
        self.assertEqual([], self.check_fixture(
            "## r14.22.7 — 2026-10-09\nversionCode 230.\nChanges.\n"
            "## r14.21.9\nversionCode 218.\n"))

    def test_stale_first_release_cannot_pass_by_mentioning_current_version_later(self):
        errors = self.check_fixture(
            "## r14.22.6\nversionCode 229.\n"
            "## r14.22.7\nversionCode 230.\n")
        self.assertTrue(any("first release heading" in error for error in errors))

    def test_old_section_code_does_not_validate_current_release(self):
        errors = self.check_fixture(
            "## r14.22.7\nversionCode 229.\n"
            "## r14.21.9\nversionCode 230.\n")
        self.assertTrue(any("must declare versionCode" in error for error in errors))

    def test_incidental_number_is_not_a_version_code_declaration(self):
        errors = self.check_fixture("## r14.22.7\n230 tests pass.\n")
        self.assertTrue(any("must declare versionCode" in error for error in errors))

    def test_duplicate_current_headings_fail(self):
        errors = self.check_fixture("## r14.22.7\nversionCode 230.\n" * 2)
        self.assertTrue(any("exactly one heading" in error for error in errors))

    def test_multiple_version_code_declarations_fail(self):
        errors = self.check_fixture("## r14.22.7\nversionCode 230; versionCode 229.\n")
        self.assertTrue(any("exactly once" in error for error in errors))

    def test_unrelated_heading_ends_current_release_section(self):
        errors = self.check_fixture("## r14.22.7\nChanges.\n## Build notes\nversionCode 230.\n")
        self.assertTrue(any("must declare versionCode" in error for error in errors))

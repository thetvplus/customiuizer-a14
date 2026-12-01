#!/usr/bin/env python3
"""Promote reviewed bilingual Unreleased entries into one aligned release commit.

This command only edits source metadata; it never commits, pushes, tags or
publishes. Release notes are subsequently rendered from these exact sections.
"""
from __future__ import annotations

import argparse
import json
from datetime import UTC, date, datetime
from pathlib import Path
import re
import sys

try:
    from tools.check_release_metadata import (CALVER, CURRENT_CHANGELOGS, SOURCE_TAG, changelog_sections,
                                        check_release_sequence, source_tag, source_version, tag_order)
except ModuleNotFoundError:
    from check_release_metadata import (CALVER, CURRENT_CHANGELOGS, SOURCE_TAG, changelog_sections,
                                        check_release_sequence, source_tag, source_version, tag_order)

ROOT = Path(__file__).resolve().parents[1]


def require(condition: bool, message: str) -> None:
    if not condition:
        raise ValueError(message)


def plan(root: Path, version: str, code: int, release_date: date, *,
         supersede: str | None = None, base_version: str | None = None,
         notes_base: str | None = None) -> dict[Path, str]:
    gradle = root / "app/build.gradle.kts"
    source = gradle.read_text(encoding="utf-8")
    previous, previous_code = source_version(source)
    require((supersede is None) == (base_version is None), "supersede and base-version must be selected together")
    policy_path = root / "tools/release-policy.json"
    policy = json.loads(policy_path.read_text(encoding="utf-8")) if policy_path.is_file() else {}
    target = policy.get("release_target", {})
    transition = (previous == target.get("unpublished_source") and version == target.get("version_name")
                  and notes_base == policy.get("cumulative_releases", {}).get(version, {}).get("notes_base")
                  and notes_base is not None)
    tag = source_tag(version, code, policy)
    previous_tag = source_tag(previous, previous_code, policy)
    if supersede is not None:
        require(supersede == previous_tag, "Only the current release may be superseded")
        require(tag_order(base_version) < tag_order(previous_tag), "base-version must precede the superseded release")
    require(tag_order(tag) > tag_order(previous_tag) or transition, "versionName must increase unless policy designates a correction or unpublished trial")
    require(previous_code < code <= 2_100_000_000, "versionCode must increase within the Android limit")
    if version == target.get("version_name"):
        require(code == target["version_code"], "versionCode differs from the designated candidate")
    require(notes_base is None or supersede is None, "notes-base preserves history and cannot be combined with supersede")
    if notes_base is not None:
        require(tag_order(notes_base) < tag_order(tag), "notes-base must precede the candidate")
        configured = policy.get("cumulative_releases", {}).get(version)
        require(configured == {"notes_base": notes_base}, "notes-base must match the explicit cumulative policy")
    changes = {gradle: source.replace(f'val lastVersionName = "{previous}"', f'val lastVersionName = "{version}"')
               .replace(f"val lastVersion = {previous_code}\n", f"val lastVersion = {code}\n")}
    if CALVER.fullmatch(version) and policy_path.is_file():
        policy["release_target"] = {"version_name": version, "version_code": code}
        changes[policy_path] = json.dumps(policy, ensure_ascii=False, indent=2) + "\n"
    if source_version(changes[gradle]) != (version, code):
        raise ValueError("Unable to update Gradle version declarations")
    for filename in ("README.md", "README_EN.md"):
        path = root / filename
        text = path.read_text(encoding="utf-8")
        pattern = re.escape(f"`{previous}`") + r"([^\n]*?\bversionCode )" + str(previous_code) + r"\b"
        text, count = re.subn(pattern, lambda match: f"`{version}`{match[1]}{code}", text)
        require(count == 1, f"{filename} current release declaration must be unique")
        changes[path] = text

    for filename, language in CURRENT_CHANGELOGS:
        chinese = language == "简体中文"
        heading = "未发布" if chinese else "Unreleased"
        path = root / filename
        text = path.read_text(encoding="utf-8")
        previous_stable = previous_tag
        if "-rc" in previous_tag:
            previous_stable = next((tag for tag, _ in changelog_sections(text) if "-rc" not in tag), "")
            require(bool(previous_stable), "Missing stable release before the RC")
        if CALVER.fullmatch(version):
            check_release_sequence(version, previous_stable, release_date)
        baseline = notes_base or base_version or previous_stable
        intro = f"自 {baseline} 起的变更：" if chinese else f"Changes since {baseline}:"
        matches = list(re.finditer(rf"^## {heading}\s*$", text, re.M))
        require(len(matches) == 1, f"{filename} needs one {heading} section")
        match = matches[0]
        next_heading = re.search(r"^## ", text[match.end():], re.M)
        end = match.end() + next_heading.start() if next_heading else len(text)
        body = text[match.end():end].strip()
        require(re.search(r"^[-*] \S", body, re.M) is not None, f"{filename} {heading} needs reviewed change entries")
        require("versionCode" not in body, f"{filename} {heading} must not contain a versionCode declaration")
        require(not re.search(rf"^## {re.escape(tag)}(?=\s|$)", text, re.M), f"{filename} already contains {tag}")
        history = text[end:]
        if notes_base is not None or supersede is not None:
            releases = list(re.finditer(rf"^## ({SOURCE_TAG.pattern})(?=\s|$)[^\n]*", history, re.M))
        if notes_base is not None:
            require(any(item[1] == notes_base for item in releases), f"{filename} notes baseline must remain in history")
            if transition:
                require(releases and releases[0][1] == previous_tag, f"{filename} unpublished trial must be the current section")
                require(len(releases) >= 2, f"{filename} historical releases must be retained")
                history = history[releases[1].start():]
        if supersede is not None:
            require(len(releases) >= 2 and releases[0][1] == supersede and releases[1][1] == base_version,
                    f"{filename} base-version must be the immediately preceding retained release")
            require(sum(item[1] == supersede for item in releases) == 1,
                    f"{filename} superseded release must be unique")
            user_heading = "用户变化" if chinese else "User changes"
            engineering_heading = "工程说明" if chinese else "Engineering notes"
            require(f"### {user_heading}\n" in body and f"### {engineering_heading}\n" in body,
                    f"{filename} consolidation needs reviewed cumulative user changes and engineering notes")
            history = history[releases[1].start():]
        section = (f"## {heading}\n\n## {tag} — {release_date.isoformat()}\n\n"
                   f"versionCode {code}{'。' if chinese else '.'} {intro}\n\n{body}\n\n")
        changes[path] = text[:match.start()] + section + history
    return changes


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--version", required=True)
    parser.add_argument("--code", type=int, required=True)
    parser.add_argument("--date", type=date.fromisoformat, default=datetime.now(UTC).date())
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--supersede", help="Explicitly replace the current Changelog section with reviewed cumulative entries")
    parser.add_argument("--base-version", help="Previous retained release used by the cumulative entries")
    parser.add_argument("--notes-base", help="Explicit cumulative notes baseline; preserve every published history section")
    args = parser.parse_args()
    try:
        changes = plan(ROOT, args.version, args.code, args.date, supersede=args.supersede, base_version=args.base_version,
                       notes_base=args.notes_base)
        # Validate every input before writing the release changes.
        for path, text in changes.items():
            if not args.dry_run:
                path.write_text(text, encoding="utf-8", newline="\n")
            print(("Would update " if args.dry_run else "Updated ") + path.relative_to(ROOT).as_posix())
    except (OSError, ValueError) as error:
        print(f"prepare_release: {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

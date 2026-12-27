#!/usr/bin/env python3
"""Check that README, CHANGELOG and Gradle version metadata stay aligned."""
from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
from datetime import date
from pathlib import Path

REPO_ROOT = Path(__file__).resolve().parents[1]
GRADLE = REPO_ROOT / "app" / "build.gradle.kts"
POLICY = json.loads((REPO_ROOT / "tools/release-policy.json").read_text(encoding="utf-8"))
LEGACY = r"r14\.[0-9]+\.[0-9]+"
MONTHLY = re.compile(r"r([0-9]{2}(?:0[1-9]|1[0-2]))")
CALVER = re.compile(rf"{MONTHLY.pattern}(?:\.([1-9][0-9]*)(?:-rc([1-9][0-9]*))?)?")
VERSION_NAME = re.compile(rf"(?:{CALVER.pattern}|{LEGACY})")
SOURCE_TAG = re.compile(rf"(?:{CALVER.pattern}|{LEGACY}(?:-[1-9][0-9]*)?)")
CURRENT_CHANGELOGS = (("CHANGELOG.md", "简体中文"), ("CHANGELOG_EN.md", "English"))
LEGACY_CHANGELOGS = (("CHANGELOG_CN.md", "简体中文"), ("CHANGELOG.md", "English"))


def source_tag(name: str, code: int, policy: dict) -> str:
    """Only explicitly designated correction builds share a published APK versionName."""
    if not VERSION_NAME.fullmatch(name):
        raise ValueError(f"Invalid release version: {name}")
    if re.fullmatch(LEGACY, name) and code in policy.get("correction_builds", {}).get(name, []):
        return f"{name}-{code}"
    return name


def tag_order(tag: str) -> tuple[int, ...]:
    match = CALVER.fullmatch(tag)
    if match:
        month, sequence, rc = match.groups()
        return (1, int(month), int(sequence is None), int(sequence or 0), int(rc is None), int(rc or 0))
    if not SOURCE_TAG.fullmatch(tag):
        raise ValueError(f"Invalid source release tag: {tag}")
    name, _, correction = tag.partition("-")
    return (0, *map(int, name[1:].split(".")), int(correction or 0))


def check_release_sequence(name: str, previous_stable: str, day: date) -> None:
    month = day.strftime("%y%m")
    previous = CALVER.fullmatch(previous_stable)
    if previous and previous[1] > month:
        raise ValueError("Release month precedes the latest stable release")
    if MONTHLY.fullmatch(name):
        if not previous or not previous[2] or previous[3] or previous[1] != name[1:]:
            raise ValueError("Monthly release must close the latest stable daily series")
        return
    if previous and previous[1] == month and not previous[2]:
        raise ValueError("The release month is already closed")
    sequence = int(previous[2]) + 1 if previous and previous[1] == month else 1
    expected = f"r{month}.{sequence}"
    if name.partition("-")[0] != expected:
        raise ValueError(f"Expected {expected} for the release month and latest stable release")


def source_changelogs(paths: set[str]) -> tuple[tuple[str, str], ...]:
    """Select an unambiguous layout at the candidate's exact source commit."""
    present = paths & {"CHANGELOG.md", "CHANGELOG_EN.md", "CHANGELOG_CN.md"}
    for layout in (CURRENT_CHANGELOGS, LEGACY_CHANGELOGS):
        if present == {filename for filename, _ in layout}:
            return layout
    raise ValueError("Source changelog layout is missing or ambiguous")


def source_version(text: str) -> tuple[str, int]:
    names = re.findall(r'^val lastVersionName\s*=\s*"([^"]+)"\s*$', text, re.M)
    codes = re.findall(r"^val lastVersion\s*=\s*([0-9]+)\s*$", text, re.M)
    if len(names) != 1 or len(codes) != 1 or not VERSION_NAME.fullmatch(names[0]):
        raise ValueError("Source version metadata is invalid or ambiguous")
    code = int(codes[0])
    if not 1 <= code <= 2_100_000_000:
        raise ValueError("versionCode outside Android range")
    return names[0], code


def parse_gradle_version() -> tuple[int, str]:
    name, code = source_version(GRADLE.read_text(encoding="utf-8"))
    return code, name


def changelog_sections(text: str) -> list[tuple[str, str]]:
    """Return release headings and their own bodies, excluding later sections."""
    headings = list(re.finditer(r"^##\s+([^\n]+)$", text, re.M))
    sections: list[tuple[str, str]] = []
    for index, heading in enumerate(headings):
        version = SOURCE_TAG.fullmatch(heading.group(1).split()[0])
        if version:
            end = headings[index + 1].start() if index + 1 < len(headings) else len(text)
            sections.append((version.group(), text[heading.end():end]))
    return sections


def check(require_tag: bool = False, triggering_tag: str | None = None) -> list[str]:
    errors: list[str] = []
    version_code, version_name = parse_gradle_version()
    expected_tag = source_tag(version_name, version_code, POLICY)

    if (REPO_ROOT / "CHANGELOG_CN.md").exists():
        errors.append("Current source must use CHANGELOG.md and CHANGELOG_EN.md")
    for label in ("README.md", "README_EN.md"):
        path = REPO_ROOT / label
        if not path.is_file():
            errors.append(f"{label} missing")
            continue
        text = path.read_text(encoding="utf-8")
        if not re.search(rf"`{re.escape(version_name)}`[^\n]*?\bversionCode {version_code}\b", text):
            errors.append(f"{label} source version and code must match Gradle")

    histories = []
    for changelog, _ in CURRENT_CHANGELOGS:
        path = REPO_ROOT / changelog
        text = path.read_text(encoding="utf-8") if path.is_file() else ""
        sections = changelog_sections(text)
        if not sections or sections[0][0] != expected_tag:
            errors.append(f"{changelog} first release heading must be {expected_tag}")
        if CALVER.fullmatch(version_name):
            history = []
            for tag, body in sections:
                if not CALVER.fullmatch(tag):
                    continue
                codes = re.findall(r"\bversionCode(?:\s*[:=]\s*|\s+)(\d+)\b", body)
                if len(codes) != 1 or not 0 < int(codes[0]) <= 2_100_000_000:
                    errors.append(f"{changelog} invalid versionCode at {tag}")
                    continue
                if history and (tag_order(tag) >= tag_order(history[-1][0]) or int(codes[0]) >= history[-1][1]):
                    errors.append(f"{changelog} non-monotonic release history at {tag}")
                if history and MONTHLY.fullmatch(history[-1][0]) and tag.startswith(history[-1][0] + "."):
                    errors.append(f"{changelog} monthly release must replace same-month daily entries")
                history.append((tag, int(codes[0])))
            histories.append(history)
        current = [body for name, body in sections if name == expected_tag]
        if len(current) != 1:
            errors.append(f"{changelog} must contain exactly one heading for {version_name}")
        elif re.findall(r"\bversionCode(?:\s*[:=]\s*|\s+)(\d+)\b", current[0]) != [str(version_code)]:
            errors.append(f"{changelog} {version_name} must declare versionCode {version_code} exactly once")

    if histories and histories[0] != histories[1]:
        errors.append("Bilingual release histories must match")
    if require_tag:
        result = subprocess.run(
            ["git", "describe", "--tags", "--match", expected_tag, "--exact-match", "HEAD"],
            cwd=REPO_ROOT,
            capture_output=True,
            text=True,
        )
        tag = result.stdout.strip()
        if result.returncode != 0:
            errors.append("HEAD is not an exact tag; --require-tag needs a tagged commit")
        elif triggering_tag is not None and triggering_tag != expected_tag:
            errors.append(f"CI must run on source tag {expected_tag}")
        elif tag != expected_tag:
            errors.append(f"source tag {tag!r} does not match {expected_tag}")

    return errors


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--require-tag", action="store_true")
    args = parser.parse_args()
    triggering_tag = os.environ.get("GITHUB_REF_NAME") if os.environ.get("GITHUB_REF_TYPE") == "tag" else None
    errors = check(require_tag=args.require_tag, triggering_tag=triggering_tag)
    if errors:
        print("RELEASE METADATA VIOLATIONS:")
        for err in errors:
            print(f"  - {err}")
        return 1
    print("Release metadata checks pass.")
    return 0


if __name__ == "__main__":
    sys.exit(main())

"""Build a bilingual review sheet. Only reviewed, accounted-for entries reach the APK source."""
from __future__ import annotations

from collections import Counter
import hashlib
import json
from pathlib import Path
import re

if __package__:
    from .check_release_metadata import CURRENT_CHANGELOGS, MONTHLY, changelog_sections
else:
    from check_release_metadata import CURRENT_CHANGELOGS, MONTHLY, changelog_sections

HEADINGS = {"summary": ("发行摘要", "Release summary"), "user": ("用户变化", "User changes"),
            "engineering": ("工程说明", "Engineering notes")}


def require(ok, message):
    if not ok:
        raise ValueError(message)


def split_history(text: str, month: str) -> tuple[list[tuple[str, str]], str]:
    """Only replace the contiguous daily/RC prefix. Preserve the remaining text verbatim."""
    sections = changelog_sections(text)
    current = []
    for version, body in sections:
        if not version.startswith(month + "."):
            break
        current.append((version, body))
    headings = list(re.finditer(r"^## (.+)$", text, re.M))
    require(len(headings) == len(sections) + 1 and current and
            not any(v == month or v.startswith(month + ".") for v, _ in sections[len(current):]),
            "Expected a contiguous month after Unreleased")
    end = len(current) + 1
    return current, text[headings[end].start():] if end < len(headings) else ""


def entries(body: str, language: int) -> dict[str, list[str]]:
    result = {key: [] for key in HEADINGS}
    group = "user"
    for line in body.splitlines():
        line = line.strip()
        if not line or line.startswith("versionCode "):
            continue
        if line.startswith("### "):
            group = next((k for k, names in HEADINGS.items() if names[language] == line[4:]), None)
            require(group, f"Unknown changelog category: {line}")
        else:
            require(re.match(r"^[-*] \S", line), f"Expected one change per line: {line}")
            result[group].append(line[2:].strip())
    return result


def normalize(value: str) -> str:
    return " ".join(value.casefold().split()).rstrip("。.!！")


def draft(root: Path, month: str) -> dict:
    require(MONTHLY.fullmatch(month), "Expected rYYMM")
    sides = []
    for i, (filename, _) in enumerate(CURRENT_CHANGELOGS):
        text = (root / filename).read_text(encoding="utf-8")
        current, _ = split_history(text, month)
        pending = text.split("## 未发布" if i == 0 else "## Unreleased", 1)
        require(len(pending) == 2, "Missing Unreleased heading")
        sides.append([("new", pending[1].split("\n## ", 1)[0]), *current])
    inventory = {}
    groups = {k: {} for k in HEADINGS}
    for (tag, zh), (other, en) in zip(*sides, strict=True):
        require(tag == other, "Bilingual month histories differ")
        left, right = entries(zh, 0), entries(en, 1)
        for key in HEADINGS:
            for n, (a, b) in enumerate(zip(left[key], right[key], strict=True), 1):
                identity = f"{tag}/{key}/{n}"
                inventory[identity] = [a, b]
                item = groups[key].setdefault((normalize(a), normalize(b)), {"sources": [], "zh": a, "en": b})
                item["sources"].append(identity)
    fingerprint = hashlib.sha256(json.dumps(inventory, sort_keys=True).encode()).hexdigest()
    return {"month": month, "inventory": fingerprint, "reviewed": False,
            **{k: list(v.values()) for k, v in groups.items()}, "superseded": {}}


def reviewed(root: Path, month: str, sheet: dict) -> tuple[str, str]:
    original = draft(root, month)
    require(isinstance(sheet, dict) and set(sheet) == set(original) and sheet["reviewed"] is True
            and sheet["month"] == month and sheet["inventory"] == original["inventory"],
            "Missing review or stale monthly inventory")
    expected = [s for k in HEADINGS for row in original[k] for s in row["sources"]]
    removed = sheet["superseded"]
    require(isinstance(removed, dict) and all(isinstance(v, str) and v.strip() for v in removed.values()),
            "Explain every superseded change")
    covered = list(removed)
    bodies = [[], []]
    for key, labels in HEADINGS.items():
        rows = sheet[key]
        require(isinstance(rows, list) and rows, f"Empty monthly {key}")
        for row in rows:
            require(isinstance(row, dict) and set(row) == {"zh", "en", "sources"} and
                    isinstance(row["sources"], list) and all(isinstance(s, str) for s in row["sources"])
                    and (row["sources"] or key == "summary"), "Each detailed entry needs source IDs")
            require(all(s.split("/")[1:2] == [key] for s in row["sources"]), "Wrong source category")
            covered.extend(row["sources"])
        for i, lang in enumerate(("zh", "en")):
            items = [row[lang] for row in rows]
            require(all(isinstance(v, str) and v.strip() and len(v.splitlines()) == 1
                        and "versionCode" not in v for v in items)
                    and len(set(map(normalize, items))) == len(items), "Empty or duplicate monthly entry")
            bodies[i].append(f"### {labels[i]}\n\n" + "\n".join("- " + v.strip() for v in items))
    require(Counter(covered) == Counter(expected), "Monthly review must account for each source exactly once")
    return tuple("\n\n".join(side) for side in bodies)


def intro(month: str, chinese: bool) -> str:
    return f"{month} 月度定版。" if chinese else f"Monthly release {month}."


def validate_history(month: str, previous: list[str], candidate: list[str]) -> None:
    """Recheck retained history at the Git boundary, including past unclosed months."""
    counts = []
    for i, (old, new) in enumerate(zip(previous, candidate, strict=True)):
        current, history = split_history(old, month)
        stable = [v for v, _ in reversed(current) if "-rc" not in v]
        require(stable and all(v == f"{month}.{n}" for n, v in enumerate(stable, 1)), "Missing daily history")
        sections = changelog_sections(new)
        require(sections and sections[0][0] == month and len(sections) == len(changelog_sections(history)) + 1
                and new.endswith(history) and intro(month, i == 0) in sections[0][1].split("###")[0],
                "Monthly changelog would change retained history")
        require([v for v, _ in sections[1:]] == [v for v, _ in changelog_sections(history)],
                "Unexpected older version in monthly notes")
        groups = entries(sections[0][1], i)
        require(all(items and len(set(map(normalize, items))) == len(items) for items in groups.values()),
                "Monthly sections need distinct reviewed changes")
        counts.append([len(items) for items in groups.values()])
    require(len(counts) == 2 and counts[0] == counts[1], "Monthly translations differ in coverage")

#!/usr/bin/env python3
"""Static hazard scanner for injected Android runtime code.

The scanner is intentionally strict. Existing reviewed findings can be frozen
in a JSON baseline. CI fails only on new fingerprints unless --strict-all is
used. Add `BRUTAL_ALLOW:<RULE>` on the same line for a narrow reviewed waiver.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from collections import Counter
from dataclasses import dataclass, asdict
from pathlib import Path


@dataclass
class Finding:
    rule: str
    path: str
    line: int
    snippet: str
    disposition: str = "pending"

    @property
    def fingerprint(self) -> str:
        normalized = re.sub(r"\s+", " ", self.snippet.strip())
        raw = f"{self.rule}\0{self.path}\0{self.line}\0{normalized}".encode()
        return hashlib.sha256(raw).hexdigest()[:20]


ANDROID_OWNER_TYPE = r"(?:(?:android|androidx)(?:\.\w+)*\.)?(?:Context|Activity|View|Fragment|Window|Drawable)"

RULES: list[tuple[str, re.Pattern[str], str]] = [
    (
        "EMPTY_CATCH",
        re.compile(r"catch\s*\([^)]*\)\s*\{\s*(?://[^\n]*)?\s*\}", re.S),
        "empty catch hides runtime failures",
    ),
    (
        "GLOBAL_SCOPE",
        re.compile(r"\bGlobalScope\s*\."),
        "GlobalScope has no injectable lifecycle owner",
    ),
    (
        "THREAD_SLEEP",
        re.compile(r"\bThread\.sleep\s*\("),
        "blocking sleep in injected production source",
    ),
    (
        "RUN_BLOCKING",
        re.compile(r"\brunBlocking\s*\{"),
        "runBlocking can block SystemUI/system_server",
    ),
    (
        "PRINT_STACK_TRACE",
        re.compile(r"\.printStackTrace\s*\("),
        "printStackTrace is uncontrolled production diagnostics",
    ),
    (
        "SYSTEM_OUT",
        re.compile(r"\bSystem\.(?:out|err)\."),
        "System.out/System.err in injected production source",
    ),
    (
        "NATIVE_LOAD",
        re.compile(r"\bSystem\.load(?:Library)?\s*\("),
        "native loading requires explicit benchmark and ABI review",
    ),
    (
        "STATIC_STRONG_ANDROID_OWNER",
        re.compile(
            r"(?m)^\s*(?:public|private|protected|internal)?\s*(?:static\s+|@JvmField\s+)?"
            r"(?:var|val|[A-Za-z0-9_<>?.]+\s+)"
            r"[A-Za-z0-9_]*\s*(?::\s*)?"
            r"(?:Context|Activity|View|Fragment|Window|Drawable)\??\s*(?:=|;)"
            rf"|\b(?:var|val)\s+\w+\s*:\s*{ANDROID_OWNER_TYPE}\??\s*(?:=|;)"
            rf"|\bstatic\s+(?:(?:final|volatile|transient|private|protected|public)\s+)*"
            rf"{ANDROID_OWNER_TYPE}\s+\w+\s*(?:=|;)"
        ),
        "potential strong Android owner; require scoped owner or WeakReference",
    ),
    (
        "EAGER_HANDLER_THREAD",
        re.compile(r"HandlerThread\s*\([^)]*\)[\s\S]{0,160}?\.start\s*\("),
        "eager HandlerThread start; worker must be lazy and bounded",
    ),
    (
        "UNBOUNDED_GLOBAL_COLLECTION",
        re.compile(
            r"(?m)^\s*(?:static\s+|@JvmField\s+)?(?:val|var|final\s+\w+\s+)"
            r"\w+\s*(?::[^=\n]+)?=\s*(?:mutableListOf|mutableMapOf|mutableSetOf|"
            r"ArrayList|HashMap|HashSet|ConcurrentHashMap)\s*[<(]"
        ),
        "global mutable collection needs hard bound and lifecycle cleanup",
    ),
]


SCOPES: dict[str, list[str]] = {
    "production": ["app/src/main/java"],
    "test": ["app/src/test/java"],
    "tools": ["tools"],
    "all": ["app/src/main/java", "app/src/test/java", "tools"],
}


def line_number(text: str, offset: int) -> int:
    return text[:offset].count("\n") + 1


def find_block_end(text: str, open_brace_offset: int) -> int:
    """Return the index of the matching `}` for `{` at open_brace_offset.

    Skips string literals, character literals, line/block comments and nested
    braces so that a catch/finally/try body is captured correctly.
    """
    if text[open_brace_offset] != "{":
        return -1
    i = open_brace_offset + 1
    n = len(text)
    depth = 1
    state = "normal"
    while i < n and depth > 0:
        c = text[i]
        if state == "normal":
            if c == '"':
                state = "string"
                i += 1
                continue
            if c == "'":
                state = "char"
                i += 1
                continue
            if c == "/" and i + 1 < n:
                nxt = text[i + 1]
                if nxt == "/":
                    state = "line_comment"
                    i += 2
                    continue
                if nxt == "*":
                    state = "block_comment"
                    i += 2
                    continue
            if c == "{":
                depth += 1
            elif c == "}":
                depth -= 1
                if depth == 0:
                    return i
        elif state == "string":
            if c == "\\" and i + 1 < n:
                i += 2
                continue
            if c == '"':
                state = "normal"
        elif state == "char":
            if c == "\\" and i + 1 < n:
                i += 2
                continue
            if c == "'":
                state = "normal"
        elif state == "line_comment":
            if c == "\n":
                state = "normal"
        elif state == "block_comment":
            if c == "*" and i + 1 < n and text[i + 1] == "/":
                state = "normal"
                i += 1
        i += 1
    return -1


# Preserve offsets while parsing Kotlin headers and matching body braces.
_KOTLIN_LITERAL = re.compile(r'''"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'|//[^\n]*|/\*''')
_KOTLIN_COMMENT_EDGE = re.compile(r"/\*|\*/")
_KOTLIN_TOKEN = re.compile(r"\b(?:fun|init|val|var|class|interface|object|constructor)\b|[(){}=;]")


def kotlin_structure(text: str) -> str:
    """Mask literals and comments without moving structural tokens."""
    chunks = []
    pos = 0
    while match := _KOTLIN_LITERAL.search(text, pos):
        chunks.append(text[pos:match.start()])
        end = match.end()
        if match[0] == "/*":
            depth = 1
            for edge in _KOTLIN_COMMENT_EDGE.finditer(text, end):
                depth += 1 if edge[0] == "/*" else -1
                if depth == 0:
                    end = edge.end()
                    break
            else:
                end = len(text)
        chunks.append(" " * (end - match.start()))
        pos = end
    return "".join(chunks) + text[pos:]


def kotlin_function_and_init_ranges(code: str) -> list[tuple[int, int]]:
    """Offsets of Kotlin block bodies in masked source."""
    braces = []
    ranges = []
    header = None
    parens = 0
    has_parameters = False
    for match in _KOTLIN_TOKEN.finditer(code):
        token = match[0]
        if token == "{":
            is_body = parens == 0 and (header == "init" or (header == "fun" and has_parameters))
            braces.append((match.start(), is_body))
            if parens == 0:
                header = None
        elif token == "}":
            if braces:
                start, is_body = braces.pop()
                if is_body:
                    ranges.append((start, match.start()))
            if parens == 0:
                header = None
        elif token in ("fun", "init"):
            header = token
            parens = 0
            has_parameters = False
        elif header is not None:
            if token == "(":
                parens += 1
            elif token == ")":
                parens = max(0, parens - 1)
                has_parameters = True
            elif parens == 0:
                header = None
    return ranges


def check_catch_throwable_fatal(path: Path, repo_root: Path, text: str, code: str) -> list[Finding]:
    """Recognize local fatal propagation and unconditional calls to the module's Throwable logger."""
    rel = path.relative_to(repo_root).as_posix()
    findings: list[Finding] = []
    catch_pattern = re.compile(
        r"\bcatch\s*\(\s*(?:(?P<kt>\w+)\s*:\s*(?:kotlin\.|java\.lang\.)?Throwable|"
        r"(?:final\s+)?(?:java\.lang\.)?Throwable(?:\s+(?P<java>\w+))?)\s*\)\s*\{",
        re.S,
    )
    logger_import = re.compile(r"(?m)^[ \t]*import\s+tv\.withaibuild\.customiuizer\.mods\.utils\.XposedHelpers[ \t]*;?[ \t]*$")
    logger_package = re.search(r"(?m)^[ \t]*package\s+tv\.withaibuild\.customiuizer\.mods\.utils[ \t]*;?[ \t]*$", code)
    project_logger = logger_import.search(code) or logger_package
    # A local declaration or another import can shadow the simple class name.
    if project_logger and re.search(r"\bXposedHelpers\b(?!\s*(?:\.|::))", logger_import.sub("", code)):
        project_logger = None
    for match in catch_pattern.finditer(code):
        close_offset = find_block_end(code, match.end() - 1)
        if close_offset < 0:
            continue
        body = code[match.end() : close_offset]
        caught = match["kt"] or match["java"]
        if project_logger and caught and re.match(rf"\s*XposedHelpers\.log\(\s*{re.escape(caught)}\s*\)", body):
            continue
        if not re.search(
            r"\bthrow\b|rethrow|fatal|OutOfMemoryError|ThreadDeath|VirtualMachineError",
            body,
            re.I,
        ):
            line = line_number(text, match.start())
            source_line = text.splitlines()[line - 1]
            if "BRUTAL_ALLOW:CATCH_THROWABLE_NO_FATAL" not in source_line:
                block = text[match.end() : close_offset]
                snippet = re.sub(r"\s+", " ", text[match.start():match.end()])[:100]
                findings.append(
                    Finding(
                        "CATCH_THROWABLE_NO_FATAL",
                        rel,
                        line,
                        (snippet + re.sub(r"\s+", " ", block)[:220]).rstrip(),
                    )
                )
    return findings


def _inside_any(offset: int, ranges: list[tuple[int, int]]) -> bool:
    for start, end in ranges:
        if start < offset < end:
            return True
    return False


def scan_file(path: Path, repo_root: Path) -> list[Finding]:
    try:
        text = path.read_text(encoding="utf-8")
    except UnicodeDecodeError:
        return []
    rel = path.relative_to(repo_root).as_posix()
    findings: list[Finding] = []
    kotlin_code = kotlin_structure(text) if path.suffix == ".kt" else ""
    fun_ranges = kotlin_function_and_init_ranges(kotlin_code) if kotlin_code else []
    lines = text.splitlines()
    for rule, pattern, _ in RULES:
        for match in pattern.finditer(text):
            if rule == "STATIC_STRONG_ANDROID_OWNER" and kotlin_code:
                end = match.end() - 1
                if kotlin_code[end] == " " or _inside_any(end, fun_ranges):
                    continue
            line = line_number(text, match.start())
            source_line = lines[line - 1]
            if f"BRUTAL_ALLOW:{rule}" in source_line:
                continue
            snippet = re.sub(r"\s+", " ", match.group(0))[:220].rstrip()
            findings.append(Finding(rule, rel, line, snippet))

    if "catch" in text:
        code = kotlin_code or kotlin_structure(text)
        findings.extend(check_catch_throwable_fatal(path, repo_root, text, code))
    return findings


def collect(root: Path, paths: list[str], baseline: dict[str, str] | None = None) -> list[Finding]:
    findings: list[Finding] = []
    seen: set[str] = set()
    for raw in paths:
        path = root / raw
        candidates = [path] if path.is_file() else [
            *path.rglob("*.kt"),
            *path.rglob("*.java"),
            *path.rglob("*.py"),
        ] if path.exists() else []
        for candidate in sorted(set(candidates)):
            for f in scan_file(candidate, root):
                if f.fingerprint in seen:
                    continue
                seen.add(f.fingerprint)
                if baseline is not None:
                    f.disposition = baseline.get(f.fingerprint, "pending")
                findings.append(f)
    return findings


def baseline_dispositions(data: dict) -> dict[str, str]:
    by_fingerprint: dict[str, str] = {}
    for entry in data.get("findings", []):
        fp = entry.get("fingerprint")
        if fp:
            by_fingerprint[fp] = entry.get("disposition", "pending")
    return by_fingerprint


def historical_lines(findings: list[Finding], reviewed: list[dict]) -> dict[str, int]:
    """Suggest only one-to-one textual matches for review. The gate uses exact fingerprints."""
    def key(rule: str, path: str, snippet: str) -> tuple[str, str, str]:
        return rule, path, " ".join(snippet.split())

    active = {f.fingerprint for f in findings}
    old_lines = {}
    for entry in reviewed:
        if entry.get("fingerprint") in active or not all(k in entry for k in ("rule", "path", "line", "snippet")):
            continue
        identity = key(entry["rule"], entry["path"], entry["snippet"])
        old_lines[identity] = None if identity in old_lines else entry["line"]

    reviewed_fingerprints = {entry.get("fingerprint") for entry in reviewed}
    unmatched = [f for f in findings if f.fingerprint not in reviewed_fingerprints]
    frequency = Counter(key(f.rule, f.path, f.snippet) for f in unmatched)
    result = {}
    for finding in unmatched:
        identity = key(finding.rule, finding.path, finding.snippet)
        line = old_lines.get(identity)
        if line is not None and frequency[identity] == 1:
            result[finding.fingerprint] = line
    return result


def main(argv: list[str] | None = None) -> int:
    p = argparse.ArgumentParser()
    p.add_argument("--repo-root", default=".")
    p.add_argument(
        "--path",
        action="append",
        default=[],
        help="file or directory relative to repo; repeatable",
    )
    p.add_argument(
        "--scope",
        choices=list(SCOPES.keys()),
        default="production",
        help="predefined scan scope; ignored if --path is given",
    )
    p.add_argument("--baseline", default="tools/SOURCE_HAZARD_BASELINE.json")
    p.add_argument("--write-baseline", action="store_true", help="prune an existing baseline without accepting new fingerprints")
    p.add_argument("--strict-all", action="store_true")
    p.add_argument("--json-output")
    args = p.parse_args(argv)

    root = Path(args.repo_root).resolve()
    paths = args.path or SCOPES[args.scope]
    baseline_path = root / args.baseline
    if args.json_output:
        report = Path(args.json_output)
        if report.resolve() == baseline_path.resolve() or (
            report.exists() and baseline_path.exists() and report.samefile(baseline_path)
        ):
            print("Report output would overwrite the review baseline", file=sys.stderr)
            return 1
    data = json.loads(baseline_path.read_text(encoding="utf-8")) if baseline_path.is_file() else {}
    baseline = baseline_dispositions(data)
    if args.write_baseline and baseline_path.is_file():
        stored_scope = data.get("scope", SCOPES["production"])
        if set(paths) != set(stored_scope) or any(not (root / path).exists() for path in paths):
            print("Refusing to prune without the full stored source scope", file=sys.stderr)
            return 1
    findings = collect(root, paths, baseline=baseline)

    if args.write_baseline:
        # A refresh is not a risk review. New or missing baselines require an
        # explicit reviewed edit; do not silently turn every finding into accepted.
        if not baseline_path.is_file():
            print("Refusing to create an accepted baseline without review; use --json-output to inspect findings", file=sys.stderr)
            return 1
        added = sorted({f.fingerprint for f in findings} - baseline.keys())
        if added:
            print(f"Refusing to accept {len(added)} new fingerprint(s); review the normal scan output before editing the baseline", file=sys.stderr)
            return 1
        for f in findings:
            f.disposition = baseline[f.fingerprint]
        payload = {
            "schema": 3,
            "scope": paths,
            "fingerprints": sorted({f.fingerprint for f in findings}),
            "findings": [dict(asdict(f), fingerprint=f.fingerprint) for f in findings],
        }
        baseline_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8", newline="\n")
        print(f"Wrote baseline with {len(findings)} finding(s): {baseline_path}")
        return 0

    if args.strict_all:
        new_findings = [f for f in findings if f.disposition == "pending"]
    else:
        new_findings = [f for f in findings if f.fingerprint not in baseline]
    candidates = historical_lines(findings, data.get("findings", [])) if new_findings else {}
    payload = {
        "total": len(findings),
        "baseline": len(baseline),
        "new": len(new_findings),
        "findings": [dict(asdict(f), fingerprint=f.fingerprint) for f in new_findings],
    }
    if args.json_output:
        for entry in payload["findings"]:
            if entry["fingerprint"] in candidates:
                entry["previous_line_candidate"] = candidates[entry["fingerprint"]]
        out = Path(args.json_output)
        out.parent.mkdir(parents=True, exist_ok=True)
        out.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")

    if new_findings:
        print(f"Source hazards requiring review: {len(new_findings)}")
        for f in new_findings:
            old = candidates.get(f.fingerprint)
            hint = f" [same snippet previously at line {old}]" if old is not None else ""
            print(f"  {f.path}:{f.line}: {f.rule}: {f.snippet}{hint}")
        return 1
    print(f"Source hazard scan passed: {len(findings)} finding(s), 0 outside the selected gate")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

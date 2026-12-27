"""Explicit monthly Git transaction. No signing, APK uploads or tag moves."""
from __future__ import annotations

import json
import os
from pathlib import Path
import re
import shlex
import tempfile

if __package__:
    from . import monthly_notes, release_docs, signed_release as release
    from .check_release_metadata import CALVER, CURRENT_CHANGELOGS, MONTHLY, source_version, tag_order
else:
    import monthly_notes
    import release_docs
    import signed_release as release
    from check_release_metadata import CALVER, CURRENT_CHANGELOGS, MONTHLY, source_version, tag_order

require = release.require
MAIN = "refs/heads/main"
WORKFLOW = ".github/workflows/a14-monthly.yml"


def git(*args: str) -> str:
    return release.run("git", *args).strip()


def parents(sha: str) -> list[str]:
    return git("show", "-s", "--format=%P", sha).split()


def version(sha: str) -> tuple[str, int]:
    return source_version(git("show", f"{sha}:app/build.gradle.kts"))


def archive(name: str, stage: str) -> str:
    return f"refs/tags/monthly-source/{name}-{stage}"


def boundary(name: str, stage: str) -> tuple[str, str]:
    """Return the published daily tip and the exact retained parent (empty for the first root)."""
    require(MONTHLY.fullmatch(name) and release.SHA.fullmatch(stage), "Invalid monthly input")
    actual, code = version(stage)
    require(actual == name and len(parents(stage)) == 1, "Expected one monthly staging commit")
    daily, = parents(stage)
    current = daily
    newer = name
    included = []
    while True:
        tag, number = version(current)
        match = CALVER.fullmatch(tag)
        require(match and (current != daily or (tag.startswith(name + ".") and not match[3])),
                "Stage must immediately follow the last stable daily commit")
        transition = release.POLICY.get("monthly_transition_commits", {}).get(current)
        if transition:
            require(tag == newer == transition and number == code, "Unknown historical transition")
        else:
            require(tag_order(tag) < tag_order(newer) and number < code, "Non-increasing version history")
            require(git("rev-parse", "--verify", f"refs/tags/{tag}^{{commit}}") == current,
                    f"Unverified or unrelated main commit at {tag}")
        if not tag.startswith(name + "."):
            require(match[1] < name[1:], "Cannot replace a previous monthly release")
            base = current
            break
        if not transition:
            included.append(tag)
        lineage = parents(current)
        if not lineage:
            initial = release.POLICY["initial_release"]
            require((tag, number) == (initial["version_name"], initial["version_code"]),
                    "Refusing to create an unexpected root")
            base = ""
            break
        require(len(lineage) == 1, "Merge in monthly history")
        current, = lineage
        newer, code = tag, number

    def records(sha):
        return [release.run("git", "show", f"{sha}:{p}") for p, _ in CURRENT_CHANGELOGS]

    before = records(daily)
    for old in before:
        require(included == [v for v, _ in monthly_notes.split_history(old, name)[0]],
                "Tagged history and daily changelog differ")
    monthly_notes.validate_history(name, before, records(stage))
    return daily, base


def verify_final(name: str, sha: str) -> tuple[str, str]:
    message = git("show", "-s", "--format=%B", sha)
    match = re.fullmatch(rf"Release {re.escape(name)}\n\nMonthly-Source: ([0-9a-f]{{40}})", message)
    require(match, "Only the finalized monthly commit can be signed")
    stage = match[1]
    require(git("rev-parse", "--verify", archive(name, stage)) == stage, "Missing staging archive")
    daily, base = boundary(name, stage)
    require(parents(sha) == ([base] if base else []) and git("rev-parse", sha + "^{tree}") ==
            git("rev-parse", stage + "^{tree}"), "Monthly parent or source tree mismatch")
    return daily, base


def commit(name: str, stage: str, base: str) -> str:
    identity = release.POLICY["commit_identity"]
    return git("-c", "user.name=" + identity["name"], "-c", "user.email=" + identity["email"],
               "commit-tree", git("rev-parse", stage + "^{tree}"), *(["-p", base] if base else []),
               "-m", f"Release {name}", "-m", f"Monthly-Source: {stage}")


def push(remote: str, old: str, new: str, backup: str | None, *, ssh: str = "") -> None:
    """The archive and main must change together or not at all. Never guess after a lost response."""
    client = ("git", "-c", "credential.helper=", "-c", "credential.helper=!gh auth git-credential")
    if ssh:
        client = ("git", "-c", "core.sshCommand=" + ssh)
    args = ["push", "--atomic", f"--force-with-lease={MAIN}:{old}"]
    if backup:
        args.append(f"--force-with-lease={backup}:")
    args.extend([remote, f"{new}:{MAIN}"])
    if backup:
        args.append(f"{old}:{backup}")
    try:
        release.run(*client, *args)
    except RuntimeError:
        # Resolve an ambiguous network failure with the same exact readback as a successful push.
        pass
    refs = release.run(*client, "ls-remote", remote, MAIN, *([backup] if backup else []))
    expected = {MAIN: new}
    if backup:
        expected[backup] = old
    require({ref: sha for sha, ref in (line.split() for line in refs.splitlines())} == expected,
            "Atomic ref update unconfirmed. Inspect main, archive and ruleset before retrying")


def update_history(old: str, new: str, backup: str | None, key: str) -> None:
    if not key:
        push(f"https://github.com/{release.REPO}.git", old, new, backup)
        return
    # The deploy credential is confined to this atomic operation and readback.
    with tempfile.TemporaryDirectory(dir=os.environ["RUNNER_TEMP"]) as directory:
        identity = Path(directory) / "deploy"
        identity.write_text(key.strip() + "\n", encoding="ascii")
        identity.chmod(0o600)
        hosts = Path(directory) / "known_hosts"
        hosts.write_text("github.com ssh-ed25519 AAAAC3NzaC1lZDI1NTE5AAAAIOMqqnkVzrm0SdG6UOoqKLsabgH5C9okWi0dh2l9GKJl\n",
                         encoding="ascii")
        ssh = shlex.join(["ssh", "-F", "/dev/null", "-i", str(identity), "-oBatchMode=yes",
                          "-oIdentitiesOnly=yes", "-oStrictHostKeyChecking=yes", f"-oUserKnownHostsFile={hosts}"])
        push(f"git@github.com:{release.REPO}.git", old, new, backup, ssh=ssh)


def dispatch() -> None:
    key = os.environ.pop("A14_MONTHLY_SSH", "")
    ref, sha = release.event_source()
    require(ref == MAIN and os.environ["GITHUB_EVENT_NAME"] == "workflow_dispatch"
            and os.environ["GITHUB_WORKFLOW_REF"] == f"{release.REPO}/{WORKFLOW}@{MAIN}"
            and os.environ["GITHUB_WORKFLOW_SHA"] == sha == git("rev-parse", "HEAD"),
            "Monthly operations require the native main workflow and exact checkout")
    inputs = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text(encoding="utf-8"))["inputs"]
    name, code = version(sha)
    op = inputs["operation"]
    require(inputs == {"version": name, "operation": op} and MONTHLY.fullmatch(name)
            and op in {"preview", "finalize", "rollback", "cleanup"}, "Select the exact staged monthly version")
    release.release_target(name, code)
    release.require_current_main(sha)
    if op == "cleanup":
        require(os.environ["GITHUB_JOB"] == "cleanup", "Wrong cleanup job")
        if __package__:
            from . import release_cleanup
        else:
            import release_cleanup
        release_cleanup.cleanup(name, code, sha, dict(os.environ, GH_TOKEN=os.environ["A14_XPOSED_RELEASE_TOKEN"]))
        return
    require(os.environ["GITHUB_JOB"] == ("preview" if op == "preview" else "history"), "Wrong history job")
    if op == "rollback":
        daily, base = verify_final(name, sha)
    else:
        daily, base = boundary(name, sha)
        release.require_main_ci(sha)
        release.local_release_notes(name, code)
    print(f"{name} ({code}) / {op}: current {sha}, daily {daily}, retained parent {base or 'root'}")
    require(os.environ.get("GH_TOKEN"), "Missing monthly credential")
    # The protected publisher always creates the source draft first. Even an incomplete
    # draft or orphaned source tag closes rollback. Recovery must use the original binary.
    require(release.find_release(release.REPO, name, dict(os.environ)) is None and
            release.optional_api(f"repos/{release.REPO}/git/ref/tags/{name}") is None,
            "A monthly draft or tag already exists. Recover the verified candidate")
    release.check_new_release(name, code, sha)
    latest = release_docs.published_version(require_download=False)
    meta = latest["metadata"]
    require(latest["source_sha"] == daily and (meta["version_name"], meta["version_code"]) == version(daily),
            "Published daily baseline changed")
    if op == "preview":
        return
    new = daily if op == "rollback" else commit(name, sha, base)
    backup = None if op == "rollback" else archive(name, sha)
    release.require_current_main(sha)
    update_history(sha, new, backup, key)
    release.require_current_main(new)
    print(f"Verified {MAIN} at {new}")
    if op == "finalize":
        # Same tree, different ancestry. Path-filtered push CI need not run.
        release.run("gh", "workflow", "run", "a14-ci.yml", "--repo", release.REPO, "--ref", "main")


if __name__ == "__main__":
    dispatch()

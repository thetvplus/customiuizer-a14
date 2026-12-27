"""Retire older GitHub Release pages only after both repositories verify the monthly APK."""
from __future__ import annotations

import os

if __package__:
    from . import release_docs as docs, signed_release as release
else:
    import release_docs as docs
    import signed_release as release

require = release.require


def inventory(repo: str, env: dict, keep: dict, name: str, code: int) -> list[dict]:
    """Freeze both complete inventories before the first deletion. Unknown records block retirement."""
    older = []
    seen = set()
    found = False
    for page in range(1, 101):
        records = release.api(f"repos/{repo}/releases?per_page=100&page={page}", env=env)
        for row in records:
            rid = row["id"]
            require(type(rid) is int and rid > 0 and rid not in seen and row["draft"] is False,
                    "Draft or unstable release inventory")
            seen.add(rid)
            if rid == keep["id"]:
                require(row["tag_name"] == keep["tag_name"], "Monthly identity changed")
                found = True
                continue
            tag = row["tag_name"]
            sha = row["target_commitish"]
            require(release.SHA.fullmatch(sha) and row.get("immutable") is False, "Unknown or immutable release")
            previous, number = release.source_version(release.run("git", "show", f"{sha}:app/build.gradle.kts"))
            source = release.source_tag(previous, number, release.POLICY)
            expected = source if repo == release.REPO else f"{number}-{previous}"
            require(tag == expected and release.tag_order(source) < release.tag_order(name) and number < code,
                    "Cannot retire an unrelated or newer release")
            release.check_tag(repo, tag, sha, must_exist=True, env=env)
            older.append(row)
        if len(records) < 100:
            require(found, "Monthly release missing from inventory")
            return older
    raise ValueError("Release inventory is too large or unstable")


def cleanup(name: str, code: int, sha: str, download_env: dict) -> None:
    require(release.MONTHLY.fullmatch(name) and release.SHA.fullmatch(sha), "Only monthly releases retire history")
    release.require_main_ci(sha)
    release.monthly_source(name, sha)
    published = docs.published_version(name, download_env=download_env)
    meta = published["metadata"]
    require((meta["version_name"], meta["version_code"], meta["source_sha"], published["source_sha"]) ==
            (name, code, sha, sha), "Monthly release metadata differs from main")
    release.release_target(name, code)
    run_id = meta["run_id"]
    require(type(run_id) is int and run_id > 0, "Missing original build")
    original = release.api(f"repos/{release.REPO}/actions/runs/{run_id}")
    release.check_metadata(meta, original)
    require(original["head_sha"] == sha and original["head_branch"] == "main"
            and original["path"] == release.WORKFLOW and original["head_repository"]["full_name"] == release.REPO,
            "Original build does not match monthly source")
    endpoints = [(release.REPO, dict(os.environ), published["source"]),
                 (docs.DOWNLOAD, download_env, published["download"])]
    notes = release.provenance_notes(release.local_release_notes(name, code), sha, str(run_id), meta)
    for _, _, keep in endpoints:
        release.check_release_content(keep, name, notes.rstrip() + "\n\n" + release.community_notes())
        require(sorted(a["name"] for a in keep["assets"]) == sorted([meta["apk"], "build-metadata.json"]),
                "Unexpected monthly assets")
    docs.sync_published(name, apply=True, env=download_env)
    plans = [(repo, env, inventory(repo, env, keep, name, code)) for repo, env, keep in endpoints]

    def unchanged():
        release.require_current_main(sha)
        for repo, env, keep in endpoints:
            latest = release.api(f"repos/{repo}/releases/latest", env=env)
            require(latest["id"] == keep["id"] and latest["tag_name"] == keep["tag_name"]
                    and latest["target_commitish"] == sha and latest["body"] == keep["body"]
                    and latest["name"] == name and latest["draft"] is False and latest["prerelease"] is False
                    and latest["updated_at"] == keep["updated_at"]
                    and [(a["id"], a["digest"]) for a in latest["assets"]] ==
                        [(a["id"], a["digest"]) for a in keep["assets"]], "Monthly release changed during cleanup")
            release.check_tag(repo, keep["tag_name"], sha, must_exist=True, env=env)

    for repo, env, rows in plans:
        for row in rows:
            endpoint = f"repos/{repo}/releases/{row['id']}"
            unchanged()
            actual = release.api(endpoint, env=env)
            require(all(actual[k] == row[k] for k in ("id", "tag_name", "target_commitish", "updated_at",
                                                       "draft", "prerelease", "immutable")), "Older release changed")
            release.run("gh", "api", endpoint, "--method", "DELETE", env=env)
            require(release.optional_api(endpoint, env=env) is None, "Release deletion not confirmed")
            print(f"Retired {repo} release {row['id']} ({row['tag_name']}); retained tag")
    unchanged()
    for repo, env, keep in endpoints:
        require(not inventory(repo, env, keep, name, code), "Retirement incomplete. Recheck both repositories")

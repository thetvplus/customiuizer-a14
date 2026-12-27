"""Published-source document generation, atomic recovery and release-baseline review."""
import base64
import copy
import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from tools import release_docs as docs, signed_release as release
from tools.tests import temporary_env

SHA = "a" * 40
VERSION = "r14.25.3"


class Server:
    def __init__(self):
        self.metadata = {"version_name": VERSION, "version_code": 248, "source_sha": SHA,
            "apk": "CustoMIUIzer-A14-r14.25.3-eae252.apk", "apk_sha256": "b" * 64, "apk_size": 42,
            "repository": release.REPO, "workflow": release.WORKFLOW, "source_ref": "refs/heads/main",
            "certificate_sha256": release.CERT, "application_id": "tv.withaibuild.customiuizer.r14",
            "min_sdk": 34, "target_sdk": 34, "abi": "arm64-v8a", "debuggable": False}
        self.raw = json.dumps(self.metadata) + "\n"
        assets = [{"name": self.metadata["apk"], "digest": "sha256:" + "b" * 64, "size": 42},
                  {"id": 9, "name": "build-metadata.json", "size": len(self.raw.encode()),
                   "digest": "sha256:" + hashlib.sha256(self.raw.encode()).hexdigest()}]
        self.source = {"id": 1, "tag_name": VERSION, "target_commitish": SHA, "draft": False,
                       "prerelease": False, "assets": assets, "html_url": "https://github.com/source/release"}
        self.download = dict(copy.deepcopy(self.source), id=2, tag_name="248-" + VERSION)
        self.head = "c" * 40
        self.old_tree = {"LICENSE": {"mode": "100644", "sha": "preserve"}}
        self.new_tree = None
        self.writes = []
        self.reads = []
        self.fail_after_patch = False
        self.race = False
        self.head_reads = 0

    def text(self, filename):
        if filename.endswith("scope.list"):
            return "system\nandroid\ncom.android.systemui\n"
        if filename.endswith("module.prop"):
            return "minApiVersion=102\ntargetApiVersion=102\nstaticScope=true\n"
        user, engineering = ("用户变化", "工程说明") if filename == "CHANGELOG.md" else ("User changes", "Engineering notes")
        return ("## Unreleased\n\n- NEVER_PUBLISH\n\n## r14.25.3\n\nversionCode 248. Changes since r14.25.1:\n\n"
                f"### {user}\n\nOverview.\n\n" + "\n".join(f"- User change {i}." for i in range(4)) +
                f"\n\n### {engineering}\n\n- INTERNAL_ONLY\n\n## r14.25.1\n\nversionCode 246.\n\n- Prior user change.\n")

    def api(self, endpoint, *, env=None, **fields):
        self.reads.append(endpoint)
        if endpoint == f"repos/{release.REPO}/releases/latest": return copy.deepcopy(self.source)
        if endpoint == f"repos/{docs.DOWNLOAD}/releases/latest": return copy.deepcopy(self.download)
        if "/git/ref/tags/" in endpoint: return {"object": {"type": "commit", "sha": SHA}}
        if endpoint.endswith("/contents?ref=" + SHA):
            return [{"name": name, "type": "file"} for name, _ in release.CURRENT_CHANGELOGS]
        if "/contents/" in endpoint:
            if not endpoint.endswith("?ref=" + SHA): raise AssertionError("Source must use the exact published SHA")
            filename = endpoint.split("/contents/", 1)[1].split("?", 1)[0]
            return {"content": base64.b64encode(self.text(filename).encode()).decode()}
        if "/releases?per_page=100&page=1" in endpoint:
            return [self.source, dict(self.source, tag_name="r14.25.1"), dict(self.source, tag_name="r14.99.0", prerelease=True)]
        if endpoint.endswith("/git/ref/heads/main"):
            self.head_reads += 1
            if self.race and self.head_reads == 2: self.head = "e" * 40
            return {"object": {"sha": self.head}}
        if "/git/commits/" in endpoint:
            return {"tree": {"sha": "old-tree" if self.head == "c" * 40 else "new-tree"}}
        if "/git/trees/" in endpoint:
            tree = self.old_tree if endpoint.endswith("old-tree") else self.new_tree
            return {"tree": [dict(value, path=key, type="blob") for key, value in tree.items()], "truncated": False}
        raise AssertionError(endpoint)

    def write(self, endpoint, payload, env, method="POST"):
        self.writes.append((endpoint, copy.deepcopy(payload), method))
        if endpoint.endswith("/git/trees"):
            self.new_tree = copy.deepcopy(self.old_tree)
            for item in payload["tree"]:
                assert item["path"] in docs.FILES and item["mode"] == "100644"
                self.new_tree[item["path"]] = {"mode": "100644", "sha": docs.blob_sha(item["content"])}
            return {"sha": "new-tree"}
        if endpoint.endswith("/git/commits"):
            assert payload["parents"] == ["c" * 40]
            return {"sha": "d" * 40}
        assert endpoint.endswith("/git/refs/heads/main") and method == "PATCH" and payload["force"] is False
        self.head = payload["sha"]
        self.old_tree = self.new_tree
        if self.fail_after_patch:
            self.fail_after_patch = False
            raise RuntimeError("Connection lost after successful patch")
        return {"object": {"sha": self.head}}


class DownloadDocumentsTest(unittest.TestCase):
    def test_latest_binding_checks_the_registered_code_and_preserves_both_history_links(self):
        server = Server()
        tag = VERSION + "-248"
        server.source["tag_name"] = tag
        native_text = server.text
        def text(filename):
            original = native_text(filename)
            if filename.startswith("CHANGELOG"):
                return f"## {tag}\nversionCode 248.\n- Corrected.\n\n" + original.replace("versionCode 248.", "versionCode 247.")
            return original
        server.text = text
        native_api = server.api
        def api(endpoint, **kwargs):
            result = native_api(endpoint, **kwargs)
            if "/releases?per_page=" in endpoint:
                result.append(dict(server.source, tag_name=VERSION))
            return result
        server.api = api
        with self.context(server), patch.dict(release.POLICY, correction_builds={VERSION: [248]}):
            result = docs.documents(docs.published_version(tag))
            self.assertIn(f"/releases/tag/{tag})", result["CHANGELOG.md"])
            self.assertIn(f"/releases/tag/{VERSION})", result["CHANGELOG.md"])
            self.assertIn("Corrected.", result["README_EN.md"])
            self.assertNotIn("User change 0.", result["README_EN.md"])
            for swapped in (VERSION, VERSION + "-249"):
                server.source["tag_name"] = swapped
                with self.assertRaises(ValueError):
                    docs.published_version()

    def context(self, server):
        from contextlib import ExitStack
        stack = ExitStack()
        stack.enter_context(patch.object(release, "api", side_effect=server.api))
        stack.enter_context(patch.object(release, "optional_api", side_effect=server.api))
        stack.enter_context(patch.object(docs, "metadata_bytes", side_effect=lambda _: server.raw.encode("utf-8")))
        stack.enter_context(patch.object(docs, "write_api", side_effect=server.write))
        return stack

    def test_exact_published_source_generates_concise_bilingual_documents_and_native_scope(self):
        server = Server()
        with self.context(server):
            result = docs.documents(docs.published_version(VERSION))
        self.assertEqual(docs.FILES, set(result))
        self.assertEqual(["system", "android", "com.android.systemui"], json.loads(result["SCOPE"]))
        for filename in ("README.md", "README_EN.md", "CHANGELOG.md", "CHANGELOG_CN.md"):
            self.assertIn(VERSION, result[filename])
            self.assertNotIn("NEVER_PUBLISH", result[filename])
            self.assertNotIn("INTERNAL_ONLY", result[filename])
        self.assertIn(server.metadata["apk"], result["README.md"])
        self.assertIn("/commit/" + SHA, result["README_EN.md"])
        image = "app/src/main/res/drawable-nodpi/wechat_donation_code.webp"
        self.assertTrue((release.ROOT / image).is_file())
        donation = f"https://raw.githubusercontent.com/{release.REPO}/{SHA}/{image}"
        for filename in ("README.md", "README_EN.md"):
            self.assertIn(f"/blob/{SHA}/{filename})", result[filename])
            self.assertIn(f"/blob/{SHA}/COMPATIBILITY.md)", result[filename])
            self.assertEqual(1, result[filename].count(release.POLICY["community_url"]))
            label = "微信赞赏码" if filename == "README.md" else "WeChat donation code"
            self.assertTrue(result[filename].endswith(f'\n<img src="{donation}" alt="{label}" width="320">\n'))
            self.assertEqual(1, result[filename].count(donation))
            self.assertEqual(1, result[filename].count(label))
            self.assertNotIn("/issues", result[filename])
        self.assertIn("/blob/main/README_EN.md)", result["README_EN.md"])
        download_docs = f"https://github.com/{docs.DOWNLOAD}/blob/main"
        self.assertIn(f"[English]({download_docs}/README_EN.md)", result["README.md"])
        self.assertIn(f"[简体中文]({download_docs}/README.md)", result["README_EN.md"])
        self.assertIn(f"[更新记录]({download_docs}/CHANGELOG_CN.md)", result["README.md"])
        self.assertIn(f"[Changelog]({download_docs}/CHANGELOG.md)", result["README_EN.md"])
        self.assertIn(f"[English]({download_docs}/CHANGELOG.md)", result["CHANGELOG_CN.md"])
        self.assertIn(f"[简体中文]({download_docs}/CHANGELOG_CN.md)", result["CHANGELOG.md"])

    def test_readme_uses_authored_summary_but_changelog_keeps_the_full_user_details(self):
        server = Server()
        original = server.text
        def text(filename):
            value = original(filename)
            if filename not in {"CHANGELOG.md", "CHANGELOG_EN.md"}:
                return value
            user, summary = ("用户变化", "发行摘要") if filename == "CHANGELOG.md" else ("User changes", "Release summary")
            return value.replace(f"### {user}", f"### {summary}\n\n- Brief release overview.\n\n### {user}", 1)
        server.text = text
        with self.context(server):
            result = docs.documents(docs.published_version(VERSION))
        for filename in ("README.md", "README_EN.md"):
            self.assertIn("Brief release overview.", result[filename])
            self.assertNotIn("User change 0.", result[filename])
        for filename in ("CHANGELOG.md", "CHANGELOG_CN.md"):
            self.assertIn("User change 0.", result[filename])
            self.assertNotIn("Brief release overview.", result[filename])

    def test_consolidated_history_is_verified_and_cannot_replace_current_apk_notes(self):
        server = Server()
        historical = "r14.25.1"
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            for filename, language in release.CURRENT_CHANGELOGS:
                user, engineering = ("用户变化", "工程说明") if language == "简体中文" else ("User changes", "Engineering notes")
                (root / filename).write_text(
                    f"## {VERSION}\n\nversionCode 248.\n\n- NEVER_USE_MAINTENANCE_CURRENT\n\n"
                    f"## {historical}\n\nversionCode 246.\n\n### {user}\n\n- Reviewed cumulative history.\n\n"
                    f"### {engineering}\n\n- INTERNAL_ONLY\n", encoding="utf-8")
            with self.context(server):
                published = docs.published_version(VERSION)
                with patch.object(release, "ROOT", root), patch.dict(release.POLICY,
                        consolidated_releases=[historical], archived_source_snapshots={}), \
                        patch.object(docs, "published_version", return_value={"metadata": {"version_code": 246}}) as verified:
                    result = docs.documents(published)
                    verified.assert_called_once_with(historical, require_download=False, latest_only=False)
                    for filename in ("CHANGELOG.md", "CHANGELOG_CN.md"):
                        self.assertIn("Reviewed cumulative history.", result[filename])
                    for filename in ("README.md", "README_EN.md"):
                        self.assertNotIn("Reviewed cumulative history.", result[filename])
                        self.assertIn("User change 0.", result[filename])
                    self.assertNotIn("NEVER_USE_MAINTENANCE_CURRENT", "\n".join(result.values()))
                    verified.return_value = {"metadata": {"version_code": 999}}
                    with self.assertRaisesRegex(ValueError, "versionCode differs"):
                        docs.documents(published)
                    verified.side_effect = ValueError("Published metadata violates the A14 release contract")
                    with self.assertRaisesRegex(ValueError, "violates the A14 release contract"):
                        docs.documents(published)
                # A withdrawal may make a consolidated historical version Latest.
                # Its own notes must still come from its published source, without
                # accepting maintenance text or requiring a second history lookup.
                with patch.object(release, "ROOT", root), patch.dict(release.POLICY,
                        consolidated_releases=[VERSION], archived_source_snapshots={VERSION: {}}), \
                        patch.object(docs, "published_version") as historical_lookup:
                    result = docs.documents(published)
                    historical_lookup.assert_not_called()
                    self.assertNotIn("NEVER_USE_MAINTENANCE_CURRENT", "\n".join(result.values()))
                    for filename in ("README.md", "README_EN.md"):
                        self.assertIn("User change 0.", result[filename])
            self.assertEqual([], server.writes)

    def test_editorial_notes_require_both_releases_bound_to_the_original_source(self):
        server = Server()
        with self.context(server), tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            published = docs.published_version(VERSION)
            for filename, _ in release.CURRENT_CHANGELOGS:
                (root / filename).write_text(
                    f"## {VERSION}\n\nversionCode 248.\n\n- Approved milestone summary.\n", encoding="utf-8")
            with patch.object(release, "ROOT", root), patch.dict(release.POLICY, published_notes_revisions={VERSION: SHA}):
                result = docs.documents(published)
                for filename in ("README.md", "README_EN.md", "CHANGELOG.md", "CHANGELOG_CN.md"):
                    self.assertIn("Approved milestone summary.", result[filename])
                    self.assertNotIn("User change 0.", result[filename])
                for filename in ("CHANGELOG.md", "CHANGELOG_CN.md"):
                    self.assertNotIn("r14.25.1", result[filename])
                with self.assertRaisesRegex(ValueError, "both repositories"):
                    docs.documents(dict(published, download=None))
                with self.assertRaisesRegex(ValueError, "original release"):
                    docs.documents(dict(published, source_sha="b" * 40))

    def test_community_link_is_shared_by_source_docs_and_app_build(self):
        url = release.POLICY["community_url"]
        self.assertEqual("https://t.me/customiuizerA14", url)
        self.assertEqual("米客 A14｜CustoMIUIzer A14｜HyperOS 1 / Android 14", release.POLICY["repository_description"])
        for filename in ("README.md", "README_EN.md"):
            text = (release.ROOT / filename).read_text(encoding="utf-8")
            self.assertEqual(1, text.count(url))
            self.assertNotIn("/issues", text)
        build = (release.ROOT / "app/build.gradle.kts").read_text(encoding="utf-8")
        self.assertIn('releasePolicy["community_url"]', build)
        self.assertIn('buildConfigField("String", "COMMUNITY_URL", JsonOutput.toJson(communityUrl))', build)
        self.assertIn(url, release.community_notes())
        self.assertEqual(1, len(release.community_notes().splitlines()))
        self.assertNotIn("#", release.community_notes())

    def test_stable_identity_asset_and_platform_mismatches_fail_without_any_write(self):
        for key, value in (("draft", True), ("prerelease", True), ("tag_name", "r14.99.0"), ("target_commitish", "f" * 40)):
            server = Server(); server.source[key] = value
            with self.subTest(key=key), self.context(server), self.assertRaises(ValueError):
                docs.sync_published(VERSION, apply=True)
            self.assertEqual([], server.writes)
        server = Server(); server.download["assets"][0]["digest"] = "sha256:" + "f" * 64
        with self.context(server), self.assertRaisesRegex(ValueError, "assets differ"):
            docs.sync_published(VERSION, apply=True)
        self.assertEqual([], server.writes)

    def test_metadata_digest_mismatch_and_wrong_scope_do_not_write(self):
        server = Server(); server.raw += " "
        with self.context(server), self.assertRaisesRegex(ValueError, "metadata bytes"):
            docs.sync_published(VERSION, apply=True)
        self.assertEqual([], server.writes)
        server = Server()
        with self.context(server), patch.object(docs, "source_text", return_value="invalid"), self.assertRaises(ValueError):
            docs.sync_published(VERSION, apply=True)
        self.assertEqual([], server.writes)

    def test_source_only_release_remains_a_valid_review_baseline_while_download_is_older(self):
        server = Server(); server.download["tag_name"] = "246-r14.25.1"
        with self.context(server):
            baseline = docs.published_version(require_download=False)
            self.assertEqual(VERSION, baseline["metadata"]["version_name"])
            self.assertIsNone(baseline["download"])
            with self.assertRaisesRegex(ValueError, "same latest stable"):
                docs.published_version(VERSION)

    def test_original_crlf_metadata_bytes_are_hashed_before_json_decoding(self):
        server = Server()
        server.raw = json.dumps(server.metadata, indent=2).replace("\n", "\r\n") + "\r\n"
        for record in (server.source, server.download):
            asset = record["assets"][1]
            asset["size"] = len(server.raw.encode())
            asset["digest"] = "sha256:" + hashlib.sha256(server.raw.encode()).hexdigest()
        with self.context(server):
            self.assertEqual(VERSION, docs.published_version(VERSION)["metadata"]["version_name"])

    def test_preview_is_read_only_and_repeated_sync_has_no_commit(self):
        server = Server()
        with self.context(server):
            docs.sync_published(VERSION, apply=False)
            self.assertEqual([], server.writes)
            docs.sync_published(VERSION, apply=True)
            writes = len(server.writes)
            docs.sync_published(VERSION, apply=True)
            self.assertEqual(writes, len(server.writes))
        self.assertEqual("preserve", server.new_tree["LICENSE"]["sha"])
        self.assertEqual(1, sum(method == "PATCH" for _, _, method in server.writes))
        commit = next(payload for endpoint, payload, _ in server.writes if endpoint.endswith("/git/commits"))
        self.assertEqual(release.POLICY["commit_identity"], commit["author"])
        self.assertEqual(commit["author"], commit["committer"])
        self.assertTrue(commit["author"]["email"].endswith("@users.noreply.github.com"))

    def archived_source(self, server):
        canonical, app_tree = "9" * 40, "8" * 40
        binding = {"build_source_sha": SHA, "source_sha": canonical,
                   "metadata_sha256": hashlib.sha256(server.raw.encode()).hexdigest(),
                   "apk_sha256": server.metadata["apk_sha256"], "app_tree": app_tree}
        def api(endpoint, **kwargs):
            if "/git/ref/tags/" in endpoint:
                return {"object": {"type": "commit", "sha": canonical}}
            if endpoint == f"repos/{release.REPO}/git/commits/{canonical}":
                return {"tree": {"sha": "snapshot-tree"}}
            if endpoint == f"repos/{release.REPO}/git/trees/snapshot-tree":
                return {"tree": [{"path": "app", "type": "tree", "sha": app_tree}]}
            return server.api(endpoint.replace("?ref=" + canonical, "?ref=" + SHA), **kwargs)
        return binding, api

    def test_pinned_snapshot_keeps_original_metadata_and_labels_the_source_honestly(self):
        server = Server(); binding, endpoint = self.archived_source(server)
        original = copy.deepcopy(server.metadata)
        with self.context(server), patch.object(release, "api", side_effect=endpoint), \
                patch.object(release, "optional_api", side_effect=endpoint), patch.dict(release.POLICY, archived_source_snapshots={VERSION: binding}):
            published = docs.published_version(VERSION)
            result = docs.documents(published)
        self.assertEqual(original, published["metadata"])
        self.assertEqual(binding["source_sha"], published["source_sha"])
        self.assertIn("Anonymized source snapshot", result["README_EN.md"])
        self.assertIn("/commit/" + binding["source_sha"], result["README_EN.md"])
        self.assertIn("Original build source identifier: `" + SHA, result["README_EN.md"])

    def test_archived_snapshot_rejects_binding_or_application_tree_changes_without_writes(self):
        for field, value in (("build_source_sha", "f" * 40), ("metadata_sha256", "f" * 64),
                             ("apk_sha256", "f" * 64), ("source_sha", "invalid"),
                             ("app_tree", "f" * 40), ("unexpected", True)):
            server = Server(); binding, endpoint = self.archived_source(server); binding[field] = value
            with self.subTest(field=field), self.context(server), patch.object(release, "api", side_effect=endpoint), \
                    patch.object(release, "optional_api", side_effect=endpoint), patch.dict(release.POLICY, archived_source_snapshots={VERSION: binding}), self.assertRaises(ValueError):
                docs.sync_published(VERSION, apply=True)
            self.assertEqual([], server.writes)

    def test_archived_release_commitish_is_limited_to_the_original_build_or_pinned_snapshot(self):
        for commitish in (SHA, "9" * 40, "f" * 40):
            server = Server(); binding, endpoint = self.archived_source(server)
            server.source["target_commitish"] = commitish
            with self.subTest(commitish=commitish), self.context(server), \
                    patch.object(release, "api", side_effect=endpoint), \
                    patch.object(release, "optional_api", side_effect=endpoint), \
                    patch.dict(release.POLICY, archived_source_snapshots={VERSION: binding}):
                if commitish == "f" * 40:
                    with self.assertRaisesRegex(ValueError, "source identity"):
                        docs.published_version(VERSION)
                else:
                    self.assertEqual("9" * 40, docs.published_version(VERSION)["source_sha"])

    def test_archived_snapshot_rejects_replaced_metadata_even_with_a_matching_asset_digest(self):
        server = Server(); binding, endpoint = self.archived_source(server)
        server.raw = server.raw.rstrip() + "\n\n"
        for record in (server.source, server.download):
            record["assets"][1].update(size=len(server.raw.encode()),
                digest="sha256:" + hashlib.sha256(server.raw.encode()).hexdigest())
        with self.context(server), patch.object(release, "api", side_effect=endpoint), \
                patch.object(release, "optional_api", side_effect=endpoint), patch.dict(release.POLICY, archived_source_snapshots={VERSION: binding}), \
                self.assertRaisesRegex(ValueError, "binding differs"):
            docs.sync_published(VERSION, apply=True)
        self.assertEqual([], server.writes)

    def test_unknown_patch_outcome_recovers_by_readback_without_a_second_commit(self):
        server = Server(); server.fail_after_patch = True
        with self.context(server):
            with self.assertRaises(RuntimeError): docs.sync_published(VERSION, apply=True)
            writes = len(server.writes)
            docs.sync_published(VERSION, apply=True)
            self.assertEqual(writes, len(server.writes))

    def test_concurrent_main_advance_stops_before_the_public_mutation(self):
        server = Server(); server.race = True
        with self.context(server), self.assertRaisesRegex(ValueError, "main advanced"):
            docs.sync_published(VERSION, apply=True)
        self.assertFalse(any(method == "PATCH" for _, _, method in server.writes))

    def test_newer_latest_before_commit_prevents_rollback(self):
        server = Server()
        with self.context(server), patch.object(docs, "published_version", side_effect=[
                {"metadata": server.metadata, "source": server.source}, ValueError("latest changed")]):
            with self.assertRaisesRegex(ValueError, "latest changed"): docs.sync_published(VERSION, apply=True)
        self.assertFalse(any(method == "PATCH" for _, _, method in server.writes))


class BaselineReviewTest(unittest.TestCase):
    def test_legacy_notes_baseline_uses_the_published_tag_without_modern_assets(self):
        record = {"tag_name":"r14.24.1", "draft":False, "prerelease":False, "assets":[]}
        with patch.object(release,"api",side_effect=[record,{"object":{"type":"tag","sha":"b"*40}},{"object":{"type":"commit","sha":SHA}}]), \
             patch.object(docs,"source_text",return_value='val lastVersion = 245\nval lastVersionName = "r14.24.1"\n') as source:
            result=docs.notes_baseline("r14.24.1")
            self.assertEqual({"version_name":"r14.24.1","version_code":245,"source_sha":SHA},result["metadata"])
            source.assert_called_once_with("app/build.gradle.kts",SHA)

    def test_notes_baseline_rejects_unpublished_or_mismatched_source(self):
        record={"tag_name":"r14.24.1","draft":False,"prerelease":False}
        for changed in ({"draft":True},{"prerelease":True},{"tag_name":"r14.24.2"}):
            with self.subTest(changed=changed),patch.object(release,"api",return_value=dict(record,**changed)),self.assertRaisesRegex(ValueError,"actually published"):
                docs.notes_baseline("r14.24.1")
        with patch.object(release,"api",side_effect=[record,{"object":{"type":"commit","sha":SHA}}]), \
             patch.object(docs,"source_text",return_value='val lastVersion = 246\nval lastVersionName = "r14.25.1"\n'),self.assertRaisesRegex(ValueError,"disagree"):
            docs.notes_baseline("r14.24.1")

    def test_cumulative_notes_and_published_safety_baselines_coexist_without_removing_history(self):
        latest={"metadata":{"version_name":"r14.25.3","version_code":248,"source_sha":"b"*40},"source":{"html_url":"https://example.test/stable"}}
        notes={"metadata":{"version_name":"r14.24.1","version_code":245,"source_sha":"a"*40},"source":{"html_url":"https://example.test/notes-base"}}
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp)
            for filename,language in release.CURRENT_CHANGELOGS:
                marker="自 r14.24.1 起的变更：" if language=="简体中文" else "Changes since r14.24.1:"
                (root/filename).write_text(f"## r14.25.5\n\nversionCode 254. {marker}\n\n- Reviewed cumulative change.\n\n## r14.25.3\n\nversionCode 248.\n\n## r14.25.1\n\nversionCode 246.\n\n## r14.24.1\n\nversionCode 245.\n",encoding="utf-8")
            with patch.object(release,"ROOT",root),patch.dict(release.POLICY,cumulative_releases={"r14.25.5":{"notes_base":"r14.24.1"}}),patch.object(docs,"published_version",return_value=latest) as stable,patch.object(docs,"notes_baseline",return_value=notes) as historical,patch.object(release,"run",return_value="M\tapp/Actual.kt") as command:
                result=docs.review_candidate("r14.25.5",254,"f"*40)
                self.assertIn("Published safety baseline: [r14.25.3]",result)
                self.assertIn("Cumulative notes baseline: [r14.24.1]",result)
                stable.assert_called_once_with(require_download=False);historical.assert_called_once_with("r14.24.1")
                self.assertIn((("git","merge-base","--is-ancestor","a"*40,"b"*40),),command.call_args_list)
                self.assertIn((("git","merge-base","--is-ancestor","b"*40,"f"*40),),command.call_args_list)
                self.assertEqual(("git","diff","--name-status","a"*40,"f"*40,"--"),command.call_args.args)
                for path in root.glob("*.md"):
                    self.assertIn("## r14.25.1",path.read_text(encoding="utf-8"));self.assertIn("## r14.25.3",path.read_text(encoding="utf-8"))
                with self.assertRaisesRegex(ValueError,"versionCode"):docs.review_candidate("r14.25.5",248,"f"*40)
                path=root/"CHANGELOG_EN.md";path.write_text(path.read_text(encoding="utf-8").replace("Changes since r14.24.1:","Changes since r14.25.3:"))
                with self.assertRaisesRegex(ValueError,"designated notes baseline"):docs.review_candidate("r14.25.5",254,"f"*40)

    def test_historical_baseline_is_source_only_and_does_not_change_latest_document_gate(self):
        server = Server()
        def endpoint(path, **kwargs):
            if path == f"repos/{release.REPO}/releases/tags/{VERSION}": return server.source
            return server.api(path, **kwargs)
        with DownloadDocumentsTest().context(server), patch.object(release, "api", side_effect=endpoint):
            self.assertEqual(VERSION, docs.published_version(VERSION, require_download=False, latest_only=False)["metadata"]["version_name"])
            with self.assertRaisesRegex(ValueError, "explicit source"):
                docs.published_version(VERSION, latest_only=False)
            with self.assertRaisesRegex(ValueError, "latest published"):
                docs.published_version("r14.25.1")

    def test_complete_diff_uses_the_actual_published_sha_and_rejects_stale_wording(self):
        server = Server()
        published = {"metadata": server.metadata, "source": server.source}
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            for filename, language in release.CURRENT_CHANGELOGS:
                marker = "自 r14.25.3 起的变更：" if language == "简体中文" else "Changes since r14.25.3:"
                (root / filename).write_text(f"## r14.25.4\n\nversionCode 249. {marker}\n\n- Reviewed user change.\n", encoding="utf-8")
            with patch.object(release, "ROOT", root), patch.object(docs, "published_version", return_value=published), patch.object(release, "run", return_value="M\tapp/Actual.kt\nD\tapp/Removed.kt") as command:
                summary = docs.review_candidate("r14.25.4", 249, "f" * 40)
                self.assertIn(SHA, summary); self.assertIn("Removed.kt", summary)
                self.assertEqual(("git", "diff", "--name-status", SHA, "f" * 40, "--"), command.call_args.args)
                for filename, _ in release.CURRENT_CHANGELOGS:
                    path = root / filename
                    path.write_text(path.read_text(encoding="utf-8").replace("r14.25.3", "r14.25.1"), encoding="utf-8")
                with self.assertRaisesRegex(ValueError, "last successfully published"):
                    docs.review_candidate("r14.25.4", 249, "f" * 40)

    def test_document_retry_rejects_an_untrusted_native_workflow_without_an_approval_token(self):
        for ref in ("refs/heads/untrusted","refs/heads/main","refs/heads/master"):
            env={"GITHUB_ACTIONS":"true","GITHUB_REPOSITORY":release.REPO,"GITHUB_EVENT_NAME":"workflow_dispatch",
                 "GITHUB_REF":ref,"GITHUB_SHA":SHA,"GITHUB_WORKFLOW_REF":"attacker/untrusted.yml@refs/heads/master"}
            with temporary_env(**env),patch("sys.argv",["signed_release.py","sync-docs","--version",VERSION,"--apply"]),patch.object(docs,"sync_published") as sync:
                self.assertEqual(1,release.main());sync.assert_not_called()

    def test_initial_release_requires_the_pinned_stable_source_and_unchanged_app_tree(self):
        server = Server()
        candidate = "f" * 40
        app_tree = "e" * 40
        published = {"metadata": server.metadata, "source": server.source}
        policy = {"version_name": "r2612.1", "version_code": 700, "previous_source": SHA, "app_tree": app_tree}
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            for filename, _ in release.CURRENT_CHANGELOGS:
                (root / filename).write_text("## r2612.1\n\nversionCode 700.\n\n- User change.\n", encoding="utf-8")
            with patch.object(release, "ROOT", root), patch.object(docs, "published_version", return_value=published), \
                    patch.dict(release.POLICY, initial_release=policy):
                with patch.object(release, "run", side_effect=[candidate, app_tree, "M\tapp/Actual.kt"]) as command:
                    docs.review_candidate("r2612.1", 700, candidate)
                    self.assertEqual(("git", "rev-list", "--parents", "-n", "1", candidate), command.call_args_list[0].args)
                for evidence in ([f"{candidate} {SHA}"], [candidate, "a" * 40]):
                    with patch.object(release, "run", side_effect=evidence), self.assertRaisesRegex(ValueError, "verified application tree"):
                        docs.review_candidate("r2612.1", 700, candidate)
                with patch.dict(policy, previous_source="b" * 40), self.assertRaisesRegex(ValueError, "previous stable release"):
                    docs.review_candidate("r2612.1", 700, candidate)

    def test_candidate_comparison_uses_the_pinned_snapshot_without_relabeling_the_old_build(self):
        server = Server(); canonical = "9" * 40
        published = {"metadata": server.metadata, "source": server.source, "source_sha": canonical}
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            for filename, language in release.CURRENT_CHANGELOGS:
                marker = "自 r14.25.3 起的变更：" if language == "简体中文" else "Changes since r14.25.3:"
                (root / filename).write_text(f"## r14.25.4\n\nversionCode 249. {marker}\n\n- Reviewed user change.\n", encoding="utf-8")
            with patch.object(release, "ROOT", root), patch.object(docs, "published_version", return_value=published), \
                    patch.object(release, "run", return_value="M\tapp/Actual.kt") as command:
                docs.review_candidate("r14.25.4", 249, "f" * 40)
            self.assertEqual(("git", "merge-base", "--is-ancestor", canonical, canonical), command.call_args_list[0].args)
            self.assertEqual(("git", "merge-base", "--is-ancestor", canonical, "f" * 40), command.call_args_list[1].args)
            self.assertEqual(("git", "diff", "--name-status", canonical, "f" * 40, "--"), command.call_args_list[2].args)
        self.assertEqual(SHA, server.metadata["source_sha"])

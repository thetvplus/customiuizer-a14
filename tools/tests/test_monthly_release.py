"""Real, disposable Git graphs and offline release API fixtures. No project refs or network."""
import base64
from contextlib import chdir, ExitStack
from copy import deepcopy
from datetime import date
import json
import shlex
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from tools import check_release_metadata as check, ci_contract_scan, monthly_notes as notes, monthly_release as month, prepare_release
from tools import release_cleanup as retire, release_docs as docs, signed_release as release
from tools.tests import temporary_env


class MonthlyTest(unittest.TestCase):
    def test_numeric_order_closed_month_and_late_finalization(self):
        versions = ["r2612.10-rc1", "r2612.10", "r2612.999999", "r2612", "r2701.1", "r2701"]
        self.assertEqual(versions, sorted(reversed(versions), key=release.tag_order))
        for tag in ("r2699", "r2612-rc1", "r2612.01", "r2612.0"):
            with self.assertRaises(ValueError):
                release.tag_order(tag)
        day = date(2027, 1, 1)
        release.check_release_sequence("r2612", "r2612.10", day)
        release.check_release_sequence("r2701.1", "r2612", day)
        for candidate, previous, when in (("r2612.11", "r2612", date(2026, 12, 31)),
                                           ("r2612", "r2701.1", day), ("r2701", "r2612", day)):
            with self.assertRaises(ValueError):
                release.check_release_sequence(candidate, previous, when)

    def test_monthly_push_does_not_sign_and_partial_destination_is_rejected(self):
        sha = "a" * 40
        with temporary_env(GITHUB_EVENT_NAME="workflow_run"), ExitStack() as stack:
            stack.enter_context(patch.object(release, "event_source", return_value=(month.MAIN, sha)))
            stack.enter_context(patch.object(release, "dispatch_options", return_value=("both", False)))
            stack.enter_context(patch.object(release, "source_version", return_value=("r2612", 710)))
            stack.enter_context(patch.object(release, "automatic_ci", return_value={"event": "push"}))
            stack.enter_context(patch.object(release, "require_current_main"))
            out = stack.enter_context(patch.object(release, "output"))
            release.release_plan()
            self.assertEqual("false", out.call_args.kwargs["ready"])
            with self.assertRaisesRegex(ValueError, "both repositories"):
                release.publish_verified(Path("."), "1", "source", dict(version_name="r2612", version_code=710, source_sha=sha))

    def test_daily_candidate_must_have_one_parent_equal_to_the_previous_public_tag(self):
        prior, candidate = "1" * 40, "2" * 40
        gradle = b'val lastVersion = 710\nval lastVersionName = "r2612"'
        with ExitStack() as stack:
            stack.enter_context(patch.object(release, "check_tag"))
            stack.enter_context(patch.object(release, "optional_api", return_value=None))
            stack.enter_context(patch.object(release, "check_release_sequence"))
            records = [{"tag_name": "r2612", "draft": False}]
            stack.enter_context(patch.object(release, "api", side_effect=[records, {"content": base64.b64encode(gradle)}] * 3))
            for parent in (prior, "3" * 40, prior + " " + candidate):
                with patch.object(release, "run", side_effect=[prior, parent]):
                    if parent == prior:
                        release.check_new_release("r2701.1", 711, candidate)
                    else:
                        with self.assertRaisesRegex(ValueError, "exactly one"):
                            release.check_new_release("r2701.1", 711, candidate)

    def test_deploy_identity_is_scoped_to_history_and_removed_even_on_failure(self):
        with tempfile.TemporaryDirectory() as runner, temporary_env(RUNNER_TEMP=runner):
            def reject(remote, *args, ssh):
                self.assertEqual(f"git@github.com:{release.REPO}.git", remote)
                argv = shlex.split(ssh)
                self.assertIn("-oStrictHostKeyChecking=yes", argv)
                self.assertNotIn("fixture-data", ssh)
                self.assertEqual("fixture-data\n", Path(argv[argv.index("-i")+1]).read_text())
                raise RuntimeError("rejected")
            with patch.object(month, "push", side_effect=reject), self.assertRaisesRegex(RuntimeError, "rejected"):
                month.update_history("a"*40, "b"*40, None, "fixture-data")
            self.assertEqual([], list(Path(runner).iterdir()))

    def test_monthly_workflow_is_manual_and_scoped(self):
        filename = "a14-monthly.yml"
        source = (release.ROOT / ".github/workflows" / filename).read_text(encoding="utf-8")
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / filename
            for old, new in (("", ""), ("default: preview", "default: finalize"),
                             ("actions: write", "contents: write"), ("secrets.A14_MONTHLY_SSH", "github.token"),
                             ("  workflow_dispatch:", "  push:\n  workflow_dispatch:"),
                             ("github.sha", "github.ref"), ("release-monthly", "release-signing"),
                             ("a14-release-publish", "independent"), ("inputs.operation == 'rollback'", "true")):
                path.write_text(source.replace(old, new), encoding="utf-8")
                self.assertEqual(bool(old), bool(ci_contract_scan.scan_workflow(path, "main", "main")), old)


class MonthlyGraphTest(unittest.TestCase):
    def setUp(self):
        stack = ExitStack()
        self.addCleanup(stack.close)
        root = Path(stack.enter_context(tempfile.TemporaryDirectory()))
        self.remote = str(root / "remote.git")
        self.repo = root / "source"
        self.repo.mkdir()
        stack.enter_context(chdir(self.repo))
        self.git("init", "--bare", "-b", "main", self.remote)
        self.git("init", "-b", "main")
        self.git("config", "user.name", "Fixture")
        self.git("config", "user.email", "test@example.invalid")
        self.git("config", "commit.gpgSign", "false")
        Path("app").mkdir()
        Path("tools").mkdir()
        Path("tools/release-policy.json").write_text("{}", encoding="utf-8")
        self.write("r2612.1", 700)
        self.first = self.save("r2612.1")

    def git(self, *args):
        return subprocess.check_output(["git", *args], encoding="utf-8", stderr=subprocess.PIPE).strip()

    def write(self, name, code, *, pending=False):
        Path("app/build.gradle.kts").write_text(f'val lastVersion = {code}\nval lastVersionName = "{name}"\n')
        for i, (filename, _) in enumerate(month.CURRENT_CHANGELOGS):
            Path(("README.md", "README_EN.md")[i]).write_text(f"Version {chr(96)}{name}{chr(96)} versionCode {code}\n")
            p = Path(filename)
            heading = ("未发布", "Unreleased")[i]
            intro = f"# Notes\n\n## {heading}\n\n"
            previous = p.read_text(encoding="utf-8").removeprefix(intro) if p.exists() else ""
            body = "\n\n".join(f"### {labels[i]}\n\n- {group} {i}." for group, labels in notes.HEADINGS.items())
            extra = "- Pending change.\n\n" if pending else ""
            p.write_text(f"{intro}{extra}## {name}\n\nversionCode {code}.\n\n{body}\n\n{previous}", encoding="utf-8")

    def save(self, tag=None):
        self.git("add", ".")
        self.git("commit", "-qm", tag or "Prepare month")
        if tag:
            self.git("tag", tag)
        return self.git("rev-parse", "HEAD")

    def prepare(self, name, code):
        draft = notes.draft(self.repo, name)
        draft["reviewed"] = True
        changes = prepare_release.plan(self.repo, name, code, date(2027, 2, 1), monthly=draft)
        for path, value in changes.items():
            path.write_text(value, encoding="utf-8")
        return self.save()

    def close(self, name, code):
        stage = self.prepare(name, code)
        daily, base = month.boundary(name, stage)
        self.git("push", "-q", self.remote, "main")
        final = month.commit(name, stage, base)
        backup = month.archive(name, stage)
        month.push(self.remote, stage, final, backup)
        self.git("fetch", "-q", self.remote, f"{backup}:{backup}")
        self.assertEqual((daily, base), month.verify_final(name, final))
        self.assertEqual(final, self.git("--git-dir", self.remote, "rev-parse", "main"))
        self.git("update-ref", month.MAIN, final, stage)
        self.git("tag", name, final)
        return final

    def test_two_months_retain_exact_previous_root_and_tags(self):
        self.write("r2612.2", 701, pending=True)
        last = self.save("r2612.2")
        dec = self.close("r2612", 702)
        self.assertEqual([], month.parents(dec))
        self.assertEqual(last, self.git("rev-parse", "r2612.2"))
        self.assertEqual("Release r2612", self.git("show", "-s", "--format=%s", dec))
        self.write("r2701.1", 703)
        self.save("r2701.1")
        jan = self.close("r2701", 704)
        self.assertEqual([jan, dec], self.git("rev-list", "main").split())
        self.assertEqual(dec, self.git("rev-parse", "r2612"))
        self.assertEqual([dec], month.parents(jan))
        meta = dict(version_name="r2701", version_code=704, source_sha=jan, apk="file.apk",
                    application_id="test", apk_size=1, apk_sha256="a" * 64)
        published = dict(metadata=meta, source=dict(tag_name="r2701"))
        def source(path, sha):
            if path.endswith("scope.list"):
                return "system"
            if path.endswith("module.prop"):
                return "minApiVersion=102"
            return self.git("show", f"{sha}:{path}")
        files = [dict(name=f, type="file") for f, _ in month.CURRENT_CHANGELOGS]
        with patch.object(docs, "source_text", side_effect=source), patch.object(release, "api",
                side_effect=[files, [dict(tag_name="r2701", draft=False, prerelease=False)]]):
            published_docs = docs.documents(published)
        for filename in ("CHANGELOG.md", "CHANGELOG_CN.md"):
            self.assertIn("/tree/r2612", published_docs[filename])
            self.assertNotIn("/releases/tag/r2612", published_docs[filename])
        stage = self.git("show", "-s", "--format=%B", jan).split()[-1]
        wrong = month.commit("r2701", stage, "")
        with self.assertRaisesRegex(ValueError, "parent"):
            month.verify_final("r2701", wrong)
        text = Path("CHANGELOG.md").read_text(encoding="utf-8")
        self.assertIn("Pending change.", text)
        self.assertEqual(["r2701", "r2612"], [v for v, _ in notes.changelog_sections(text)])

    def test_unclosed_month_is_retained_and_stale_lease_cannot_write_archive(self):
        self.write("r2701.1", 701)
        tip = self.save("r2701.1")
        stage = self.prepare("r2701", 702)
        self.assertEqual((tip, self.first), month.boundary("r2701", stage))
        final = month.commit("r2701", stage, self.first)
        archive = month.archive("r2701", stage)
        self.git("push", "-q", self.remote, f"{tip}:{month.MAIN}")
        with self.assertRaisesRegex(ValueError, "unconfirmed"):
            month.push(self.remote, stage, final, archive)
        self.assertEqual(tip, self.git("--git-dir", self.remote, "rev-parse", "main"))
        self.assertEqual("", self.git("--git-dir", self.remote, "tag", "--list"))
        self.git("push", "-q", self.remote, "main")
        month.push(self.remote, stage, final, archive)
        month.push(self.remote, final, tip, None)
        self.assertEqual(tip, self.git("--git-dir", self.remote, "rev-parse", "main"))
        self.assertEqual(stage, self.git("--git-dir", self.remote, "rev-parse", archive))

    def test_stored_transition_exception_is_sha_and_version_specific(self):
        self.write("r2612.2", 701)
        previous = self.save()
        Path("integration").write_text("fix")
        tip = self.save("r2612.2")
        stage = self.prepare("r2612", 702)
        with patch.dict(release.POLICY, monthly_transition_commits={previous: "r2612.2"}):
            self.assertEqual((tip, ""), month.boundary("r2612", stage))
        with patch.dict(release.POLICY, monthly_transition_commits={previous: "r2612.3"}):
            with self.assertRaisesRegex(ValueError, "transition"):
                month.boundary("r2612", stage)

    def test_native_preview_and_published_rollback_do_not_write(self):
        stage = self.prepare("r2612", 701)
        final = month.commit("r2612", stage, "")
        event = self.repo / "event.json"
        self.git("tag", month.archive("r2612", stage).removeprefix("refs/tags/"), stage)
        for sha, job, operation in ((stage, "preview", "preview"), (final, "history", "rollback")):
            self.git("update-ref", month.MAIN, sha)
            event.write_text(json.dumps({"inputs": {"version": "r2612", "operation": operation}}))
            with ExitStack() as stack:
                stack.enter_context(temporary_env(GITHUB_EVENT_NAME="workflow_dispatch", GITHUB_REPOSITORY=release.REPO,
                    GITHUB_REF=month.MAIN, GITHUB_SHA=sha, GITHUB_WORKFLOW_SHA=sha, GITHUB_JOB=job,
                    GITHUB_WORKFLOW_REF=f"{release.REPO}/{month.WORKFLOW}@{month.MAIN}", GH_TOKEN="fixture",
                    GITHUB_EVENT_PATH=str(event)))
                stack.enter_context(patch.dict(release.POLICY, release_target={"version_name": "r2612", "version_code": 701}))
                for method in ("require_current_main", "require_main_ci", "check_new_release", "local_release_notes"):
                    stack.enter_context(patch.object(release, method))
                stack.enter_context(patch.object(release, "optional_api", return_value=None))
                stack.enter_context(patch.object(docs, "published_version", return_value={
                    "source_sha": self.first, "metadata": {"version_name": "r2612.1", "version_code": 700}}))
                stack.enter_context(patch.object(release, "find_release", return_value=None if job == "preview" else {"id": 1}))
                push = stack.enter_context(patch.object(month, "push"))
                if operation == "preview":
                    month.dispatch()
                else:
                    with self.assertRaisesRegex(ValueError, "draft or tag"):
                        month.dispatch()
                push.assert_not_called()

    def test_static_metadata_rejects_non_increasing_daily_code_before_publication(self):
        self.write("r2612.2", 700)
        with patch.object(check, "REPO_ROOT", self.repo), patch.object(check, "GRADLE", self.repo / "app/build.gradle.kts"):
            self.assertTrue(any("non-monotonic" in message for message in check.check()))

    def test_unrelated_commits_and_staging_as_final_are_rejected(self):
        Path("unexpected").write_text("unreleased")
        self.save()
        stage = self.prepare("r2612", 701)
        with self.assertRaisesRegex(ValueError, "unrelated"):
            month.boundary("r2612", stage)
        self.git("tag", month.archive("r2612", stage).removeprefix("refs/tags/"), stage)
        with self.assertRaisesRegex(ValueError, "finalized"):
            month.verify_final("r2612", stage)

    def test_review_is_bound_to_both_languages_and_covers_merged_entries(self):
        self.write("r2612.2", 701, pending=True)
        draft = notes.draft(self.repo, "r2612")
        self.assertEqual(2, len(draft["user"][-1]["sources"]))
        with self.assertRaisesRegex(ValueError, "review"):
            notes.reviewed(self.repo, "r2612", draft)
        draft["reviewed"] = True
        original = deepcopy(draft)
        draft["user"].pop()
        with self.assertRaisesRegex(ValueError, "account"):
            notes.reviewed(self.repo, "r2612", draft)
        path = Path("CHANGELOG_EN.md")
        path.write_text(path.read_text().replace("Pending", "Updated"))
        with self.assertRaisesRegex(ValueError, "stale"):
            notes.reviewed(self.repo, "r2612", original)


class RetirementTest(unittest.TestCase):
    def setUp(self):
        sha = "a" * 40
        self.source = release.REPO
        self.download = docs.DOWNLOAD
        self.removed = []
        self.fail = None
        meta = dict(version_name="r2612", version_code=710, source_sha=sha, run_id=7, run_attempt=1,
                    source_ref=month.MAIN, apk_sha256="b" * 64, repository=self.source,
                    workflow=release.WORKFLOW, apk=release.candidate_filename("r2612", sha))
        build = dict(id=7, head_sha=sha, head_branch="main", path=release.WORKFLOW, run_attempt=1,
                     head_repository={"full_name": self.source})
        keep = dict(id=2, name="r2612", target_commitish=sha, tag_name="r2612", draft=False, prerelease=False,
                    updated_at="stable", body=release.provenance_notes(["Notes"], sha, "7", meta) + "\n" + release.community_notes(),
                    assets=[dict(name=meta["apk"], id=1, digest="apk"), dict(name="build-metadata.json", id=2, digest="meta")])
        old = dict(id=1, tag_name="r2612.1", target_commitish="c" * 40, updated_at="old",
                   draft=False, prerelease=False, immutable=False)
        self.rows = {self.source: [keep, old],
                     self.download: [dict(keep, tag_name="710-r2612"), dict(old, tag_name="700-r2612.1")]}

        def api(path, **kwargs):
            if path == f"repos/{self.source}/actions/runs/7":
                return build
            for repo, rows in self.rows.items():
                if path == f"repos/{repo}/releases/latest":
                    return deepcopy(rows[0])
                if path == f"repos/{repo}/releases?per_page=100&page=1":
                    return deepcopy(rows)
                if path == f"repos/{repo}/releases/1":
                    return deepcopy(rows[1]) if len(rows) > 1 else None
            self.fail_unexpected(path)

        def run(*args, **kwargs):
            if args == ("git", "show", "c" * 40 + ":app/build.gradle.kts"):
                return 'val lastVersion = 700\nval lastVersionName = "r2612.1"\n'
            for repo, rows in self.rows.items():
                if args == ("gh", "api", f"repos/{repo}/releases/1", "--method", "DELETE"):
                    if self.fail == repo:
                        raise RuntimeError("interrupted")
                    self.removed.append(repo)
                    rows.pop(1)
                    return ""
            self.fail_unexpected(args)

        stack = ExitStack()
        self.addCleanup(stack.close)
        stack.enter_context(patch.dict(release.POLICY, release_target={"version_name": "r2612", "version_code": 710}))
        for method in ("require_main_ci", "require_current_main", "monthly_source", "check_tag"):
            stack.enter_context(patch.object(release, method))
        for method in ("api", "optional_api"):
            stack.enter_context(patch.object(release, method, side_effect=api))
        stack.enter_context(patch.object(release, "run", side_effect=run))
        stack.enter_context(patch.object(release, "local_release_notes", return_value=["Notes"]))
        proof = dict(metadata=meta, source_sha=sha, source=keep, download=self.rows[self.download][0])
        stack.enter_context(patch.object(docs, "published_version", return_value=deepcopy(proof)))
        self.sync = stack.enter_context(patch.object(docs, "sync_published"))

    def fail_unexpected(self, value):
        raise AssertionError(f"Unexpected request: {value}")

    def cleanup(self):
        retire.cleanup("r2612", 710, "a" * 40, {})

    def test_both_inventories_and_document_sync_must_pass_before_deletion(self):
        for field, value in (("immutable", True), ("draft", True), ("tag_name", "720-r2701.1")):
            with patch.dict(self.rows[self.download][1], {field: value}), self.assertRaises(ValueError):
                self.cleanup()
        self.sync.side_effect = RuntimeError("documents changed")
        with self.assertRaises(RuntimeError):
            self.cleanup()
        self.assertEqual([], self.removed)

    def test_drift_between_verification_and_delete_stops_both_repositories(self):
        self.rows[self.download][0]["updated_at"] = "changed"
        with self.assertRaisesRegex(ValueError, "during cleanup"):
            self.cleanup()
        self.assertEqual([], self.removed)

    def test_interrupted_dual_cleanup_resumes_by_id_without_touching_latest(self):
        self.fail = self.download
        with self.assertRaisesRegex(RuntimeError, "interrupted"):
            self.cleanup()
        self.assertEqual([self.source], self.removed)
        self.fail = None
        self.cleanup()
        self.cleanup()
        self.assertEqual([self.source, self.download], self.removed)
        for rows in self.rows.values():
            self.assertEqual([2], [r["id"] for r in rows])

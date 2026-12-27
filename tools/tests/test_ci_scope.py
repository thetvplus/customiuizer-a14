import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

from tools import brutal_test_runner, ci_contract_scan, ci_scope
from tools.tests import temporary_env


class CIScopeTest(unittest.TestCase):
    def test_ordinary_code_and_docs_need_no_additional_tool_gates(self):
        for paths in (["app/src/main/java/example/Feature.kt"], ["README.md"], []):
            self.assertEqual({"tools": False},
                             ci_scope.select_scope("pull_request", "refs/pull/1/merge", paths))

    def test_build_and_dependency_changes_keep_unconditional_ci_gates(self):
        for path in ("app/build.gradle.kts", "app/src/main/keepRules/module.keep", "gradle/libs.versions.toml",
                     "build.gradle.kts", "settings.gradle.kts", "gradle.properties", "app/lib/framework.jar"):
            with self.subTest(path=path):
                self.assertEqual({"tools": False},
                                 ci_scope.select_scope("push", "refs/heads/main", [path]))

    def test_tool_changes_release_and_manual_runs_include_tool_gates(self):
        for path in ("tools/verify.py", ".github/workflows/a14-ci.yml", ".github/ISSUE_TEMPLATE/config.yml"):
            self.assertEqual({"tools": True},
                             ci_scope.select_scope("pull_request", "refs/pull/1/merge", [path]))
        for event, ref in (("workflow_dispatch", "refs/heads/main"),
                           ("push", "refs/tags/r2612.10")):
            self.assertEqual({"tools": True}, ci_scope.select_scope(event, ref, []))

    def test_catalog_and_matrix_changes_exercise_tool_gates(self):
        for path in ("app/src/main/java/tv/withaibuild/customiuizer/mods/utils/feature/SystemUiFeatures.kt",
                     "app/src/main/java/tv/withaibuild/customiuizer/mods/utils/feature/FeatureIds.kt",
                     "docs/rom-intelligence/A14_PROCESS_MATRIX.csv"):
            with self.subTest(path=path):
                self.assertTrue(ci_scope.select_scope("pull_request", "refs/pull/1/merge", [path])["tools"])

    def test_auxiliary_contract_and_schema_changes_include_tool_gates(self):
        for path in ("rom-contracts/hyperos1-a14-core.json", "rom-contracts/schema.json"):
            with self.subTest(path=path):
                self.assertEqual({"tools": True},
                                 ci_scope.select_scope("pull_request", "refs/pull/1/merge", [path]))

    def test_cli_publishes_only_the_consumed_tool_selector(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            event = root / "event.json"
            output = root / "output"
            event.write_text("{}", encoding="utf-8")
            with temporary_env(GITHUB_EVENT_NAME="workflow_dispatch", GITHUB_REF="refs/heads/main",
                               GITHUB_EVENT_PATH=str(event), GITHUB_OUTPUT=str(output)), \
                    patch.object(ci_scope, "changed_paths", return_value=[]):
                self.assertEqual(0, ci_scope.main())
            self.assertEqual("tools=true\n", output.read_text(encoding="utf-8"))

    def test_git_diff_covers_all_commits_and_filenames_with_spaces(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)

            def git(*args):
                return subprocess.check_output(["git", "-c", "user.name=CI Test", "-c",
                                                "user.email=ci-test@example.invalid", *args], cwd=root).decode().strip()

            def commit(path):
                file = root / path
                file.parent.mkdir(parents=True, exist_ok=True)
                file.write_text("fixture", encoding="utf-8")
                git("add", "--", path)
                git("commit", "-m", "fixture")
                return git("rev-parse", "HEAD")

            git("init", "-q")
            base = commit("README.md")
            commit("gradle/libs.versions.toml")
            head = commit("docs/a file.md")
            paths = ci_scope.changed_paths("push", {"before": base, "after": head}, root)
            self.assertEqual(["docs/a file.md", "gradle/libs.versions.toml"], paths)
            self.assertEqual({"tools": False}, ci_scope.select_scope("push", "refs/heads/main", paths))
            pr = {"pull_request": {"base": {"sha": base}, "head": {"sha": head}}}
            self.assertEqual(paths, ci_scope.changed_paths("pull_request", pr, root))
            initial = ci_scope.changed_paths("push", {"before": "0" * 40, "after": head}, root)
            self.assertIn("README.md", initial)

    def test_git_failure_is_not_treated_as_no_changes(self):
        with patch("tools.ci_scope.subprocess.check_output", side_effect=subprocess.CalledProcessError(1, "git")):
            with self.assertRaises(subprocess.CalledProcessError):
                ci_scope.changed_paths("push", {"before": "a" * 40, "after": "b" * 40})

    def test_renaming_tools_out_of_the_directory_retains_the_original_input(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)

            def git(*args):
                return subprocess.check_output(["git", "-c", "user.name=CI Test", "-c",
                                                "user.email=ci-test@example.invalid", *args], cwd=root).decode().strip()

            git("init", "-q")
            (root / "tools").mkdir()
            (root / "tools/gate.py").write_text("fixture", encoding="utf-8")
            git("add", ".")
            git("commit", "-m", "fixture")
            base = git("rev-parse", "HEAD")
            (root / "docs").mkdir()
            git("mv", "tools/gate.py", "docs/gate.py")
            git("commit", "-m", "rename")
            head = git("rev-parse", "HEAD")
            paths = ci_scope.changed_paths("push", {"before": base, "after": head}, root)
            self.assertIn("tools/gate.py", paths)
            self.assertIn("docs/gate.py", paths)
            self.assertEqual({"tools": True},
                             ci_scope.select_scope("push", "refs/heads/main", paths))

    def test_ci_checks_and_builds_only_once_in_one_job(self):
        path = Path(__file__).resolve().parents[2] / ".github/workflows/a14-ci.yml"
        workflow = ci_contract_scan.load_workflow(path.read_text(encoding="utf-8"))
        self.assertEqual({"fast"}, set(workflow["jobs"]))
        fast = workflow["jobs"]["fast"]
        commands = "\n".join(step.get("run", "") for step in fast["steps"])
        self.assertEqual(1, commands.count("tools/verify.py full"))
        self.assertEqual(1, commands.count(":app:assembleDevelop"))
        self.assertEqual(1, commands.count(":app:lintVitalDevelop"))
        self.assertNotIn(":app:assembleDebug", commands)
        full = next(step for step in fast["steps"] if "tools/verify.py full" in step.get("run", ""))
        self.assertNotIn("if", full, "Full JVM/lint remains unconditional for every CI candidate")
        build = next(step for step in fast["steps"] if ":app:assembleDevelop" in step.get("run", ""))
        self.assertNotIn("if", build)
        checks = next(step for step in fast["steps"] if " hermeticity" in step.get("run", ""))
        self.assertNotIn("if", checks, "source contracts run for ordinary application changes")
        additional = next(step for step in fast["steps"] if " mutate " in step.get("run", ""))
        self.assertIn(" determinism", additional["run"])

    def test_required_mutations_keep_the_minimum_gate(self):
        root = Path(__file__).resolve().parents[2]
        cfg = json.loads((root / "tools/brutal_test_config.json").read_text(encoding="utf-8"))
        with patch("tools.brutal_test_runner.repo_root", return_value=root), \
                patch("tools.brutal_test_runner.mutation_test", return_value=0) as mutation:
            self.assertEqual(0, brutal_test_runner.main([
                "--config", "tools/brutal_test_config.json", "mutate", "--required-only"]))
            self.assertEqual(set(cfg["required_independent_mutations"]), mutation.call_args.args[3])
            self.assertFalse(mutation.call_args.kwargs["ignore_minimum"])

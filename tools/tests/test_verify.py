import importlib.util
import io
import os
import subprocess
import sys
import tempfile
import unittest
from contextlib import ExitStack, redirect_stderr, redirect_stdout
from pathlib import Path
from unittest.mock import patch

from tools import verify as _verify
from tools.tests import temporary_env

_REPO_ROOT = Path(__file__).resolve().parent.parent.parent


class ManagedGradleTests(unittest.TestCase):
    def test_managed_context_keeps_original_launcher_and_tasks(self):
        with tempfile.TemporaryDirectory() as tmp:
            runner = Path(tmp) / "runner.py"
            runner.touch()
            with temporary_env(A14_GRADLE_RUNNER=str(runner), A14_GRADLE_WORKFLOW="owned"), \
                    patch.object(_verify, "resolve_build_revision", return_value="fixture"), \
                    patch.object(_verify, "run", return_value=1) as run:
                self.assertEqual(1, _verify.gradle("testDebugUnitTest", "--tests", "example.RealTest"))
                command = run.call_args.args[0]
                self.assertEqual(str(_verify.GRADLEW_PATH), command[command.index("--") + 1])
                self.assertEqual(["testDebugUnitTest", "--tests", "example.RealTest"], command[-3:])

    def test_incomplete_context_cannot_fall_back_to_unmanaged_gradle(self):
        with temporary_env(A14_GRADLE_RUNNER="", A14_GRADLE_WORKFLOW="owned"), \
                patch.object(_verify, "resolve_build_revision", return_value="fixture"), \
                patch.object(_verify, "run") as run, redirect_stderr(io.StringIO()):
            with self.assertRaises(SystemExit):
                _verify.gradle("testDebugUnitTest")
            run.assert_not_called()


class DiagnosticSummaryTests(unittest.TestCase):
    def test_lint_skipping_bytecode_fails_even_when_gradle_reports_success(self):
        skipped = "Error processing Foo.class: broken class file? (Unsupported class file major version 71)"
        output = "\n".join(["task"] * 20 + [skipped] + ["task"] * 20 + ["BUILD SUCCESSFUL"])
        result = subprocess.CompletedProcess([], 0, stdout=output, stderr="")
        with patch.object(subprocess, "run", return_value=result), redirect_stdout(io.StringIO()), \
                redirect_stderr(io.StringIO()) as errors:
            self.assertEqual(1, _verify.run(["gradlew", "testDebugUnitTest", "lintDebug"]))
            self.assertIn("Unsupported class file major version 71", errors.getvalue())
            result.stdout = "warning: deprecated API\nBUILD SUCCESSFUL"
            self.assertEqual(0, _verify.run(["gradlew", ":app:lintDebug"]))

    def test_failed_full_reports_current_cases_and_lint_locations_and_keeps_exit_code(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            build = root / "app/build"
            junit = build / "test-results/testDebugUnitTest"
            junit.mkdir(parents=True)
            (build / "reports").mkdir()
            old = junit / "TEST-old.xml"
            old.write_text('<testsuite><testcase name="stale"><failure/></testcase></testsuite>')
            os.utime(old, (1, 1))
            def fail_build(*tasks):
                (junit / "TEST-new.xml").write_text(
                    '<testsuite name="Example"><testcase name="broken"><failure message="a &lt; b"/></testcase>'
                    '<testcase name="crash"><error type="IOException"/></testcase>'
                    '<testcase name="ignored"><skipped/></testcase></testsuite>')
                (build / "reports/lint-results-debug.xml").write_text(
                    '<issues><issue id="WrongCall" severity="Error" message="Wrong thread">'
                    '<location file="View.kt" line="12"/></issue><issue id="Low" severity="Warning"/></issues>')
                return 7
            summary = root / "summary"
            with temporary_env(GITHUB_STEP_SUMMARY=str(summary)), patch.object(_verify, "REPO_ROOT", root), \
                    patch.object(_verify, "check_source", return_value=0), patch.object(_verify, "gradle", side_effect=fail_build):
                self.assertEqual(7, _verify.full())
            output = summary.read_text(encoding="utf-8")
            for detail in ("Example.broken", "a &lt; b", "Example.crash", "IOException", "WrongCall View.kt:12"):
                self.assertIn(detail, output)
            for irrelevant in ("stale", "ignored", "Low"):
                self.assertNotIn(irrelevant, output)

    def test_build_failure_without_reports_points_to_gradle(self):
        with tempfile.TemporaryDirectory() as td, temporary_env(GITHUB_STEP_SUMMARY=""), \
                redirect_stdout(io.StringIO()) as output:
            _verify.report_gradle_failure(Path(td), {})
            self.assertIn("failed Gradle task", output.getvalue())

    def test_warnings_survive_success_truncation_and_duplicates_are_counted(self):
        warning = "w: file:///repo/Feature.kt:2:8 API is deprecated"
        output = "\n".join(["task"] * 20 + [warning, warning.replace(":2:8", ":4:2"), "WARNING: Restricted methods will be blocked in a future release"] + ["ok"] * 20)
        summary = _verify._summarize(output)
        self.assertIn(warning + " [x2]", summary)
        self.assertEqual(1, summary.count(warning))
        self.assertIn("[REVIEW] WARNING: Restricted methods", summary)

    def test_unique_diagnostics_are_bounded_and_review_is_prioritized(self):
        output = "\n".join(["task"] * 5 + [f"warning: unique {i}" for i in range(300)] +
                           ["warning: Missing class example.Required"] + ["ok"] * 15)
        summary = _verify._summarize(output)
        self.assertLessEqual(len(summary.splitlines()), 100)
        self.assertIn("[REVIEW] warning: Missing class example.Required", summary)
        self.assertIn("221 diagnostic groups omitted (0 REVIEW)", summary)
        folded = _verify._summarize(output, fold_diagnostics=True)
        self.assertIn("::group::221 additional diagnostic groups", folded)
        self.assertIn("warning: unique 299\n::endgroup::", folded)

    def test_full_reports_use_executed_jvm_and_lint_counts(self):
        with tempfile.TemporaryDirectory() as td:
            build = Path(td)
            results = build / "test-results/testDebugUnitTest"
            results.mkdir(parents=True)
            (build / "reports").mkdir()
            (build / "reports/lint-results-debug.xml").write_text('<issues><issue severity="Warning"/></issues>')
            job_summary = build / "summary"
            with temporary_env(GITHUB_STEP_SUMMARY=str(job_summary)), redirect_stderr(io.StringIO()):
                self.assertEqual(1, _verify.report_full_results(build))
                for name in ("One", "Two"):
                    (results / f"TEST-{name}.xml").write_text(
                        f'<testsuite name="{name}" tests="3" failures="0" errors="0" skipped="1">'
                        '<testcase name="a"/><testcase name="b"/><testcase name="c"><skipped/></testcase></testsuite>')
                self.assertEqual(0, _verify.report_full_results(build))
            self.assertIn("JVM: 6 tests, 0 failures, 0 errors, 2 skipped", job_summary.read_text())
            self.assertIn("Android lint: 1 Warning", job_summary.read_text())

    def test_full_rejects_counter_only_reports_hidden_failures_and_lint_errors(self):
        with tempfile.TemporaryDirectory() as td, redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()), \
                temporary_env(GITHUB_STEP_SUMMARY=""):
            build = Path(td)
            xml = build / "test-results/testDebugUnitTest/TEST-Sample.xml"
            lint = build / "reports/lint-results-debug.xml"
            xml.parent.mkdir(parents=True)
            lint.parent.mkdir()
            suite = '<testsuite name="Sample" tests="1" skipped="0" errors="0" failures="0">{}</testsuite>'
            lint.write_text("<issues/>")
            for case in ("", '<testcase name="a"><failure/></testcase>', '<testcase name="a"><skipped/></testcase>'):
                with self.subTest(case=case):
                    xml.write_text(suite.format(case))
                    self.assertEqual(1, _verify.report_full_results(build))
            xml.write_text(suite.format('<testcase name="a"/>'))
            for report in ('<issues><issue severity="Error"/></issues>', '<issues><issue severity="Fatal"/></issues>', '<html/>'):
                with self.subTest(report=report):
                    lint.write_text(report)
                    self.assertEqual(1, _verify.report_full_results(build))

    def test_short_output_and_failure_output_are_not_abbreviated(self):
        self.assertEqual("warning: short", _verify._summarize("warning: short\n"))
        output = "\n".join(str(i) for i in range(60))
        result = subprocess.CompletedProcess([], 1, stdout=output, stderr="")
        with patch.object(_verify.subprocess, "run", return_value=result), redirect_stdout(io.StringIO()) as stream:
            self.assertEqual(1, _verify.run(["example"]))
        self.assertIn(output, stream.getvalue())


class BehaviorGateTests(unittest.TestCase):
    @staticmethod
    def suite(cases="", *, tests=1, failures=0, errors=0, skipped=0, name="example.RealTest"):
        return (f'<testsuite name="{name}" tests="{tests}" failures="{failures}" errors="{errors}" '
                f'skipped="{skipped}">{cases}</testsuite>')

    def run_gate(self, code, report=None, stale=False):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            xml = root / "app/build/test-results/testDebugUnitTest/TEST-example.RealTest.xml"
            xml.parent.mkdir(parents=True)
            if stale:
                xml.write_text(self.suite('<testcase name="old"><failure type="java.lang.AssertionError"/></testcase>', failures=1))
            def execute(*args):
                self.assertEqual(("testDebugUnitTest", "--rerun", "--tests", "example.RealTest"), args)
                if report is not None:
                    xml.write_text(report)
                return code
            with patch.object(_verify, "REPO_ROOT", root), patch.object(_verify, "check_java_runtime", return_value=0), \
                    patch.object(_verify, "gradle", side_effect=execute), redirect_stdout(io.StringIO()), redirect_stderr(io.StringIO()):
                return _verify.behavior(["example.RealTest"])

    def test_only_fresh_executed_junit_failures_count_as_a_kill(self):
        failing = self.suite('<testcase name="cancel"><failure type="java.lang.AssertionError" '
                             'message="effect committed"/></testcase>', failures=1)
        self.assertEqual(1, self.run_gate(1, failing))
        self.assertEqual(3, self.run_gate(1))  # compilation/tool failure
        self.assertEqual(3, self.run_gate(1, stale=True))
        self.assertEqual(3, self.run_gate(0, failing))  # contradictory result

    def test_gradle_failure_elements_are_not_necessarily_assertions(self):
        for case, kind, expected in (
            ("cancel", "org.junit.ComparisonFailure", 1),
            ("cancel", "java.lang.NullPointerException", 3),
            ("cancel", "java.lang.NoClassDefFoundError", 3),
            ("initializationError", "java.lang.AssertionError", 3),
            ("cancel", "", 3),
        ):
            with self.subTest(case=case, kind=kind):
                report = self.suite(f'<testcase name="{case}"><failure type="{kind}"/></testcase>', failures=1)
                self.assertEqual(expected, self.run_gate(1, report))

    def test_contradictory_results_cannot_count_as_a_kill(self):
        skipped = self.suite('<testcase name="a"/><testcase name="b"><skipped/>'
                             '<failure type="java.lang.AssertionError"/></testcase>', tests=2, skipped=1, failures=1)
        self.assertEqual(3, self.run_gate(1, skipped))
        self.assertEqual(3, self.run_gate(1, self.suite(tests=0)))
        self.assertEqual(2, self.run_gate(0, self.suite(tests=0)))

    def test_success_skip_and_invalid_reports_are_distinct(self):
        self.assertEqual(0, self.run_gate(0, self.suite('<testcase name="a"/><testcase name="b"/>', tests=2)))
        self.assertEqual(2, self.run_gate(0, self.suite('<testcase name="a"><skipped/></testcase>', skipped=1)))
        self.assertEqual(3, self.run_gate(1, '<broken'))

    def test_wrong_identity_counts_and_execution_errors_are_not_kills(self):
        case = '<testcase name="cancel"><failure type="java.lang.AssertionError"/></testcase>'
        for report in (
            self.suite(case, name="example.Other", failures=1),
            self.suite(case, tests=2, failures=1),
            self.suite('<testcase name="cancel"><error/></testcase>', errors=1),
            self.suite(case),
            self.suite(case + '<testcase name="crash"><failure type="java.lang.LinkageError"/></testcase>',
                       tests=2, failures=2),
        ):
            with self.subTest(report=report):
                self.assertEqual(3, self.run_gate(1, report))


class VerifyChangedInputsTests(unittest.TestCase):
    def run_changed(self, paths, tests=None, staged=False):
        checks = (
            "check_java_runtime", "check_static_rules", "check_eol",
            "check_observer_key_contract", "check_hook_body_prefmap",
            "check_hotpath_alloc_budget", "check_main_source_cleanliness",
            "check_invariants",
        )
        with ExitStack() as stack:
            for name in checks:
                stack.enter_context(patch.object(_verify, name, return_value=0))
            stack.enter_context(patch.object(_verify, "changed_paths", return_value=paths))
            gradle = stack.enter_context(patch.object(_verify, "gradle", return_value=0))
            code = _verify.fast(tests, changed=not staged, staged=staged)
            return code, gradle

    def test_dependency_and_toolchain_inputs_run_unit_tests(self):
        for path in (
            "gradle/libs.versions.toml", "gradle/wrapper/gradle-wrapper.properties",
            "gradle/gradle-daemon-jvm.properties", "gradle.properties",
            "app/build.gradle.kts", "build.gradle.kts", "settings.gradle.kts",
            "app/lib/framework.jar", "gradlew", _verify.GRADLEW,
        ):
            with self.subTest(path=path):
                code, gradle = self.run_changed([path])
                self.assertEqual(0, code)
                gradle.assert_called_once_with("testDebugUnitTest")

    def test_documentation_only_changes_still_skip_gradle(self):
        code, gradle = self.run_changed(["docs/TESTING.md"])
        self.assertEqual(0, code)
        gradle.assert_not_called()

    def test_production_source_changes_still_compile(self):
        code, gradle = self.run_changed(["app/src/main/java/example/Feature.kt"])
        self.assertEqual(0, code)
        gradle.assert_called_once_with("compileDebugKotlin", "compileDebugJavaWithJavac")

    def test_registry_change_runs_the_lifecycle_contract(self):
        directory = "app/src/main/java/tv/withaibuild/customiuizer/mods/utils"
        for owner in ("OwnedRegistrations", "StatusBarDisplayRegistry", "WeakIdentityMap"):
            with self.subTest(owner=owner):
                code, gradle = self.run_changed([f"{directory}/{owner}.kt"])
                self.assertEqual(0, code)
                args = gradle.call_args.args
                self.assertEqual("testDebugUnitTest", args[0])
                self.assertIn("tv.withaibuild.customiuizer.mods.utils.StatusBarDisplayRegistryTest", args)

    def test_test_source_changes_still_run_unit_tests(self):
        code, gradle = self.run_changed(["app/src/test/java/example/FeatureTest.kt"])
        self.assertEqual(0, code)
        gradle.assert_called_once_with("testDebugUnitTest")

    def test_explicit_tests_run_even_without_android_changes(self):
        for staged in (False, True):
            for paths in ([], ["docs/TESTING.md"]):
                with self.subTest(staged=staged, paths=paths):
                    code, gradle = self.run_changed(paths, ["*FeatureTest"], staged=staged)
                    self.assertEqual(0, code)
                    gradle.assert_called_once_with("testDebugUnitTest", "--tests", "*FeatureTest")

    def test_scope_flags_are_exclusive_and_allow_explicit_tests(self):
        for option in ("--changed", "--staged"):
            with patch.object(sys, "argv", ["verify.py", "fast", option, "--tests", "*FeatureTest"]):
                with patch.object(_verify, "fast", return_value=0) as fast:
                    self.assertEqual(0, _verify.main())
                    fast.assert_called_once_with(
                        ["*FeatureTest"], changed=option == "--changed", staged=option == "--staged"
                    )
        with patch.object(sys, "argv", ["verify.py", "fast", "--changed", "--staged"]):
            with redirect_stderr(io.StringIO()), self.assertRaises(SystemExit) as error:
                _verify.main()
            self.assertEqual(2, error.exception.code)


class VerifyGitChangesTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        from tools import check_main_source_cleanliness
        cls.cleanliness = check_main_source_cleanliness
        spec = importlib.util.spec_from_file_location("invariants_git_test", _REPO_ROOT / "tools/check-invariants.py")
        cls.invariants = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(cls.invariants)

    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.source = "app/src/main/java/example/Existing.kt"
        self.git("init", "-q")
        self.write(".gitignore", "app/src/main/java/ignored/\n")
        self.write(self.source, "class Existing\n")
        self.git("add", ".")
        self.git("commit", "-qm", "baseline")

    def git(self, *args):
        return subprocess.check_output([
            "git", "-c", "user.name=Gate Test", "-c", "user.email=gate-test@example.invalid",
            "-c", "core.autocrlf=false", *args,
        ], cwd=self.root)

    def write(self, name, text="class Fixture\n"):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        return path

    def source_paths(self, staged=False):
        with (
            patch.object(self.cleanliness, "REPO_ROOT", self.root),
            patch.object(self.invariants, "REPO_ROOT", self.root),
            patch.object(self.invariants, "SOURCE_ROOT", self.root / "app/src/main/java"),
        ):
            return (
                self.cleanliness._git_changed_files(staged=staged),
                self.invariants.staged_kotlin_files() if staged else self.invariants.changed_kotlin_files(),
            )

    def test_untracked_unicode_source_and_tests_are_included_ignored_files_are_not(self):
        source = "app/src/main/java/example/中文 新功能.kt"
        test = "app/src/test/java/example/新功能 Test.kt"
        self.write(source, "import org.junit.Test\n")
        self.write(test)
        self.write("app/src/main/java/ignored/Skipped.kt")
        self.assertEqual({source, test}, set(_verify.changed_paths(self.root)))
        for paths in self.source_paths():
            self.assertEqual([self.root / source], paths)
        with patch.object(self.cleanliness, "REPO_ROOT", self.root):
            self.assertIn("test-dependency-reference", self.cleanliness._scan_file(self.root / source)[0])

    def test_staged_scope_excludes_unstaged_and_untracked_changes(self):
        source = "app/src/main/java/example/Staged.kt"
        self.write(source)
        self.git("add", "--", source)
        self.write(self.source, "class Changed\n")
        self.write("app/src/test/java/example/UntrackedTest.kt")
        self.assertEqual([source], _verify.changed_paths(self.root, staged=True))
        self.assertEqual(3, len(_verify.changed_paths(self.root)))
        for paths in self.source_paths(staged=True):
            self.assertEqual([self.root / source], paths)

    def test_source_moved_out_of_android_tree_keeps_the_deleted_input(self):
        target = "docs/Existing.kt"
        (self.root / "docs").mkdir()
        self.git("mv", self.source, target)
        for staged in (False, True):
            self.assertEqual({self.source, target}, set(_verify.changed_paths(self.root, staged=staged)))
        for paths in self.source_paths():
            self.assertEqual([], paths)

    def test_git_failure_does_not_report_a_clean_worktree(self):
        with patch.object(subprocess, "check_output", side_effect=subprocess.CalledProcessError(1, "git")):
            with self.assertRaises(subprocess.CalledProcessError):
                _verify.changed_paths(self.root)


class VerifyProcessOutputTests(unittest.TestCase):
    def test_unicode_and_invalid_bytes_keep_diagnostics_and_exit_status(self):
        for status in (0, 7):
            with self.subTest(status=status), redirect_stdout(io.StringIO()) as output:
                code = _verify.run([
                    sys.executable, "-c",
                    "import sys; print('中文诊断'); "
                    "sys.stderr.buffer.write(b'bad byte: \\xff\\n'); "
                    f"sys.exit({status})",
                ])
                self.assertEqual(status, code)
                self.assertIn("中文诊断", output.getvalue())
                self.assertIn(r"bad byte: \xff", output.getvalue())


class VerifyJvmTargetTests(unittest.TestCase):
    def check_config(self, build, daemon_version=27):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root / "gradle").mkdir()
            (root / "gradle/gradle-daemon-jvm.properties").write_text(
                f"toolchainVersion={daemon_version}\n", encoding="utf-8"
            )
            with (
                patch.object(_verify, "REPO_ROOT", root),
                patch.object(_verify, "read_build_gradle", return_value=build),
                patch.object(_verify, "read_module_prop", return_value=(
                    "minApiVersion=102\ntargetApiVersion=102\nstaticScope=true\n"
                )),
            ):
                return _verify.check_static_rules()

    def test_build_uses_jdk27_and_aligned_java_kotlin27(self):
        self.assertEqual(0, self.check_config(_verify.read_build_gradle()))

    def test_each_compiler_setting_must_remain27(self):
        build = _verify.read_build_gradle()
        for setting in (
            "sourceCompatibility = JavaVersion.VERSION_27",
            "targetCompatibility = JavaVersion.VERSION_27",
            "jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_27)",
        ):
            for version in (21, 26):
                with self.subTest(setting=setting, version=version):
                    changed = build.replace(setting, f"// {setting}\n{setting.replace('27', str(version))}")
                    self.assertNotEqual(build, changed)
                    with self.assertRaises(SystemExit):
                        self.check_config(changed)

    def test_build_jdk_is_independent_of_output_target(self):
        build = _verify.read_build_gradle()
        changed = build.replace("JavaLanguageVersion.of(27)", "JavaLanguageVersion.of(21)")
        self.assertNotEqual(build, changed)
        with self.assertRaises(SystemExit):
            self.check_config(changed)
        with self.assertRaises(SystemExit):
            self.check_config(build, daemon_version=21)


class VerifyEnvironmentTests(unittest.TestCase):


    def test_javaVersionParserAcceptsJdk25(self):
        self.assertEqual(
            _verify.parse_java_major('java version "25.0.4" 2026-07-21 LTS'),
            25,
        )
        self.assertEqual(
            _verify.parse_java_major('openjdk version "25.0.2" 2026-01-20'),
            25,
        )

    def test_javaVersionParserAcceptsJdk27(self):
        self.assertEqual(27, _verify.parse_java_major('openjdk version "27" 2026-09-15'))
        self.assertEqual(27, _verify.REQUIRED_JAVA_MAJOR)

    def test_javaVersionParserRejectsUnrelatedOutput(self):
        self.assertIsNone(_verify.parse_java_major("not a java runtime"))

    def test_hookBodyPrefmapGateIsWired(self):
        # The scanner's own tests execute its real tree/negative fixtures. Here
        # verify.py must invoke that gate and preserve its failure status.
        with patch.object(_verify, "run", return_value=7) as run:
            self.assertEqual(7, _verify.check_hook_body_prefmap())
        run.assert_called_once_with([
            _verify.sys.executable, str(_verify.REPO_ROOT / "tools/hook_body_prefmap_scan.py"), "--check",
        ])

    def test_commandEnvironmentNormalizesBinJavaHome(self):
        java_name = "java.exe" if _verify.sys.platform == "win32" else "java"
        with tempfile.TemporaryDirectory() as temp_dir:
            root = Path(temp_dir) / "jdk-25"
            binary_dir = root / "bin"
            binary_dir.mkdir(parents=True)
            (binary_dir / java_name).touch()
            env = _verify.command_environment({"JAVA_HOME": str(binary_dir)})
            self.assertEqual(env["JAVA_HOME"], str(root))


if __name__ == "__main__":
    unittest.main()

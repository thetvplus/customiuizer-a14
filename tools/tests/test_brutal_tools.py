import base64
import contextlib
import io
import json
import tempfile
import unittest
import zipfile
from pathlib import Path

from tools import apk_semantic_diff
from tools import brutal_test_runner
from tools import catalog_contract_probe
from tools import ci_contract_scan
from tools import source_hazard_scan


class CIWorkflowRegressionTest(unittest.TestCase):
    WORKFLOW = Path(__file__).resolve().parents[2] / ".github/workflows/a14-ci.yml"

    def scan(self, text: str) -> list[str]:
        with tempfile.TemporaryDirectory() as td:
            path = Path(td) / "a14-ci.yml"
            path.write_text(text, encoding="utf-8")
            return ci_contract_scan.scan_workflow(path, "main", "main")

    def original(self):
        return self.WORKFLOW.read_text(encoding="utf-8")

    def test_real_workflow_passes(self):
        self.assertEqual([], self.scan(self.original()))

    def test_unrestricted_push_shorthands_are_rejected(self):
        original = self.original()
        start = original.index("on:")
        end = original.index("permissions:")
        for events in ("on:\n  push:\n", "on:\n  push: true\n", "on: push\n", "on: [push, pull_request]\n"):
            with self.subTest(events=events):
                changed = original[:start] + events + "\n" + original[end:]
                self.assertIn("CI_EXACT_BRANCH", "\n".join(self.scan(changed)))

    def test_checkout_root_equivalent_paths_preserve_security(self):
        for spec in ("Actions/Checkout", "actions/checkout/.", "actions/checkout/subdir/.."):
            with self.subTest(spec=spec):
                changed = self.original().replace("actions/checkout@", f"{spec}@")
                self.assertEqual([], self.scan(changed))
                changed = changed.replace("fetch-depth: 0", "fetch-depth: 1").replace("persist-credentials: false", "persist-credentials: true")
                errors = "\n".join(self.scan(changed))
                self.assertIn("CI_FULL_HISTORY", errors)
                self.assertIn("CI_CHECKOUT_CREDENTIALS", errors)

    def test_checkout_inputs_follow_the_same_boolean_and_case_rules(self):
        changed = self.original().replace("persist-credentials: false", "PERSIST-CREDENTIALS: 'False'")
        changed = changed.replace("fetch-depth:", "FETCH-DEPTH:")
        self.assertEqual([], self.scan(changed))
        changed = self.original().replace("persist-credentials: false", "persist-credentials: false\n          PERSIST-CREDENTIALS: true")
        self.assertIn("CI_CHECKOUT_CREDENTIALS", "\n".join(self.scan(changed)))

    def test_disabled_or_missing_jdk_security_is_rejected(self):
        for key, rule in (("force-download", "CI_JDK_DOWNLOAD"), ("verify-signature", "CI_JDK_SIGNATURE")):
            for replacement in (f"{key}: false", "# setting removed"):
                with self.subTest(key=key, replacement=replacement):
                    self.assertIn(rule, "\n".join(self.scan(self.original().replace(f"{key}: true", replacement))))

    def test_other_step_or_env_does_not_satisfy_jdk_gate(self):
        changed = self.original().replace("force-download: true", "# download removed")
        changed += "\n      - name: Unrelated step\n        with:\n          force-download: true\n"
        self.assertIn("CI_JDK_DOWNLOAD", "\n".join(self.scan(changed)))
        changed = self.original().replace("          force-download: true", "          unrelated:\n            force-download: true")
        self.assertIn("CI_JDK_DOWNLOAD", "\n".join(self.scan(changed)))
        step = {"env": {"force-download": "true", "verify-signature": "true"}}
        self.assertFalse(ci_contract_scan.action_input_is_true(step, "force-download"))
        step = {"with": {"NOTE": "force-download: true"}}
        self.assertFalse(ci_contract_scan.action_input_is_true(step, "force-download"))

    def test_every_first_step_key_preserves_jdk_gate(self):
        for first_key in ("id: java", "if: always()", "timeout-minutes: 5", "continue-on-error: false", "env:\n          NOTE: value"):
            with self.subTest(first_key=first_key):
                changed = self.original().replace("      - name: Set up JDK 27\n", f"      - {first_key}\n        name: Set up JDK 27\n")
                changed = changed.replace("force-download: true", "force-download: false").replace("verify-signature: true", "verify-signature: false")
                errors = "\n".join(self.scan(changed))
                self.assertIn("CI_JDK_DOWNLOAD", errors)
                self.assertIn("CI_JDK_SIGNATURE", errors)

    def test_script_and_quoted_scalar_contents_are_not_structure(self):
        for snippet in (
            "env:\n  NOTE: 'first\n    ? harmless text\n    last'\n",
            "env:\n  NOTE: |\n    steps:\n      - uses: actions/setup-java@main\n",
        ):
            with self.subTest(snippet=snippet):
                self.assertEqual([], self.scan(snippet + self.original()))
        changed = self.original() + "\n      - run: |\n          cat <<'EXAMPLE'\n          steps:\n            - uses: actions/setup-java@main\n          EXAMPLE\n"
        self.assertEqual([], self.scan(changed))

    def test_step_boundaries_do_not_leak_inputs_from_other_jobs(self):
        data = ci_contract_scan.load_workflow("jobs:\n  first:\n    steps:\n      - uses: actions/setup-java@main\n  second:\n    env:\n      force-download: true\n    steps:\n      - run: echo checked\n")
        first = data["jobs"]["first"]["steps"][0]
        self.assertFalse(ci_contract_scan.action_input_is_true(first, "force-download"))
        self.assertEqual(1, len(data["jobs"]["second"]["steps"]))

    def test_standard_yaml_keys_preserve_security_semantics(self):
        for key in ("'uses':", '\"us\\u0065s\":', "? uses\n        :", "!!str uses:"):
            with self.subTest(key=key):
                changed = self.original().replace("        uses: actions/setup-java@", f"        {key} actions/setup-java@")
                self.assertEqual([], self.scan(changed))
                changed = changed.replace("force-download: true", "force-download: false")
                self.assertIn("CI_JDK_DOWNLOAD", "\n".join(self.scan(changed)))

    def test_yaml_alias_steps_preserve_security_semantics(self):
        changed = self.original().replace("      - name: Set up JDK 27", "      - &java\n        name: Set up JDK 27", 1)
        changed += "\n      - *java\n"
        self.assertEqual([], self.scan(changed))
        self.assertIn("CI_JDK_DOWNLOAD", "\n".join(self.scan(changed.replace("force-download: true", "force-download: false"))))

    def test_reusable_and_inline_jobs_require_full_action_pins(self):
        for flow in ("{ uses: owner/repo/.github/workflows/build.yml@main }", "{ steps: [{uses: actions/setup-java@main}] }"):
            with self.subTest(flow=flow):
                self.assertIn("CI_ACTION_PIN", "\n".join(self.scan(self.original() + f"\n  shared: {flow}\n")))
        pinned = "\n  shared:\n    uses: owner/repo/.github/workflows/build.yml@" + "a" * 40 + "\n"
        self.assertEqual([], self.scan(self.original() + pinned))
        self.assertEqual([], self.scan(self.original() + "\n  shared:\n    uses: ./.github/workflows/build.yml\n"))

    def test_multiline_actions_are_parsed_and_checked(self):
        for value in ("\n          actions/setup-java@main", "'actions/setup-java@main\n          '", '\"actions/setup-java@main\n          \"', ">\n          actions/setup-java@main"):
            with self.subTest(value=value):
                changed = self.original() + f"\n      - uses: {value}\n        with:\n          force-download: false\n"
                errors = "\n".join(self.scan(changed))
                self.assertIn("CI_ACTION_PIN", errors)
                self.assertIn("CI_JDK_DOWNLOAD", errors)

    def test_duplicate_mappings_are_rejected(self):
        changed = self.original().replace("          force-download: true", "          force-download: true\n        with:\n          force-download: false\n          verify-signature: false")
        self.assertIn("CI_STEP_FORMAT", "\n".join(self.scan(changed)))

    def test_duplicate_case_tagged_and_aliased_inputs_cannot_shadow_flags(self):
        for alias in ("VERIFY-SIGNATURE", "!!str VERIFY-SIGNATURE", "&signature VERIFY-SIGNATURE", "*signature"):
            with self.subTest(alias=alias):
                changed = ("env:\n  INPUT_NAME: &signature VERIFY-SIGNATURE\n" if alias == "*signature" else "") + self.original()
                changed = changed.replace("          verify-signature: true", f"          verify-signature: true\n          {alias}: false", 1)
                self.assertIn("CI_JDK_SIGNATURE", "\n".join(self.scan(changed)))
        changed = self.original().replace("          force-download: true", "          force-download: true\n          FORCE-DOWNLOAD: false")
        self.assertIn("CI_JDK_DOWNLOAD", "\n".join(self.scan(changed)))

    def test_true_values_follow_action_boolean_parser(self):
        for value in ("true", "True", "TRUE", "'true'", '\"true\"'):
            with self.subTest(value=value):
                changed = self.original().replace("force-download: true", f"force-download: {value}").replace("verify-signature: true", f"verify-signature: {value}")
                self.assertEqual([], self.scan(changed))
        for value in ("yes", "1", "${{ true }}", "tRuE"):
            with self.subTest(value=value):
                self.assertIn("CI_JDK_DOWNLOAD", "\n".join(self.scan(self.original().replace("force-download: true", f"force-download: '{value}'"))))

    def test_case_and_root_equivalent_action_paths_preserve_security(self):
        for name in ("Actions/Setup-Java", "ACTIONS/SETUP-JAVA", "actions/setup-java/.", "actions/setup-java/./", "actions/setup-java/subdir/.."):
            with self.subTest(name=name):
                changed = self.original().replace("actions/setup-java@", f"{name}@")
                self.assertEqual([], self.scan(changed))
                self.assertIn("CI_JDK_DOWNLOAD", "\n".join(self.scan(changed.replace("force-download: true", "force-download: false"))))
        changed = self.original().replace("force-download:", "FORCE-DOWNLOAD:").replace("verify-signature:", "VERIFY-SIGNATURE:")
        self.assertEqual([], self.scan(changed))

    def test_non_ascii_inputs_cannot_shadow_flags(self):
        changed = self.original().replace("          verify-signature: true", "          verify-signature: true\n          verify-ſignature: false")
        self.assertIn("CI_JDK_SIGNATURE", "\n".join(self.scan(changed)))

    def test_indented_documents_preserve_security(self):
        changed = "---\n" + "\n".join("  " + line if line else line for line in self.original().splitlines()) + "\n...\n"
        self.assertEqual([], self.scan(changed))
        self.assertIn("CI_JDK_DOWNLOAD", "\n".join(self.scan(changed.replace("force-download: true", "force-download: false"))))

    def test_unrelated_mapping_keys_are_not_jobs_or_steps(self):
        changed = "env:\n  steps: production\n  jobs: production\n" + self.original()
        changed += "\n      - run: echo checked\n        env:\n          steps: production\n          jobs: production\n"
        self.assertEqual([], self.scan(changed))

    def test_duplicate_or_missing_full_build_is_rejected(self):
        line = next(line for line in self.original().splitlines() if "run:" in line and ":app:assembleDevelop" in line)
        duplicate = "        run: |\n" + ("          " + line.strip().removeprefix("run: ") + "\n") * 2
        for replacement in ("        run: echo missing", duplicate):
            changed = self.original().replace(line, replacement)
            self.assertIn("CI_SINGLE_BUILD", "\n".join(self.scan(changed)))

    def test_missing_fatal_lint_is_rejected(self):
        changed = self.original().replace(":app:lintVitalDevelop", "")
        self.assertIn("CI_RELEASE_LINT", "\n".join(self.scan(changed)))

    def test_missing_r8_mapping_is_rejected(self):
        changed = self.original().replace("test -s app/build/outputs/mapping/develop/mapping.txt", "echo missing")
        self.assertIn("CI_R8_OUTPUT", "\n".join(self.scan(changed)))

    def test_missing_required_artifacts_fail(self):
        changed = self.original().replace("if-no-files-found: error", "if-no-files-found: ignore")
        self.assertIn("CI_REQUIRED_ARTIFACT", "\n".join(self.scan(changed)))

    def test_successful_ci_always_has_a_downloadable_apk(self):
        for changed in (
            self.original().replace("      - name: Upload develop artifacts for inspection",
                                    "      - name: Upload develop artifacts for inspection\n        if: steps.scope.outputs.full == 'true'"),
            self.original().replace("name: develop-apk-and-mapping", "name: no-apk"),
            self.original().replace("app/build/outputs/apk/develop/*.apk", "app/build/outputs/no-apk/*.txt"),
        ):
            self.assertIn("CI_REQUIRED_ARTIFACT", "\n".join(self.scan(changed)))


class SourceHazardTest(unittest.TestCase):
    def test_catch_checks_executable_code_and_the_original_error_passed_to_the_project_logger(self):
        cases = (
            ("XposedHelpers.log(caught)", False),
            ("if (debug) XposedHelpers.log(caught)", True),
            ("XposedHelpers.log(other)", True),
            ('XposedHelpers.log("fatal error")', True),
            ("/* throw caught */ return", True),
            ("FatalErrors.unwrapAndRethrowIfFatal(caught)", False),
        )
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            for name, header in (("Sample.kt", "catch (caught: Throwable)"), ("Sample.java", "catch (final Throwable caught)")):
                path = root / name
                for statement, expected in cases:
                    with self.subTest(name=name, statement=statement):
                        path.write_text("import tv.withaibuild.customiuizer.mods.utils.XposedHelpers;\n"
                                        + header + " { " + statement + "; }", encoding="utf-8")
                        findings = source_hazard_scan.scan_file(path, root)
                        self.assertEqual(expected, any(f.rule == "CATCH_THROWABLE_NO_FATAL" for f in findings))
                path.write_text("import other.logger.XposedHelpers;\n" + header + " { XposedHelpers.log(caught); }",
                                encoding="utf-8")
                self.assertIn("CATCH_THROWABLE_NO_FATAL", [f.rule for f in source_hazard_scan.scan_file(path, root)])
            path = root / "Shadowed.kt"
            path.write_text("import tv.withaibuild.customiuizer.mods.utils.XposedHelpers\n"
                            "fun check(XposedHelpers: Other) { try {} catch (e: Throwable) { XposedHelpers.log(e) } }",
                            encoding="utf-8")
            self.assertIn("CATCH_THROWABLE_NO_FATAL", [f.rule for f in source_hazard_scan.scan_file(path, root)])

    def test_baseline_refresh_cannot_create_or_accept_new_risk(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            source = root / "app/src/main/java/Example.kt"
            source.parent.mkdir(parents=True)
            source.write_text('fun log() { System.out.println("test") }\n', encoding="utf-8")
            baseline = root / "baseline.json"
            args = ["--repo-root", str(root), "--baseline", "baseline.json", "--write-baseline"]
            with contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(1, source_hazard_scan.main(args))
            self.assertFalse(baseline.exists())
            baseline.write_text('{"findings": []}\n', encoding="utf-8")
            before = baseline.read_bytes()
            with contextlib.redirect_stderr(io.StringIO()):
                self.assertEqual(1, source_hazard_scan.main(args))
            self.assertEqual(before, baseline.read_bytes())

    def test_baseline_refresh_only_prunes_and_preserves_review_dispositions(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            source = root / "app/src/main/java/Example.kt"
            source.parent.mkdir(parents=True)
            source.write_text('fun log() { System.out.println("test") }\n', encoding="utf-8")
            findings = source_hazard_scan.collect(root, ["app/src/main/java"])
            self.assertTrue(findings)
            baseline = root / "baseline.json"
            reviewed = [{"fingerprint": finding.fingerprint, "disposition": "pending"} for finding in findings]
            reviewed.append({"fingerprint": "obsolete", "disposition": "accepted"})
            baseline.write_text(json.dumps({"findings": reviewed}), encoding="utf-8")
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(0, source_hazard_scan.main([
                    "--repo-root", str(root), "--baseline", "baseline.json", "--write-baseline"]))
            result = json.loads(baseline.read_text(encoding="utf-8"))
            self.assertEqual({finding.fingerprint for finding in findings}, set(result["fingerprints"]))
            self.assertEqual({"pending"}, {finding["disposition"] for finding in result["findings"]})

    def test_refresh_requires_full_scope_and_report_preserves_baseline(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            directory = root / "app/src/main/java"
            directory.mkdir(parents=True)
            (directory / "Other.kt").write_text("object Other", encoding="utf-8")
            baseline = root / "baseline.json"
            before = json.dumps({"scope": ["app/src/main/java"], "findings": [
                {"fingerprint": "reviewed-elsewhere", "disposition": "accepted"}]})
            baseline.write_text(before, encoding="utf-8")
            args = ["--repo-root", td, "--baseline", "baseline.json"]
            for options in (["--path", "app/src/main/java/Other.kt", "--write-baseline"],
                            ["--json-output", str(baseline)]):
                with self.subTest(options=options), contextlib.redirect_stderr(io.StringIO()):
                    self.assertEqual(1, source_hazard_scan.main(args + options))
                    self.assertEqual(before, baseline.read_text(encoding="utf-8"))

    def test_kotlin_local_owners_do_not_hide_member_findings(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            path = root / "Owners.kt"
            path.write_text('''object Owners {
    val before: android.view.View? = null
    fun render(context: Context, factory: () -> View = { View(context) }) {
        val local: View = factory()
        if (true) { println("""literal } fun stray() {""") }
        val afterNested: Activity? = null
    }
    init { /* outer /* fun ignored() { */ } */ val local: android.app.Activity? = null }
    fun text() = "}"
    val help = """var example: android.app.Activity? = null"""
    val after: Activity? = null
}
interface Contract {
    fun abstractMethod()
    companion object {
        val kept: View? = null
    }
}
''', encoding="utf-8")
            matches = [f.snippet for f in source_hazard_scan.scan_file(path, root)
                       if f.rule == "STATIC_STRONG_ANDROID_OWNER"]
            self.assertEqual(3, len(matches), matches)
            for name in ("before", "after:", "kept"):
                self.assertTrue(any(name in match for match in matches), matches)

    def test_java_static_android_fields_are_visible_to_the_owner_check(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            source = root / "Owner.java"
            source.write_text("class Owner { private static volatile android.content.Context cached; }",
                              encoding="utf-8")
            self.assertIn("STATIC_STRONG_ANDROID_OWNER", {f.rule for f in source_hazard_scan.scan_file(source, root)})

    def test_relocation_hint_never_accepts_or_disambiguates_copied_snippets(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            source = root / "Code.kt"
            statement = 'fun report() { System.out.println("report") }'
            source.write_text(statement, encoding="utf-8")
            finding, = source_hazard_scan.collect(root, ["Code.kt"])
            raw = dict(vars(finding), fingerprint=finding.fingerprint, disposition="accepted")
            (root / "baseline.json").write_text(json.dumps({"findings": [raw]}), encoding="utf-8")
            report = root / "report.json"
            for body, expected in [("\n" + statement, [1]),
                                   ("\n" + statement + "\n" + statement.replace("report()", "other()"), [None, None])]:
                source.write_text(body, encoding="utf-8")
                with contextlib.redirect_stdout(io.StringIO()):
                    status = source_hazard_scan.main(["--repo-root", td, "--baseline", "baseline.json",
                                                      "--path", "Code.kt", "--json-output", str(report)])
                self.assertEqual(1, status)
                entries = json.loads(report.read_text(encoding="utf-8"))["findings"]
                self.assertEqual(expected, [item.get("previous_line_candidate") for item in entries])

    def test_finds_swallowed_throwable(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            path = root / "app/src/main/java/x/Bad.kt"
            path.parent.mkdir(parents=True)
            path.write_text(
                "package x\nobject Bad { fun x() { try {} catch (t: Throwable) { } } }\n",
                encoding="utf-8",
            )
            findings = source_hazard_scan.collect(root, ["app/src/main/java"])
            rules = {f.rule for f in findings}
            self.assertIn("EMPTY_CATCH", rules)
            self.assertIn("CATCH_THROWABLE_NO_FATAL", rules)

    def test_allow_marker_is_narrow(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            path = root / "app/src/main/java/x/Bad.kt"
            path.parent.mkdir(parents=True)
            path.write_text(
                "package x\nfun x() { try {} catch (t: Throwable) { } } "
                "// BRUTAL_ALLOW:EMPTY_CATCH\n",
                encoding="utf-8",
            )
            rules = {f.rule for f in source_hazard_scan.collect(root, ["app/src/main/java"])}
            self.assertNotIn("EMPTY_CATCH", rules)
            self.assertIn("CATCH_THROWABLE_NO_FATAL", rules)


class CIContractTest(unittest.TestCase):
    def test_catches_shallow_signing_and_brittle_sdk(self):
        with tempfile.TemporaryDirectory() as td:
            path = Path(td) / "bad.yml"
            path.write_text(
                """name: bad
on:
  push:
    branches:
      - main
jobs:
  x:
    runs-on: ubuntu-24.04
    steps:
      - uses: actions/checkout@v4
      - run: sdkmanager "platforms;android-37"
      - run: ./gradlew -PofficialRelease=true assembleDevelop
""",
                encoding="utf-8",
            )
            errors = ci_contract_scan.scan_workflow(path, "devin/audit", "main")
            text = "\n".join(errors)
            self.assertIn("CI_FULL_HISTORY", text)
            self.assertIn("CI_SIGNING", text)
            self.assertIn("CI_API37_RESOLUTION", text)
            self.assertIn("CI_EXACT_BRANCH", text)

    def test_android_cli_preserves_sdk_checks(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            path = root / "bad.yml"
            path.write_text("""jobs:
  build:
    steps:
      - run: android --no-metrics sdk install platforms/android-37 || true
""", encoding="utf-8")
            errors = "\n".join(ci_contract_scan.scan_workflow(path, "main", "main"))
            self.assertIn("CI_API37_RESOLUTION", errors)
            self.assertIn("CI_SDK_MASKED_FAILURE", errors)

            installer = Path("tools/ci_install_android_sdk.sh")
            (root / "tools").mkdir()
            script = (Path(__file__).resolve().parents[2] / installer).read_text(encoding="utf-8")
            (root / installer).write_text(script.replace("sdk install", "sdk install --canary"), encoding="utf-8")
            self.assertIn("CI_SDK_STABLE", "\n".join(ci_contract_scan.scan_android_sdk_script(root)))

    def test_pinned_sdk_script_satisfies_api37_contract(self):
        with tempfile.TemporaryDirectory() as td:
            path = Path(td) / "good.yml"
            path.write_text(
                """name: good
on:
  push:
    branches:
      - main
jobs:
  x:
    runs-on: ubuntu-24.04
    timeout-minutes: 60
    permissions:
      contents: read
    steps:
      - uses: actions/checkout@v6
        with:
          fetch-depth: 0
      - uses: android-actions/setup-android@v4
        with:
          packages: ''
      - run: bash tools/ci_install_android_sdk.sh
""",
                encoding="utf-8",
            )
            errors = ci_contract_scan.scan_workflow(path, "main", "main")
            text = "\n".join(errors)
            self.assertNotIn("CI_API37_RESOLUTION", text)
            self.assertNotIn("CI_SDK_NONDETERMINISTIC", text)

    def test_requires_checkout_credential_hardening_and_sha_pins(self):
        with tempfile.TemporaryDirectory() as td:
            path = Path(td) / "bad.yml"
            path.write_text(
                """name: bad
on:
  push:
    branches:
      - main
jobs:
  x:
    runs-on: ubuntu-24.04
    timeout-minutes: 60
    steps:
      - uses: actions/checkout@v6
        with:
          fetch-depth: 0
          persist-credentials: true
      - run: chmod +x ./gradlew
""",
                encoding="utf-8",
            )
            errors = "\n".join(ci_contract_scan.scan_workflow(path, "main", "main"))
            self.assertIn("CI_CHECKOUT_CREDENTIALS", errors)
            self.assertIn("CI_ACTION_PIN", errors)
            self.assertIn("CI_GRADLEW_MODE", errors)

    def test_accepts_sha_pinned_checkout_without_persisted_credentials(self):
        with tempfile.TemporaryDirectory() as td:
            path = Path(td) / "good.yml"
            path.write_text(
                """name: good
on:
  push:
    branches:
      - main
jobs:
  x:
    runs-on: ubuntu-24.04
    timeout-minutes: 60
    permissions:
      contents: read
    steps:
      - uses: actions/checkout@d23441a48e516b6c34aea4fa41551a30e30af803
        with:
          fetch-depth: 0
          persist-credentials: false
""",
                encoding="utf-8",
            )
            errors = "\n".join(ci_contract_scan.scan_workflow(path, "main", "main"))
            self.assertNotIn("CI_CHECKOUT_CREDENTIALS", errors)
            self.assertNotIn("CI_ACTION_PIN", errors)
            self.assertNotIn("CI_GRADLEW_MODE", errors)

    def test_compile_sdk_major_must_match_pinned_platform(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            (root / "app").mkdir()
            (root / "tools").mkdir()
            (root / "app" / "build.gradle.kts").write_text("compileSdk = 36\n", encoding="utf-8")
            (root / "tools" / "ci_install_android_sdk.sh").write_text(
                'PLATFORM_PACKAGE="platforms;android-37.1"\nBUILD_TOOLS_PACKAGE="build-tools;37.0.0"\n',
                encoding="utf-8",
            )
            errors = "\n".join(ci_contract_scan.scan_compile_sdk_contract(root))
            self.assertIn("CI_SDK_COMPILE_MAJOR", errors)

    def test_repo_compile_sdk_matches_pinned_platform(self):
        repo = Path(__file__).resolve().parents[2]
        self.assertEqual([], ci_contract_scan.scan_compile_sdk_contract(repo))

    def test_compile_sdk_minor_must_match_pinned_platform(self):
        explicit_minor = "compileSdk {\n    version = release(37) {\n        minorApiLevel = 2\n    }\n}"
        for compile_sdk, installed, expected in (
            ("compileSdk = 37", "37.0", False),
            ("compileSdk = 37", "37.1", True),
            (explicit_minor, "37.2", False),
            (explicit_minor, "37.1", True),
        ):
            with self.subTest(compile_sdk=compile_sdk, installed=installed), tempfile.TemporaryDirectory() as td:
                root = Path(td)
                (root / "app").mkdir()
                (root / "tools").mkdir()
                (root / "app/build.gradle.kts").write_text(
                    f'{compile_sdk}\nbuildToolsVersion = "36.0.0"\n', encoding="utf-8"
                )
                (root / "tools/ci_install_android_sdk.sh").write_text(
                    f'PLATFORM_PACKAGE="platforms;android-{installed}"\n'
                    'BUILD_TOOLS_PACKAGE="build-tools;36.0.0"\n', encoding="utf-8"
                )
                errors = ci_contract_scan.scan_compile_sdk_contract(root)
                if expected:
                    self.assertIn("CI_SDK_COMPILE_MINOR", "\n".join(errors))
                else:
                    self.assertEqual([], errors)

    def test_sdk_build_tools_pin_must_match_actual_selection(self):
        for selected, installed, expected in (
            ('buildToolsVersion = "36.0.0"\n', "36.0.0", False),
            ('buildToolsVersion = "36.0.0"\n', "37.0.0", True),
            ("", "36.0.0", True),
        ):
            with self.subTest(selected=selected, installed=installed), tempfile.TemporaryDirectory() as td:
                root = Path(td)
                (root / "app").mkdir()
                (root / "tools").mkdir()
                (root / "app/build.gradle.kts").write_text("compileSdk = 37\n" + selected, encoding="utf-8")
                (root / "tools/ci_install_android_sdk.sh").write_text(
                    'PLATFORM_PACKAGE="platforms;android-37.0"\n'
                    f'BUILD_TOOLS_PACKAGE="build-tools;{installed}"\n',
                    encoding="utf-8",
                )
                errors = "\n".join(ci_contract_scan.scan_compile_sdk_contract(root))
                self.assertEqual(expected, "CI_SDK_BUILD_TOOLS" in errors, errors)

    def test_pinned_sdk_script_is_stable_and_exact(self):
        repo = Path(__file__).resolve().parents[2]
        errors = ci_contract_scan.scan_android_sdk_script(repo)
        self.assertEqual([], errors)

    def test_catches_windows_only_tool_path(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            path = root / "tools" / "bad.py"
            path.parent.mkdir(parents=True)
            payload = base64.b64decode(
                "ZnJvbSBwYXRobGliIGltcG9ydCBQYXRoCnggPSBQYXRoKCJDOlxcdGVtcFxc"
                "cmVwbyIpCnkgPSAiYS9iIi5yZXBsYWNlKCIvIiwgIlxcIikK"
            ).decode("utf-8")
            path.write_text(payload, encoding="utf-8")
            errors = ci_contract_scan.scan_repo_scripts(root)
            joined = "\n".join(errors)
            self.assertIn("CI_WINDOWS_PATH_REPLACE", joined)
            self.assertIn("CI_HARDCODED_DRIVE", joined)

    def test_schedule_runs_without_redundant_job_condition(self):
        with tempfile.TemporaryDirectory() as td:
            path = Path(td) / "bad.yml"
            path.write_text(
                """name: bad
on:
  schedule:
    - cron: '0 0 * * 0'
  push:
    branches:
      - devin/audit
jobs:
  x:
    runs-on: ubuntu-24.04
    steps:
      - uses: actions/checkout@v4
""",
                encoding="utf-8",
            )
            errors = ci_contract_scan.scan_workflow(path, "devin/audit", "main")
            text = "\n".join(errors)
            self.assertNotIn("CI_SCHEDULE_CONDITION", text)

    def test_allows_schedule_with_explicit_if(self):
        with tempfile.TemporaryDirectory() as td:
            path = Path(td) / "good.yml"
            path.write_text(
                """name: good
on:
  schedule:
    - cron: '0 0 * * 0'
  workflow_dispatch:
jobs:
  full:
    runs-on: ubuntu-24.04
    if: >-
      github.event_name == 'schedule' ||
      github.event_name == 'workflow_dispatch'
    steps:
      - uses: actions/checkout@v4
""",
                encoding="utf-8",
            )
            errors = ci_contract_scan.scan_workflow(path, "devin/audit", "main")
            text = "\n".join(errors)
            self.assertNotIn("CI_SCHEDULE_CONDITION", text)


class APKDiffTest(unittest.TestCase):
    def _apk(self, path: Path, entries: dict[str, bytes]):
        with zipfile.ZipFile(path, "w") as zf:
            for name, data in entries.items():
                zf.writestr(name, data)

    def test_ignores_signature_but_detects_dex(self):
        with tempfile.TemporaryDirectory() as td:
            old = Path(td) / "old.apk"
            new = Path(td) / "new.apk"
            self._apk(old, {"classes.dex": b"a", "META-INF/X.SF": b"old"})
            self._apk(new, {"classes.dex": b"b", "META-INF/X.SF": b"new"})
            result = apk_semantic_diff.compare(
                apk_semantic_diff.inspect(old), apk_semantic_diff.inspect(new)
            )
            self.assertEqual(["classes.dex"], result["changed"])
            self.assertFalse(result["normalizedEqual"])


class CatalogParserTest(unittest.TestCase):
    def test_balanced_feature_spec_blocks(self):
        text = 'FeatureSpec(id = "a", condition = { x(1) }), FeatureSpec(id = "b")'
        blocks = catalog_contract_probe.balanced_blocks(text, "FeatureSpec")
        self.assertEqual(2, len(blocks))
        self.assertEqual("a", catalog_contract_probe.field(blocks[0], "id"))

    def test_duplicate_mutation_reaches_specs_after_feature_classes(self):
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            catalog = root / "SystemUiFeatures.kt"
            classes = (
                "class First { override val id = FirstFeatureId }\n"
                "class Second { override val id = SecondFeatureId }\n"
            )
            catalog.write_text(classes + "\n".join(
                f'LazyFeatureSpec(id = {symbol}, name = "{name}", '
                f'preferenceKey = "{name}", target = FeatureTarget.SYSTEM_UI, '
                'phase = InstallPhase.PACKAGE_READY)'
                for symbol, name in [("FirstFeatureId", "first"), ("SecondFeatureId", "second")]
            ), encoding="utf-8")
            ids = root / "FeatureIds.kt"
            ids.write_text("\n".join(
                f'data object {symbol} : FeatureId {{ override val id = {number} '
                f'override val name = "{name}" }}'
                for number, symbol, name in [(1, "FirstFeatureId", "first"), (2, "SecondFeatureId", "second")]
            ), encoding="utf-8")
            matrix = root / "matrix.csv"
            matrix.write_text(
                "featureIdName,name,preferenceKey,target,phase\n"
                "first,first,first,SYSTEM_UI,PACKAGE_READY\n"
                "second,second,second,SYSTEM_UI,PACKAGE_READY\n", encoding="utf-8",
            )
            args = ["--catalog", str(catalog), "--feature-id", str(ids), "--matrix", str(matrix)]
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                self.assertEqual(0, catalog_contract_probe.main(args))
                brutal_test_runner.mutate_duplicate_feature_id(root, {"catalog_file": catalog.name})
                self.assertEqual(1, catalog_contract_probe.main(args))
            self.assertTrue(catalog.read_text(encoding="utf-8").startswith(classes))
            self.assertIn("FeatureSpec id duplicate: FirstFeatureId", output.getvalue())


if __name__ == "__main__":
    unittest.main()

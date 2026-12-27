"""Narrow structural exception for protected signing and explicit promotion.

The normal CI security scan still sees every field outside the identified
protected step. Merely renaming a workflow cannot exempt it from signing checks.
"""
from __future__ import annotations

import copy
import json

VALIDATE_IF = "github.repository == 'thetvplus/customiuizer-a14' && ((github.event_name == 'workflow_dispatch' && inputs.build_run_id == '' && inputs.destination != 'docs-only') || (github.event_name == 'workflow_run' && github.event.workflow_run.conclusion == 'success' && github.event.workflow_run.head_branch == 'main' && github.event.workflow_run.head_sha == github.sha && (github.event.workflow_run.event == 'push' || github.event.workflow_run.event == 'workflow_dispatch')))"
SIGN_IF = "github.repository == 'thetvplus/customiuizer-a14' && needs.validate.outputs.authorized == 'true' && needs.validate.outputs.ready == 'true'"
VERIFY_IF = "github.repository == 'thetvplus/customiuizer-a14' && github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/main' && inputs.build_run_id != '' && inputs.destination != 'docs-only'"
PUBLISH_IF = "github.repository == 'thetvplus/customiuizer-a14' && github.event_name == 'workflow_dispatch' && (inputs.destination == 'source' || inputs.destination == 'both')"
DOCS_IF = "github.repository == 'thetvplus/customiuizer-a14' && github.event_name == 'workflow_dispatch' && github.ref == 'refs/heads/main' && inputs.destination == 'docs-only'"
AUTO_PUBLISH_IF = SIGN_IF + " && needs.validate.outputs.destination != 'actions-only'"
KEYS = ("A14_KEYSTORE_BASE64", "A14_STORE_PASSWORD", "A14_KEY_ALIAS", "A14_KEY_PASSWORD")
BUILD_COMMAND = ('trap \'rm -rf -- "$RUNNER_TEMP/a14-signing"\' EXIT\n'
                 'python tools/signed_release.py prepare-signing\n'
                 './gradlew --no-daemon --no-configuration-cache :app:assembleRelease :app:lintVitalRelease -PofficialRelease=true -PrequireBuildRevision=true -PbuildRevision="${GITHUB_SHA:0:8}"')


def check(workflow: dict, filename: str) -> tuple[list[str], str]:
    sanitized = copy.deepcopy(workflow)
    errors = []

    def need(condition: bool, message: str) -> None:
        if not condition:
            errors.append("CI_PROTECTED_RELEASE: " + message)

    if filename == "a14-monthly.yml":
        read = {"contents": "read", "actions": "read"}
        need(workflow.get("permissions") == read and workflow.get("concurrency") ==
             {"group": "a14-release-publish", "cancel-in-progress": "false"}, "serialize monthly and release writes")
        events = workflow.get("on", {})
        need(isinstance(events, dict) and set(events) == {"workflow_dispatch"}, "monthly operations are manual only")
        inputs = ((events.get("workflow_dispatch") or {}).get("inputs") or {}) if isinstance(events, dict) else {}
        choice = inputs.get("operation", {})
        need(set(inputs) == {"operation", "version"} and choice.get("default") == "preview" and
             choice.get("type") == "choice" and choice.get("options") == ["preview", "finalize", "rollback", "cleanup"],
             "monthly dispatch must default to preview without ref inputs")
        guard = ("github.repository == 'thetvplus/customiuizer-a14' && github.event_name == 'workflow_dispatch' "
                 "&& github.ref == 'refs/heads/main' && ")
        token = "${{ github.token }}"
        roles = {
            "preview": ("inputs.operation == 'preview'", None, {"GH_TOKEN": token}),
            "history": ("(inputs.operation == 'finalize' || inputs.operation == 'rollback')", "release-monthly",
                        {"GH_TOKEN": "${{ secrets.A14_MONTHLY_TOKEN || github.token }}",
                         "A14_MONTHLY_SSH": "${{ secrets.A14_MONTHLY_SSH }}"}),
            "cleanup": ("inputs.operation == 'cleanup'", "release-publishing",
                        {"GH_TOKEN": token, "A14_XPOSED_RELEASE_TOKEN": "${{ secrets.A14_XPOSED_RELEASE_TOKEN }}"}),
        }
        need(set(workflow["jobs"]) == set(roles) and "env" not in workflow, "unexpected monthly job or environment")
        for role, (condition, environment, env) in roles.items():
            job = workflow["jobs"].get(role, {})
            permissions = {"cleanup": dict(read, contents="write"), "history": dict(read, actions="write")}.get(role, read)
            need(job.get("if") == guard + condition and job.get("environment") == environment
                 and job.get("permissions", read) == permissions and "env" not in job
                 and job.get("runs-on") == "ubuntu-24.04", "monthly job authorization changed")
            steps = job.get("steps", [])
            need(len(steps) == 2 and steps[0] == {
                "uses": "actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1",
                "with": {"ref": "${{ github.sha }}", "fetch-depth": "0", "persist-credentials": "false"}}
                and steps[1] == {"run": "python tools/monthly_release.py", "env": env},
                "monthly operations must use the native checkout and isolated credentials")
        return errors, json.dumps(sanitized)
    if filename != "a14-signed-build.yml":
        return [], json.dumps(sanitized)
    events = workflow.get("on", {})
    jobs = workflow["jobs"]
    need(isinstance(events, dict) and "workflow_dispatch" in events, "manual dispatch is required")
    need(workflow.get("permissions") == {"contents": "read"}, "default permissions must be contents:read")
    need(workflow.get("concurrency", {}).get("cancel-in-progress") == "false", "protected runs must finish normally")
    need(workflow.get("name") == "A14 Signed Build", "wrong workflow identity")
    if not isinstance(events, dict):
        return errors, json.dumps(sanitized)
    need(set(events) <= {"workflow_dispatch", "workflow_run"}, "untrusted triggers are forbidden")
    need(events.get("workflow_run") == {"workflows": ["A14 CI"], "types": ["completed"], "branches": ["main"]},
         "automatic release may follow only completed main CI")
    dispatch = events.get("workflow_dispatch") or {}
    need(isinstance(dispatch, dict), "invalid dispatch configuration")
    inputs = dispatch.get("inputs", {}) if isinstance(dispatch, dict) else {}
    need(set(inputs) == {"destination", "prerelease", "build_run_id", "version"}, "signing accepts only release options, never a source ref/SHA input")
    need(workflow.get("run-name") == "A14 Signed Build / ${{ github.ref_name }}",
         "run titles use the native branch without a duplicate signing dispatch")
    need(inputs.get("destination", {}).get("type") == "choice" and inputs.get("destination", {}).get("default") == "actions-only"
         and inputs.get("destination", {}).get("options") == ["actions-only", "source", "both", "docs-only"], "manual publication must be opt-in")
    need(inputs.get("prerelease", {}).get("type") == "boolean" and inputs.get("prerelease", {}).get("default") == "false", "pre-release must be explicit")
    need(set(jobs) == {"validate", "sign", "publish", "verify", "promote", "docs"}, "signing, publication and recovery jobs must stay separate")
    job = jobs.get("sign", {})
    need(job.get("environment") == "release-signing", "signing requires release-signing Environment")
    need(job.get("if") == SIGN_IF and job.get("needs") == "validate", "signing must require successful authorized release validation")
    need(job.get("permissions") == {"contents": "read", "actions": "read"}, "signing permissions must be minimal")
    need(jobs.get("validate", {}).get("permissions") == {"contents": "read", "actions": "read"}, "validation must not have signing/write permissions")
    validate = jobs.get("validate", {})
    need(validate.get("if") == VALIDATE_IF, "automatic validation must reject failed, PR or stale CI events before checkout")
    need(validate.get("outputs") == {"authorized": "${{ steps.source.outputs.authorized }}", "ready": "${{ steps.plan.outputs.ready }}",
                                     "destination": "${{ steps.plan.outputs.destination }}"}, "authorization and release options must come from native source policy/plan")
    need(any(step.get("id") == "source" and step.get("run") == "python tools/signed_release.py source-policy"
             and "if" not in step for step in validate.get("steps", [])), "native source policy validation is required")
    need(any(step.get("run") == "python tools/signed_release.py release-plan"
             and step.get("id") == "plan" and step.get("if") == "steps.source.outputs.authorized == 'true'"
             for step in validate.get("steps", [])), "release version must be checked before signing")
    receipt = {key: "${{ steps.candidate.outputs." + key + " }}" for key in ("source_sha", "apk_sha256", "run_attempt")}
    receipt["artifact_id"] = "${{ steps.artifact.outputs.artifact-id }}"
    need(job.get("outputs") == receipt, "signing must pin the original candidate and immutable artifact ID")
    publisher = jobs.get("publish", {})
    need(publisher.get("if") == AUTO_PUBLISH_IF and publisher.get("needs") == ["validate", "sign"], "automatic publication must depend on successful validation/signing and native dispatch selection")
    need(publisher.get("environment") == "release-publishing", "automatic publication requires a separate protected Environment")
    need(publisher.get("permissions") == {"contents": "write", "actions": "read"}, "automatic publisher permissions must be minimal")
    need(publisher.get("concurrency") == {"group": "a14-release-publish", "cancel-in-progress": "false"}, "all publication paths must serialize writes")
    need("gradlew" not in json.dumps(publisher) and "prepare-signing" not in json.dumps(publisher), "automatic publication cannot rebuild or resign")
    publications = [(i, step) for i, step in enumerate(publisher.get("steps", [])) if "signed_release.py publish" in step.get("run", "")]
    need(len(publications) == 1, "one automatic publication step is required")
    if len(publications) == 1:
        _, publication = publications[0]
        env = {"VERIFIED_" + key.upper(): "${{ needs.sign.outputs." + key + " }}" for key in receipt}
        env.update(GH_TOKEN="${{ github.token }}", A14_XPOSED_RELEASE_TOKEN="${{ secrets.A14_XPOSED_RELEASE_TOKEN }}")
        need(publication.get("env") == env and publication.get("run") == 'python tools/signed_release.py publish-current --directory "$RUNNER_TEMP/original-candidate"', "automatic publisher must consume the signing receipt and native dispatch")
    steps = job.get("steps", [])
    candidates = [i for i, step in enumerate(steps) if step.get("id") == "candidate"
                  and step.get("run") == 'python tools/signed_release.py candidate --directory "$RUNNER_TEMP/candidate"']
    need(len(candidates) == 1, "candidate outputs must come from APK verification")
    builds = [(index, step) for index, step in enumerate(steps) if "-PofficialRelease=true" in step.get("run", "")]
    need(len(builds) == 1, "exactly one official APK build is required")
    if len(builds) == 1:
        index, build = builds[0]
        env = {key: "${{ secrets." + key + " }}" for key in KEYS}
        env["CUSTOMIUIZER_A14_KEYSTORE_PROPERTIES"] = "${{ runner.temp }}/a14-signing/keystore.properties"
        need(build.get("env") == env and build.get("run", "").strip() == BUILD_COMMAND, "secrets are scoped to the bounded build/cleanup step")
        preflight = [i for i, step in enumerate(steps) if step.get("run") == "python tools/signed_release.py signing-preflight" and "if" not in step]
        need(len(preflight) == 1 and preflight[0] < index, "source, completed main CI and environment restrictions must be rechecked before exposing keys")
        cleanup = [i for i, step in enumerate(steps) if step.get("if") == "always()" and step.get("run") == 'rm -rf -- "$RUNNER_TEMP/a14-signing"']
        uploads = [(i, step) for i, step in enumerate(steps) if step.get("uses", "").startswith("actions/upload-artifact@")]
        need(len(cleanup) == len(candidates) == len(uploads) == 1,
             "one cleanup, verified candidate and artifact upload are required")
        if len(cleanup) == len(candidates) == len(uploads) == 1:
            upload_index, upload = uploads[0]
            need(index < cleanup[0] < candidates[0] < upload_index,
                 "remove signing material before APK verification and upload")
            need("if" not in upload and upload.get("with", {}).get("path") == "${{ runner.temp }}/candidate/"
                 and upload["with"].get("if-no-files-found") == "error", "only a verified candidate may be uploaded")
        need(not any(step.get("uses", "").startswith("actions/attest@") for step in steps),
             "online proof generation is not part of the release contract")
        if not errors:
            sanitized["jobs"]["sign"]["steps"][index]["env"] = {}
            sanitized["jobs"]["sign"]["steps"][index]["run"] = "protected signing build"
            sanitized["jobs"]["publish"]["steps"][publications[0][0]]["run"] = "verified scoped publication"

    job = jobs.get("promote", {})
    need(job.get("environment") == "release-publishing", "publication requires its own protected Environment")
    need(job.get("if") == PUBLISH_IF and job.get("needs") == "verify", "publication must require verification and explicit opt-in")
    need(job.get("permissions") == {"contents": "write", "actions": "read"}, "publisher permissions must be minimal")
    need(job.get("concurrency") == {"group": "a14-release-publish", "cancel-in-progress": "false"}, "all publication paths must serialize writes")
    need(jobs.get("verify", {}).get("permissions") == {"contents": "read", "actions": "read"}, "candidate verification must be read-only")
    receipt = {key: "${{ steps.candidate.outputs." + key + " }}" for key in ("source_sha", "apk_sha256", "run_attempt", "artifact_id")}
    need(jobs.get("verify", {}).get("outputs") == receipt, "verification must pin the original artifact identity")
    need(jobs.get("verify", {}).get("if") == VERIFY_IF, "promotion must require native manual dispatch and bypass artifacts only for document recovery")
    docs = jobs.get("docs", {})
    need(docs.get("if") == DOCS_IF and docs.get("environment") == "release-publishing"
         and docs.get("permissions") == {"contents": "read"} and "needs" not in docs,
         "document recovery requires trusted main, explicit opt-in and the publishing Environment, without candidate or signing access")
    need(docs.get("concurrency") == {"group": "a14-release-publish", "cancel-in-progress": "false"}, "document recovery must serialize with publication")
    docs_steps = docs.get("steps", [])
    need(len(docs_steps) == 2 and docs_steps[-1].get("run") == 'python tools/signed_release.py sync-docs --version "$RELEASE_DOC_VERSION" --apply'
         and docs_steps[-1].get("env") == {"GH_TOKEN": "${{ github.token }}", "A14_XPOSED_RELEASE_TOKEN": "${{ secrets.A14_XPOSED_RELEASE_TOKEN }}",
                 "RELEASE_DOC_VERSION": "${{ inputs.version }}"},
         "document retry must only synchronize the explicitly selected published version")
    recovery_jobs = json.dumps([jobs.get(name) for name in ("verify", "promote", "docs")])
    need("gradlew" not in recovery_jobs and "prepare-signing" not in recovery_jobs, "promotion cannot rebuild or resign")
    need(sum("signed_release.py publish " in step.get("run", "") for step in job.get("steps", [])) == 1,
         "one recovery publication step is required")
    for index, step in enumerate(job.get("steps", [])):
        if "signed_release.py publish " in step.get("run", "") and not errors:
            need(all(step.get("env", {}).get("VERIFIED_" + key.upper()) == "${{ needs.verify.outputs." + key + " }}" for key in receipt), "publisher must consume the original verification receipt")
            need(step.get("env", {}).get("RELEASE_PRERELEASE") == "${{ inputs.prerelease }}", "promotion must preserve native pre-release selection")
            sanitized["jobs"]["promote"]["steps"][index]["run"] = step["run"].replace("signed_release.py publish", "explicit protected promotion")
    for job in jobs.values():
        for step in job.get("steps", []):
            if step.get("uses", "").lower().startswith("actions/checkout@"):
                need(step.get("with", {}).get("ref") == "${{ github.sha }}", "checkout must use the native exact triggering SHA")
    return errors, json.dumps(sanitized)

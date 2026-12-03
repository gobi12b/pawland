# Pawland CI/CD

Workflows live in `.github/workflows/`:

| Workflow | File | Purpose |
|---|---|---|
| **CI** | `android.yml` | Checks, builds and releases (this document) |
| **CodeQL** | `codeql.yml` | Security analysis of the Java/Kotlin code |
| Dependabot | `.github/dependabot.yml` | Weekly update PRs for GitHub Actions and Gradle (AGP, JUnit, wrapper) |

See also: [CI-ARCHITECTURE.md](CI-ARCHITECTURE.md) (C4 diagrams of every workflow) and
[RELEASING.md](RELEASING.md) (how to cut a release).

## Pipeline

```
                     ┌──────────────────┐
 push / PR / tag ──► │ validate         │ wrapper validation · no credential files · gitleaks (full history)
                     │ static-analysis  │ ktlint (changed lines) · detekt (baseline)
                     │ lint             │ Android Lint (baseline) → SARIF + HTML/XML reports
                     │ test             │ JUnit unit tests → summary + annotations + reports
                     │ build            │ debug + release APK · size budget · apkanalyzer · APK secret scan · R8 mapping
                     └────────┬─────────┘   (all five run in parallel)
                              │ needs: all five green
                              ▼
                     ┌──────────────────┐
                     │ tag / release    │ main → tag next vX.Y.Z + start its run  ·  vX.Y.Z tag → versioned release
                     └──────────────────┘
 schedule / manual ─► drift-report         Gradle / AGP / SDK platform drift in the job summary
```

The five check jobs are independent and run in parallel, so the wall-clock time is
that of the slowest job (about 2–3 minutes with a warm cache). `tag` and `release`
only run when every check passed.

## Triggers per branch / tag

| Event | Checks | Release |
|---|---|---|
| Push to a feature branch (`feat/*`, `fix/*`, `ci/*`, …) | all five | – |
| Pull request into `main` | all five + source-branch/title rules (required by branch protection) | – |
| Push to `main` (i.e. a merged PR) | all five | **`tag`** next `vX.Y.Z` → **`sign`** (approval) → **`release`** |
| Push of a tag | – (tags start no run) | – |
| Weekly schedule (Mon 03:23 UTC) | all five + `drift-report` | – |
| Manual (`gh workflow run CI --ref main`) | all five + `drift-report` | `tag` → `sign` → `release` (or finishes a release of the tagged HEAD) |

Superseded runs on the same branch/PR are cancelled (`concurrency`); runs on `main`
are never cancelled because they publish releases.

### Releases

* **Automatic (`main`)**: on a push to `main`, `build` asks `scripts/ci/next-version.sh`
  for the version this merge releases, from the Conventional Commits since the last
  stable tag: a breaking change (`type!:` or a `BREAKING CHANGE:` footer) bumps major
  (minor while still `0.x`), `feat` bumps minor, anything else bumps patch, so **every
  merge to `main` is released**. `build` compiles the APK as that version
  (`versionName=0.2.0`). After all checks pass, `tag` creates the tag through the API,
  `sign` re-signs the APK in the `release` environment (approval), and `release`
  publishes `pawland-v0.2.0.apk`, `pawland-v0.2.0.apk.sha256` and
  `pawland-v0.2.0-mapping.txt` with auto-generated notes. If two merges race for the same
  version, the later run releases nothing and the next merge releases both.
* Nothing is published from tags: pushing a tag by hand starts no run. There are no
  beta pre-releases any more; test a branch with its `pawland-apk` artifact.
* `tag` is idempotent and publishing finishes a leftover draft, so failed `sign` /
  `release` jobs can simply be re-run (`gh run rerun <id> --failed`).

### Versioning

`app/build.gradle.kts` reads Gradle properties:

| Property | CI value | Local default |
|---|---|---|
| `versionName` | tag without `v` (`0.2.0`), else `<last tag>-build.<run>+<sha>` | `0.0.0-local` |
| `versionCode` | from the name for `X.Y.Z` / `X.Y.Z-beta[.N]`: `(major·10000+minor·100+patch)·100 + (99 final / N beta)`; otherwise `github.run_number` | `1` |

```
./gradlew assembleRelease -PversionName=1.2.3 -PversionCode=42
```

The workflow file keeps the name `android.yml` because renaming it would restart
`run_number` (the `versionCode` of branch builds) at 1.

### Signing

`build` never sees the release key: on every ref it signs the release APK with the
runner's throw-away debug key (`pawland-<label>-ci.apk`) and runs a **signing dry run**
of `scripts/ci/sign-release.sh` with a throw-away key and pin, so a broken signing
script fails on the PR. Only in a run of `main` (a merged PR), `tag` tags the commit
and the **`sign`** job (environment `release`: deploys only from `main`, required
reviewer) re-signs the APK with `sign-release.sh` (zipalign + apksigner from pinned
build-tools 36.0.0, no Gradle, so no repository build code runs next to the key), fails
unless exactly one signer matches `config/release-cert.sha256`, and attests build
provenance. Pushing a tag starts no run. Environment configuration:

| Name | Kind | Content |
|---|---|---|
| `SIGNING_KEYSTORE_BASE64` | secret | `base64 -w0 release.p12` |
| `SIGNING_STORE_PASSWORD` | secret | keystore password |
| `SIGNING_KEY_PASSWORD` | secret | key password |
| `SIGNING_KEY_ALIAS` | variable | key alias (a variable, so it is not masked in logs) |

The keystore is decoded to a private temp dir and deleted right after signing.
`release` creates a draft, uploads all assets and only then publishes it; it never
modifies a published release (immutable releases are on).

## What each job checks

### `validate`
* `gradle/actions/wrapper-validation` – the committed `gradle-wrapper.jar` is an official one.
* `scripts/ci/check-forbidden-files.sh` – no keystores (`*.jks`, `*.p12`, …), `local.properties`,
  `.env`, `google-services.json`, … are tracked.
* `scripts/ci/check-session-metadata.sh` – no AI session trailers/links in commits or the PR body.
* `scripts/ci/check-conventional-commits.sh` – every non-merge commit in the push/PR has a
  [Conventional Commits](https://www.conventionalcommits.org/) header
  (`<type>(<scope>)!: <description>`, ≤ 72 chars; types `feat fix docs style refactor perf
  test build ci chore revert`). Commits up to `3a6efd7` are exempt. The same script runs
  locally from the `commit-msg` hook (`git config core.hooksPath scripts/git-hooks`);
  `git config commit.template .gitmessage` pre-fills the format.
* **gitleaks** over the full git history (SARIF → code scanning).

Together with GitHub **secret scanning + push protection** (enabled on the repository),
this keeps credentials out of the repo.

### `static-analysis` (no Gradle needed, ~30 s)
* **ktlint** 1.8 (rules in `.editorconfig`; layout-only wrapping rules disabled for the
  game's compact style). Findings on lines **added or changed** by the push/PR fail the
  job as annotations; pre-existing findings on untouched lines are only listed. This
  avoids a line-number baseline that would go stale whenever someone edits a file.
  Fix locally with `ktlint --format <file>`.
* **detekt** 1.23 (`config/detekt/detekt.yml` on top of the defaults) with
  `config/detekt/baseline.xml` (signature-based, stable across edits). New findings fail.
* Both upload SARIF to code scanning (Security tab + PR annotations).

### `lint`
* `./gradlew lintDebug` with `abortOnError=true`, `warningsAsErrors=false` and the baseline
  `app/lint-baseline.xml`: existing issues are recorded, **new errors fail**.
* HTML/XML/SARIF reports are uploaded as the `lint-reports` artifact; SARIF goes to code scanning.
* `checkReleaseBuilds=false`: `assembleRelease` doesn't repeat lint, because this job
  already gates every change.

### `test`
* `./gradlew testDebugUnitTest`; JUnit XML is summarised in the job summary with
  annotations for failures (`mikepenz/action-junit-report`); `test-reports` artifact.

### `build`
* `assembleDebug assembleRelease` (R8 minify + resource shrinking) with version properties.
* Fails if the R8 `mapping.txt` is missing; the mapping is archived with the APKs.
* `scripts/ci/apk-report.sh`:
  * **size budget**: fail above **300 KB** (`APK_BUDGET_KB`), warn above 85 %;
  * `apkanalyzer` summary (ids, versions, SDKs, permissions, debuggable, download size,
    largest entries) and `apksigner` certificate in the job summary;
  * fails if the release APK is **debuggable**, contains credential-like files, or
    **gitleaks** finds a secret in its contents (text files + strings of `classes.dex`
    and `resources.arsc`).
* Artifact `pawland-apk`: release + debug APK, SHA-256, R8 mapping (14 days; 90 on main/tags).

### `release`
See [Releases](#releases). `contents: write` here and in `tag`; publishes only the `sign` job's output of the same run.

### `drift-report` (weekly / manual)
Compares Gradle wrapper, AGP and the newest SDK platform with what the project uses
(informational). Library/plugin/action bumps come from Dependabot.

### CodeQL (`codeql.yml`)
`java-kotlin` with `build-mode: manual`: CodeQL traces an uncached
`compileDebugKotlin compileDebugUnitTestKotlin` (no daemon/build cache, otherwise
nothing would be compiled and observed). Runs on PRs, `main` and weekly. It is not a
required check; alerts show in Security → Code scanning and on PRs.

## Speed

* Five independent jobs in parallel; `release` waits for all.
* Inside jobs, independent work runs concurrently too:
  * `static-analysis` starts detekt in the background, runs ktlint meanwhile, then collects
    detekt's result in its own step (same for `scripts/ci/check-local.sh`).
  * `scripts/ci/apk-report.sh` (on `build`'s critical path) starts only 3 short-lived JVMs
    (`manifest print`, `download-size`, `apksigner`) with quick-start flags and runs them
    and the gitleaks scan of the APK concurrently: ~12 s of CPU → ~3 s.
  * With the configuration cache on, Gradle runs the tasks of one invocation in parallel
    (`assembleDebug assembleRelease`, `lintDebug testDebugUnitTest` locally).
* `gradle/actions/setup-gradle` caches the wrapper, dependencies, Gradle **build cache**
  (`org.gradle.caching=true`) and **configuration cache**; cache entries are written only
  from `main` and read everywhere else.
* The runner's preinstalled Android SDK is used; `sdkmanager` only runs if a package is missing.
* ktlint/detekt/gitleaks are pinned, checksum-verified downloads cached with `actions/cache`
  (`scripts/ci/install-tools.sh`); `static-analysis` and `validate` don't start Gradle at all.
* Lint is not repeated inside `assembleRelease`.

## Security & permissions

* Workflow default `permissions: contents: read`; each job adds only what it needs
  (`security-events: write` for SARIF, `checks: write` for test annotations,
  `contents: write` only in `tag` and `release`, `actions: write` only in `tag`,
  `id-token`/`attestations: write` only in `sign`).
* Actions are pinned to full commit SHAs (`# vX.Y.Z` comments; Dependabot updates both);
  CLI tools are pinned by version **and** SHA-256. (Enforcing SHA pinning in the repo's
  Actions settings is planned once no branch uses tag references.)
* `v*` tags cannot be moved or deleted (ruleset `release-tags`); releases are immutable.
  Tags trigger nothing: signing and publishing run only in `main` runs, whose workflow
  code went through a PR, and wait for the `release` environment approval.
* Build-time dependency advisories: Gradle deps are in the dependency graph; vulnerable
  transitive build-classpath libraries are raised to patched versions by the security
  floors in `settings.gradle.kts` (never lowered; remove an entry when AGP catches up).
* Gradle dependencies are submitted to the dependency graph daily
  (`dependency-submission.yml`), so Dependabot alerts cover AGP/Gradle/JUnit too.
* Fork PRs get a read-only token, so SARIF upload is skipped for them.

## Branch protection (`main`)

* Pull request required (0 approvals; owner-only repo), no force pushes, no deletion.
* PRs must come from a feature branch `<type>/<topic>` (`feat|fix|docs|style|refactor|perf|test|build|ci|chore|revert|feature`)
  or `dependabot/…`, and the PR title must be a Conventional Commit (`validate` checks both).
* Required status checks (strict / branch must be up to date):
  `validate`, `static-analysis`, `lint`, `test`, `build`.
* Enforced for admins too: nothing reaches `main` without a PR.

## Troubleshooting

* **A push/merge to `main` didn't start a run, or the release step failed with
  `HTTP 403: Resource not accessible by integration`.** Pushes to `main` *do* trigger
  the workflow; the misses seen on 2026-12-02 coincided with a GitHub incident
  ("Incident with Webhooks and Actions", from 16:26 UTC: delayed/dropped webhooks and
  workflow triggers, `pull_request` runs not created). Check
  <https://www.githubstatus.com>, then start the run manually — on `main` this also
  tags the next version (if not tagged yet) and starts the release run:
  ```
  gh workflow run CI --ref main
  ```
  Release publishing is idempotent and retried, so re-running a failed `release` job
  is always safe (`gh run rerun <id> --failed`).
* **A PR shows no `pull_request` run** – a PR with merge conflicts gets no
  `pull_request` runs; resolve the conflict (merge `main`). The `push` run of the same
  head commit reports the same check names, which also satisfy branch protection.

## Check locally before pushing

```
JAVA_HOME=/snap/android-studio/current/jbr scripts/ci/check-local.sh        # ktlint gate + detekt, concurrently (~10 s)
JAVA_HOME=/snap/android-studio/current/jbr scripts/ci/check-local.sh --all  # + lintDebug + unit tests
```
Fix ktlint findings on your changed lines with `ktlint --format <file>` (binary in
`~/.cache/pawland-ci-tools/`) or by hand.

## Maintaining baselines

* Android Lint: fix the issue, or (deliberately) `./gradlew updateLintBaseline`.
* detekt: `java -jar ~/.cache/pawland-ci-tools/detekt-cli.jar --input app/src/main/java,app/src/test/java --build-upon-default-config --config config/detekt/detekt.yml --baseline config/detekt/baseline.xml --create-baseline`
* Tools locally: `scripts/ci/install-tools.sh` (downloads to `~/.cache/pawland-ci-tools`).

## Future work

* **Dedicated signing key** – the release key is still the former debug key; rotate to a
  dedicated key with an APK Signature Scheme v3 lineage (API 28+), or Play App Signing + AAB.
* **Instrumented tests** – there are no `androidTest` tests yet; when added, run them with
  `reactivecircus/android-emulator-runner` (KVM-enabled `ubuntu-latest`, cached AVD
  snapshot) in a non-required job.
* Fix the two `NewApi` lint findings in the baseline (`lockHardwareCanvas` needs API 26;
  `windowLayoutInDisplayCutoutMode` needs API 27, use `values-v27`) since `minSdk` is 24.
* Upgrade Gradle 9.6 → latest and AGP 9.4 → latest when Dependabot proposes it.

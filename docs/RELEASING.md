# Releasing Pawland

A release is just a **git tag `vX.Y.Z` on `main`**. Pushing the tag starts the CI
workflow, which runs every check, builds and signs the APK and publishes the GitHub
Release. Nothing is built or uploaded by hand.

Diagrams of the whole pipeline: [CI-ARCHITECTURE.md](CI-ARCHITECTURE.md).
Job-by-job details: [CI.md](CI.md).

```mermaid
gitGraph
    commit id: "v0.7.1" tag: "v0.7.1"
    branch dev
    checkout dev
    commit id: "feature work"
    commit id: "check-local --all"
    checkout main
    merge dev id: "PR #7 merged" type: HIGHLIGHT
    commit id: "tag" tag: "v0.7.2"
```

## Kinds of release

| Kind | How it is made | Tag / version | Shown as | In-app updater |
|---|---|---|---|---|
| **Rolling** | automatically on every push/merge to `main` | `rolling` (force-moved), `0.7.2-build.87+c6de841` | pre-release, never "Latest" | ignored |
| **Beta** | push tag `vX.Y.Z-beta` or `vX.Y.Z-beta.N` | e.g. `v0.8.0-beta.1` | pre-release | **offered** |
| **Final** | push tag `vX.Y.Z` | e.g. `v0.8.0` | **Latest** release | **offered** |

> Use only `-beta` / `-beta.N` as a pre-release suffix. CI accepts any suffix
> (`-rc.1` …), but `versionCode` and the in-app updater only understand `-beta`:
> an `-rc` build would get a tiny `versionCode` and could not be installed over a
> previous release.

## Step by step (final release)

1. **Finish the work on `dev`** and run the same checks CI runs:
   ```sh
   JAVA_HOME=/snap/android-studio/current/jbr scripts/ci/check-local.sh --all
   ```
   Fix every finding (ktlint on changed lines, detekt, Android Lint, unit tests).
2. **Commit and push `dev`**, then open the pull request into `main`:
   ```sh
   git push origin dev
   gh pr create --base main --head dev --title "Pawland 0.8.0: <headline>"
   ```
3. **Wait for the five required checks** (`validate`, `static-analysis`, `lint`,
   `test`, `build`), then merge the PR. `main` is protected and refuses a merge
   before they are green. The merge also refreshes the `rolling` pre-release.
4. **Tag the merge commit on `main` and push the tag:**
   ```sh
   git fetch origin
   git tag -a v0.8.0 origin/main -m "Pawland v0.8.0: <headline>"
   git push origin v0.8.0
   ```
5. **Watch the run** (about 3 minutes):
   ```sh
   gh run watch "$(gh run list --branch v0.8.0 --workflow CI --limit 1 --json databaseId -q '.[0].databaseId')" --exit-status
   ```
   The `release` job creates the GitHub Release `Pawland v0.8.0` with generated notes
   (PRs and commits since the previous tag) and attaches:
   * `pawland-v0.8.0.apk`
   * `pawland-v0.8.0.apk.sha256`
   * `pawland-v0.8.0-mapping.txt` (R8 mapping, to de-obfuscate crash stack traces)
6. **Verify the published APK:**
   ```sh
   gh release download v0.8.0 -p 'pawland-v0.8.0.apk*' -D /tmp/rel && cd /tmp/rel
   sha256sum -c pawland-v0.8.0.apk.sha256
   BT=~/Android/Sdk/build-tools/36.0.0
   JAVA_HOME=/snap/android-studio/current/jbr PATH=$JAVA_HOME/bin:$PATH \
     $BT/apksigner verify --print-certs pawland-v0.8.0.apk | grep SHA-256   # expected: d602b7…95a5
   $BT/aapt2 dump badging pawland-v0.8.0.apk | head -1                       # versionName / versionCode
   ```
7. **Install it on a phone** and launch it:
   ```sh
   adb install -r pawland-v0.8.0.apk
   adb shell monkey -p com.turfraiders.game -c android.intent.category.LAUNCHER 1
   adb logcat -b crash -d | tail
   ```
   Phones that already have Pawland will also see the update in the in-app updater.

For a **beta**, do the same with a tag like `v0.8.0-beta.1`. You can tag a commit on
`dev` for a quick beta; the release is then marked as a pre-release.

## Version numbers

* `versionName` is the tag without the `v`, so `v0.8.0` builds `0.8.0`.
* `versionCode` is calculated from the version name in `app/build.gradle.kts`:
  `(major·10000 + minor·100 + patch)·100 + (99 for a final release, or N for beta.N)`.

  | versionName | versionCode |
  |---|---|
  | `0.7.2` | 70299 |
  | `0.8.0-beta` | 80000 |
  | `0.8.0-beta.3` | 80003 |
  | `0.8.0` | 80099 |

  So every newer release (and a final release after its betas) installs as an update.
* Rolling and branch builds use `<last tag>-build.<run>+<sha>` and the CI run number as
  their `versionCode`.

## Signing

CI signs with the key in the four `SIGNING_*` repository secrets (see
[CI.md → Signing](CI.md#signing)). It is currently this machine's
`~/.android/debug.keystore` (certificate SHA-256 `d602b7…95a5`). Every release has to be
signed with the **same** key; otherwise Android refuses to install it over an existing
install.

## When something goes wrong

| Problem | Fix |
|---|---|
| The tag push started no run | Probably a GitHub incident (<https://www.githubstatus.com>). Delete and re-push the tag: `git push origin :v0.8.0 && git push origin v0.8.0`. |
| The `release` job failed (for example HTTP 403 or 5xx) | `gh run rerun <run-id> --failed`. Publishing is idempotent and retries by itself. |
| A check failed on the tag run | Nothing is published. Fix the problem on `dev`, merge it, then delete the tag and tag the new `main` commit. |
| Tagged the wrong commit or need to withdraw a release | `gh release delete v0.8.0 --cleanup-tag`, then tag again. Prefer releasing a new patch version (`v0.8.1`) when phones may already have installed it. |
| `Tag … is not vMAJOR.MINOR.PATCH[-pre]` | The tag name is malformed. Delete it and push a valid one. |

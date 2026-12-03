# Releasing Pawland

Releases are **automatic**. Work happens on feature branches, lands on `main` through
pull requests, and every merge to `main` is tagged with the next semantic version,
worked out from the [Conventional Commits](https://www.conventionalcommits.org/) since
the last tag. The tag gets its own CI run, which runs every check, builds and signs the
APK and publishes the GitHub Release. Nothing is tagged, built or uploaded by hand.

Diagrams of the whole pipeline: [CI-ARCHITECTURE.md](CI-ARCHITECTURE.md).
Job-by-job details: [CI.md](CI.md).

```mermaid
gitGraph
    commit id: "v0.7.3" tag: "v0.7.3"
    branch fix/trail-loop
    checkout fix/trail-loop
    commit id: "fix: close trail loop"
    checkout main
    merge fix/trail-loop id: "PR merged" tag: "v0.7.4" type: HIGHLIGHT
    branch feat/pet-hats
    checkout feat/pet-hats
    commit id: "feat(pets): hats"
    checkout main
    merge feat/pet-hats id: "PR merged " tag: "v0.8.0" type: HIGHLIGHT
```

## Branches, tags and versions

* **`main`** is protected (admins included): it only changes through pull requests,
  after the five required checks are green.
* **Feature branches** are named `<type>/<topic>` with a Conventional Commit type,
  e.g. `feat/pet-hats`, `fix/trail-loop`, `ci/faster-lint` (also `feature/…`;
  Dependabot uses `dependabot/…`). PRs from any other branch fail `validate`.
* **Commits and PR titles** are Conventional Commits (`type(scope)!: description`),
  checked by the `commit-msg` hook and by CI.
* **The version bump** comes from the commits merged since the last stable tag:

  | Commits since the last tag contain | Bump | Example |
  |---|---|---|
  | a breaking change (`feat!: …`, `BREAKING CHANGE:` footer) | major (minor while `0.x`) | `0.7.3 → 0.8.0`, `1.4.2 → 2.0.0` |
  | a `feat` | minor | `0.7.3 → 0.8.0` |
  | anything else (`fix`, `perf`, `docs`, `chore`, `ci`, …) | patch | `0.7.3 → 0.7.4` |

  Preview it locally: `VERBOSE=1 scripts/ci/next-version.sh`.

| Kind | How it is made | Shown as | In-app updater |
|---|---|---|---|
| **Final** `vX.Y.Z` | automatically on every merge to `main` | **Latest** release | **offered** |

> **No hand-made tags.** The `sign` job refuses any tag that is not on `main`, every tag
> run waits for approval in the `release` environment, and a ruleset forbids moving or
> deleting `v*` tags. Betas are therefore no longer published; test a branch with its
> `pawland-apk` CI artifact (debug-signed).

## Step by step

1. **Branch from `main`** with a typed name:
   ```sh
   git fetch origin && git switch -c feat/pet-hats origin/main
   ```
2. **Commit in Conventional Commit format** and run the same checks CI runs:
   ```sh
   JAVA_HOME=/snap/android-studio/current/jbr scripts/ci/check-local.sh --all
   ```
3. **Push and open the PR** with a Conventional Commit title:
   ```sh
   git push -u origin feat/pet-hats
   gh pr create --base main --title "feat(pets): add hats" --body "…"
   ```
4. **Wait for the five required checks** (`validate`, `static-analysis`, `lint`,
   `test`, `build`), then merge the PR.
5. **The release happens by itself:** the `main` run tags the merge commit (e.g.
   `v0.8.0`) and starts the tag's run, whose `release` job publishes `Pawland v0.8.0`
   with generated notes and attaches:
   * `pawland-v0.8.0.apk`
   * `pawland-v0.8.0.apk.sha256`
   * `pawland-v0.8.0-mapping.txt` (R8 mapping, to de-obfuscate crash stack traces)

   Watch it:
   ```sh
   gh run watch "$(gh run list --branch v0.8.0 --workflow CI --limit 1 --json databaseId -q '.[0].databaseId')" --exit-status
   ```
6. **Verify the published APK:**
   ```sh
   gh release download v0.8.0 -p 'pawland-v0.8.0.apk*' -D /tmp/rel && cd /tmp/rel
   sha256sum -c pawland-v0.8.0.apk.sha256
   BT=~/Android/Sdk/build-tools/36.0.0
   JAVA_HOME=/snap/android-studio/current/jbr PATH=$JAVA_HOME/bin:$PATH \
     $BT/apksigner verify --print-certs pawland-v0.8.0.apk | grep SHA-256   # must equal config/release-cert.sha256
   gh attestation verify pawland-v0.8.0.apk -R gobi12b/pawland              # built by this repo's CI at the tag
   $BT/aapt2 dump badging pawland-v0.8.0.apk | head -1                       # versionName / versionCode
   ```
7. **Install it on a phone** and launch it:
   ```sh
   adb install -r pawland-v0.8.0.apk
   adb shell monkey -p com.turfraiders.game -c android.intent.category.LAUNCHER 1
   adb logcat -b crash -d | tail
   ```
   Phones that already have Pawland will also see the update in the in-app updater.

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
* Branch builds use `<last tag>-build.<run>+<sha>` and the CI run number as their
  `versionCode`.

## Signing

Only the tag run's `sign` job touches the release key (see [CI.md → Signing](CI.md#signing)).
The four `SIGNING_*` secrets live in the **`release` environment**, which deploys only from
`v*.*.*` tags and waits for the maintainer's approval: **approve it under the run's
"Review deployments"** for the release to be published.

Every release must be signed with the **same** key, otherwise Android refuses to install
it over an existing install. Its certificate is pinned in `config/release-cert.sha256`
(`d602b701…8295a5`); `sign` fails if the secrets are missing or the APK ends up signed by
anything else. The keystore is kept outside `~/.android` with a strong password and
offline encrypted backups; losing it means no update can ever be shipped again.

## When something goes wrong

| Problem | Fix |
|---|---|
| A merge to `main` created no tag or release | Look at the `tag` job of the `main` run. Re-run it (`gh run rerun <run-id> --failed`): it is idempotent and restarts the tag's run if the release is missing. If GitHub dropped the run, `gh workflow run CI --ref main`. |
| A tag exists but its run never started | `gh workflow run CI --ref v0.8.0`. |
| The `release` job failed (for example HTTP 403 or 5xx) | `gh run rerun <run-id> --failed`. Publishing is idempotent and retries by itself. |
| A check failed on the tag run | Nothing is published for that tag. Fix it on a feature branch and merge: the next merge is tagged and released with the following version. |
| Need to withdraw a release | `gh release delete v0.8.0 --cleanup-tag`. Prefer merging a fix (released as `v0.8.1`) when phones may already have installed it. |
| `Tag … is not vMAJOR.MINOR.PATCH[-pre]` | The tag name is malformed. Delete it and push a valid one. |

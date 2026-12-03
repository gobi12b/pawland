# CI/CD architecture (C4 views)

The [C4 model](https://c4model.com) is used here to zoom in step by step:

1. **System context**: who and what the pipeline talks to.
2. **Containers**: the workflows and configuration that make up the pipeline.
3. **Components**: the jobs inside the main `CI` workflow.
4. **Dynamic views**: what runs for each kind of event (push, PR, merge, tag,
   schedule, Dependabot).

The diagrams are Mermaid, which GitHub renders directly. For what each job checks, see
[CI.md](CI.md). For the release procedure, see [RELEASING.md](RELEASING.md).

---

## Level 1: System context

```mermaid
C4Context
    title System context: Pawland CI/CD

    Person(dev, "Developer", "Works on feature branches (<type>/<topic>), opens PRs into main")
    Person(player, "Player", "Plays Pawland on an Android phone")

    System(pipeline, "Pawland CI/CD", "GitHub Actions workflows: checks, builds, signs and publishes the APK")

    System_Ext(repo, "GitHub repository", "gobi12b/pawland: branches, tags, protected main")
    System_Ext(releases, "GitHub Releases", "versioned vX.Y.Z releases (one per merge to main) and -beta pre-releases")
    System_Ext(scanning, "GitHub code scanning", "SARIF alerts from gitleaks, ktlint, detekt, Lint, CodeQL")
    System_Ext(dependabot, "Dependabot", "Weekly update PRs for Actions and Gradle")
    System(app, "Pawland app", "Android game with built-in Updater")

    Rel(dev, repo, "Pushes feature branches, opens PRs", "git / gh")
    Rel(dependabot, repo, "Opens update PRs", "weekly")
    Rel(repo, pipeline, "Triggers", "push / pull_request / schedule / dispatch")
    Rel(pipeline, repo, "Reports required checks", "status checks")
    Rel(pipeline, scanning, "Uploads findings", "SARIF")
    Rel(pipeline, releases, "Publishes APK, SHA-256, R8 mapping", "gh release")
    Rel(app, releases, "Checks for newer v* tags, downloads APK", "HTTPS, GitHub API")
    Rel(player, app, "Plays, accepts updates")

    UpdateLayoutConfig($c4ShapeInRow="3", $c4BoundaryInRow="1")
```

## Level 2: Containers

```mermaid
C4Container
    title Containers: Pawland CI/CD

    Person(dev, "Developer")

    System_Boundary(pipeline, "Pawland CI/CD") {
        Container(ci, "CI workflow", ".github/workflows/android.yml", "5 parallel checks, then release. Push, PR, tag, weekly, manual")
        Container(codeql, "CodeQL workflow", ".github/workflows/codeql.yml", "java-kotlin security analysis. PR into main, main, weekly")
        Container(setup, "android-setup", "composite action", "JDK, Android SDK, Gradle with build and config cache")
        Container(scripts, "CI scripts", "scripts/ci/*.sh, *.py", "ktlint gate, tool installs, APK report, publish-release, drift report")
        Container(depcfg, "Dependabot config", ".github/dependabot.yml", "Grouped weekly PRs: actions, gradle")
    }

    ContainerDb(secrets, "Repository secrets", "GitHub", "SIGNING_KEYSTORE_BASE64, passwords, alias")
    ContainerDb(cache, "Actions cache", "GitHub", "Gradle deps / build cache, pinned CLI tools")
    ContainerDb(artifacts, "Workflow artifacts", "GitHub", "pawland-apk, lint-reports, test-reports")
    System_Ext(releases, "GitHub Releases")
    System_Ext(scanning, "Code scanning")

    Rel(dev, ci, "Triggers by push / PR / tag")
    Rel(ci, setup, "Uses")
    Rel(codeql, setup, "Uses")
    Rel(ci, scripts, "Runs")
    Rel(ci, secrets, "Reads signing key (not on PRs)")
    Rel(ci, cache, "Reads; writes only from main")
    Rel(ci, artifacts, "Uploads / downloads")
    Rel(ci, releases, "Publishes")
    Rel(ci, scanning, "SARIF")
    Rel(codeql, scanning, "Alerts")
    Rel(depcfg, ci, "Its PRs run the checks")

    UpdateLayoutConfig($c4ShapeInRow="3", $c4BoundaryInRow="1")
```

## Level 3: Components of the `CI` workflow

Each job is a component. The five checks share no state and run in parallel.
`tag` (on `main`) and `release` (on tags) need all of them.

```mermaid
flowchart LR
    classDef job fill:#1168bd,stroke:#0b4884,color:#fff
    classDef cond fill:#85bbf0,stroke:#5d82a8,color:#000
    classDef store fill:#999,stroke:#6b6b6b,color:#fff
    classDef ext fill:#f5f5f5,stroke:#999,color:#333,stroke-dasharray:4 3

    trig(["push · pull_request · tag v*.*.* · schedule · workflow_dispatch"]):::ext

    subgraph CI["CI workflow (android.yml)"]
        direction LR
        subgraph checks["Required checks (parallel)"]
            validate["validate<br/><small>wrapper validation · forbidden files · session metadata · Conventional Commits · PR branch/title · gitleaks full history</small>"]:::job
            static["static-analysis<br/><small>ktlint (changed lines) · detekt (baseline)</small>"]:::job
            lint["lint<br/><small>Android Lint (baseline)</small>"]:::job
            test["test<br/><small>JUnit unit tests</small>"]:::job
            build["build<br/><small>version · sign · debug+release APK · 300 KB budget · APK secret scan</small>"]:::job
        end
        drift["drift-report<br/><small>schedule / manual only</small>"]:::cond
        tag["tag<br/><small>main only: next semver from Conventional Commits<br/>contents + actions: write</small>"]:::cond
        release["release<br/><small>v* tag runs only<br/>contents: write</small>"]:::cond
    end

    art[("artifact<br/>pawland-apk")]:::store
    rel[("GitHub Releases")]:::ext
    sarif[("Code scanning")]:::ext

    trig --> checks
    trig -.-> drift
    validate & static & lint & test & build ==>|needs all green| tag & release
    tag -.->|creates vX.Y.Z,<br/>gh workflow run --ref vX.Y.Z| trig
    build -->|APK, .sha256, mapping| art
    art --> release
    release -->|publish-release.sh| rel
    validate & static & lint -.->|SARIF| sarif
```

---

## Dynamic views: what runs for each event

### Overview

```mermaid
flowchart LR
    classDef ev fill:#08427b,stroke:#052e56,color:#fff
    classDef wf fill:#1168bd,stroke:#0b4884,color:#fff
    classDef out fill:#438dd5,stroke:#2e6295,color:#fff
    classDef none fill:#eee,stroke:#bbb,color:#555

    E1["Push to a feature branch<br/>feat/* · fix/* · ci/* …"]:::ev --> C1["CI: 5 checks"]:::wf --> N1["no release"]:::none

    E6["Dependabot<br/>weekly, Mon"]:::ev -->|opens PR| E2
    E2["Pull request into main"]:::ev --> C2["CI: 5 required checks"]:::wf --> M["merge allowed"]:::none
    E2 --> Q2["CodeQL"]:::wf

    E3["Push to main<br/>(merged PR / manual run)"]:::ev --> C3["CI: 5 checks"]:::wf --> R1["tag → next vX.Y.Z<br/>starts the tag run"]:::out
    E3 --> Q3["CodeQL"]:::wf

    R1 -.-> E4
    E4["Tag vX.Y.Z (from tag job)<br/>or vX.Y.Z-beta.N (by hand)"]:::ev --> C4["CI: 5 checks"]:::wf --> R2["release → vX.Y.Z<br/>(-beta → pre-release)"]:::out

    E5["Weekly schedule (Mon)"]:::ev --> C5["CI: 5 checks + drift-report"]:::wf
    E5 --> Q5["CodeQL"]:::wf
```

| Event | CI checks | CodeQL | drift-report | Release |
|---|---|---|---|---|
| Push to a branch | ✔ | – | – | – |
| PR into `main` (from `<type>/<topic>`) | ✔ (required) | ✔ | – | – |
| Push to `main` | ✔ | ✔ | – | `tag`: next `vX.Y.Z`, starts the tag's run |
| Tag `vX.Y.Z` / `vX.Y.Z-beta.N` | ✔ | – | – | versioned release (`-beta` → pre-release) |
| Weekly schedule | ✔ | ✔ | ✔ | – |
| Manual `gh workflow run CI --ref main` | ✔ | – | ✔ | `tag` (if untagged) |
| Dependabot | its PR runs like any PR | ✔ | – | – |

Superseded runs on the same branch or PR are cancelled. Runs on `main` and on tags are
never cancelled, because they publish releases.

### Feature work: push and pull request

```mermaid
sequenceDiagram
    autonumber
    actor Dev as Developer
    participant Repo as GitHub repo
    participant CI as CI workflow
    participant CQ as CodeQL
    participant Scan as Code scanning

    Dev->>Dev: scripts/ci/check-local.sh --all
    Dev->>Repo: git push -u origin feat/pet-hats
    Repo->>CI: push (feat/pet-hats)
    par 5 checks in parallel
        CI->>CI: validate
    and
        CI->>CI: static-analysis
    and
        CI->>CI: lint
    and
        CI->>CI: test
    and
        CI->>CI: build (debug-key signed, artifact 14 days)
    end
    CI-->>Scan: SARIF (gitleaks, ktlint, detekt, lint)
    Dev->>Repo: gh pr create --base main --title "feat(pets): add hats"
    Repo->>CI: pull_request (no secrets, read-only token on forks)
    CI->>CI: validate: branch is <type>/<topic>, title + commits are Conventional Commits
    Repo->>CQ: pull_request
    CI-->>Repo: 5 required status checks ✔
    CQ-->>Scan: alerts (not required)
    Note over Repo: main is protected: merge allowed only when all 5 are green and the branch is up to date
```

### Merge to `main`: automatic tag

```mermaid
sequenceDiagram
    autonumber
    actor Dev as Developer
    participant Repo as GitHub repo
    participant CI as CI workflow

    Dev->>Repo: Merge PR (feat/pet-hats → main)
    Repo->>CI: push (main), never cancelled
    CI->>CI: 5 checks (cache entries written from main)
    CI->>CI: tag job: next-version.sh reads commits since v0.7.3 → feat → v0.8.0
    CI->>Repo: create tag v0.8.0 on the merge commit (API)
    CI->>CI: gh workflow run CI --ref v0.8.0
    Note over CI: tags made with GITHUB_TOKEN trigger no push run, a dispatch does
```

### Tag: versioned release

```mermaid
sequenceDiagram
    autonumber
    actor Dev as Developer
    participant CI as CI workflow
    participant Rel as GitHub Releases
    participant App as Pawland app (Updater)

    CI->>CI: run on tag v0.8.0 (workflow_dispatch from the tag job, or a beta tag pushed by hand)
    CI->>CI: build: check tag format, versionName 0.8.0, versionCode 80099
    CI->>CI: 5 checks green → release job (contents: write)
    alt release does not exist yet
        CI->>Rel: gh release create v0.8.0 --generate-notes
    else re-run
        CI->>Rel: gh release upload --clobber (idempotent)
    end
    Note over Rel: "-beta" suffix → pre-release, otherwise Latest
    Dev->>Rel: download, sha256sum -c, apksigner, adb install
    App->>Rel: list releases, newest v* / -beta with an APK
    App->>App: newer than installed? → download → system installer asks player
```

### Scheduled and maintenance

```mermaid
sequenceDiagram
    participant Cron as Schedule (Mon)
    participant CI as CI workflow
    participant CQ as CodeQL
    participant Dep as Dependabot
    participant Repo as GitHub repo

    Cron->>CI: 03:23 UTC: 5 checks + drift-report (Gradle / AGP / SDK drift → job summary)
    Cron->>CQ: 04:41 UTC: re-analysis with the newest queries
    Dep->>Repo: grouped PRs "ci: bump …" (actions), "build: bump …" (gradle)
    Repo->>CI: pull_request → same required checks as any PR
    Note over Repo: Merge Dependabot PRs like any other: the merge is released as a patch
```

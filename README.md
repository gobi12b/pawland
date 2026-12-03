# Pawland

A cute, pet-themed territory game for Android. Steer your pet, leave your yard to draw a trail, and loop back to claim everything inside. Catch rivals by touching their trail (or by surrounding them), glide fast along the edges, and claim the **whole** yard to clear each area of Pet World.

- Solo: 7 Pet World areas with their own maps, stars and lives
- Local multiplayer over Wi‑Fi / hotspot (host & join)
- Procedural music and sound, 3D tilted or flat view
- Accessibility: photosensitivity warning and a “Reduce motion & flashes” setting

## Download
- Stable: the newest `vX.Y.Z` release on the [Releases](../../releases) page (APK + SHA-256).
- Bleeding edge: [`pawland-main.apk`](../../releases/download/rolling/pawland-main.apk) from the `rolling` pre-release, rebuilt on every merge to `main`.

## Build locally
Requires JDK 21 and the Android SDK (platform 37).
```
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## CI/CD
GitHub Actions ([details](docs/CI.md), [C4 diagrams](docs/CI-ARCHITECTURE.md), [how to release](docs/RELEASING.md)):

| When | What runs |
|---|---|
| Push to any branch, PR into `main` | `validate` (wrapper, secret scan), `static-analysis` (ktlint, detekt), `lint` (Android Lint), `test` (unit tests), `build` (debug + release APK, 300 KB size budget, APK secret scan) — in parallel |
| Merge to `main` | all checks, then the `rolling` pre-release is updated with the new APK |
| Tag `vX.Y.Z` | all checks, then a versioned GitHub Release (auto changelog, APK, SHA-256, R8 mapping) |
| Weekly | all checks + toolchain drift report; CodeQL; Dependabot PRs |

Release a version: `git tag -a v0.2.0 -m "Pawland 0.2.0" && git push origin v0.2.0`.

## Contributing
`main` is protected: work happens on branches (e.g. `dev`, `feature/*`, `fix/*`) and lands via pull requests once the five required checks are green. Never commit keystores, `local.properties` or other credentials — CI rejects them.

# Pawland

A cute, pet-themed territory game for Android. Steer your pet, leave your yard to draw a trail, and loop back to claim everything inside. Catch rivals by touching their trail (or by surrounding them), glide fast along the edges, and claim the **whole** yard to clear each area of Pet World.

- Solo: 7 Pet World areas with their own maps, stars and lives
- Local multiplayer over Wi‑Fi / hotspot (host & join)
- Procedural music and sound, 3D tilted or flat view
- Accessibility: photosensitivity warning and a “Reduce motion & flashes” setting

## Download
Grab the latest APK from [Releases](../../releases) (every push to `main` publishes a build).

## Build locally
Requires JDK 21 and the Android SDK (platform 37).
```
./gradlew testDebugUnitTest assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Contributing
`main` is protected; work happens on branches (e.g. `dev`) and lands via pull requests.

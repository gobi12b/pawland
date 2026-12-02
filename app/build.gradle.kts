plugins {
    id("com.android.application")
}

// ---------------------------------------------------------------------------
// Versioning: CI passes -PversionName=1.2.3 -PversionCode=42 (see docs/CI.md).
// Local builds fall back to the defaults below.
// ---------------------------------------------------------------------------
val appVersionName = providers.gradleProperty("versionName").orElse("0.0.0-local")
val appVersionCode = providers.gradleProperty("versionCode").map { it.toInt() }.orElse(1)

// Release versions (1.2.3 or 1.2.3-beta[.N]) get a versionCode derived from the name, so local and
// CI builds of the same version agree and every newer version installs as an update:
// ((major*10000 + minor*100 + patch) * 100) + (beta N, or 99 for the final release).
fun codeForName(name: String): Int? {
    val m = Regex("""^(\d+)\.(\d+)\.(\d+)(-beta(?:\.(\d+))?)?$""").matchEntire(name) ?: return null
    val core = m.groupValues[1].toInt() * 10000 + m.groupValues[2].toInt() * 100 + m.groupValues[3].toInt()
    val tail = if (m.groupValues[4].isEmpty()) 99 else (m.groupValues[5].toIntOrNull() ?: 0)
    return core * 100 + tail
}

// ---------------------------------------------------------------------------
// Release signing: used only when ALL of these environment variables are set
// (CI decodes the SIGNING_KEYSTORE_BASE64 secret into SIGNING_STORE_FILE).
// Otherwise the release build is signed with the debug key so it stays
// installable for testing. Never commit keystores or passwords.
// ---------------------------------------------------------------------------
val signingStoreFile = providers.environmentVariable("SIGNING_STORE_FILE")
val signingStorePassword = providers.environmentVariable("SIGNING_STORE_PASSWORD")
val signingKeyAlias = providers.environmentVariable("SIGNING_KEY_ALIAS")
val signingKeyPassword = providers.environmentVariable("SIGNING_KEY_PASSWORD")
val hasReleaseSigning =
    signingStoreFile.isPresent &&
        signingStorePassword.isPresent &&
        signingKeyAlias.isPresent &&
        signingKeyPassword.isPresent

android {
    namespace = "com.turfraiders.game"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.turfraiders.game"
        minSdk = 24
        targetSdk = 37
        versionCode = codeForName(appVersionName.get()) ?: appVersionCode.get()
        versionName = appVersionName.get()
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(signingStoreFile.get())
                storePassword = signingStorePassword.get()
                keyAlias = signingKeyAlias.get()
                keyPassword = signingKeyPassword.get()
            }
        }
    }

    buildTypes {
        release {
            // Shrink, optimize and strip unused code/resources for a tiny APK.
            isMinifyEnabled = true
            // keep the APK free of build-machine details (no VCS revision file)
            vcsInfo.include = false
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Real key when the signing secrets are present, else the debug key
            // so the release APK is still installable for testing.
            signingConfig = signingConfigs.getByName(if (hasReleaseSigning) "release" else "debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    lint {
        // New errors fail the build; pre-existing issues live in the baseline
        // (regenerate deliberately with ./gradlew updateLintBaseline).
        baseline = file("lint-baseline.xml")
        abortOnError = true
        warningsAsErrors = false
        // assembleRelease does not re-run lint (lintVital): the CI `lint` job
        // gates every change with the full lintDebug run, keeping builds fast.
        checkReleaseBuilds = false
        // HTML/XML/SARIF reports are always generated (app/build/reports/).
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

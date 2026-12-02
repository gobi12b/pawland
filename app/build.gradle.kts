plugins {
    id("com.android.application")
}

// ---------------------------------------------------------------------------
// Versioning: CI passes -PversionName=1.2.3 -PversionCode=42 (see docs/CI.md).
// Local builds fall back to the defaults below.
// ---------------------------------------------------------------------------
val appVersionName = providers.gradleProperty("versionName").orElse("0.0.0-local")
val appVersionCode = providers.gradleProperty("versionCode").map { it.toInt() }.orElse(1)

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
        versionCode = appVersionCode.get()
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
        htmlReport = true
        xmlReport = true
        sarifReport = true
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

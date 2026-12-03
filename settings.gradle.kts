pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "turf-raiders"
include(":app")

// ---------------------------------------------------------------------------
// Security floors for transitive build-time dependencies (AGP's classpath and
// tool classpaths such as lint). Nothing here ships in the APK. A version is
// only ever raised to the first patched release, never lowered. Remove an
// entry once AGP itself brings a patched version (Dependabot alerts close).
// ---------------------------------------------------------------------------
val securityFloors =
    mapOf(
        "com.google.guava:guava" to "33.7.2-jre", // GHSA-xxph-c9ww-hj94
        "org.bouncycastle:bcprov-jdk18on" to "1.85", // GHSA-9pwp-9qqc-pr26, GHSA-qp49-qgx5-5m26
        "org.bouncycastle:bcpkix-jdk18on" to "1.85", // GHSA-wg6q-6289-32hp (kept in step with bcprov)
        "org.bouncycastle:bcutil-jdk18on" to "1.85", // kept in step with bcprov
        "org.bitbucket.b_c:jose4j" to "0.9.6", // GHSA-3677-xxcr-wjqv
        "org.jdom:jdom2" to "2.0.6.1", // GHSA-2363-cqg2-863c
        "org.apache.commons:commons-lang3" to "3.18.0", // GHSA-j288-q9x7-2f5v
        "org.apache.httpcomponents:httpclient" to "4.5.13", // GHSA-7r82-7xv7-xcpj
    )

fun numericParts(version: String): List<Int> =
    version.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }

fun isOlder(
    version: String,
    than: String,
): Boolean {
    val a = numericParts(version)
    val b = numericParts(than)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x < y
    }
    return false
}

fun ResolutionStrategy.applySecurityFloors() =
    eachDependency {
        val floor = securityFloors["${requested.group}:${requested.name}"] ?: return@eachDependency
        val current = requested.version ?: return@eachDependency
        if (isOlder(current, floor)) {
            useVersion(floor)
            because("security floor (settings.gradle.kts)")
        }
    }

gradle.allprojects {
    buildscript.configurations.configureEach { resolutionStrategy.applySecurityFloors() }
    configurations.configureEach { resolutionStrategy.applySecurityFloors() }
}

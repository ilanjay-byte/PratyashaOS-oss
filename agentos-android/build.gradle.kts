// Top-level build file — plugin versions are declared here and applied
// (without version) in module build files, per the standard AGP/Kotlin
// version-catalog-free convention.
plugins {
    // Bumped from 8.13.2 to 9.1.1 (the minimum stable AGP release, per Google's own Maven
    // metadata, not the newest 9.x available) — required by androidx.health.connect:
    // connect-client 1.2.0-alpha06's own AAR metadata check, itself needed to talk to this
    // F34's Health Connect module (a real platform build ahead of any public Android release,
    // reporting targetSdk=37 — see app/build.gradle.kts's own note on the connect-client bump
    // and AGENTOS_PROACTIVE_LAYER_PLAN.md's real hardware finding this traces back to).
    // Minimum stable version chosen deliberately over the newest (9.4.0) to keep the version
    // delta — and therefore the blast radius against Compose/Room/media3/camera2/
    // tesseract4android/the native llama.cpp CMake build — as small as this bump can be.
    id("com.android.application") version "9.1.1" apply false
    id("com.android.library") version "9.1.1" apply false
    // Bumped from 1.9.24 to 2.1.20: Room 2.8.4 and io.gitlab.shubham0204:sentence-embeddings
    // (Context DB — see app/data/AgentDatabase.kt, app/ai/MiniLmEmbedder.kt) both ship
    // Kotlin 2.1 metadata, which a 1.9.x compiler can't read. Kotlin 2.0+ also moves the
    // Compose compiler to its own Gradle plugin — see the new plugin below and
    // app/build.gradle.kts (composeOptions.kotlinCompilerExtensionVersion is gone).
    // Bumped again, 2.1.20 -> 2.3.21, alongside the AGP 9.1.1 bump above (same real reason,
    // worked through in stages, each a real error not a guess): a 2.1.x Kotlin Android Gradle
    // plugin collides with AGP 9.x's own built-in Kotlin support ("Cannot add extension with
    // name 'kotlin'..."); the next real error, applying 2.2.21, was AGP 9's separate
    // `android.newDsl=true` default being incompatible with the classic plugin on its own
    // (worked around below, see gradle.properties); with that bypassed, 2.2.21's own plugin
    // implementation still hit `ApplicationExtensionImpl$AgpDecorated_Decorated cannot be cast
    // to ... BaseExtension` against AGP 9.1.1's internal extension shape — 2.3.21 (the latest
    // Kotlin with a matching published KSP release, not the newest Kotlin overall) is the first
    // version whose plugin actually targets AGP 9.1.1's real internals correctly.
    //
    // org.jetbrains.kotlin.android itself briefly came out entirely (AGP 9.0+'s own built-in
    // Kotlin support says it's "no longer required", see
    // https://issuetracker.google.com/438678642) but had to come straight back: KSP (Room's
    // annotation processor) doesn't support AGP's built-in Kotlin yet — a second real,
    // explicit error ("KSP is not compatible with Android Gradle Plugin's built-in Kotlin...
    // apply kotlin(\"android\") plugin") — so gradle.properties now carries
    // android.builtInKotlin=false and app/build.gradle.kts / llama/build.gradle.kts apply this
    // plugin again, exactly as before the AGP bump.
    id("org.jetbrains.kotlin.android") version "2.3.21" apply false
    id("org.jetbrains.kotlin.jvm") version "2.3.21" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.3.21" apply false
    // Room's annotation processor (Context DB — see app/data/AgentDatabase.kt). KSP's own
    // versioning dropped the Kotlin-version prefix at 2.3.0 (was e.g. "2.1.20-2.0.1" before) —
    // 2.3.12 is the latest published KSP release on that new, Kotlin-2.3.x-targeting line,
    // confirmed via KSP's own Maven metadata, not assumed from the version number alone.
    id("com.google.devtools.ksp") version "2.3.12" apply false
}

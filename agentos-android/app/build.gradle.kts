import java.util.Properties

plugins {
    id("com.android.application")
    // Stays applied — see root build.gradle.kts's own note: AGP 9.0+'s built-in Kotlin support
    // would let this be removed, but KSP (right below) doesn't support that mode yet, so
    // gradle.properties disables it (android.builtInKotlin=false) and this plugin is required
    // again, same as pre-AGP-9.
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

// Real Spotify Web API search needs a Client ID from a registered Spotify Developer
// app — kept out of source control (see SpotifyConnector.kt / root setup instructions),
// read from local.properties (the same gitignored file sdk.dir lives in) instead.
// Defaults to "" so the project still builds for anyone who hasn't set it up.
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val spotifyClientId: String = localProperties.getProperty("SPOTIFY_CLIENT_ID", "")
// Same story for Jamendo (see JamendoConnector.kt) — a DRM-free catalog, so unlike
// Spotify this client_id is all that's needed, no OAuth round-trip at all.
val jamendoClientId: String = localProperties.getProperty("JAMENDO_CLIENT_ID", "")
// Same pattern for Pixabay (see PixabayConnector.kt) — DRM-free stock video, a
// query-param API key is all that's needed, no OAuth round-trip.
val pixabayApiKey: String = localProperties.getProperty("PIXABAY_API_KEY", "")
// AGENTOS_EXTERNAL_API_CONNECTOR_LAYER_PLAN.md — real live-traffic data for
// TravelRoutingPrompt's leave-now framing (see TrafficConnector.kt). TomTom's free tier
// (2,500 req/day, no credit card) is the only real, free source of live traffic
// conditions found — geocoding (Nominatim) and routing (OSRM) need no key at all, this
// is the one connector in the whole travel layer that does.
val mapsTrafficApiKey: String = localProperties.getProperty("MAPS_TRAFFIC_API_KEY", "")
// The real number the debug hardware audit and the opt-in instrumented scenarios call and
// text. Kept in local.properties since the 2026-12-04 security pass, so a personal number isn't
// in the repo; blank means those real-side-effect tests skip themselves.
val auditTestPhoneNumber: String = localProperties.getProperty("AUDIT_TEST_PHONE_NUMBER", "")
// PhoneSpamChecker (github.com/arkajyotiadhikary/PhoneSpamChecker-API) was evaluated as a
// secondary crowdsourced spam-report signal and briefly wired in (2026-08-20) but removed the
// same day — its hosted instance turned out to be suspended by its own maintainer (confirmed
// via a direct HTTP check: "x-render-routing: suspend-by-user"), exactly the operational-
// fragility risk flagged before building it. Nothing left to configure here.

// Optional Spotify App Remote SDK (playback control). See the dependencies block below.
val spotifyAppRemoteAar = file("libs/spotify-app-remote-release-0.8.0.aar")

android {
    sourceSets {
        getByName("main") {
            java.srcDir(if (spotifyAppRemoteAar.exists()) "src/spotifyAppRemote/java" else "src/spotifyAppRemoteStub/java")
        }
    }
    namespace = "com.agentos.app"
    // Room 2.8.4 transitively requires androidx.core 1.15.0 (compileSdk 35+); media3
    // 1.10.1 (JamendoPlaybackService) requires compileSdk 36+ — compile-time only,
    // doesn't change minSdk/targetSdk behavior. Bumped 36 -> 37 alongside the AGP 9.1.1 bump
    // (see root build.gradle.kts) so androidx.health.connect:connect-client:1.2.0-alpha06 can
    // be used — see this file's own connect-client dependency note for why.
    compileSdk = 37

    defaultConfig {
        applicationId = "com.agentos.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "SPOTIFY_CLIENT_ID", "\"$spotifyClientId\"")
        buildConfigField("String", "JAMENDO_CLIENT_ID", "\"$jamendoClientId\"")
        buildConfigField("String", "PIXABAY_API_KEY", "\"$pixabayApiKey\"")
        buildConfigField("String", "MAPS_TRAFFIC_API_KEY", "\"$mapsTrafficApiKey\"")
        buildConfigField("String", "AUDIT_TEST_PHONE_NUMBER", "\"$auditTestPhoneNumber\"")

        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    androidResources {
        // The bundled Gemma/Whisper model assets are already dense binary blobs — skip
        // the (slow, pointless) attempt to further compress them in the APK.
        noCompress += "gguf"
        noCompress += "onnx"
    }

    packaging {
        jniLibs {
            // sherpa-onnx's static-link AAR and sentence-embeddings' transitive
            // onnxruntime-android both bundle libonnxruntime.so for x86 (arm64-v8a,
            // our only shipped ABI per ndk.abiFilters above, has no such conflict —
            // sherpa's arm64 build is genuinely statically linked). Which x86 copy
            // wins is irrelevant since x86 never ships in the final APK.
            pickFirsts += "lib/*/libonnxruntime.so"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

// Replaces the removed `android { kotlinOptions { jvmTarget = "17" } }` block (that API is now
// a hard compile error on this Kotlin Gradle plugin version, not just deprecated — a real error
// hit applying the AGP 9.1.1 bump, see the plugins block's own note above). Without this, the
// Kotlin compiler defaulted its own jvmTarget to 21 while compileOptions above still pins Java
// to 17 — a second real error ("Inconsistent JVM Target Compatibility Between Java and Kotlin
// Tasks") — so both must be pinned explicitly now, not just one.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

ksp {
    // Room schema JSON per DB version (see AgentDatabase.exportSchema) — checked in, so
    // migrations are written against Room's real generated SQL.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    // Layer 3+4: orchestration engine (classify -> plan -> safety -> execute
    // -> synthesize), pure Kotlin/JVM — see core/build.gradle.kts.
    implementation(project(":core"))
    // Layer 3: on-device Gemma 3 270M via llama.cpp JNI — see llama/README.md.
    implementation(project(":llama"))
    // Layer 3: on-device Whisper Tiny (English) STT via sherpa-onnx's prebuilt AAR —
    // self-contained (statically links its own ONNX Runtime), no source build needed.
    implementation(files("libs/sherpa-onnx-static-link-onnxruntime-1.13.4.aar"))
    // Context DB Tier 3: on-device MiniLM sentence embeddings (ONNX Runtime + a real
    // Rust-compiled HuggingFace tokenizer, not hand-implemented WordPiece).
    implementation("io.gitlab.shubham0204:sentence-embeddings:v6")
    // AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md Phase 4 — PP-OCRv5 mobile (Apache-2.0)
    // detection+recognition for read_prescription, replacing TesseractOcrEngine specifically
    // for that one capability (TesseractOcrEngine/CameraOcrExecutor's general "scan this text"
    // feature is untouched). sentence-embeddings pulls onnxruntime-android in transitively too
    // (at 1.17.0, confirmed via `./gradlew :app:dependencies`) — bumped to 1.22.0 explicitly
    // (Gradle resolves the whole project to the higher declared version) because the bundled
    // PP-OCRv5 ONNX models use IR version 10, and 1.17.0's real-hardware failure was explicit
    // and unambiguous: "Unsupported model IR version: 10, max supported IR version: 9".
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.22.0")
    // Context DB (Tiers 1-3): local structured storage — see app/data/AgentDatabase.kt.
    // Play services pins androidx.fragment 1.1.0 on the compile classpath, while the runtime
    // classpath already resolves 1.5.4 (via appcompat). Release lint (lintVitalRelease) then
    // fails on registerForActivityResult, which needs 1.3.0+. Declaring the version the app
    // already runs with keeps the two classpaths in step.
    implementation("androidx.fragment:fragment:1.5.4")
    implementation("androidx.room:room-runtime:2.8.4")
    implementation("androidx.room:room-ktx:2.8.4")
    ksp("androidx.room:room-compiler:2.8.4")
    // Real Spotify connector (the one external connector docs/ARCHITECTURE.md's
    // trimmed scope calls for). App Remote SDK handles playback + its own in-app
    // login (showAuthView); com.spotify.android:auth is the *separate* browser-based
    // OAuth flow needed for a real Web API bearer token (search) — see SpotifyConnector.kt.
    // The App Remote AAR is Spotify's own binary and isn't redistributed in this repository.
    // Drop it into app/libs/ (see README) to enable Spotify playback control; without it,
    // src/spotifyAppRemoteStub/ is compiled instead and Spotify requests fall back to
    // opening the Spotify app's own search.
    if (spotifyAppRemoteAar.exists()) implementation(files(spotifyAppRemoteAar))
    // v5.0.0+ is required for the manifest setup already in AndroidManifest.xml — older
    // versions bundle their own RedirectUriReceiverActivity needing manifestPlaceholders
    // instead (confirmed by a real manifest-merge failure against v2.1.2 during this
    // session; the library's own README's "breaking changes in 5.0.0" section describes
    // exactly this switch).
    implementation("com.spotify.android:auth:5.0.0")
    // App Remote SDK's ConnectionParams builder calls into
    // com.spotify.protocol.mappers.gson.GsonMapper internally (confirmed via a real
    // NoClassDefFoundError crash the first time SpotifyConnector.connect() actually
    // ran) — the AAR depends on Gson at runtime but doesn't bundle or declare it.
    implementation("com.google.code.gson:gson:2.14.0")
    // Real Jamendo connector — DRM-free catalog, so playback can be genuinely native
    // (no other app involved at all), unlike Spotify. media3-session's
    // MediaSessionService is the standard base class for "one player + an
    // auto-managed system notification/lock-screen controls" — see
    // JamendoPlaybackService.kt. 1.10.1 confirmed as the real latest stable release
    // (1.11.0 is still -rc01) via Google's Maven repo this session.
    implementation("androidx.media3:media3-exoplayer:1.10.1")
    implementation("androidx.media3:media3-session:1.10.1")
    // Required for real IPTV playback (see IptvConnector) — iptv-org's own stream URLs are
    // predominantly HLS (.m3u8), and DefaultMediaSourceFactory resolves HlsMediaSource via
    // reflection at runtime, throwing IllegalStateException ("Module missing for media item
    // mime type") if this module isn't on the classpath. archive.org/Pixabay/Jamendo URLs are
    // all direct progressive files (mp3/mp4/...), which is why this wasn't needed before.
    implementation("androidx.media3:media3-exoplayer-hls:1.10.1")
    // Real Pixabay connector — DRM-free stock video, same "no other app opened"
    // native-playback thesis as Jamendo, but video needs an actual rendering
    // surface (PlayerView), which media3-session's headless MediaSessionService
    // doesn't provide on its own — see VideoPlayerOverlay.kt.
    implementation("androidx.media3:media3-ui:1.10.1")

    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    implementation("androidx.compose.material3:material3")
    // Places / trip-preview maps: OpenStreetMap tiles through osmdroid (Apache-2.0) — an
    // open-source map view, no proprietary maps SDK or API key (AGENTOS_MAPS_UI, 2026-11-06).
    implementation("org.osmdroid:osmdroid-android:6.1.20")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.6")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.6")

    // AGENTOS_PROACTIVE_LAYER_PLAN.md Phase 0 — periodic sweep of ScheduledIntentEntity rows
    // (TIME-trigger safety net alongside the precise AlarmManager registration).
    implementation("androidx.work:work-runtime-ktx:2.10.1")


    // --- Layer 2: Native Capabilities ---
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-guava:1.8.1") // ProcessCameraProvider's ListenableFuture.await()
    implementation("com.google.android.gms:play-services-location:21.2.0")
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    // PreviewView, for the real camera_ocr viewfinder (CameraViewfinderScreen) — added
    // so a phone user can actually see what they're capturing before the shutter tap,
    // rather than the tool executing a fully headless, blind capture (real user-facing
    // gap caught during AGENTOS_F34_DEVICE_PLAN.md Phase 2's on-device testing).
    implementation("androidx.camera:camera-view:1.3.4")
    // AGENTOS_CAMERA_PLAN.md — Video mode (Recorder → MediaStore). Same CameraX version/licence.
    implementation("androidx.camera:camera-video:1.3.4")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    // android.jar's org.json.* classes are unmocked stubs that throw on every call in
    // plain JVM unit tests (unlike real device runs) — the real org.json:json jar takes
    // precedence on the unit-test classpath, giving SpotifyConnectorTest real JSON
    // parsing behavior instead of RuntimeException. Standard, well-documented fix.
    testImplementation("org.json:json:20260522")

    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test:rules:1.6.1")
    // Phase 4 (AGENTOS_F34_DEVICE_PLAN.md) kiosk-lock containment check: sends a real
    // Home-key event via UiAutomation and reads back the foreground package, the
    // automated equivalent of Phase 1's manual "press Home, confirm AgentOS stays up"
    // verification.
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

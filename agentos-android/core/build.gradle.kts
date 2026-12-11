plugins {
    kotlin("jvm")
}

group = "com.agentos"
version = "1.0"

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    // AGENTOS_NUTRITION_PLAN.md Phase 2 — barcode reading. ZXing core: Apache-2.0, pure Java, no
    // Android or Play Services dependency (not ML Kit).
    implementation("com.google.zxing:core:3.5.3")

    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
}

tasks.test {
    useJUnitPlatform()
}

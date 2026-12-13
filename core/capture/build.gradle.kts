plugins {
    id("com.android.library")
    kotlin("android")
}

android {
    namespace = "com.screensense.capture"
    compileSdk = 36

    defaultConfig {
        minSdk = 29
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}

dependencies {
    implementation(project(":core:domain"))
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")

    // Phase 2 approved open-source / SDK stack (ARCHITECTURE.md §7):
    // Apache-2.0: digital PDF text extraction
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    // Closed-source free on-device SDK (explicitly flagged per RULES.md §2.3)
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:text-recognition-devanagari:16.0.1")

    testImplementation("junit:junit:4.13.2")
}

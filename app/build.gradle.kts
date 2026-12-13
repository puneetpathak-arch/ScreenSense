import java.util.Properties

plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
}

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val cloudProvider = localProps.getProperty("CLOUD_LLM_PROVIDER", "gemini")
val cloudEndpoint = localProps.getProperty("CLOUD_LLM_ENDPOINT", "")
val cloudApiKey = localProps.getProperty("CLOUD_LLM_API_KEY", "")

android {
    namespace = "com.screensense.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.screensense.app"
        minSdk = 29
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0-phase1"

        buildConfigField("String", "CLOUD_LLM_PROVIDER", "\"$cloudProvider\"")
        buildConfigField("String", "CLOUD_LLM_ENDPOINT", "\"$cloudEndpoint\"")
        buildConfigField("String", "CLOUD_LLM_API_KEY", "\"$cloudApiKey\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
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
    implementation(project(":core:gatekeeper"))
    implementation(project(":core:capture"))
    implementation(project(":core:inference"))
    implementation(project(":core:data"))
    implementation(project(":core:platform"))
    implementation(project(":feature:ui"))

    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.savedstate:savedstate-ktx:1.2.1")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    implementation("com.tom-roush:pdfbox-android:2.0.27.0")
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.16.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")
    testImplementation("junit:junit:4.13.2")
}

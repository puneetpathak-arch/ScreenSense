pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

rootProject.name = "ScreenSense"

// Pure-JVM modules:
include(":core:domain")
include(":core:gatekeeper")
include(":core:platform")
include(":core:inference")

// Android modules (Phase 1):
include(":core:capture")
include(":core:data")
include(":feature:ui")
include(":app")

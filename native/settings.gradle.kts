// This project can be opened on its own with only the Android SDK and JDK.
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    resolutionStrategy {
        eachPlugin {
            when (requested.id.id) {
                "com.android.application", "com.android.library" -> useModule("com.android.tools.build:gradle:9.1.0")
                "org.jetbrains.kotlin.android" -> useModule("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.0")
            }
        }
    }
}
dependencyResolutionManagement {
    repositories {
        google()
        exclusiveContent {
            forRepository { maven { url = uri("https://jitpack.io") } }
            filter {
                includeModule("com.github.MuntashirAkon", "libadb-android")
                includeModule("com.github.MuntashirAkon.spake2-java", "spake2-android")
            }
        }
        mavenCentral()
    }
}
rootProject.name = "dsh-pocket-native"
include(":core-qr", ":core-noise")
include(":feature-ssh", ":feature-computer", ":feature-relay", ":feature-phone")

include(":core-protocol", ":core-platform", ":core-design", ":feature-chat", ":feature-hive", ":feature-settings", ":feature-terminal", ":feature-agent", ":feature-shell", ":smoke")

// The app needs the ABI-specific guest bundle. Protocol and UI tests have no such dependency.
if (providers.gradleProperty("pocketApplication").orNull == "true") include(":pocket")

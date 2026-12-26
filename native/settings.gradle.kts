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
        mavenCentral()
    }
}
rootProject.name = "dsh-pocket-native"

include(":core-protocol", ":core-platform", ":core-design", ":feature-chat", ":feature-hive", ":feature-settings", ":feature-terminal", ":feature-agent", ":feature-shell", ":smoke")

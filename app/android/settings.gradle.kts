pluginManagement {
    val flutterSdkPath =
        run {
            val properties = java.util.Properties()
            file("local.properties").inputStream().use { properties.load(it) }
            val flutterSdkPath = properties.getProperty("flutter.sdk")
            require(flutterSdkPath != null) { "flutter.sdk not set in local.properties" }
            flutterSdkPath
        }

    includeBuild("$flutterSdkPath/packages/flutter_tools/gradle")

    repositories {
        // Keep local mirror defaults; cloud CI can use the official upstreams.
        if (System.getenv("DSH_MAVEN_MIRRORS") != "0") {
            maven { url = uri("https://maven.aliyun.com/repository/google") }
            maven { url = uri("https://maven.aliyun.com/repository/central") }
            maven { url = uri("https://maven.aliyun.com/repository/gradle-plugin") }
        }
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("dev.flutter.flutter-plugin-loader") version "1.0.0"
    id("com.android.application") version "9.1.0" apply false
    id("org.jetbrains.kotlin.android") version "2.4.0" apply false
}

include(":app")

include(":native")
project(":native").projectDir = file("../../native")

dependencyResolutionManagement {
    versionCatalogs {
        create("libs") { from(files("../../native/gradle/libs.versions.toml")) }
    }
}
for (module in listOf("core-protocol", "core-platform", "core-design", "core-qr", "core-noise",
    "feature-chat", "feature-hive", "feature-settings", "feature-terminal", "feature-agent", "feature-shell",
    "feature-ssh", "feature-computer", "feature-relay", "feature-phone")) {
    include(":$module")
    project(":$module").projectDir = file("../../native/$module")
}

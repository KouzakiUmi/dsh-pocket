plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    alias(libs.plugins.compose)
    alias(libs.plugins.serialization)
}

android {
    namespace = "io.github.kouzakiumi.dsh_pocket.shell"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isIncludeAndroidResources = true
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    implementation(project(":core-design"))
    implementation(project(":core-platform"))
    implementation(project(":core-protocol"))
    implementation(project(":feature-chat"))
    implementation(project(":feature-hive"))
    implementation(project(":feature-settings"))
    implementation(project(":feature-terminal"))
    implementation(project(":feature-agent"))
    api(libs.activity)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.navigation)
    implementation(libs.serialization)
    implementation(libs.coroutines)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.mockwebserver)
    testImplementation("org.robolectric:robolectric:4.15.1")
}

// Robolectric resolves the instrumented platform outside Gradle's repository list.
if (System.getenv("GITHUB_ACTIONS") == "true") {
    tasks.withType<Test>().configureEach {
        systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
    }
}

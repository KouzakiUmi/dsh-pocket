plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    alias(libs.plugins.compose)
}

android {
    namespace = "io.github.kouzakiumi.dsh_pocket.relay"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    api(project(":core-design"))
    api(project(":core-platform"))
    api(project(":core-protocol"))
    implementation(libs.activity)
    implementation(project(":core-noise"))
    implementation(project(":core-qr"))
    implementation(libs.okhttp)
    implementation("org.bouncycastle:bcprov-jdk15to18:1.81")
    implementation("io.github.webrtc-sdk:android:150.7871.04")
    testImplementation(libs.mockwebserver)
    implementation(libs.lifecycle.runtime)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.bundles.compose.test)
    debugImplementation(libs.compose.testManifest)
}

// Consume the same checked-in protocol fixtures as Dart. Keep all test keys out of the APK.
tasks.withType<Test>().configureEach {
    val fixtures = file("../../packages/dsh_remote/test/fixtures")
    inputs.dir(fixtures)
    systemProperty("relay.fixtures", fixtures.absolutePath)
}

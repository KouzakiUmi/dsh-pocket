plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    alias(libs.plugins.compose)
}

android {
    namespace = "io.github.kouzakiumi.dsh_pocket.computer"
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
    implementation(project(":core-noise"))
    implementation(project(":core-qr"))
    implementation(libs.okhttp)
    implementation(libs.activity)
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.json)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.bundles.compose.test)
    debugImplementation(libs.compose.testManifest)
}

tasks.withType<Test>().configureEach {
    val desktop = file("../../runtime/tests/fixtures/gateway/v1.json")
    inputs.file(desktop)
    systemProperty("noise.desktop", desktop.absolutePath)
}

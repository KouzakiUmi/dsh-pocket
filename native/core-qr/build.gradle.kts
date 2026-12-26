plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    alias(libs.plugins.compose)
}

android {
    namespace = "io.github.kouzakiumi.dsh_pocket.qr"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    implementation(project(":core-design"))
    implementation(project(":core-platform"))
    implementation(libs.activity)
    implementation(libs.lifecycle.runtime)
    // AndroidX CameraX (Apache-2.0). Use the same bundled model as the release
    // scanner, covered by the ML Kit terms in THIRD_PARTY_NOTICES.md.
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    testImplementation(libs.junit)
}

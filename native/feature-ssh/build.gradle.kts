plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    alias(libs.plugins.compose)
}

android {
    namespace = "io.github.kouzakiumi.dsh_pocket.ssh"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

// Use the JDK's server-side algorithms without installing a global BC provider for the fixture.
tasks.withType<Test>().configureEach {
    systemProperty("org.apache.sshd.security.registrars", "none")
}

dependencies {
    api(project(":core-platform"))
    implementation(project(":core-design"))
    implementation(project(":core-protocol"))
    implementation(libs.activity)
    implementation("com.github.mwiede:jsch:2.28.10")
    implementation("org.bouncycastle:bcprov-jdk15to18:1.81")
    testImplementation("org.apache.sshd:sshd-core:2.21.0") {
        exclude(group = "org.bouncycastle")
    }
    testImplementation(libs.mockwebserver)
    testImplementation(libs.junit)
    testImplementation(libs.json)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.bundles.compose.test)
    debugImplementation(libs.compose.testManifest)
}

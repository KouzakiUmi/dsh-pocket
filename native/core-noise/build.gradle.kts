plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.kouzakiumi.dsh_pocket.noise"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    implementation("org.bouncycastle:bcprov-jdk15to18:1.81")
    testImplementation(libs.junit)
    testImplementation(libs.json)
}

// Keep the original vectors shared with the Dart client and JavaScript host.
tasks.withType<Test>().configureEach {
    val remote = file("../../packages/dsh_remote/test/fixtures/noise-ik.json")
    val desktop = file("../../runtime/tests/fixtures/gateway/v1.json")
    inputs.files(remote, desktop)
    systemProperty("noise.remote", remote.absolutePath)
    systemProperty("noise.desktop", desktop.absolutePath)
}

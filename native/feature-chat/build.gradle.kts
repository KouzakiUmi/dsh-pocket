plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    alias(libs.plugins.compose)
}

// Reuse the original Pocket and agent graphics from the Flutter asset tree.
val pocketArt = tasks.register<Sync>("preparePocketArt") {
    from("../../app/assets") { include("pocket/activity_1.png", "pocket/umi.png", "agents/*.png") }
    into(layout.buildDirectory.dir("generated/chat-assets"))
}
tasks.named("preBuild") { dependsOn(pocketArt) }

android {
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/chat-assets").get().asFile)
    sourceSets.getByName("test").resources.srcDir("../../app/test/media/fixtures")
    namespace = "io.github.kouzakiumi.dsh_pocket.chat"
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
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    testImplementation(libs.junit)
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.json)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.junit)
    androidTestImplementation(kotlin("test-junit"))
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.bundles.compose.test)
    debugImplementation(libs.compose.testManifest)
}

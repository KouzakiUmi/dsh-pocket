plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    alias(libs.plugins.compose)
}

// The static Umi frame is already packaged by feature-chat. Keep the original relative
// paths for the remaining motion sheets and the seven official connector marks.
val progressArt = tasks.register<Sync>("prepareProgressArt") {
    from("../../app/assets") {
        include("pocket/activity.json", "pocket/activity_2.png", "pocket/activity_3.png", "pocket/activity_4.png")
        include("connectors/*.png")
    }
    into(layout.buildDirectory.dir("generated/progress-assets"))
}
tasks.named("preBuild") { dependsOn(progressArt) }

android {
    sourceSets.getByName("main").assets.srcDir(layout.buildDirectory.dir("generated/progress-assets").get().asFile)
    namespace = "io.github.kouzakiumi.dsh_pocket.settings"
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
    // The existing Android ticket issuer is the root library when native/ is built independently.
    implementation(project(if (rootProject.name == "dsh-pocket-native") ":" else ":native"))
    implementation(project(":feature-chat"))
    implementation(libs.activity)
    implementation(libs.okhttp)
    implementation("org.bouncycastle:bcprov-jdk15to18:1.81")
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.webkit:webkit:1.15.0") // Apache-2.0, same as app/android
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("org.yaml:snakeyaml:2.4")
    testImplementation(libs.junit)
    testImplementation(libs.json)
    testImplementation(libs.mockwebserver)
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.bundles.compose.test)
    debugImplementation(libs.compose.testManifest)
}

// Parse the exact serialized preset documents shared with the Dart client.
tasks.withType<Test>().configureEach {
    val fixtures = file("../../app/test/features/fixtures")
    inputs.files(fileTree(fixtures) { include("preset_*.yaml") })
    systemProperty("preset.fixtures", fixtures.absolutePath)
    val forum = file("../../app/test/forum/fixtures")
    inputs.dir(forum)
    systemProperty("forum.fixtures", forum.absolutePath)
}

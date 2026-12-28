plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    alias(libs.plugins.compose)
    alias(libs.plugins.serialization)
}

val systemLabels = layout.buildDirectory.dir("generated/shell-labels/res").get().asFile
val generateSystemLabels by tasks.registering(Exec::class) {
    val generator = file("../../tooling/pocket-l10n/pocket_l10n.py")
    val catalogs = file("../../app/lib/l10n")
    inputs.file(generator)
    inputs.files(fileTree(catalogs) { include("app_*.arb") })
    outputs.dir(systemLabels)
    commandLine("python3", "-I", generator, "android-labels", "--arb-dir", catalogs,
        "--out", systemLabels)
}

android {
    namespace = "io.github.kouzakiumi.dsh_pocket.shell"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    sourceSets.getByName("main").res.srcDir(systemLabels)
    sourceSets.getByName("main").assets.srcDir("../../app/assets/community")
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isIncludeAndroidResources = true
}

tasks.named("preBuild") { dependsOn(generateSystemLabels) }
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    implementation(project(":core-design"))
    implementation(project(":core-platform"))
    implementation(project(":core-protocol"))
    implementation(project(":feature-chat"))
    implementation(project(":feature-hive"))
    api(project(":feature-settings")) // StandaloneChatHost exposes LegacyDownloadHost.
    implementation(project(":feature-terminal"))
    implementation(project(":feature-agent"))
    implementation(project(":feature-ssh"))
    implementation(project(":feature-computer"))
    implementation(project(":feature-relay"))
    api(project(":feature-phone"))
    api(libs.activity)
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.navigation)
    implementation(libs.serialization)
    implementation(libs.coroutines)
    implementation(libs.coil.compose)
    implementation(libs.coil.gif)
    implementation(libs.okhttp)
    implementation("com.google.zxing:core:3.5.3")
    implementation("androidx.webkit:webkit:1.15.0")
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.bundles.compose.test)
    debugImplementation(libs.compose.testManifest)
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

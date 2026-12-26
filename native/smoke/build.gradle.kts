plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    alias(libs.plugins.compose)
}

val systemLabels = layout.buildDirectory.dir("generated/shell-labels/res")
val generateSystemLabels by tasks.registering(Exec::class) {
    val generator = file("../../tooling/pocket-l10n/pocket_l10n.py")
    val catalogs = file("../../app/lib/l10n")
    inputs.file(generator)
    inputs.files(fileTree(catalogs) { include("app_*.arb") })
    outputs.dir(systemLabels)
    commandLine("python3", "-I", generator, "android-labels", "--arb-dir", catalogs,
        "--out", systemLabels.get().asFile)
}

android {
    namespace = "io.github.kouzakiumi.dsh_pocket.smoke"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.kouzakiumi.dsh_pocket.smoke"
        minSdk = 26
        targetSdk = 28
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildFeatures { compose = true }
    sourceSets.getByName("main").res.srcDir(systemLabels)
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions.unitTests.isIncludeAndroidResources = true
}

tasks.named("preBuild") { dependsOn(generateSystemLabels) }
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    implementation(project(":feature-shell"))
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test)
    testImplementation(libs.junit)
    testImplementation("org.robolectric:robolectric:4.15.1")
    androidTestImplementation(platform(libs.compose.bom))
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.mockwebserver)
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.androidx.uiautomator)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.compose.test)
}

// Robolectric resolves the instrumented platform outside Gradle's repository list.
if (System.getenv("GITHUB_ACTIONS") == "true") {
    tasks.withType<Test>().configureEach {
        systemProperty("robolectric.dependency.repo.url", "https://maven-central.storage-download.googleapis.com/maven2")
    }
}

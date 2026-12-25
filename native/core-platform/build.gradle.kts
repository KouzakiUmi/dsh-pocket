plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

// Use one output per build root. Both standalone Android and Pocket build this module.
val generator = file("../../tooling/pocket-l10n/pocket_l10n.py")
val catalogs = file("../../app/lib/l10n")
val generatedSources = layout.buildDirectory.dir("generated/l10n/kotlin")
val generatedPackage = generatedSources.map { it.dir("io/github/kouzakiumi/dsh_pocket/core/platform/l10n") }
val generateL10n by tasks.registering(Exec::class) {
    inputs.file(generator)
    inputs.files(fileTree(catalogs) { include("app_*.arb") })
    outputs.dir(generatedSources)
    commandLine("python3", "-I", generator, "generate", "--arb-dir", catalogs, "--out", generatedPackage.get().asFile)
}
tasks.register<Exec>("checkL10n") {
    dependsOn(generateL10n)
    commandLine("python3", "-I", generator, "check", "--arb-dir", catalogs, "--out", generatedPackage.get().asFile)
}

android {
    namespace = "io.github.kouzakiumi.dsh_pocket.core.platform"
    compileSdk = 36
    defaultConfig {
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 }
    sourceSets.getByName("main").kotlin.srcDir(generateL10n)
}
tasks.named("preBuild") { dependsOn(generateL10n) }

dependencies {
    api(libs.coroutines)
    testImplementation(libs.junit)
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.json)
    androidTestImplementation(libs.junit)
    androidTestImplementation(libs.androidx.runner)
    androidTestImplementation(libs.androidx.junit)
}

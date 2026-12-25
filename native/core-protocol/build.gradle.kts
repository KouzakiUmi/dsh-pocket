plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    alias(libs.plugins.serialization)
}

android {
    namespace = "io.github.kouzakiumi.dsh_pocket.core.protocol"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    implementation(libs.okhttp)
    implementation(libs.coroutines)
    api(libs.serialization)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.junit)
    testImplementation(libs.json)
}

// Only the optional offline codec replay needs access to internal follow state.
// Keep its Flutter jar out of production and out of the standalone UI build.
providers.gradleProperty("draftFlutterJar").orNull?.let { jar ->
    dependencies { testImplementation(files(jar)) }
    android.sourceSets.getByName("test").java.srcDir("../../tooling/protocol-replay")
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        if (name == "compileDebugUnitTestKotlin") {
            source(file("../../tooling/protocol-replay/SessionSyncReplay.kt"))
        }
    }
    tasks.register("protocolReplayClasspath") {
        val classes = tasks.named<Test>("testDebugUnitTest").get().classpath
        dependsOn(classes)
        val output = layout.buildDirectory.file("protocol-replay.classpath")
        doLast { output.get().asFile.writeText(classes.asPath) }
    }
}

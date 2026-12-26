import java.time.Duration

plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.kouzakiumi.dsh_pocket.nativecore"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

dependencies {
    testImplementation(project(":core-protocol"))
    testImplementation(libs.okhttp)
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}

// Keep historical Dart codec fixtures on the test classpath only.
providers.gradleProperty("draftFlutterJar").orNull?.let { jar ->
    require(file(jar).isFile) { "Flutter embedding not found at $jar" }
    android.sourceSets.getByName("test").java.srcDir("../tooling/draft-replay")
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        if (name == "compileDebugUnitTestKotlin") {
            source(file("core-protocol/src/test/kotlin/io/github/kouzakiumi/dsh_pocket/nativeclient/SessionPeer.kt"))
            source(fileTree("../tooling/draft-replay") { include("**/*.kt") })
        }
    }
    dependencies { testImplementation(files(jar)) }
    tasks.register("draftBridgeClasspath") {
        val classes = tasks.named<Test>("testDebugUnitTest").get().classpath
        val replay = project(":core-protocol").layout.buildDirectory.file("protocol-replay.classpath")
        dependsOn(classes, ":core-protocol:protocolReplayClasspath")
        inputs.file(replay)
        val output = layout.buildDirectory.file("draft-bridge.classpath")
        doLast { output.get().asFile.writeText(classes.asPath + File.pathSeparator + replay.get().asFile.readText()) }
    }
}

// Make a blocked suite identifiable before the shared verification job times out.
if (System.getenv("GITHUB_ACTIONS") == "true") {
    subprojects {
        tasks.withType<Test>().configureEach {
            timeout.set(Duration.ofMinutes(8))
            testLogging {
                events("started", "failed", "skipped")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
            }
        }
    }
}

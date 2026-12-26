plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// This application consumes the same service sources and guest bundle as app/android.
// The legacy nativeui module and the plugin adapters must stay off the app classpath.
val androidHost = file("../../app/android/app/src/main")
val sharedPackage = "io/github/kouzakiumi/dsh_pocket"
val sharedServices by tasks.registering(Sync::class) {
    from(androidHost.resolve("kotlin")) {
        for (folder in listOf("runtime", "phone", "files", "mlkit", "performance", "i18n", "notify")) {
            include("$sharedPackage/$folder/**/*.kt")
        }
        include("$sharedPackage/theme/ThemeAccent.kt", "$sharedPackage/links/LinkTrampolineActivity.kt")
        include("$sharedPackage/icons/LauncherIcons.kt")
        include("$sharedPackage/voice/*.kt", "$sharedPackage/speech/CallCapture.kt")
        include("$sharedPackage/islands/IslandPolicy.kt", "$sharedPackage/islands/IslandWebViews.kt")
        for (name in listOf("MicArbiter", "SpeechGate", "TurnGate", "TurnPause")) {
            include("$sharedPackage/nativemedia/$name.kt")
        }
        include("$sharedPackage/diagnostics/*.kt")
        exclude("**/*Plugin.kt", "**/PhoneTraceChannel.kt")
    }
    from("../src/main/kotlin") { include("$sharedPackage/runtime/**/*.kt") }
    into(layout.buildDirectory.dir("generated/shared-services/kotlin"))
}

val guestAssets = layout.buildDirectory.dir("generated/guest/assets").get().asFile
val prepareGuestAssets by tasks.registering(Sync::class) {
    from("../../app/assets") {
        include("engine/auth/**", "guardian/dsh-pocket-guardian.zip", "skills/**", "licenses/**", "web/dsh_web_open.js")
    }
    from(listOf("../../THIRD_PARTY_NOTICES.md", "../../packages/dsh_remote/LICENSE-ds-harness-remote")) {
        into("licenses")
    }
    from("../../runtime/agent-host") {
        include("bin/**", "lib/**", "package.json", "LICENSE")
        into("agent-host")
    }
    from("../../site/share") { include("viewer.html", "viewer.css", "viewer.js") }
    into(guestAssets)
}
val hostVersion = providers.fileContents(layout.projectDirectory.file("../../app/pubspec.yaml")).asText
    .map { text -> text.lineSequence().single { it.startsWith("version: ") }.substringAfter(": ").trim() }
    .get().split('+')
val runtimeOut = file("../../runtime/out")

android {
    namespace = "io.github.kouzakiumi.dsh_pocket"
    compileSdk = 36
    defaultConfig {
        // Unsigned integration builds must never replace an installed Pocket or share its stores.
        applicationId = "io.github.kouzakiumi.dsh_pocket.nativecheck"
        minSdk = 26
        targetSdk = 28
        versionName = hostVersion.first()
        versionCode = hostVersion.last().toInt()
        buildConfigField("boolean", "ROOT_RELEASE", "false")
        buildConfigField("String", "ENGINE_AUTH_ASSETS", "\"engine/auth\"")
    }
    buildFeatures { buildConfig = true }
    flavorDimensions += "abi"
    productFlavors {
        create("arm64") {
            dimension = "abi"
            ndk { abiFilters += "arm64-v8a" }
        }
        create("x64") {
            dimension = "abi"
            ndk { abiFilters += "x86_64" }
        }
    }
    sourceSets {
        getByName("main") {
            res.srcDir(androidHost.resolve("res"))
            assets.srcDir(androidHost.resolve("assets"))
            assets.srcDir(guestAssets)
            jniLibs.srcDir("../../runtime/out-tawcroot/jniLibs")
        }
        for ((flavor, abi) in mapOf("arm64" to "arm64-v8a", "x64" to "x86_64")) {
            getByName(flavor) {
                assets.srcDir(runtimeOut.resolve("$abi/assets"))
                jniLibs.srcDir(runtimeOut.resolve("$abi/jniLibs"))
            }
        }
    }
    packaging {
        jniLibs {
            useLegacyPackaging = true
            pickFirsts += "**/libonnxruntime.so"
            keepDebugSymbols += listOf("**/libproot.so", "**/libproot-loader.so", "**/libtalloc.so",
                "**/libandroid-shmem.so", "**/libtawcroot.so")
        }
        resources.excludes += listOf("DebugProbesKt.bin", "META-INF/*.version", "kotlin-tooling-metadata.json",
            "org/bouncycastle/pqc/crypto/picnic/lowmcL*.bin.properties")
    }
    androidResources { noCompress += listOf("gz", "xz", "zst", "tar") }
    lint { disable += "ExpiredTargetSdkVersion" }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 }
    sourceSets.getByName("main").kotlin.srcDirs("src/host/kotlin", sharedServices)
}
tasks.named("preBuild") { dependsOn(prepareGuestAssets, sharedServices) }

// Static shortcuts must target the actual installed package, including isolated build suffixes.
abstract class VariantResources : DefaultTask() {
    @get:InputFile abstract val sourceShortcuts: RegularFileProperty
    @get:Input abstract val packageId: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun write() {
        val original = "android:targetPackage=\"io.github.kouzakiumi.dsh_pocket\""
        val shortcuts = sourceShortcuts.get().asFile.readText()
        check(original in shortcuts)
        val xml = outputDir.get().asFile.resolve("xml")
        xml.mkdirs()
        xml.resolve("pocket_shortcuts.xml").writeText(
            shortcuts.replace(original, "android:targetPackage=\"${packageId.get()}\"")
        )
    }
}

androidComponents.onVariants { variant ->
    val resources = tasks.register<VariantResources>("${variant.name}PocketResources") {
        sourceShortcuts.set(androidHost.resolve("res/xml/shortcuts.xml"))
        packageId.set(variant.applicationId)
        outputDir.set(layout.buildDirectory.dir("generated/${variant.name}/pocket-res"))
    }
    variant.sources.res?.addGeneratedSourceDirectory(resources, VariantResources::outputDir)
}

configurations.configureEach {
    resolutionStrategy.force("org.bouncycastle:bcutil-jdk15to18:1.81", "org.bouncycastle:bcprov-jdk15to18:1.81")
}

dependencies {
    implementation(project(":feature-shell"))
    implementation(project(":feature-settings"))
    implementation(project(":core-platform"))
    implementation(project(":core-protocol"))
    implementation(project(":core-qr"))
    implementation("androidx.webkit:webkit:1.15.0")
    implementation("org.tukaani:xz:1.10")
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.27.0")
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1")
    implementation("org.conscrypt:conscrypt-android:2.8.0")
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
    testImplementation(libs.junit)
}

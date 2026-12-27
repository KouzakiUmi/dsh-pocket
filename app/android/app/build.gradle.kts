import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Properties
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val nativeCheck = providers.gradleProperty("nativeCheck").orNull == "true"

// Official Apache-2.0 Kotlin binding for the optional bilingual call captions. The Maven
// ORT dependency below is shared with SpeechGates. Do not package the AAR's second runtime,
// unused C / C++ wrappers or 32-bit ABIs. Models are user downloads, never build inputs.
repositories {
    exclusiveContent {
        forRepository {
            ivy {
                name = "SherpaSpeechRelease"
                url = uri("https://github.com/k2-fsa/sherpa-onnx/releases/download")
                patternLayout { artifact("v[revision]/[artifact]-[revision].[ext]") }
                metadataSources { artifact() }
            }
        }
        filter { includeModule("com.k2fsa.speech", "sherpa-onnx") }
    }
}
val speechArchive = configurations.create("speechArchive") {
    isCanBeConsumed = false
    isTransitive = false
}

abstract class PrepareSpeechBindings : DefaultTask() {
    @get:InputFile abstract val archive: RegularFileProperty
    @get:OutputFile abstract val classes: RegularFileProperty
    @get:OutputDirectory abstract val nativeLibs: DirectoryProperty

    @TaskAction
    fun unpack() {
        val file = archive.get().asFile
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(chunk)
                if (read < 0) break
                digest.update(chunk, 0, read)
            }
        }
        val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
        check(sha256 == "03f9c4df965f21c71269365a7951a7f23b5696fddd093fa318c80d65550ab780") {
            "Unexpected sherpa-onnx 1.13.4 Android release digest"
        }
        ZipFile(file).use { zip ->
            fun extract(name: String, destination: File) {
                val entry = checkNotNull(zip.getEntry(name))
                destination.parentFile.mkdirs()
                zip.getInputStream(entry).use { source ->
                    destination.outputStream().use { output -> source.copyTo(output) }
                }
            }
            extract("classes.jar", classes.get().asFile)
            for (abi in listOf("arm64-v8a", "x86_64")) {
                val name = "$abi/libsherpa-onnx-jni.so"
                extract("jni/$name", nativeLibs.get().asFile.resolve(name))
            }
        }
    }
}
val speechJni = layout.buildDirectory.dir("generated/speech/jniLibs").get().asFile
val prepareSpeech = tasks.register<PrepareSpeechBindings>("prepareSpeechBindings") {
    archive.set(layout.file(speechArchive.elements.map { it.single().asFile }))
    classes.set(layout.buildDirectory.file("generated/speech/sherpa-onnx-1.13.4.jar"))
    nativeLibs.set(speechJni)
}
val rootRelease = providers.environmentVariable("DSH_ROOT_RELEASE").orNull == "1"
val rootKeyProperties = if (rootRelease) providers.environmentVariable("DSH_ROOT_KEY_PROPERTIES").orNull else null
val keyPropsFile = rootProject.file(rootKeyProperties ?: "key.properties")
val keyProps = Properties().apply {
    keyPropsFile.takeIf { !nativeCheck && it.isFile }?.inputStream()?.use { load(it) }
}
// Android key.properties paths are relative to its project's app module.
val releaseStore = keyProps.getProperty("storeFile")?.let { keyPropsFile.parentFile.resolve("app").resolve(it) }

// Debug builds use the release key only when it is all there; they are never the build
// that should stop over a half-filled key.properties.
// A password may be nothing but spaces; a path or an alias may not.
val hasWholeReleaseKey = listOf("storeFile", "keyAlias").all { !keyProps.getProperty(it).isNullOrBlank() } &&
    listOf("storePassword", "keyPassword").all { !keyProps.getProperty(it).isNullOrEmpty() } &&
    releaseStore?.isFile == true

// Side-by-side builds:
// - `--side` (DSH_SIDE_BUILD=1): local dev/test build (.test, "DSH Pocket 测试").
// - `--run`  (DSH_RUN_BUILD=1): public preview track (.run, "DSH Run", own icon tint & update feed).
// Both install next to the released app with the same signing key.
val sideBuild = providers.environmentVariable("DSH_SIDE_BUILD").orNull == "1"
val runBuild = providers.environmentVariable("DSH_RUN_BUILD").orNull == "1"
check(!(sideBuild && runBuild)) { "DSH_SIDE_BUILD and DSH_RUN_BUILD cannot both be 1" }
check(!(rootRelease && (sideBuild || runBuild))) { "DSH_ROOT_RELEASE cannot be combined with side/run builds" }
check(!nativeCheck || !(sideBuild || runBuild || rootRelease)) { "Verification builds must stay isolated and unsigned" }
val variantSuffix = when {
    nativeCheck -> ".nativecheck"
    runBuild -> ".run"
    sideBuild -> ".test"
    else -> ""
}
// Static shortcuts name their target package literally; side/run
// resources get a copy naming their own, and run builds also get a distinct
// warm amber adaptive-icon background (registered further down).
abstract class VariantResources : DefaultTask() {
    @get:InputFile abstract val sourceShortcuts: RegularFileProperty
    @get:Input abstract val packageId: Property<String>
    @get:Input abstract val generateRunIconBackground: Property<Boolean>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun write() {
        val main = "android:targetPackage=\"io.github.kouzakiumi.dsh_pocket\""
        val text = sourceShortcuts.get().asFile.readText()
        check(main in text) { "shortcuts.xml no longer names the package as $main" }
        val root = outputDir.get().asFile
        val xmlDir = root.resolve("xml")
        xmlDir.mkdirs()
        xmlDir.resolve("pocket_shortcuts.xml").writeText(
            text.replace(main, "android:targetPackage=\"${packageId.get()}\""))
        if (generateRunIconBackground.get()) {
            val drawableDir = root.resolve("drawable")
            drawableDir.mkdirs()
            drawableDir.resolve("ic_launcher_background.xml").writeText(
                """
                <?xml version="1.0" encoding="utf-8"?>
                <!-- DSH Run adaptive launcher background: warm amber-coral gradient to distinguish from DSH Go's blue. -->
                <vector xmlns:android="http://schemas.android.com/apk/res/android"
                    xmlns:aapt="http://schemas.android.com/aapt"
                    android:width="108dp"
                    android:height="108dp"
                    android:viewportWidth="108"
                    android:viewportHeight="108">
                    <path android:pathData="M0,0h108v108h-108z">
                        <aapt:attr name="android:fillColor">
                            <gradient
                                android:type="linear"
                                android:startX="7.57"
                                android:startY="-5.87"
                                android:endX="100.43"
                                android:endY="113.87">
                                <item android:offset="0" android:color="#FFF5A26B" />
                                <item android:offset="1" android:color="#FFD94E28" />
                            </gradient>
                        </aapt:attr>
                    </path>
                </vector>
                """.trimIndent() + "\n"
            )
        }
    }
}

// Per-ABI runtime bundles produced by runtime/build-runtime.sh.
val runtimeOut = rootProject.file("../../runtime/out")
// libtawcroot.so for the opt-in tawcroot launch method (runtime/tawcroot/build.py; missing = unavailable).
val tawcrootOut = rootProject.file("../../runtime/out-tawcroot")

val guestAssets = layout.buildDirectory.dir("generated/guest/assets").get().asFile
val prepareGuestAssets by tasks.registering(Sync::class) {
    from("../../assets") {
        include("sounds/*.wav", "engine/auth/**", "guardian/dsh-pocket-guardian.zip", "skills/**", "licenses/**", "islands/**")
        include("web/dsh_web_open.js", "web/dsh_web_state.js", "web/dsh_web_back.js", "web/dsh_web_sidebar.js",
            "web/dsh_web_phone.js", "web/dsh_web_phone.css")
    }
    from(listOf("../../../THIRD_PARTY_NOTICES.md", "../../../packages/dsh_remote/LICENSE-ds-harness-remote")) {
        into("licenses")
    }
    from("../../../runtime/agent-host") {
        include("bin/**", "lib/**", "package.json", "LICENSE")
        into("agent-host")
    }
    from("../../../site/share") { include("viewer.html", "viewer.css", "viewer.js") }
    into(guestAssets)
}
val hostVersion = providers.fileContents(layout.projectDirectory.file("../../pubspec.yaml")).asText
    .map { text -> text.lineSequence().single { it.startsWith("version: ") }.substringAfter(": ").trim() }
    .get().split('+')

// UTC+8 build minute keeps locally built updates monotonically above the pubspec placeholder.
fun buildMinuteVersionCode(): Int {
    val t = OffsetDateTime.now(ZoneOffset.ofHours(8))
    return (t.year - 2026) * 100_000_000 + t.monthValue * 1_000_000 + t.dayOfMonth * 10_000 + t.hour * 100 + t.minute
}

android {
    namespace = "io.github.kouzakiumi.dsh_pocket"
    compileSdk = 36
    // The device tests under src/androidTest are AndroidTestCase tests; these platform libraries
    // carry that API (no longer in android.jar). Device-test classpath only.
    useLibrary("android.test.base")
    useLibrary("android.test.runner")
    ndkVersion = "28.2.13676358"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }

    defaultConfig {
        applicationId = "io.github.kouzakiumi.dsh_pocket"
        if (variantSuffix.isNotEmpty()) applicationIdSuffix = variantSuffix
        manifestPlaceholders["appLabel"] = when {
            nativeCheck -> "DSH Pocket Native"
            runBuild -> "DSH Run"
            sideBuild -> "DSH Pocket 测试"
            else -> "DSH Pocket"
        }
        // java.nio.file (symlinks while unpacking the rootfs) needs API 26.
        minSdk = 26
        // Target 28 like Termux, so the API 29+ exec restriction on app-private
        // files does not apply to binaries inside the rootfs.
        targetSdk = 28
        versionCode = providers.gradleProperty("pocketVersionCode").orNull?.toInt()
            ?: if (nativeCheck) hostVersion.last().toInt() else buildMinuteVersionCode()
        versionName = providers.gradleProperty("pocketVersionName").orNull ?: hostVersion.first()
        buildConfigField("String", "DIAGNOSTIC_APP_VERSION", "\"${hostVersion.joinToString("+")}\"")
        buildConfigField("boolean", "ROOT_RELEASE", (rootRelease || nativeCheck).toString())
        buildConfigField("String", "ENGINE_AUTH_ASSETS", "\"engine/auth\"")
    }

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
            // Ignore old generated Java registrants left by a previous SDK checkout.
            java.setSrcDirs(listOf("src/main/kotlin"))
            assets.srcDir(guestAssets)
            jniLibs.srcDir(speechJni)
            jniLibs.srcDir(File(tawcrootOut, "jniLibs"))
        }
        // Share runtime channel fixtures with Flutter without bundling them in the APK.
        getByName("test").resources.srcDir("../../test/fixtures")
        getByName("arm64") {
            assets.srcDir(File(runtimeOut, "arm64-v8a/assets"))
            jniLibs.srcDir(File(runtimeOut, "arm64-v8a/jniLibs"))
        }
        getByName("x64") {
            assets.srcDir(File(runtimeOut, "x86_64/assets"))
            jniLibs.srcDir(File(runtimeOut, "x86_64/jniLibs"))
        }
    }

    packaging {
        // proot and friends ship as lib*.so; they must be extracted to
        // nativeLibraryDir so they can be executed.
        jniLibs {
            useLegacyPackaging = true
            // Keep the Termux binaries byte-identical to runtime/out (their hashes are in the manifest).
            keepDebugSymbols += listOf("**/libproot.so", "**/libproot-loader.so", "**/libtalloc.so", "**/libandroid-shmem.so", "**/libtawcroot.so")
        }
        // BouncyCastle's Picnic signature tables (1.2 MB compressed): nothing here registers the PQC provider.
        resources.excludes += listOf(
            "org/bouncycastle/pqc/crypto/picnic/lowmcL1.bin.properties",
            "org/bouncycastle/pqc/crypto/picnic/lowmcL3.bin.properties",
            "org/bouncycastle/pqc/crypto/picnic/lowmcL5.bin.properties",
            "DebugProbesKt.bin",
            "META-INF/*.version",
            "kotlin-tooling-metadata.json",
        )
    }

    lint {
        // targetSdk 28 is deliberate (see docs/architecture.md); not a Play build.
        disable += "ExpiredTargetSdkVersion"
    }

    androidResources {
        noCompress += listOf("gz", "xz", "zst", "tar")
    }

    signingConfigs {
        if (!keyProps.isEmpty) {
            create("release") {
                storeFile = releaseStore
                storePassword = keyProps.getProperty("storePassword")
                keyAlias = keyProps.getProperty("keyAlias")
                keyPassword = keyProps.getProperty("keyPassword")
                // All three schemes: AGP drops v1 for minSdk 24+, but some installers and
                // security scanners on Chinese ROMs still read the JAR signature.
                enableV1Signing = true
                enableV2Signing = true
                enableV3Signing = true
            }
        }
    }

    buildTypes {
        debug {
            // Personal root tests are a separate install and data UID, never an update of the daily App.
            applicationIdSuffix = ".rootdev"
            signingConfig = signingConfigs.getByName("debug")
        }
        release {
            if (rootRelease && !hasWholeReleaseKey) {
                throw GradleException("Root release requires a complete release key.properties; debug fallback is forbidden")
            }
            if (!nativeCheck) {
                signingConfig = signingConfigs.getByName(if (rootRelease || hasWholeReleaseKey) "release" else "debug")
            }
            proguardFiles("proguard-rules.pro")
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17
    }
}

tasks.named("preBuild") { dependsOn(prepareGuestAssets, prepareSpeech) }

// bcpkix asks for [1.81,1.82) of these, which takes a version listing from Maven Central on
// every fresh build and fails the build when that one request does.
configurations.configureEach {
    resolutionStrategy.force("org.bouncycastle:bcutil-jdk15to18:1.81", "org.bouncycastle:bcprov-jdk15to18:1.81")
}

// Local JVM tests need the desktop JNI library, not Android's classes.jar.
configurations.matching { it.name.endsWith("UnitTestRuntimeClasspath") }.configureEach {
    exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
}

dependencies {
    implementation(project(":native"))
    implementation(project(":core-protocol"))
    implementation(project(":core-platform"))
    // The Compose shell has no launcher in Pocket until the chat migration.
    implementation(project(":core-qr"))
    implementation(project(":feature-shell"))
    implementation(project(":feature-settings"))
    add(speechArchive.name, "com.k2fsa.speech:sherpa-onnx:1.13.4@aar")
    implementation(files(prepareSpeech.flatMap { it.classes }).builtBy(prepareSpeech))
    // MIT. 1.27.0 exactly: sherpa-onnx 1.13.4 (pubspec.yaml) links ORT 1.27.0's symbols.
    // 1.23.2 crashed on Snapdragon 8 Elite with Android 16 (SME, onnxruntime#27884).
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.27.0")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.27.0")
    // Bundled Chinese OCR. SDK statistics disclosed separately; initialization is opt-in per use.
    implementation("com.google.mlkit:text-recognition-chinese:16.0.1")
    testImplementation("junit:junit:4.13.2")
    // Android stubs do not implement JSONObject in local JVM upgrade tests.
    testImplementation("org.json:json:20240303")

    // .tar.xz support for the rootfs bundle.
    implementation("org.tukaani:xz:1.10")

    // 不打扰模式 (phone/background): a shell-uid privileged display via Shizuku or self-ADB.
    implementation("dev.rikka.shizuku:api:13.1.5")       // MIT
    implementation("dev.rikka.shizuku:provider:13.1.5")  // MIT
    implementation("com.github.MuntashirAkon:libadb-android:3.1.1") // used under its Apache-2.0 option; pulls in spake2-android (LGPL-3.0)
    implementation("org.conscrypt:conscrypt-android:2.8.0")         // Apache-2.0: libadb TLS/pairing
    // MIT: self-signed adb client cert. The same jdk15to18 family libadb-android
    // pulls in (bcprov-jdk15to18:1.81); adding jdk18on next to it duplicates every class.
    implementation("org.bouncycastle:bcpkix-jdk15to18:1.81")
    implementation("androidx.webkit:webkit:1.15.0")
    // Apache-2.0: the app's video clips. One-item repeat buffers the
    // next round before the seam, so a video wallpaper loops without a pause; MediaPlayer's didn't.
    implementation("androidx.media3:media3-exoplayer:1.8.0")
}

androidComponents.onVariants { variant ->
    val resources = tasks.register<VariantResources>("${variant.name}PocketResources") {
        sourceShortcuts.set(file("src/main/res/xml/shortcuts.xml"))
        generateRunIconBackground.set(runBuild)
        packageId.set(variant.applicationId)
        outputDir.set(layout.buildDirectory.dir("generated/${variant.name}/pocket-res"))
    }
    variant.sources.res?.addGeneratedSourceDirectory(resources, VariantResources::outputDir)
}

// Test classes share no files or ports, and each fork is its own JVM. Half the cores:
// a fork per core starved the timing-sensitive concurrency tests on a 4-core runner.
tasks.withType<Test>().configureEach {
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceAtLeast(1)
}

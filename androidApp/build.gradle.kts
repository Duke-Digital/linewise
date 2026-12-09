import java.net.URI
import java.security.MessageDigest
import javax.inject.Inject

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}

kotlin {
    jvmToolchain(21)
}

// Every build says where it came from. The version code is VERSION_CODE_BASE plus the number of commits, so it only
// grows; the base keeps it above the codes of releases made before this repository's history began (0.9.0 was 313).
// A shallow clone counts too few commits, so the release workflow checks out the whole history.
// A build made exactly at a tag vX.Y.Z (or vX.Y.Z-beta.1 and the like) takes its version name from the tag; any other
// build takes the latest tag's, and debug builds add "-debug+<commit>", plus "-dirty" when built from uncommitted
// changes. With no tag at all the name is 0.0.0.
val VERSION_CODE_BASE = 1000
fun git(vararg args: String): String = providers.exec { commandLine("git", *args) }.standardOutput.asText.get().trim()
fun gitOrNull(vararg args: String): String? = providers.exec {
    commandLine("git", *args)
    isIgnoreExitValue = true
}.standardOutput.asText.get().trim().takeIf { it.isNotEmpty() }
val commit = git("rev-parse", "--short=7", "HEAD")
val dirty = if (git("status", "--porcelain", "--untracked-files=no").isNotEmpty()) "-dirty" else ""
val commitCount = git("rev-list", "--count", "HEAD").toInt()
val releaseTag = gitOrNull("describe", "--tags", "--exact-match", "--match", "v[0-9]*", "HEAD")
val latestTag = gitOrNull("describe", "--tags", "--abbrev=0", "--match", "v[0-9]*", "HEAD")
val appVersion = (releaseTag ?: latestTag)?.removePrefix("v") ?: "0.0.0"

// The release key never sits in the repository: the release workflow writes it from GitHub secrets and passes these
// variables. Without them a local release build is signed with the debug key, which is enough to try it on a phone
// but can never update a released install; LINEWISE_REQUIRE_RELEASE_KEY (set by the workflow) turns that into an error.
val releaseKeystore = providers.environmentVariable("LINEWISE_KEYSTORE").orNull
val requireReleaseKey = providers.environmentVariable("LINEWISE_REQUIRE_RELEASE_KEY").orNull == "true"
if (requireReleaseKey && releaseKeystore == null) throw GradleException("LINEWISE_REQUIRE_RELEASE_KEY is set but LINEWISE_KEYSTORE is not")

android {
    namespace = "tech.dukedigital.linewise"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt() }
    }

    defaultConfig {
        applicationId = "tech.dukedigital.linewise"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = VERSION_CODE_BASE + commitCount
        versionName = appVersion
        // Phones and tablets only. ML Kit's OCR library is about 11 MB per ABI; x86 serves only emulators.
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
    }

    signingConfigs {
        if (releaseKeystore != null) create("release") {
            storeFile = file(releaseKeystore)
            storePassword = providers.environmentVariable("LINEWISE_KEYSTORE_PASSWORD").get()
            keyAlias = providers.environmentVariable("LINEWISE_KEY_ALIAS").get()
            keyPassword = providers.environmentVariable("LINEWISE_KEY_PASSWORD").get()
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug+$commit$dirty"
            // en-XA (long accented text) and ar-XB (right to left) for checking layouts on a phone.
            isPseudoLocalesEnabled = true
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    buildFeatures { compose = true }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.runtime)
    implementation(libs.compose.ui)
    implementation(libs.sqldelight.android.driver)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.pdfbox.android)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.media3.session)
    implementation(libs.media3.common)
    implementation(libs.sherpa.onnx.android) { artifact { type = "aar" } }
}

// The speech-recognition model for voice detection, fetched from the sherpa-onnx
// release once, checked against its pinned SHA-256, and packed as APK assets under speech/<model>/. The harness
// reads the same folder. The app itself never downloads it.
abstract class FetchSpeechModel @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:Input abstract val url: Property<String>
    @get:Input abstract val sha256: Property<String>
    @get:Input abstract val modelName: Property<String>
    /** Files kept from the archive, renamed: archive name to packed name. */
    @get:Input abstract val keep: MapProperty<String, String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty
    @get:Internal abstract val downloadDir: DirectoryProperty

    @TaskAction
    fun fetch() {
        val archive = downloadDir.get().asFile.resolve(url.get().substringAfterLast('/'))
        archive.parentFile.mkdirs()
        if (!archive.exists() || sha256Of(archive) != sha256.get()) {
            logger.lifecycle("Downloading ${url.get()}")
            val partial = File(archive.path + ".part")
            URI(url.get()).toURL().openStream().use { input -> partial.outputStream().use { input.copyTo(it) } }
            val actual = sha256Of(partial)
            if (actual != sha256.get()) {
                partial.delete()
                throw GradleException("Speech model checksum mismatch: expected ${sha256.get()}, got $actual")
            }
            partial.renameTo(archive)
        }
        val unpacked = temporaryDir.resolve("unpacked").apply { deleteRecursively(); mkdirs() }
        val top = archive.name.removeSuffix(".tar.bz2")
        exec.exec { commandLine("tar", "-xjf", archive.path, "-C", unpacked.path, *keep.get().keys.map { "$top/$it" }.toTypedArray()) }
        val target = outputDir.get().asFile.resolve("speech/${modelName.get()}").apply { deleteRecursively(); mkdirs() }
        keep.get().forEach { (from, to) -> unpacked.resolve("$top/$from").copyTo(target.resolve(to)) }
        unpacked.deleteRecursively()
    }

    private fun sha256Of(file: File): String = MessageDigest.getInstance("SHA-256").let { md ->
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        md.digest().joinToString("") { "%02x".format(it) }
    }
}

val fetchSpeechModel = tasks.register<FetchSpeechModel>("fetchSpeechModel") {
    url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-en-2023-06-26-mobile.tar.bz2"
    sha256 = "4dad6f4849cad551042eb875505b3fdc0fac9f1c88d709165c48b921681e61dc"
    modelName = "en-zipformer-2023-06-26"
    keep = mapOf(
        "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx" to "encoder.onnx",
        "decoder-epoch-99-avg-1-chunk-16-left-128.onnx" to "decoder.onnx",
        "joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx" to "joiner.onnx",
        "tokens.txt" to "tokens.txt",
    )
    // Outside androidApp/build, so `clean` does not throw away a 305 MB download.
    downloadDir = rootProject.layout.projectDirectory.dir(".gradle/speech-model-downloads")
    outputDir = layout.buildDirectory.dir("generated/speechModel")
}

androidComponents {
    onVariants { variant -> variant.sources.assets?.addGeneratedSourceDirectory(fetchSpeechModel, FetchSpeechModel::outputDir) }
}

// A copy of the debug APK named for its build, such as linewise-1.0.0-59154fc.apk, for sending to test devices.
// Only the latest is kept.
val namedApk = "linewise-$appVersion-$commit$dirty.apk"
val namedDebugApk = tasks.register<Sync>("namedDebugApk") {
    from(layout.buildDirectory.file("outputs/apk/debug/androidApp-debug.apk"))
    into(layout.buildDirectory.dir("outputs/linewise"))
    // A plain string, not a closure: the configuration cache cannot store closures over the build script.
    rename("androidApp-debug\\.apk", namedApk)
}
tasks.matching { it.name == "assembleDebug" }.configureEach { finalizedBy(namedDebugApk) }

// No telemetry: ML Kit's usage logging goes through Google's data-transport library, whose
// components AndroidManifest.xml removes. Fail the build if a dependency update brings any of them back.
listOf("Debug", "Release").forEach { variant ->
    val merged = layout.buildDirectory.file(
        "intermediates/merged_manifest/${variant.lowercase()}/process${variant}MainManifest/AndroidManifest.xml",
    )
    val check = tasks.register("check${variant}NoTelemetry") {
        inputs.file(merged)
        doLast {
            val text = merged.get().asFile.readText()
            val found = Regex("""android:name="(com\.google\.android\.datatransport[^"]*)"""").findAll(text)
                .map { it.groupValues[1] }.toList()
            if (found.isNotEmpty()) {
                throw GradleException("Telemetry components in the merged manifest (remove them in AndroidManifest.xml): $found")
            }
        }
    }
    tasks.matching { it.name == "process${variant}MainManifest" }.configureEach { finalizedBy(check) }
}

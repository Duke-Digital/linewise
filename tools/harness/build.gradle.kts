// Import harness: runs the shared parser over a corpus of test scripts on the JVM. The corpus is mostly copyrighted,
// so it lives outside the repository in the folder LINEWISE_FIXTURES (or -Plinewise.fixtures) names, with its
// catalogue (fixtures.json), expected results (expected/) and the tests that check them (tests/).
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    application
}

kotlin { jvmToolchain(21) }

val fixtures: String? = providers.gradleProperty("linewise.fixtures").orNull
    ?: providers.environmentVariable("LINEWISE_FIXTURES").orNull

dependencies {
    implementation(project(":shared"))
    implementation(libs.pdfbox)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.sqldelight.sqlite.driver)
    implementation(libs.sherpa.onnx.jvm)
    runtimeOnly(libs.sherpa.onnx.native.linux.x64)
    testImplementation(libs.kotlin.test)
}

// The corpus's tests join this module's when the folder is set; without it there are none, as in CI.
fixtures?.let { dir -> kotlin.sourceSets.named("test") { kotlin.srcDir("$dir/tests") } }

application {
    mainClass.set("tech.dukedigital.linewise.harness.MainKt")
}

// A capped heap: a runaway loop in the importer fails fast instead of starving the machine (2026-11-25).
// The speech model packed into the APK (androidApp's fetchSpeechModel), for the transcribe command.
val speechModel = project(":androidApp").layout.buildDirectory.dir("generated/speechModel/speech/en-zipformer-2023-06-26")

tasks.named<JavaExec>("run") {
    maxHeapSize = "2g"
    dependsOn(":androidApp:fetchSpeechModel")
    systemProperty("linewise.speechModel", speechModel.get().asFile.path)
    workingDir = rootDir
    fixtures?.let { environment("LINEWISE_FIXTURES", it) }
}

tasks.test {
    maxHeapSize = "2g"
    useJUnitPlatform()
    fixtures?.let { environment("LINEWISE_FIXTURES", it) }
}

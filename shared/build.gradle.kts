plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.sqldelight)
}

kotlin {
    jvmToolchain(21)

    androidLibrary {
        namespace = "tech.dukedigital.linewise.shared"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt() }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        androidResources { enable = true }
    }

    // JVM target: fast unit tests, the import harness and a desktop preview window.
    jvm()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.ui)
            implementation(libs.compose.material3)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.ui.backhandler)
            implementation(libs.compose.ui.tooling.preview)
            implementation(libs.materialkolor)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.sqldelight.coroutines)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
        }
        androidMain.dependencies {
            implementation(libs.sqldelight.android.driver)
        }
        jvmTest.dependencies {
            // Renders screens headlessly to PNG so UI changes can be checked without a phone.
            implementation(libs.compose.desktop.linux.x64)
            implementation(libs.compose.ui.test)
        }
        jvmMain.dependencies {
            implementation(libs.sqldelight.sqlite.driver)
            implementation(libs.kotlinx.coroutines.swing)
        }
    }
}

compose.resources {
    publicResClass = false
    packageOfResClass = "tech.dukedigital.linewise.resources"
    generateResClass = always
}

sqldelight {
    databases {
        create("LinewiseDatabase") {
            packageName.set("tech.dukedigital.linewise.db")
            schemaOutputDirectory.set(file("src/commonMain/sqldelight/databases"))
            verifyMigrations.set(true)
        }
    }
}

// In-app help (2026-12-05): the website's docs and FAQ are the single source. They are copied into the app's
// resources before every build, so the Help screen works offline and never drifts from the site. Not committed.
val syncHelpDocs by tasks.registering(Sync::class) {
    from(rootProject.layout.projectDirectory.dir("site/src/content")) {
        include("docs/*.md", "faq.md")
    }
    into(layout.projectDirectory.dir("src/commonMain/composeResources/files/help"))
}
// Many Compose resource tasks read that folder, so every task here waits for the copy (it is quick and up to date).
tasks.configureEach { if (name != "syncHelpDocs" && !name.startsWith("clean")) dependsOn(syncHelpDocs) }

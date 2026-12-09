package tech.dukedigital.linewise.ui.help

import androidx.compose.material3.Surface
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import tech.dukedigital.linewise.data.SettingsRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings
import tech.dukedigital.linewise.ui.theme.LinewiseTheme
import java.io.File
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The first-run introduction (2026-12-05). */
@OptIn(ExperimentalTestApi::class)
class IntroScreenTest {
    @Test fun nextWalksThePagesAndTheLastEndsOnImport() = runDesktopComposeUiTest(412, 915) {
        var imported = 0
        var voices = 0
        setContent { IntroScreen(onDone = {}, onImport = { imported++ }, onGetVoices = { voices++ }) }
        onNodeWithContentDescription("Page 1 of 4").assertIsDisplayed()
        repeat(INTRO_PAGES - 1) { onNodeWithText("Next").performClick(); waitForIdle() }
        onNodeWithContentDescription("Page 4 of 4").assertIsDisplayed()
        onNodeWithText("Get natural voices").performClick()
        onNodeWithText("Import a script").performClick()
        assertEquals(1, imported)
        assertEquals(1, voices)
    }

    @Test fun skipLeavesAtOnce() = runDesktopComposeUiTest(412, 915) {
        var done = 0
        setContent { IntroScreen(onDone = { done++ }, onImport = {}, onGetVoices = null) }
        onNodeWithText("Skip").performClick()
        assertEquals(1, done)
    }

    @Test fun seenIsRemembered() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val settings = SettingsRepository(createDatabase(driver), Dispatchers.Unconfined)
        assertFalse(settings.introSeen())
        settings.setIntroSeen()
        assertTrue(settings.introSeen())
    }

    @Test fun introScreenshots() {
        val out = File("build/screenshots").apply { mkdirs() }
        val d = 2.625f
        for ((name, page) in listOf("intro-1" to 0, "intro-4" to 3)) {
            ImageComposeScene(width = (412 * d).toInt(), height = (915 * d).toInt(), density = Density(d)) {
                LinewiseTheme(ThemeSettings(ThemeMode.LIGHT)) { Surface { IntroScreen(onDone = {}, onImport = {}, onGetVoices = {}, startPage = page) } }
            }.use { scene ->
                scene.render(0)
                File(out, "$name.png").writeBytes(scene.render(1_000_000_000L).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }
    }
}

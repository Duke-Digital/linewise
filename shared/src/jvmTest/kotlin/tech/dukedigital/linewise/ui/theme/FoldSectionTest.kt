package tech.dukedigital.linewise.ui.theme

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runDesktopComposeUiTest
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.data.SettingsRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals

/** Folding settings sections (2026-12-05): folded until opened, remembered, and told to screen readers. */
@OptIn(ExperimentalTestApi::class)
class FoldSectionTest {
    @Test fun aSavedFoldStartsFoldedOpensOnTapAndSaysSo() = runDesktopComposeUiTest(600, 800) {
        var open by mutableStateOf(emptySet<String>())
        setContent {
            val folds = remember(open) { SectionFolds(open) { k, v -> open = if (v) open + k else open - k } }
            CompositionLocalProvider(LocalSectionFolds provides folds) {
                FoldSection("test.section", "Speed and timing") { Text("Partners’ speed") }
            }
        }
        val heading = onNodeWithText("Speed and timing")
        heading.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
        heading.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading))
        assertEquals(0, onAllNodes(SemanticsMatcher.expectValue(SemanticsProperties.Text, listOf(androidx.compose.ui.text.AnnotatedString("Partners’ speed")))).fetchSemanticsNodes().size)

        heading.performClick()
        waitForIdle()
        assertEquals(setOf("test.section"), open)
        onNodeWithText("Partners’ speed").assertIsDisplayed()
        onNodeWithText("Speed and timing").assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
    }

    @Test fun withoutSavedFoldsEverySectionStartsOpen() = runDesktopComposeUiTest(600, 800) {
        setContent { FoldSection("test.section", "Mode") { Text("Run lines") } }
        onNodeWithText("Run lines").assertIsDisplayed()
    }

    @Test fun openSectionsAreSaved() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val settings = SettingsRepository(createDatabase(driver), Dispatchers.Unconfined)
        assertEquals(emptySet(), settings.openSections.first())
        settings.setSectionOpen("rehearsal.mode", true)
        settings.setSectionOpen("settings.reading", true)
        settings.setSectionOpen("rehearsal.mode", false)
        assertEquals(setOf("settings.reading"), settings.openSections.first())
    }
}

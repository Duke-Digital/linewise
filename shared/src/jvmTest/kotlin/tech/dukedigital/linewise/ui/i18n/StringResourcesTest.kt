package tech.dukedigital.linewise.ui.i18n

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Keeps the strings ready for translation. */
class StringResourcesTest {
    private val resources = File("src/commonMain/composeResources")
    private val strings = File(resources, "values/strings.xml").readText()

    /** A count followed by a word that changes with it needs <plurals>, or "1 lines" and worse in other languages. */
    @Test fun countsArePlurals() {
        val counted = Regex("""<string name="([a-z_0-9]+)">[^<]*%\d${"$"}d[^<]{0,25}\b(lines|characters|pages|notes|changes|times|days|words|scripts|sections|groups|items|highlights|scenes|songs|files|voices|parts)\b""")
        // Fixed numbers or a noun that does not follow the count.
        val allowed = setOf("practice_days_week", "practice_days_today")
        val found = counted.findAll(strings).map { it.groupValues[1] }.filter { it !in allowed }.toList()
        assertEquals(emptyList(), found, "Use <plurals> for these")
    }

    /** Every plural has at least the forms English needs. */
    @Test fun pluralsHaveOneAndOther() {
        Regex("""<plurals name="([^"]+)">(.*?)</plurals>""", RegexOption.DOT_MATCHES_ALL).findAll(strings).forEach { m ->
            val body = m.groupValues[2]
            assertTrue("quantity=\"one\"" in body && "quantity=\"other\"" in body, "${m.groupValues[1]} needs one and other")
        }
    }

    /** Android's per-app language list names exactly the languages there are translations for, plus English. */
    @Test fun localesConfigMatchesTranslations() {
        val translated = resources.listFiles().orEmpty().map { it.name }.filter { it.startsWith("values-") && File(resources, "$it/strings.xml").exists() }
            .map { it.removePrefix("values-").replace("-r", "-").replace("b+", "").replace('+', '-') }.toSet()
        val config = File("../androidApp/src/main/res/xml/locales_config.xml").readText()
        val listed = Regex("""<locale android:name="([^"]+)"""").findAll(config).map { it.groupValues[1] }.toSet()
        assertEquals(translated + "en", listed)
    }
}

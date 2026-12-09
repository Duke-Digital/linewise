package tech.dukedigital.linewise.voices

import kotlin.test.Test
import kotlin.test.assertEquals

class SpeechTextTest {
    private fun p(s: String) = SpeechText.prepare(s)

    @Test fun numbers() {
        assertEquals("In fourteen ninety two I wasn't in Spain!", p("In 1492 I wasn’t in Spain!"))
        assertEquals("ten years! three of them.", p("10 years! 3 of them."))
        assertEquals("one thousand two hundred people.", p("1,200 people."))
        assertEquals("It's the twenty first time, the third, the twelfth.", p("It's the 21st time, the 3rd, the 12th."))
        assertEquals("five dollars and twenty percent.", p("$5 and 20%."))
        assertEquals("At eight thirty, or eight oh five, or nine o'clock.", p("At 8:30, or 8:05, or 9:00."))
    }

    @Test fun titlesAndSymbols() {
        assertEquals("Mister Hyde and Doctor Jekyll meet Saint John.", p("Mr. Hyde & Dr. Jekyll meet St. John."))
        assertEquals("Wait, I thought, never mind.", p("Wait — I thought -- never mind."))
    }

    @Test fun scanNoiseAndShouting() {
        assertEquals("NO! Absolutely not. I'm here.", p("NO! ABSOLUTELY not. | I’m _here_."))
        assertEquals("Don't go.", p("Don't • go ."))
    }

    @Test fun plainTextIsLeftAlone() {
        val s = "Surely you'll have it looked at sometime. Appraised?"
        assertEquals(s, p(s))
    }
}

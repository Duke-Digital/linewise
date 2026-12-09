package tech.dukedigital.linewise.importer

import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Typed plays as people really keep them: one-line speeches set tight, with no blank line
 * between them, in the "NAME: speech" and "NAME. speech" styles. Found on the phone on 2026-12-08: both ran whole
 * exchanges together into one speech or one direction.
 */
class TypedPlayTest {
    private fun import(text: String) = ScriptImporter(IdGenerator.sequential("t")).import(PlainText.layout(text, "Play.txt").words())

    private fun speakers(text: String): List<Pair<String, String>> {
        val r = import(text)
        val names = r.characters.associate { it.id to it.name }
        return r.items.filterIsInstance<Item.Line>().map { names[it.speaker.members.single()]!! to it.text }
    }

    @Test fun colonCuesSetTight() {
        val text = """
            THE LIGHTHOUSE KEEPER

            SCENE 1

            The lamp room. Night. MARGARET polishes the lens. TOM enters.

            TOM: Two hundred and twelve steps. I counted every one.
            MARGARET: Two hundred and fourteen. You missed the two at the bottom.
            TOM: Aunt Meg, the Board's man is coming up behind me.
            MARGARET: Let him climb.
            TOM: He's got a letter.
            MARGARET: (not turning) They said that in nineteen ninety-one.

            HALE enters, holding a letter.

            HALE: Miss Price?
            MARGARET: Miss Price. That's right.
            HALE: I've come about the light.
        """.trimIndent()
        val lines = speakers(text)
        assertEquals(
            listOf("TOM", "MARGARET", "TOM", "MARGARET", "TOM", "MARGARET", "HALE", "MARGARET", "HALE"),
            lines.map { it.first }, "$lines",
        )
        assertEquals("Let him climb.", lines[3].second)
    }

    @Test fun periodCuesSetTight() {
        val text = """
            DAN. So you're leaving good old We Teach U. Rather
             suddenly, you'll admit. Truth time.
            JOHN. That's appreciated. But, no, there's no problem.
            DAN. Well, I guess I'm plain curious.
            HARRY. (still in kitchen) You're giving up tenure?
            DAN. You're too young to have done it before.
            EDITH. (in kitchen) And he hasn't aged a day in ten years!
            HARRY. (in kitchen) Is that what you're after!
            EDITH. (in kitchen) Oh, Harry, you stop that!


                   (SANDY picks up the bow.)

            SANDY. Whoa! Can you pull this?
            DAN. What do you hunt?
            JOHN. Deer, mostly. Up around Big Bear.
            HARRY. What – ?
            DAN. Some people can't bag a deer with a rifle.
            HARRY. With a bow and arrow?
            DAN. Good eating.
            JOHN. The best. Wild game.
        """.trimIndent()
        val lines = speakers(text)
        assertEquals(
            listOf("DAN", "JOHN", "DAN", "HARRY", "DAN", "EDITH", "HARRY", "EDITH", "SANDY", "DAN", "JOHN", "HARRY", "DAN", "HARRY", "DAN", "JOHN"),
            lines.map { it.first }, "$lines",
        )
        assertTrue(lines[0].second.endsWith("Truth time."), lines[0].second)
    }

    @Test fun aNameInADirectionIsNoCue() {
        // "DR. GRUBER" opens a line once; it is a direction, not a speech by DR.
        val text = """
            JOHN. Come in.
            DAN. Who is it?
            JOHN. A friend.
            DAN. At this hour?
            JOHN. Yes.
            DAN. Fine.
            JOHN. Good.
            DAN. Well.

            DR. GRUBER enters, shaking off the rain.

            GRUBER. Sorry I'm late.
            JOHN. Sit down.
        """.trimIndent()
        val r = import(text)
        assertTrue(r.characters.none { it.name == "DR" || it.name == "DR." }, "${r.characters.map { it.name }}")
        assertTrue(r.items.filterIsInstance<Item.Direction>().any { it.text.startsWith("DR. GRUBER enters") }, "${r.items}")
    }

    /** The short play first tried on the phone: a cast list, "NAME:" speeches set tight, then names on lines of their own. */
    @Test fun aWholeTypedPlay() {
        val text = """
            THE LIGHTHOUSE KEEPER
            A play in one act

            CHARACTERS
            MARGARET, the keeper, sixties
            TOM, her nephew, twenties
            INSPECTOR HALE, from the Board

            SCENE 1

            The lamp room at the top of the lighthouse. Night. Wind.
            MARGARET polishes the great lens. TOM enters, out of breath.

            TOM: Two hundred and twelve steps. I counted every one.
            MARGARET: Two hundred and fourteen. You missed the two at the bottom. Everybody does.
            TOM: Aunt Meg, the Board's man is coming up behind me.
            MARGARET: Let him climb. It'll do him good.
            TOM: He's got a letter. He says they're putting in an automatic light.
            MARGARET: (not turning) They said that in nineteen ninety-one.
            TOM: This time they mean it.

            INSPECTOR HALE enters, very out of breath, holding a letter.

            HALE: Mrs. Price?
            MARGARET: Miss.
            HALE: Miss Price. I've come about the light.
            MARGARET: It's working. You can see it from here, if you turn round.

            HALE turns, looks, turns back.

            HALE: The Board has decided that from the first of March the station will be unmanned.
            MARGARET: And who's going to wind it?
            HALE: It doesn't need winding. It's electric.
            MARGARET: Then who's going to watch it?

            SCENE 2

            The same, at dawn. The lamp is out. TOM is asleep in the chair.
            MARGARET stands at the window.

            MARGARET
            Forty years I've watched that water. It never once did what I told it.

            TOM
            (waking)
            Did he go?

            MARGARET
            He went. He left his letter.

            TOM
            What will you do?

            MARGARET
            Learn to sleep at night, I suppose. Put the kettle on, Tom.

            TOM goes. MARGARET picks up the letter, reads it, and folds it into a paper boat.

            END OF PLAY
        """.trimIndent()
        // Its second scene sets names over speech at the margin, as Fountain does: it is still no Fountain.
        assertEquals(TextFormat.PLAIN, TextImport.format("The Lighthouse Keeper.txt", text))
        val r = import(text)
        // The script starts at its scene heading, and its opening direction (no brackets) is a direction.
        assertEquals("SCENE 1", (r.items[0] as Item.Heading).title)
        assertTrue((r.items[1] as Item.Direction).text.startsWith("The lamp room"), "${r.items[1]}")
        assertTrue(r.items.none { it is Item.Unclassified }, "${r.items.filterIsInstance<Item.Unclassified>()}")
        val lines = speakers(text)
        assertEquals(setOf("MARGARET", "TOM", "HALE"), r.characters.map { it.name }.toSet(), "$lines")
        assertEquals(
            listOf("TOM", "MARGARET", "TOM", "MARGARET", "TOM", "MARGARET", "TOM", "HALE", "MARGARET", "HALE", "MARGARET",
                "HALE", "MARGARET", "HALE", "MARGARET", "MARGARET", "TOM", "MARGARET", "TOM", "MARGARET"),
            lines.map { it.first }, "$lines",
        )
        assertEquals("(waking) Did he go?", lines[16].second)
    }

    @Test fun aPlayWithCuesOverSpeechIsNoFountain() {
        val text = "ACT ONE\n\nScene 1\n\n(A kitchen.)\n\nANNA\nWhere were you?\n\nBEN\nOut.\n\nANNA\nAll night?\n\nBEN\nYes.\n"
        assertEquals(TextFormat.PLAIN, TextImport.format("Kitchen.txt", text))
        // The same with a scene heading is a screenplay written in Fountain.
        assertEquals(TextFormat.FOUNTAIN, TextImport.format("Kitchen.txt", "INT. KITCHEN - NIGHT\n\n" + text.substringAfter("(A kitchen.)\n\n")))
    }
}

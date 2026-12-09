package tech.dukedigital.linewise.voices

import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import tech.dukedigital.linewise.model.SpeakerRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceCastingTest {
    private var n = 0
    private fun id(s: String) = CharacterId(s)
    private fun ch(s: String, description: String? = null, voiceId: String? = null, mine: Boolean = false) =
        Character(id(s), s, description = description, voiceId = voiceId, isMine = mine)
    private fun line(vararg who: String) = Item.Line(
        ItemId("l${n++}"),
        SpeakerRef(who.joinToString(), SpeakerRef.Resolution.ListOf(who.map(::id)), who.map(::id).toSet()), "Words.",
    )
    private fun scene() = Item.Heading(ItemId("h${n++}"), HeadingLevel.SCENE, "Scene")

    /** A conversation going round [who] [times] times. */
    private fun talk(vararg who: String, times: Int = 3) = (0 until times).flatMap { who.map { w -> line(w) } }

    @Test
    fun genderOnlyFromWhatTheDescriptionSays() {
        assertEquals(Gender.FEMALE, VoiceCasting.genderOf("A woman of forty, the town librarian"))
        assertEquals(Gender.MALE, VoiceCasting.genderOf("Her husband, a travelling salesman"))
        assertEquals(Gender.FEMALE, VoiceCasting.genderOf("The mayor's wife"))
        assertEquals(Gender.MALE, VoiceCasting.genderOf("He runs the shop."))
        assertEquals(Gender.FEMALE, VoiceCasting.genderOf("Mrs. Paroo's eldest"))
        assertNull(VoiceCasting.genderOf("The town librarian"))
        assertNull(VoiceCasting.genderOf(null))
        assertNull(VoiceCasting.genderOf("They speak in riddles; he and she both fear them"))
        // Words inside other words do not count.
        assertNull(VoiceCasting.genderOf("A mandolin player"))
    }

    private fun said(who: String, text: String) = Item.Line(
        ItemId("l${n++}"), SpeakerRef(who, SpeakerRef.Resolution.Single(id(who)), setOf(id(who))), text,
        parentheticals = Regex("""\([^()]*\)""").findAll(text).map { tech.dukedigital.linewise.model.Span(it.range.first, it.range.last + 1) }.toList(),
    )
    private fun direction(text: String) = Item.Direction(ItemId("d${n++}"), text)

    @Test
    fun genderFromWhatTheScriptSays() {
        val cast = listOf(ch("LUCY"), ch("JEKYLL"), ch("MRS. SNORING MAN"), ch("POOLE"), ch("ANNA"), ch("SAM"))
        val items = listOf(
            said("LUCY", "(She laughs.) Oh, sir."),
            said("LUCY", "(she turns away) Not now."),
            said("JEKYLL", "(He looks up.) Who is it?"),
            said("JEKYLL", "(he sets down the pen) Come in."),
            // A "He" in a direction after a sentence naming one character is often someone else: not counted.
            direction("(POOLE is startled. HE stuffs a marshmallow in his mouth.)"),
            direction("(POOLE bows. He leaves.)"),
            // One vote is not enough.
            said("ANNA", "(She sighs.) Fine."),
            // Votes that disagree count for nothing.
            said("SAM", "(He nods.) Yes."), said("SAM", "(She nods.) Yes."),
        )
        val g = VoiceCasting.genders(cast, items)
        assertEquals(Gender.FEMALE, g[id("LUCY")])
        assertEquals(Gender.MALE, g[id("JEKYLL")])
        assertEquals(Gender.FEMALE, g[id("MRS. SNORING MAN")])
        assertNull(g[id("POOLE")])
        assertNull(g[id("ANNA")])
        assertNull(g[id("SAM")])
    }

    @Test
    fun aDescriptionOutranksTheScriptsPronouns() {
        val cast = listOf(ch("ALEX", description = "A young woman"))
        val g = VoiceCasting.genders(cast, listOf(said("ALEX", "(He waves.) Hi."), said("ALEX", "(He waves.) Hi.")))
        assertEquals(Gender.FEMALE, g[id("ALEX")])
    }

    @Test
    fun tenCharactersInOneSceneAllDiffer() {
        val names = (1..10).map { "C$it" }
        val cast = names.map { ch(it) }
        val got = VoiceCasting.cast(cast, listOf(scene()) + talk(*names.toTypedArray()))
        assertEquals(10, got.values.map { it.voice }.toSet().size)
        assertTrue(got.values.all { it.pitch == 1f })
    }

    @Test
    fun aVoiceIsReusedByCharactersWhoNeverMeet() {
        // Eleven characters: ten share the first scene, and the eleventh only meets C1 in the second.
        val names = (1..10).map { "C$it" }
        val cast = names.map { ch(it) } + ch("LATE")
        val items = listOf(scene()) + talk(*names.toTypedArray()) + scene() + talk("C1", "LATE")
        val got = VoiceCasting.cast(cast, items)
        assertNotEquals(got.getValue(id("C1")).voice, got.getValue(id("LATE")).voice)
        // LATE shares a voice with someone, at a different pitch.
        val twin = got.filterKeys { it != id("LATE") }.values.single { it.voice == got.getValue(id("LATE")).voice }
        assertNotEquals(twin.pitch, got.getValue(id("LATE")).pitch)
    }

    @Test
    fun partnersInAConversationDifferEvenWhenVoicesRunShort() {
        // Fifteen characters in five separate scenes of three: each scene's three must differ.
        val scenes = (0 until 5).map { s -> (0 until 3).map { "S${s}C$it" } }
        val cast = scenes.flatten().map { ch(it) }
        val items = scenes.flatMap { listOf(scene()) + talk(*it.toTypedArray()) }
        val got = VoiceCasting.cast(cast, items)
        for (s in scenes) assertEquals(3, s.map { got.getValue(id(it)) }.toSet().size, "scene $s")
        for (s in scenes) assertEquals(3, s.map { got.getValue(id(it)).voice }.toSet().size, "voices in scene $s")
    }

    @Test
    fun statedGenderPicksFromThatGender() {
        val cast = listOf(ch("A", "a young woman"), ch("B", "her father"), ch("C"))
        val got = VoiceCasting.cast(cast, talk("A", "B", "C"))
        assertTrue(got.getValue(id("A")).voice.female)
        assertTrue(!got.getValue(id("B")).voice.female)
    }

    @Test
    fun aChosenVoiceIsKeptAndOthersAvoidIt() {
        val clara = NaturalVoices.ALL[0]
        val cast = listOf(ch("A"), ch("B", voiceId = clara.id))
        val got = VoiceCasting.cast(cast, talk("A", "B"))
        assertEquals(clara, got.getValue(id("B")).voice)
        assertNotEquals(clara, got.getValue(id("A")).voice)
    }

    @Test
    fun bigPartsChooseFirstAndTheUsersPartComesLast() {
        // MAIN speaks most, so gets the first voice in automatic order; the user's own part does not take it.
        val cast = listOf(ch("ME", mine = true), ch("SMALL"), ch("MAIN"))
        val items = talk("ME", "MAIN", times = 5) + talk("SMALL", "MAIN")
        val got = VoiceCasting.cast(cast, items)
        assertEquals(NaturalVoices.AUTO[0], got.getValue(id("MAIN")).voice)
        assertEquals(NaturalVoices.AUTO[1], got.getValue(id("SMALL")).voice)
        assertEquals(NaturalVoices.AUTO[2], got.getValue(id("ME")).voice)
    }

    @Test
    fun voicesHaveDistinctNames() {
        assertEquals(10, NaturalVoices.ALL.map { it.name }.toSet().size)
        assertEquals(10, NaturalVoices.ALL.map { it.name.first() }.toSet().size)
    }
}

package tech.dukedigital.linewise.edit

import tech.dukedigital.linewise.importer.Row
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.document
import tech.dukedigital.linewise.model.IdGenerator
import tech.dukedigital.linewise.model.Item
import kotlin.test.Test
import kotlin.test.assertEquals

class VersionDiffTest {
    private fun doc(): ScriptDocument {
        val r = ScriptImporter(IdGenerator.sequential("i")).import(document(true, listOf(
            Row("Scene 1", x = 460f, gapBefore = 2, boldWords = -1),
            cue("NORA", "You’re late."),
            cue("THEO", "The bus was late. I was on time."),
            cue("NORA", "Ten minutes to places."),
            cue("THEO", "Then I have ten minutes."),
        )))
        return ScriptDocument(r.items.mapIndexed { i, it -> Placed(i.toDouble(), it) },
            r.characters.mapIndexed { i, c -> PlacedCharacter(i.toLong(), c) })
    }
    private fun lines(d: ScriptDocument) = d.items.map { it.item }.filterIsInstance<Item.Line>()
    private val editor = Editor(IdGenerator.sequential("e"))

    @Test fun changesAreFoundAndOnlyAcceptedOnesApplied() {
        val now = doc()
        var next = now
        val l = lines(now)
        next = next.apply(editor.editText(next, l[1].id, "The train was late. I was on time.")!!)
        next = next.apply(editor.delete(next, listOf(l[2].id))!!)
        next = next.apply(editor.insert(next, l[3].id, "Places, please.", l[0].speaker)!!)
        val changes = VersionDiff.changes(now, next)
        assertEquals(listOf(ChangeKind.REWORDED, ChangeKind.CUT, ChangeKind.ADDED), changes.map { it.kind })
        assertEquals("Scene 1", changes.first().scene)

        // Accept the rewording and the addition, refuse the cut.
        val accepted = setOf(changes[0].id, changes[2].id)
        val merged = now.apply(VersionDiff.merge(now, next, accepted))
        assertEquals(
            listOf("You’re late.", "The train was late. I was on time.", "Ten minutes to places.", "Then I have ten minutes.", "Places, please."),
            lines(merged).map { it.text },
        )
        // Everything accepted gives the new version.
        val all = now.apply(VersionDiff.merge(now, next, changes.map { it.id }.toSet()))
        assertEquals(lines(next).map { it.text }, lines(all).map { it.text })
    }

    @Test fun aPackageUpdateLeavesTheUsersOwnEditsAlone() {
        val base = doc()
        val l = lines(base)
        // The receiver edited line 0; the sender reworded line 3.
        val mine = base.apply(editor.editText(base, l[0].id, "You are late!")!!)
        val theirs = base.apply(editor.editText(base, l[3].id, "Then I have nine minutes.")!!)
        val proposed = VersionDiff.fromPackage(mine, base, theirs)
        val changes = VersionDiff.changes(mine, proposed)
        assertEquals(listOf(l[3].id), changes.map { it.id })
        // Without the base, the user's edit would be offered back as a change too.
        assertEquals(2, VersionDiff.changes(mine, VersionDiff.fromPackage(mine, null, theirs)).size)
    }

    /** The sample with a group BOTH of NORA and THEO speaking the last line, and NORA coloured by the user. */
    private fun withGroup(): ScriptDocument {
        var d = doc()
        val nora = d.characters.first { it.character.name == "NORA" }.character.id
        val theo = d.characters.first { it.character.name == "THEO" }.character.id
        d = d.apply(editor.createGroup(d, "BOTH", setOf(nora, theo))!!)
        val g = d.groups.single().group
        val ref = tech.dukedigital.linewise.model.SpeakerRef("BOTH", tech.dukedigital.linewise.model.SpeakerRef.Resolution.NamedGroup(g.id), g.members)
        d = d.apply(editor.changeSpeaker(d, listOf(lines(d)[3].id), ref)!!)
        return d.apply(editor.setColor(d, nora, 0xFF00AA00)!!)
    }

    @Test fun renamesAndGroupChangesAreOfferedAndTakenOnlyWhenTicked() {
        val now = withGroup()
        val theo = now.characters.first { it.character.name == "THEO" }.character.id
        val nora = now.characters.first { it.character.name == "NORA" }.character.id
        val g = now.groups.single().group.id
        var next = now.apply(editor.renameCharacter(now, theo, "THEODORE")!!)
        next = next.apply(editor.setGroupMembers(next, g, setOf(nora))!!)
        // The group's line changed members only because the group did: no line row for it.
        assertEquals(emptyList(), VersionDiff.changes(now, next))
        val cast = VersionDiff.castChanges(now, next)
        assertEquals(listOf("c:${theo.value}", "g:${g.value}"), cast.map { it.key })
        assertEquals("THEODORE", cast[0].nameAfter)
        assertEquals(listOf("NORA", "THEODORE") to listOf("NORA"), cast[1].membersBefore to cast[1].membersAfter)

        // The rename only: the old name is kept as an alias; the group and its line stay as they were.
        val renamed = now.apply(VersionDiff.merge(now, next, emptySet(), acceptedCast = setOf(cast[0].key)))
        val t = renamed.characters.first { it.character.id == theo }.character
        assertEquals("THEODORE", t.name)
        assertEquals(setOf("THEO"), t.aliases)
        assertEquals(setOf(nora, theo), lines(renamed)[3].speaker.members)
        // The group too: its line follows; the user's colour for NORA stays.
        val both = now.apply(VersionDiff.merge(now, next, emptySet(), acceptedCast = cast.map { it.key }.toSet()))
        assertEquals(setOf(nora), both.groups.single().group.members)
        assertEquals(setOf(nora), lines(both)[3].speaker.members)
        assertEquals(0xFF00AA00, both.characters.first { it.character.id == nora }.character.color)
    }

    @Test fun aPackageUpdateLeavesTheUsersOwnRenamesAlone() {
        val base = withGroup()
        val theo = base.characters.first { it.character.name == "THEO" }.character.id
        val nora = base.characters.first { it.character.name == "NORA" }.character.id
        val mine = base.apply(editor.renameCharacter(base, nora, "NORA B.")!!)
        val theirs = base.apply(editor.renameCharacter(base, theo, "THEODORE")!!)
        val proposed = VersionDiff.fromPackage(mine, base, theirs)
        assertEquals(listOf("c:${theo.value}"), VersionDiff.castChanges(mine, proposed).map { it.key })
        assertEquals(emptyList(), VersionDiff.changes(mine, proposed))
    }

    @Test fun wordMarks() {
        val m = VersionDiff.words("The bus was late.", "The train was late.")
        assertEquals(listOf("The" to WordMark.Op.SAME, "bus" to WordMark.Op.REMOVED, "train" to WordMark.Op.ADDED, "was" to WordMark.Op.SAME, "late." to WordMark.Op.SAME),
            m.map { it.text to it.op })
    }
}

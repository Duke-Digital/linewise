package tech.dukedigital.linewise.ui.reader

import tech.dukedigital.linewise.edit.Placed
import tech.dukedigital.linewise.model.HeadingLevel
import tech.dukedigital.linewise.model.Item
import tech.dukedigital.linewise.model.ItemId
import kotlin.test.Test
import kotlin.test.assertEquals

class OutlineRowTest {
    private fun h(id: String, level: HeadingLevel) = Item.Heading(ItemId(id), level, id)
    private fun rows(items: List<Item>, collapsed: Set<String> = emptySet()) =
        OutlineRow.visible(items.mapIndexed { i, it -> IndexedValue(i * 2, Placed(i.toDouble(), it)) }, collapsed)
            .map { "${"  ".repeat(it.depth)}${it.heading.title}${if (it.hasChildren) "+" else ""}" }

    private val musical = listOf(
        h("Act 1", HeadingLevel.ACT), h("Scene 1", HeadingLevel.SCENE), h("Song A", HeadingLevel.SONG), h("Scene 2", HeadingLevel.SCENE),
        h("Act 2", HeadingLevel.ACT), h("Scene 3", HeadingLevel.SCENE),
    )

    @Test fun nestedHeadingsShowWithDepth() {
        assertEquals(listOf("Act 1+", "  Scene 1+", "    Song A", "  Scene 2", "Act 2+", "  Scene 3"), rows(musical))
    }

    @Test fun closingAnActHidesItsScenesAndSongs() {
        assertEquals(listOf("Act 1+", "Act 2+", "  Scene 3"), rows(musical, setOf("Act 1")))
        assertEquals(listOf("Act 1+", "  Scene 1+", "  Scene 2", "Act 2+", "  Scene 3"), rows(musical, setOf("Scene 1")))
    }

    @Test fun aScriptWithoutActsStartsAtScenes() {
        val play = listOf(h("Scene 1", HeadingLevel.SCENE), h("Song A", HeadingLevel.SONG), h("Scene 2", HeadingLevel.SCENE))
        assertEquals(listOf("Scene 1+", "  Song A", "Scene 2"), rows(play))
        assertEquals(listOf("Scene 1+", "Scene 2"), rows(play, setOf("Scene 1")))
    }
}

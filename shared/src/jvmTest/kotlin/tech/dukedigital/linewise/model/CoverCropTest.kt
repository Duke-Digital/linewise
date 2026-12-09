package tech.dukedigital.linewise.model

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.importer.ScriptImporter
import tech.dukedigital.linewise.importer.cue
import tech.dukedigital.linewise.importer.document
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which part of a cover picture shows (2026-12-05). */
class CoverCropTest {
    private fun assertRegion(expected: List<Float>, r: CoverCrop.Region) =
        assertEquals(expected, listOf(r.left, r.top, r.width, r.height).map { kotlin.math.round(it * 10) / 10 })

    @Test fun theCentreIsTheLargestRegionOfEachShape() {
        // A 1600 x 1200 photo: the banner is its full width, the square its full height.
        assertRegion(listOf(0f, 333.3f, 1600f, 533.3f), CoverCrop.CENTRE.region(1600, 1200, 3f))
        assertRegion(listOf(200f, 0f, 1200f, 1200f), CoverCrop.CENTRE.region(1600, 1200, 1f))
    }

    @Test fun zoomShrinksBothShapesAroundTheSameSpot() {
        val c = CoverCrop(cx = 0.25f, cy = 0.5f, zoom = 2f)
        assertRegion(listOf(0f, 466.7f, 800f, 266.7f), c.region(1600, 1200, 3f))
        assertRegion(listOf(100f, 300f, 600f, 600f), c.region(1600, 1200, 1f))
    }

    @Test fun aRegionNeverRunsOffThePicture() {
        // Centred on the bottom right corner: each region is moved back inside.
        val c = CoverCrop(cx = 1f, cy = 1f, zoom = 1.5f)
        val b = c.region(1600, 1200, 3f)
        assertEquals(1600f, b.left + b.width, 0.01f)
        assertEquals(1200f, b.top + b.height, 0.01f)
        val q = c.region(1600, 1200, 1f)
        assertEquals(1600f, q.left + q.width, 0.01f)
        assertEquals(1200f, q.top + q.height, 0.01f)
        // Settling moves the centre to where the banner really sits, so a drag back starts from there.
        assertEquals(1600f - b.width / 2, c.settled(1600, 1200, 3f).cx * 1600, 0.5f)
    }

    @Test fun aStoredCropReadsBackAndRubbishIsTheCentre() {
        val c = CoverCrop(0.3f, 0.7f, 2.5f)
        assertEquals(c, CoverCrop.decode(c.encode()))
        assertEquals(CoverCrop.CENTRE, CoverCrop.decode(null))
        assertEquals(CoverCrop.CENTRE, CoverCrop.decode("a,b"))
        assertEquals(CoverCrop(1f, 0f, CoverCrop.MAX_ZOOM), CoverCrop.decode("3,-1,99"))
    }

    @Test fun aCoverIsSavedWithItsCrop() = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val scripts = ScriptRepository(createDatabase(driver), Dispatchers.Unconfined, IdGenerator.sequential("s"))
        val id = scripts.saveImport(ScriptImporter(IdGenerator.sequential("i")).import(document(true, listOf(cue("NORA", "Places.")))), "a.pdf")
        assertNull(scripts.cover(id))
        val crop = CoverCrop(0.4f, 0.6f, 2f)
        scripts.setCover(id, 123L, crop)
        assertEquals(123L to crop, scripts.cover(id))
        // The library sees it too.
        assertEquals(crop, scripts.library.first().single().script.coverCrop)
        // Back to the generated cover: the crop goes with the picture.
        scripts.setCover(id, null, crop)
        assertNull(scripts.cover(id))
        scripts.setCover(id, 124L, CoverCrop.CENTRE)
        assertEquals(124L to CoverCrop.CENTRE, scripts.cover(id))
    }
}

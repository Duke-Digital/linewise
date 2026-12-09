package tech.dukedigital.linewise.harness

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import tech.dukedigital.linewise.data.PackageRepository
import tech.dukedigital.linewise.data.ScriptRepository
import tech.dukedigital.linewise.data.createDatabase
import tech.dukedigital.linewise.db.LinewiseDatabase
import tech.dukedigital.linewise.edit.ScriptSession
import tech.dukedigital.linewise.share.PackagePart
import tech.dukedigital.linewise.share.PackageRead
import tech.dukedigital.linewise.share.ScriptPackage
import java.util.Properties

/**
 * `harness package <fixture>`: imports a fixture, shares it as a package, opens the package as a second copy in the same
 * library, and checks the copy matches the original (items apart from their source boxes, cast, groups). Prints the size.
 */
object PackageCheck {
    fun run(f: Fixture) = runBlocking {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
        LinewiseDatabase.Schema.create(driver)
        val db = createDatabase(driver)
        val io = Dispatchers.Unconfined
        val r = Render.import(f)
        val id = ScriptRepository(db, io).saveImport(r, f.key)
        val repo = PackageRepository(db, io)
        val pkg = repo.export(id, setOf(PackagePart.VOICES, PackagePart.NOTES), from = null)
        val read = ScriptPackage.read(pkg.bytes) as? PackageRead.Ok ?: error("package did not read back: ${ScriptPackage.read(pkg.bytes)}")
        val copy = repo.addAsNew(read.manifest, read.content)
        val a = ScriptSession.readDocument(id, db)
        val b = ScriptSession.readDocument(copy, db)
        val strip = { d: tech.dukedigital.linewise.edit.ScriptDocument -> ScriptPackage.prepare(
            tech.dukedigital.linewise.share.PackageContent(d.items, d.characters, d.groups), setOf(PackagePart.VOICES)) }
        val sa = strip(a); val sb = strip(b)
        val items = sa.items == sb.items
        val cast = sa.characters == sb.characters
        val groups = sa.groups == sb.groups
        println("${r.title}: ${read.manifest.lines} lines, ${read.manifest.cast.size} characters, package ${"%.1f".format(pkg.bytes.size / 1024.0)} KB (${pkg.fileName})")
        println("  items ${if (items) "same" else "DIFFER"}, cast ${if (cast) "same" else "DIFFER"}, groups ${if (groups) "same" else "DIFFER"}")
        if (!items) sa.items.zip(sb.items).firstOrNull { it.first != it.second }?.let { println("  first difference:\n    ${it.first}\n    ${it.second}") }
    }
}

package tech.dukedigital.linewise.model

import kotlinx.serialization.Serializable
import kotlin.jvm.JvmInline
import kotlin.uuid.Uuid

/**
 * Stable identifiers. Everything that points into a script (sections, highlights, notes, audio,
 * progress) stores these, never list positions.
 */
@Serializable @JvmInline value class ScriptId(val value: String)

@Serializable @JvmInline value class ItemId(val value: String)

@Serializable @JvmInline value class CharacterId(val value: String)

@Serializable @JvmInline value class GroupId(val value: String)

@Serializable @JvmInline value class SectionId(val value: String)

/** Random ID that travels with a share package so repeated shares can be matched (section 10). */
@Serializable @JvmInline value class PackageScriptId(val value: String)

/** Creates random IDs. Swappable in tests for deterministic output. */
fun interface IdGenerator {
    fun next(): String

    companion object {
        val Random = IdGenerator { Uuid.random().toString() }

        /** Deterministic sequence `prefix-1`, `prefix-2`, ... for tests and golden files. */
        fun sequential(prefix: String = "id"): IdGenerator {
            var n = 0
            return IdGenerator { "$prefix-${++n}" }
        }
    }
}

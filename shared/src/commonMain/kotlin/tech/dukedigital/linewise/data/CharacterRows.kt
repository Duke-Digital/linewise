package tech.dukedigital.linewise.data

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import tech.dukedigital.linewise.db.ScriptContentQueries
import tech.dukedigital.linewise.db.Script_character
import tech.dukedigital.linewise.model.Character
import tech.dukedigital.linewise.model.CharacterId
import tech.dukedigital.linewise.model.CharacterStatus
import tech.dukedigital.linewise.model.ScriptId

/** A stored character row as the shared model. The one place that reads character rows. */
internal fun Script_character.toCharacter() = Character(
    id = CharacterId(id),
    name = name,
    aliases = StoreJson.decodeFromString(ListSerializer(String.serializer()), aliases).toSet(),
    description = description,
    color = color,
    voiceId = voice_id,
    speedOffset = speed_offset.toFloat(),
    pitchOffset = pitch_offset.toFloat(),
    status = CharacterStatus.entries.firstOrNull { it.name == status } ?: CharacterStatus.CONFIRMED,
    isMine = is_mine != 0L,
    highlight = highlight?.let { it != 0L },
    phoneVoiceId = phone_voice_id,
    gender = gender?.let { g -> tech.dukedigital.linewise.voices.Gender.entries.firstOrNull { it.name == g } },
)

/** Writes a character, replacing any row with the same ID. The one place that writes character rows. */
internal fun ScriptContentQueries.upsertCharacter(script: ScriptId, position: Long, c: Character) = upsertCharacter(
    c.id.value, script.value, position, c.name,
    StoreJson.encodeToString(ListSerializer(String.serializer()), c.aliases.toList()),
    c.description, c.color, c.status.name, if (c.isMine) 1 else 0,
    c.highlight?.let { if (it) 1L else 0L }, c.voiceId, c.speedOffset.toDouble(), c.pitchOffset.toDouble(),
    c.phoneVoiceId, c.gender?.name,
)

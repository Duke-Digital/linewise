package tech.dukedigital.linewise.ui.theme

import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.resources.*
import tech.dukedigital.linewise.settings.SeedColor
import tech.dukedigital.linewise.settings.ThemeMode
import tech.dukedigital.linewise.settings.ThemeSettings

/** Theme choices in a bottom sheet, with a rehearsal-style preview rather than an abstract palette. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppearanceSheet(
    settings: ThemeSettings,
    dynamicColorAvailable: Boolean,
    onChange: (ThemeSettings) -> Unit,
    onDismiss: () -> Unit,
    /** Opens the Voices screen; null hides the row (no downloadable voices on this platform). */
    onOpenVoices: (() -> Unit)? = null,
    /** Opens About Linewise; null hides the row. */
    onOpenAbout: (() -> Unit)? = null,
    /** Opens Help (2026-12-05); null hides the row. */
    onOpenHelp: (() -> Unit)? = null,
    /** "Back up…" and "Restore…"; null hides them. */
    onBackUp: (() -> Unit)? = null,
    onRestore: (() -> Unit)? = null,
) {
    // Opens fully, and its content is capped below the window's height: see sheetContentHeight.
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = androidx.compose.material3.rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        AppearanceContent(
            settings, dynamicColorAvailable, onChange,
            modifier = Modifier.sheetContentHeight(),
            onOpenVoices = onOpenVoices?.let { open -> { onDismiss(); open() } },
            onOpenAbout = onOpenAbout?.let { open -> { onDismiss(); open() } },
            onOpenHelp = onOpenHelp?.let { open -> { onDismiss(); open() } },
            onBackUp = onBackUp?.let { open -> { onDismiss(); open() } },
            onRestore = onRestore?.let { open -> { onDismiss(); open() } },
        )
    }
}

/** The sheet's body, separate so it can be rendered and tested outside a popup. */
@Composable
fun AppearanceContent(
    settings: ThemeSettings,
    dynamicColorAvailable: Boolean,
    onChange: (ThemeSettings) -> Unit,
    modifier: Modifier = Modifier,
    onOpenVoices: (() -> Unit)? = null,
    onOpenAbout: (() -> Unit)? = null,
    onBackUp: (() -> Unit)? = null,
    onRestore: (() -> Unit)? = null,
    onOpenHelp: (() -> Unit)? = null,
) {
        Column(
            modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Text(stringResource(Res.string.settings_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            if (onOpenVoices != null) {
                // Laid out like the switch rows below, so its text lines up with the rest of the sheet.
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onOpenVoices), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(Res.string.voices_entry), style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(Res.string.voices_entry_detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    androidx.compose.material3.Icon(org.jetbrains.compose.resources.painterResource(Res.drawable.ic_chevron_right), null)
                }
            }
            FoldSection("settings.appearance", stringResource(Res.string.appearance_title), spacing = 20.dp) {
                RehearsalPreview()

                Label(Res.string.theme_mode)
                val modes = listOf(
                    ThemeMode.SYSTEM to Res.string.theme_mode_system,
                    ThemeMode.LIGHT to Res.string.theme_mode_light,
                    ThemeMode.DARK to Res.string.theme_mode_dark,
                )
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    modes.forEachIndexed { i, (mode, label) ->
                        SegmentedButton(
                            selected = settings.mode == mode,
                            onClick = { onChange(settings.copy(mode = mode)) },
                            shape = SegmentedButtonDefaults.itemShape(i, modes.size),
                        ) { Text(stringResource(label)) }
                    }
                }

                if (dynamicColorAvailable) {
                    SwitchRow(
                        title = stringResource(Res.string.theme_dynamic),
                        summary = stringResource(Res.string.theme_dynamic_summary),
                        checked = settings.useDynamicColor,
                        onCheckedChange = { onChange(settings.copy(useDynamicColor = it)) },
                    )
                }

                if (!(dynamicColorAvailable && settings.useDynamicColor)) {
                    Label(Res.string.theme_seed)
                    SeedPicker(settings.seed) { onChange(settings.copy(seed = it)) }
                }

                SwitchRow(
                    title = stringResource(Res.string.theme_amoled),
                    summary = null,
                    checked = settings.amoledBlack,
                    onCheckedChange = { onChange(settings.copy(amoledBlack = it)) },
                )
                SwitchRow(
                    title = stringResource(Res.string.theme_high_contrast),
                    summary = stringResource(Res.string.theme_high_contrast_detail),
                    checked = settings.highContrast,
                    onCheckedChange = { onChange(settings.copy(highContrast = it)) },
                )
            }
            FoldSection("settings.reading", stringResource(Res.string.settings_reading), spacing = 20.dp) {
                TextSize(settings.readerTextScale) { onChange(settings.copy(readerTextScale = it)) }
                SwitchRow(
                    title = stringResource(Res.string.setting_mark_directions),
                    summary = null,
                    checked = settings.markDirections,
                    onCheckedChange = { onChange(settings.copy(markDirections = it)) },
                )
            }
            if (onBackUp != null) EntryRow(Res.string.backup_entry, Res.string.backup_entry_detail, onBackUp, chevron = false)
            if (onRestore != null) EntryRow(Res.string.restore_entry, Res.string.restore_entry_detail, onRestore, chevron = false)
            if (onOpenHelp != null) EntryRow(Res.string.help_entry, Res.string.help_entry_detail, onOpenHelp)
            if (onOpenAbout != null) EntryRow(Res.string.about_entry, Res.string.about_entry_detail, onOpenAbout)
        }
}

/** A row that opens something: a screen (with a chevron) or a sheet. */
@Composable
private fun EntryRow(title: StringResource, detail: StringResource, onClick: () -> Unit, chevron: Boolean = true) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (chevron) androidx.compose.material3.Icon(org.jetbrains.compose.resources.painterResource(Res.drawable.ic_chevron_right), null)
    }
}

/** The script's text size: a slider over [ThemeSettings.TEXT_SCALES], with a line of script at that size. */
@Composable
private fun TextSize(scale: Float, onChange: (Float) -> Unit) {
    val scales = tech.dukedigital.linewise.settings.ThemeSettings.TEXT_SCALES
    val at = scales.indexOf(scale).coerceAtLeast(0)
    val percent = stringResource(Res.string.setting_text_size_value, (scales[at] * 100).toInt())
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(Res.string.setting_text_size), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(percent, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        androidx.compose.material3.Slider(
            value = at.toFloat(), onValueChange = { onChange(scales[it.toInt().coerceIn(scales.indices)]) },
            valueRange = 0f..(scales.size - 1).toFloat(), steps = scales.size - 2,
            modifier = Modifier.semantics { stateDescription = percent },
        )
        // A sample line at the chosen size, as the reader shows it.
        androidx.compose.runtime.CompositionLocalProvider(tech.dukedigital.linewise.ui.LocalReaderTextScale provides scales[at]) {
            tech.dukedigital.linewise.ui.ScriptText {
                Text(stringResource(Res.string.setting_text_size_sample), style = MaterialTheme.typography.bodyLarge)
            }
        }
        Text(stringResource(Res.string.setting_text_size_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Label(text: StringResource) {
    Text(stringResource(text), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
}

@Composable
private fun SwitchRow(title: String, summary: String?, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch) { onCheckedChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (summary != null) {
                Text(summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        // The row handles clicks so the whole row is one touch target and one screen-reader stop.
        Switch(checked = checked, onCheckedChange = null)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SeedPicker(selected: SeedColor, onSelect: (SeedColor) -> Unit) {
    // Each colour has a name, a plain colour word and a code: long-press a swatch, and the choice is written out.
    @Composable
    fun describe(seed: SeedColor) = stringResource(
        Res.string.seed_described, stringResource(seed.label()),
        colourName(CharacterColors.nameOfHue(seed.argb)), CharacterColors.hex(Color(seed.argb)),
    )
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SeedColor.entries.forEach { seed ->
            LabelledSwatch(Color(seed.argb), selected = seed == selected, label = describe(seed), size = 52.dp) { onSelect(seed) }
        }
    }
    Text(
        stringResource(Res.string.seed_selected, describe(selected)),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun SeedColor.label(): StringResource = when (this) {
    SeedColor.CURTAIN -> Res.string.seed_curtain
    SeedColor.SPOTLIGHT -> Res.string.seed_spotlight
    SeedColor.STAGE_GREEN -> Res.string.seed_stage_green
    SeedColor.LAGOON -> Res.string.seed_lagoon
    SeedColor.INDIGO -> Res.string.seed_indigo
    SeedColor.VIOLET -> Res.string.seed_violet
    SeedColor.ORCHID -> Res.string.seed_orchid
    SeedColor.EMBER -> Res.string.seed_ember
    SeedColor.SLATE -> Res.string.seed_slate
    SeedColor.SAND -> Res.string.seed_sand
}

/** A miniature of the rehearsal screen: a partner's line dimmed above, the user's current line large. */
@Composable
private fun RehearsalPreview() {
    Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(Res.string.preview_speaker_other),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.tertiary,
            )
            Text(
                stringResource(Res.string.preview_line_other),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(Res.string.preview_direction),
                style = MaterialTheme.typography.bodySmall.copy(fontStyle = FontStyle.Italic),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = MaterialTheme.shapes.medium) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(
                        stringResource(Res.string.preview_speaker_mine),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        stringResource(Res.string.preview_line_mine),
                        style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
    }
}

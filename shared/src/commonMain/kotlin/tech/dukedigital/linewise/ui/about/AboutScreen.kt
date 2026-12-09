package tech.dukedigital.linewise.ui.about

import tech.dukedigital.linewise.ui.theme.SectionLabel
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import tech.dukedigital.linewise.ui.help.HelpDocs
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.resources.*

/** A licence text bundled with the app (composeResources/files/licences). */
enum class Licence(val file: String) {
    APACHE("files/licences/apache-2.0.txt"),
    MIT_MATERIALKOLOR("files/licences/materialkolor-mit.txt"),
    SUPERTONIC_WEIGHTS("files/licences/supertonic-weights.txt"),
    SUPERTONIC_CODE("files/licences/supertonic-code.txt"),
    SUPERTONIC_NOTICE("files/licences/supertonic-notice.txt"),
    OFL_COURIER_PRIME("files/licences/courier-prime-ofl.txt"),
}

/** One part of the app made by others: its name, what it does, its licence, and the licence text when bundled. */
private data class Part(val name: String, val what: StringResource, val licence: StringResource, val text: Licence?)

private val PARTS = listOf(
    Part("sherpa-onnx", Res.string.about_part_sherpa, Res.string.about_licence_apache, Licence.APACHE),
    Part("Zipformer (k2-fsa)", Res.string.about_part_zipformer, Res.string.about_licence_apache, Licence.APACHE),
    Part("ML Kit text recognition", Res.string.about_part_mlkit, Res.string.about_licence_mlkit, null),
    Part("PdfBox-Android", Res.string.about_part_pdfbox, Res.string.about_licence_apache, Licence.APACHE),
    Part("Kotlin, kotlinx, Compose Multiplatform, AndroidX, Media3", Res.string.about_part_platform, Res.string.about_licence_apache, Licence.APACHE),
    Part("SQLDelight", Res.string.about_part_sqldelight, Res.string.about_licence_apache, Licence.APACHE),
    Part("MaterialKolor", Res.string.about_part_materialkolor, Res.string.about_licence_mit, Licence.MIT_MATERIALKOLOR),
    Part("Courier Prime", Res.string.about_part_courier_prime, Res.string.about_licence_ofl, Licence.OFL_COURIER_PRIME),
)

/**
 * About Linewise: the version, what stays on the phone, and the licences of everything the app
 * ships or downloads. The natural voices' licence comes first, with its use restrictions written out, since the
 * Open RAIL-M licence requires them to be passed on to everyone who uses the model.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutScreen(version: String, onBack: () -> Unit) {
    var reading by remember { mutableStateOf<Pair<String, Licence>?>(null) }
    val open = reading
    if (open != null) return LicenceText(open.first, open.second) { reading = null }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.about_title), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) } },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text("Linewise", style = MaterialTheme.typography.headlineSmall)
                if (version.isNotEmpty()) Text(stringResource(Res.string.about_version, version), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(Res.string.about_copyright), style = MaterialTheme.typography.bodyMedium)
                Link(stringResource(Res.string.about_read_licence)) { reading = "Apache License 2.0" to Licence.APACHE }

                Heading(stringResource(Res.string.about_privacy_heading))
                Text(stringResource(Res.string.about_privacy), style = MaterialTheme.typography.bodyMedium)
                val uri = LocalUriHandler.current
                Link(stringResource(Res.string.about_privacy_policy)) { runCatching { uri.openUri(HelpDocs.WEBSITE + "/privacy") } }

                Heading(stringResource(Res.string.about_voices_heading))
                Text(stringResource(Res.string.about_voices), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(Res.string.about_voices_restrictions_intro), style = MaterialTheme.typography.bodyMedium)
                listOf(
                    Res.string.about_restrict_law, Res.string.about_restrict_impersonate, Res.string.about_restrict_disclose,
                    Res.string.about_restrict_false, Res.string.about_restrict_harass, Res.string.about_restrict_minors,
                ).forEach { r ->
                    Row {
                        Text("•", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 12.dp))
                        Text(stringResource(r), style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(stringResource(Res.string.about_voices_full), style = MaterialTheme.typography.bodyMedium)
                val weights = stringResource(Res.string.about_voices_weights_link)
                val code = stringResource(Res.string.about_voices_code_link)
                val notice = stringResource(Res.string.about_voices_notice_link)
                Link(weights) { reading = weights to Licence.SUPERTONIC_WEIGHTS }
                Link(code) { reading = code to Licence.SUPERTONIC_CODE }
                Link(notice) { reading = notice to Licence.SUPERTONIC_NOTICE }

                Heading(stringResource(Res.string.about_parts_heading))
                PARTS.forEach { p ->
                    val licence = stringResource(p.licence)
                    Column(
                        Modifier.fillMaxWidth().let { m -> p.text?.let { t -> m.clickable(role = Role.Button) { reading = p.name to t } } ?: m }
                            .padding(vertical = 4.dp),
                    ) {
                        Text(p.name, style = MaterialTheme.typography.bodyLarge)
                        Text(stringResource(p.what) + " · " + licence, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun Heading(text: String) {
    HorizontalDivider(Modifier.padding(top = 8.dp))
    SectionLabel(text)
}

@Composable
private fun Link(text: String, onClick: () -> Unit) {
    Text(
        text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.clickable(role = Role.Button, onClick = onClick).padding(vertical = 6.dp),
    )
}

/** A bundled licence, in full. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalResourceApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun LicenceText(title: String, licence: Licence, onBack: () -> Unit) {
    androidx.compose.ui.backhandler.BackHandler(onBack = onBack)
    val text by produceState("", licence) { value = Res.readBytes(licence.file).decodeToString() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, Modifier.semantics { heading() }, maxLines = 1) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(painterResource(Res.drawable.ic_arrow_back), stringResource(Res.string.action_back)) } },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            Text(
                text, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
            )
        }
    }
}

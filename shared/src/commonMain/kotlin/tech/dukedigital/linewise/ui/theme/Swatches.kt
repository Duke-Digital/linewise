package tech.dukedigital.linewise.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.resources.*

/**
 * A colour swatch that never relies on sight alone: long-press shows [label] (a name and
 * code) in a tooltip, screen readers say it, and the selected one has a ring and a check mark.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LabelledSwatch(color: Color, selected: Boolean, label: String, size: Dp = 40.dp, onClick: () -> Unit) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        Box(
            Modifier.size(size)
                .border(if (selected) BorderStroke(3.dp, MaterialTheme.colorScheme.onSurface) else BorderStroke(0.dp, Color.Transparent), CircleShape)
                .padding(5.dp)
                .background(color, CircleShape)
                .clickable(role = Role.RadioButton, onClick = onClick)
                .semantics { contentDescription = label; this.selected = selected },
            contentAlignment = Alignment.Center,
        ) {
            if (selected) Icon(
                painterResource(Res.drawable.ic_check), contentDescription = null,
                tint = if (color.luminance() > 0.4f) Color.Black else Color.White,
                modifier = Modifier.size(size * 0.45f),
            )
        }
    }
}

/** The plain name of a colour, for labels. */
@Composable
fun colourName(n: ColourName): String = stringResource(
    when (n) {
        ColourName.RED -> Res.string.colour_red
        ColourName.ORANGE -> Res.string.colour_orange
        ColourName.BROWN -> Res.string.colour_brown
        ColourName.YELLOW -> Res.string.colour_yellow
        ColourName.OLIVE -> Res.string.colour_olive
        ColourName.GREEN -> Res.string.colour_green
        ColourName.TEAL -> Res.string.colour_teal
        ColourName.CYAN -> Res.string.colour_cyan
        ColourName.BLUE -> Res.string.colour_blue
        ColourName.INDIGO -> Res.string.colour_indigo
        ColourName.PURPLE -> Res.string.colour_purple
        ColourName.MAGENTA -> Res.string.colour_magenta
        ColourName.PINK -> Res.string.colour_pink
        ColourName.MAUVE -> Res.string.colour_mauve
        ColourName.GREY -> Res.string.colour_grey
    },
)

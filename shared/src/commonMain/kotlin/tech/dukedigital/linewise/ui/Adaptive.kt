package tech.dukedigital.linewise.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Widths for tablets, landscape and unfolded phones, from Material's window size classes:
 * medium from 600 dp, expanded from 840 dp. Text is capped at a readable measure and centred, with the margins still
 * part of the scrolling list so a swipe anywhere scrolls.
 */
object Adaptive {
    /** From here the window is "medium": two columns of library cards, side-by-side lanes. */
    val MEDIUM: Dp = 600.dp
    /** From here the window is "expanded": the reader's outline stays open beside the script. */
    val EXPANDED: Dp = 840.dp
    /** The script's text and other reading: about 75 characters of body text a line. */
    val READING: Dp = 720.dp
    /** Lists of settings and controls. */
    val FORM: Dp = 640.dp
    /** A library card is at least this wide, so a phone has one column and a tablet two or three. */
    val CARD: Dp = 340.dp

    /** The side padding that centres content at most [max] wide in [available], and never less than [min]. */
    fun side(available: Dp, max: Dp, min: Dp = 0.dp): Dp = maxOf(min, (available - max) / 2)

    /** The window's width. */
    @Composable
    fun windowWidth(): Dp = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }

    /** A full-width list's side padding: [min] on a phone, more on a wide window so its content is at most [max]. */
    @Composable
    fun margin(max: Dp, min: Dp = 16.dp): Dp = side(windowWidth(), max, min)
}

/** At most [max] wide, centred in the space given. */
fun Modifier.centredWidth(max: Dp): Modifier = wrapContentWidth().widthIn(max = max).fillMaxWidth()

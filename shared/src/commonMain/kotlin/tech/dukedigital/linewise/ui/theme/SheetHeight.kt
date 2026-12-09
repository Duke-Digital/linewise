package tech.dukedigital.linewise.ui.theme

import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

/**
 * Caps a bottom sheet's scrolling content below the window's height, so the sheet stops short of the top and the
 * content scrolls inside it. In Material 3 1.12.0-alpha03, a sheet whose content was just taller than the screen
 * (the settings sheet on the S24 Ultra, by 17 px) could be dragged up into a state where its offset and its
 * content's scroll fought each frame, after which nothing in it took a tap until it was closed (traced 2026-12-02).
 * Kept on Material 3 1.13 (2026-12-03): the bug needed a real finger drag to show, so a fix could not be confirmed here.
 */
@Composable
fun Modifier.sheetContentHeight(fraction: Float = 0.85f): Modifier {
    val windowHeight = LocalWindowInfo.current.containerSize.height
    val max = with(LocalDensity.current) { (windowHeight * fraction).toDp() }
    return heightIn(max = max)
}

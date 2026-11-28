package com.poyal.perilog

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.poyal.perilog.ui.dark
import com.poyal.perilog.ui.light
import androidx.compose.material3.ColorScheme
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeContrastTest {
    private fun ratio(a: Color, b: Color): Double {
        val x = a.luminance().toDouble(); val y = b.luminance().toDouble()
        return (maxOf(x, y) + .05) / (minOf(x, y) + .05)
    }
    @Test fun darkReadingAndInteractivePairsHaveRequiredContrast() = checkPalette(dark)
    @Test fun lightReadingAndInteractivePairsHaveRequiredContrast() = checkPalette(light)

    private fun checkPalette(palette: ColorScheme) = with(palette) {
        val text = listOf(onBackground to background, onSurface to surface,
            onSurfaceVariant to surface, onSurfaceVariant to background,
            onPrimary to primary, primary to surface, secondary to surface,
            onPrimaryContainer to primaryContainer, onErrorContainer to errorContainer,
            error to surface, onError to error, onSecondaryContainer to secondaryContainer)
        text.forEach { (fg, bg) -> assertTrue("Text $fg on $bg: ${ratio(fg,bg)}", ratio(fg,bg) >= 4.5) }
        for (bg in listOf(surfaceContainerLowest, surface)) {
            assertTrue("Outline $outline on $bg: ${ratio(outline,bg)}", ratio(outline,bg) >= 3)
        }
    }
}

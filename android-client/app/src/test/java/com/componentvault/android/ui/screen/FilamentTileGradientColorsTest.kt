package com.componentvault.android.ui.screen

import androidx.compose.ui.graphics.Color
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FilamentTileGradientColorsTest {
    @Test
    fun singleColorUsesTwoEqualStopsSoComposeBrushDoesNotThrow() {
        val color = Color(0xFF22AA88)
        val stops = filamentTileGradientColors(listOf(color))
        assertEquals(2, stops.size)
        assertEquals(color, stops[0])
        assertEquals(color, stops[1])
    }

    @Test
    fun emptyColorListFallsBackToSolidWhite() {
        val stops = filamentTileGradientColors(emptyList())
        assertEquals(2, stops.size)
        assertEquals(Color.White, stops[0])
        assertEquals(Color.White, stops[1])
    }

    @Test
    fun realGradientStopsArePreserved() {
        val colors = listOf(Color.Red, Color.Green, Color.Blue)
        assertEquals(colors, filamentTileGradientColors(colors))
        assertTrue(filamentTileGradientColors(colors).size >= 2)
    }
}

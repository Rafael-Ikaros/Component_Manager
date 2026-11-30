package com.componentvault.android.ui.screen

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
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

    @Test
    fun remainingWeightIsDisplayedAsPercentageOfInitialWeight() {
        assertEquals("25.0%", filamentRemainingPercentage("250", "1000"))
        assertEquals("0.0%", filamentRemainingPercentage("0", "1000"))
        assertEquals("100.0%", filamentRemainingPercentage("1000", "1000"))
    }

    @Test
    fun remainingFractionTracksTheIndividualSpoolAndStaysWithinGaugeBounds() {
        assertEquals(0.25f, filamentRemainingFraction("250", "1000")!!, 0.0001f)
        assertEquals(0f, filamentRemainingFraction("0", "1000")!!, 0.0001f)
        assertEquals(1f, filamentRemainingFraction("1000", "1000")!!, 0.0001f)
        assertEquals(1f, filamentRemainingFraction("1200", "1000")!!, 0.0001f)
        assertEquals(null, filamentRemainingFraction("-1", "1000"))
        assertEquals(null, filamentRemainingFraction("100", "0"))
    }

    @Test
    fun progressTrackSwitchesLuminanceAgainstDarkAndLightSpools() {
        val lightTrackForDarkSpool = filamentProgressTrackColor(Color(0xFF111111))
        val darkTrackForLightSpool = filamentProgressTrackColor(Color(0xFFFF8800))
        assertTrue(lightTrackForDarkSpool.luminance() > 0.7f)
        assertTrue(darkTrackForLightSpool.luminance() < 0.1f)
        assertTrue(lightTrackForDarkSpool != Color(0xFF111111))
        assertTrue(darkTrackForLightSpool != Color(0xFFFF8800))
    }

    @Test
    fun invalidInitialWeightOrRemainingWeightUsesPlaceholder() {
        assertEquals("--", filamentRemainingPercentage("250", "0"))
        assertEquals("--", filamentRemainingPercentage("250", "not-a-number"))
        assertEquals("--", filamentRemainingPercentage("-1", "1000"))
    }
}

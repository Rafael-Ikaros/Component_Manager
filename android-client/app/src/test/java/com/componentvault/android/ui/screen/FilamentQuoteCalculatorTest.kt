package com.componentvault.android.ui.screen

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FilamentQuoteCalculatorTest {
    @Test
    fun defaultQuoteMatchesReferenceCostModel() {
        val result = calculateSpoolQuote(
            config = QuoteConfig(),
            grams = 100.0,
            pricePerGramMilliYuan = 67.0, // ¥0.067/g
            hours = 2.0,
            model = "其他机型", // configured fallback: 110 W
            colorCount = 1,
            plates = 1,
            nozzleMultiplier = 1.0,
            timeMultiplier = 1.0,
        )

        assertEquals(670L, result.material)
        assertEquals(22L, result.electricity)
        assertEquals(100L, result.depreciation)
        assertEquals(0L, result.multicolor)
        assertEquals(1_584L, result.markedUp)
        assertEquals(200L, result.service)
        assertEquals(0L, result.shipping)
        assertEquals(1_784L, result.total)
    }

    @Test
    fun multicolorWasteAndAdditionalFeesAreIncluded() {
        val config = QuoteConfig(
            multicolorWaste = 0.15,
            multicolorSurchargeCents = 50,
            otherFees = listOf(
                QuoteFee("每盘处理费", FeeUnit.PLATE, 30, FeeTarget.QUOTE),
                QuoteFee("包装费", FeeUnit.ORDER, 80, FeeTarget.BOTH),
                QuoteFee("成本项", FeeUnit.ORDER, 900, FeeTarget.COST),
            ),
        )
        val result = calculateSpoolQuote(
            config, 100.0, 67.0, 1.0, "A1", 2, 3, 1.0, 1.0,
        )

        assertEquals(151L, result.multicolor)
        assertEquals(90L + 80L, result.extra)
        assertEquals(2_131L, result.total)
    }

    @Test
    fun minimumAndRoundingAreAppliedAfterQuoteFees() {
        val config = QuoteConfig(minimumOrderCents = 2_000, roundingCents = 500)
        val result = calculateSpoolQuote(
            config, 0.0, 67.0, 0.0, "其他机型", 1, 1, 1.0, 1.0,
        )
        assertEquals(2_000L, result.total)
    }

    @Test
    fun invalidMultipliersAreRejected() {
        assertFailsWith<IllegalArgumentException> {
            calculateSpoolQuote(QuoteConfig(), 100.0, 67.0, 2.0, "A1", 1, 1, 0.0, 1.0)
        }
    }
}

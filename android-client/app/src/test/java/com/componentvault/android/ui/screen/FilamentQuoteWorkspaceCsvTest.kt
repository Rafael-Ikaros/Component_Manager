package com.componentvault.android.ui.screen

import org.junit.Test
import kotlin.test.assertEquals

class FilamentQuoteWorkspaceCsvTest {
    @Test
    fun csvCellsEscapeCommasQuotesAndLineBreaks() {
        assertEquals("\"PLA, Matte\"", quoteCsvCell("PLA, Matte"))
        assertEquals("\"A\"\"B\"", quoteCsvCell("A\"B"))
        assertEquals("\"line 1\nline 2\"", quoteCsvCell("line 1\nline 2"))
    }

    @Test
    fun csvRowsJoinEscapedCellsWithoutLosingChineseText() {
        assertEquals("\"项目一\",\"备注, 含逗号\",\"Q-001\"", quoteCsvLine(listOf("项目一", "备注, 含逗号", "Q-001")))
    }
}

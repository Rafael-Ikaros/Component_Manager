package com.componentvault.android.ui.screen

import android.app.Application
import android.graphics.Bitmap
import com.componentvault.android.R
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class FeatureLocalizationTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun text(language: String) = FeatureText.forLanguage(context, language)

    @Test fun allMigratedResourcesHaveBothLanguagesAndValidPlaceholders() {
        val ids = R.string::class.java.fields.filter { it.name.startsWith("feature_") }.map { it.getInt(null) }
        for (id in ids) {
            val english = text("en").get(id)
            val chinese = text("zh-CN").get(id)
            assertFalse(english.any { it in '一'..'鿿' }, english)
            assertTrue(chinese.any { it in '一'..'鿿' }, chinese)
            val placeholders = Regex("%[0-9]+" + Regex.escape(36.toChar().toString()) + "s")
            assertEquals(placeholders.findAll(chinese).map { it.value }.toList(),
                placeholders.findAll(english).map { it.value }.toList(), english)
            if (placeholders.containsMatchIn(english)) {
                assertTrue(text("en").get(id, "A", "B", "C").isNotBlank())
                assertTrue(text("zh-CN").get(id, "A", "B", "C").isNotBlank())
            }
        }
    }

    @Test fun builtInUnitsPathsAndReasonsFollowLocaleWithoutChangingCustomData() {
        val en = text("en")
        val zh = text("zh-CN")
        assertEquals("pcs", en.displayUnit("件"))
        assertEquals("件", zh.displayUnit("件"))
        assertEquals("箱", en.displayUnit("箱"))
        assertEquals("Filament warehouse / 我的品牌 / PLA", en.displayGroupPath("耗材仓库 / 我的品牌 / PLA"))
        assertEquals("Parts warehouse / 零件仓库", en.displayGroupPath("零件仓库 / 零件仓库"))
        assertEquals("Initial parts stock", en.displayStockReason("零件初始入库"))
        assertEquals("零件初始入库", zh.displayStockReason("Initial parts stock"))
        assertEquals("客户备注", en.displayStockReason("客户备注"))
    }

    @Test fun existingPartsMovementsKeepTheirQuantitiesAndTranslateUnits() {
        val base = com.componentvault.android.model.StockMovementRecord(
            id = "m", componentId = "p", componentSku = "", componentName = "Part",
            movementType = "outbound", quantity = 3, reason = "", note = "",
            happenedAt = "", updatedAt = "", deleted = false,
            inventoryType = "misc", quantityText = "3", quantityUnit = "件",
        )
        assertEquals("-3 pcs", text("en").movementQuantity(base))
        assertEquals("-3 件", text("zh-CN").movementQuantity(base))
        val transfer = base.copy(movementType = "adjustment", quantityText = "0", reason = "零件分类转移")
        assertEquals("Parts category transfer", text("en").movementQuantity(transfer))
        assertEquals("Parts category transfer", text("en").movementQuantity(transfer.copy(reason = "Parts category transfer")))
    }

    private fun document(shippingTitle: String = "运费", note: String = "") = JSONObject()
        .put("quoteIds", JSONArray().put("Q-TEST"))
        .put("projectId", "P-TEST")
        .put("projectName", "Demo project")
        .put("generatedAt", 1730000000000L)
        .put("quotes", JSONArray().put(JSONObject()
            .put("id", "Q-TEST").put("material", "PLA Basic").put("grams", "100")
            .put("hours", "2").put("plates", "1").put("breakdownAvailable", true)
            .put("materialCents", 670).put("electricityCents", 30)
            .put("depreciationCents", 100).put("multicolorCents", 0)
            .put("markedUpCents", 1000).put("serviceCents", 200)
            .put("shippingCents", 500).put("extraCents", 300).put("total", 2000)
            .put("note", note)
            .put("extras", JSONArray().put(JSONObject().put("title", shippingTitle).put("amount", "3")))))

    @Test fun englishReceiptUsesEnglishLabelsAndKeepsUserNotes() {
        val blocks = QuoteReceiptPng.buildBlocks(document(note = "客户中文备注"), text("en"))
        val strings = blocks.flatMap {
            when (it) {
                is QuoteReceiptPng.Block.Paragraph -> listOf(it.text)
                is QuoteReceiptPng.Block.Row -> listOf(it.label, it.value)
                QuoteReceiptPng.Block.Divider -> emptyList()
            }
        }
        assertTrue(strings.contains("3D Print Quote Receipt"))
        assertTrue(strings.contains("Q-TEST: 客户中文备注"))
        assertFalse(strings.filterNot { it.contains("客户中文备注") }.any { value -> value.any { it in '一'..'鿿' } })
        assertTrue(QuoteReceiptPng.buildBlocks(document(), text("zh-CN")).any {
            it is QuoteReceiptPng.Block.Paragraph && it.text == "3D 打印报价凭证"
        })
    }

    @Test fun shippingIsCountedOnceForBothOldChineseAndNewEnglishQuotes() {
        val old = QuoteReceiptPng.buildBlocks(document("运费"), text("en"))
        val translated = QuoteReceiptPng.buildBlocks(document("Shipping"), text("en"))
        assertEquals(old, translated)
        val shipping = old.filterIsInstance<QuoteReceiptPng.Block.Row>().filter { it.label == "Shipping" }
        assertEquals(1, shipping.size)
        assertEquals("¥8.00", shipping.single().value)
        assertEquals("¥20.00", old.filterIsInstance<QuoteReceiptPng.Block.Row>().single { it.label == "Quote total" }.value)
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun renderBothReceiptLanguages() {
        val folder = File("build/reports/ui-screenshots").apply { mkdirs() }
        for (language in listOf("en", "zh-CN")) {
            val bitmap = QuoteReceiptPng.renderBase(document(), text(language))
            assertEquals(960, bitmap.width)
            assertTrue(bitmap.height >= 1600)
            File(folder, "quote-receipt-$language.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bitmap.recycle()
        }
    }

    @Test fun languageSnapshotIsIndependentOfSystemLocale() {
        val oldLocale = Locale.getDefault()
        try {
            val en = text("en")
            Locale.setDefault(Locale.SIMPLIFIED_CHINESE)
            assertEquals("Filament", en.get(R.string.navigation_filament))
            assertEquals("零件库存", text("zh-CN").get(R.string.navigation_parts))
            val result = QuoteReceiptPng.verifyPng(byteArrayOf(1, 2).inputStream(), en)
            assertFalse(result.message.any { it in '一'..'鿿' })
        } finally { Locale.setDefault(oldLocale) }
    }
}

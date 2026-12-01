package com.componentvault.android.data

import com.componentvault.android.model.ComponentLabelSeed
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ComponentLabelCodecTest {
    private val seed = ComponentLabelSeed(
        sku = "C7430468",
        name = "1x2P 间距:1.25mm 卧贴",
        category = "Connector",
        packageName = "SMD,P=1.25mm",
        location = "Drawer-A1",
        quantity = 300,
        minStock = 60,
        model = "ZX-MX1.25-2PWT",
        brand = "Megastar",
    )

    @Test
    fun compactQrPayloadRoundTripsFor10x40Labels() {
        val payload = requireNotNull(ComponentLabelCodec.buildQrPayload(seed, ComponentLabelTemplate.Qr10x40))

        assertEquals(ComponentLabelPayloadMode.CompactOffline, payload.mode)
        assertTrue(payload.rawValue.startsWith("cvl3|"))

        val parsed = assertNotNull(ComponentLabelCodec.parseScannedPayload(payload.rawValue))
        assertEquals(seed.sku, parsed.sku)
        assertEquals("", parsed.name)
        assertEquals("", parsed.packageName)
        assertEquals(seed.quantity, parsed.suggestedQuantity)
    }

    @Test
    fun standardWarehousePayloadStillParses() {
        val payload = requireNotNull(ComponentLabelCodec.buildQrPayload(seed, ComponentLabelTemplate.Qr30x40))

        assertEquals(ComponentLabelPayloadMode.StandardWarehouse, payload.mode)
        assertTrue(payload.rawValue.contains("\"fmt\":\"component-vault-label\""))

        val parsed = assertNotNull(ComponentLabelCodec.parseScannedPayload(payload.rawValue))
        assertEquals(seed.location, parsed.notes.first().removePrefix("Warehouse location: ").removePrefix("仓位："))
    }

    @Test
    fun jlcSourcesKeepCompatiblePayloadFor30x40() {
        val jlcSeed = seed.copy(
            sourceLabel = "JLC package QR",
            rawPayload = "{on:SO25020715054,pc:C30926,pm:0603B104K500NT,qty:300}",
        )

        val payload = requireNotNull(ComponentLabelCodec.buildQrPayload(jlcSeed, ComponentLabelTemplate.Qr30x40))

        assertEquals(ComponentLabelPayloadMode.JlcCompatible, payload.mode)
        assertTrue(payload.rawValue.startsWith("{on:"))
    }

    @Test
    fun filamentLabelQrContainsOnlyInventoryIdentityAndTextOnlyShowsBrandMaterialAndColor() {
        val filament = seed.copy(
            sku = "RFID:04AABBCC",
            name = "PLA Basic",
            category = "耗材",
            packageName = "PLA Basic",
            quantity = 920,
            minStock = 100,
            brand = "Bambu Lab",
            color = "哑光黑",
            sourceLabel = "耗材库存",
            rawPayload = "component-vault://typed-inventory/filament/filament-123",
        )
        val qr = requireNotNull(ComponentLabelCodec.buildQrPayload(filament, ComponentLabelTemplate.Qr30x40))
        assertEquals("component-vault://typed-inventory/filament/filament-123", qr.rawValue)
        val text = ComponentLabelRenderer.buildTextLabelContent(filament)
        assertEquals("Bambu Lab | PLA Basic | 哑光黑", text)
        assertTrue(!text.contains("920"))
        assertTrue(!text.contains("RFID"))
        assertTrue(!text.contains("QTY"))
        assertTrue(!text.contains("SKU"))
    }

    @Test
    fun legacyCompactPayloadStillParsesForBackwardCompatibility() {
        val parsed = assertNotNull(
            ComponentLabelCodec.parseScannedPayload(
                "cvl2|C7430468|1x2P%20PicoBlade|Connector|SMD%2CP%3D1.25mm|ZX-MX1.25-2PWT|Megastar|300",
            ),
        )

        assertEquals("C7430468", parsed.sku)
        assertEquals("1x2P PicoBlade", parsed.name)
        assertEquals("SMD,P=1.25mm", parsed.packageName)
        assertEquals(300, parsed.suggestedQuantity)
    }
}

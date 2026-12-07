package com.componentvault.android.ui.screen

import com.componentvault.android.data.WarehouseTreeRepository.GroupOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TypedInventoryFilterSemanticsTest {
    @Test fun searchNormalizesFullWidthSkuAndCase() {
        kotlin.test.assertEquals("sku-a15", normalizeTypedInventorySearch("ＳＫＵ－Ａ１５"))
    }

    private val bambuPetg = GroupOption(
        id = "bambu-petg", parentId = "brand-bambu", firstLevelName = "Bambu Lab",
        leafName = "PETG Basic", path = "耗材仓库 / Bambu Lab / PETG Basic",
    )
    private val esunPetg = GroupOption(
        id = "esun-petg", parentId = "brand-esun", firstLevelName = "eSUN",
        leafName = "PETG Basic", path = "耗材仓库 / eSUN / PETG Basic",
    )
    private val bambuPla = GroupOption(
        id = "bambu-pla", parentId = "brand-bambu", firstLevelName = "Bambu Lab",
        leafName = "PLA Basic", path = "耗材仓库 / Bambu Lab / PLA Basic",
    )
    private val unusedEsunAbs = GroupOption(
        id = "esun-abs", parentId = "brand-esun", firstLevelName = "eSUN",
        leafName = "ABS", path = "耗材仓库 / eSUN / ABS",
    )
    private val unusedPolymakerPla = GroupOption(
        id = "polymaker-pla", parentId = "brand-polymaker", firstLevelName = "Polymaker",
        leafName = "PLA", path = "耗材仓库 / Polymaker / PLA",
    )

    @Test
    fun filamentMaterialOptionsMergeSameMaterialAcrossBrands() {
        val options = typedInventoryChildFilterOptions(true, listOf(bambuPetg, esunPetg, bambuPla))

        assertEquals(listOf("PETG Basic", "PLA Basic"), options.map { it.leafName })
        assertEquals("PETG Basic", typedInventoryChildFilterKey(true, bambuPetg))
        assertEquals("PETG Basic", typedInventoryChildFilterKey(true, esunPetg))
        assertEquals("PETG Basic", typedInventoryChildFilterLabel(true, esunPetg))
    }

    @Test
    fun filamentBrandAndMaterialFiltersAreIndependentAndCombine() {
        // Material-only search includes every brand with that material.
        assertTrue(typedInventoryGroupMatchesFilters(true, bambuPetg, "", "PETG Basic"))
        assertTrue(typedInventoryGroupMatchesFilters(true, esunPetg, "", "PETG Basic"))
        assertFalse(typedInventoryGroupMatchesFilters(true, bambuPla, "", "PETG Basic"))

        // Brand + material narrows the result, while the child value remains usable
        // after switching the parent brand filter.
        assertTrue(typedInventoryGroupMatchesFilters(true, bambuPetg, "brand-bambu", "PETG Basic"))
        assertFalse(typedInventoryGroupMatchesFilters(true, esunPetg, "brand-bambu", "PETG Basic"))
        assertTrue(typedInventoryGroupMatchesFilters(true, esunPetg, "brand-esun", "PETG Basic"))
    }

    @Test
    fun filamentFilterOptionsOnlyIncludeBrandsAndMaterialsUsedByCurrentStock() {
        val groups = listOf(bambuPetg, esunPetg, bambuPla, unusedEsunAbs, unusedPolymakerPla)
        val parents = listOf(
            "brand-bambu" to "Bambu Lab",
            "brand-esun" to "eSUN",
            "brand-polymaker" to "Polymaker",
        )
        val currentStockGroupIds = setOf("bambu-petg", "esun-petg")

        val visibleBrands = typedInventoryExistingParentFilterOptions(parents, groups, currentStockGroupIds)
        val visibleMaterialGroups = typedInventoryExistingChildFilterGroups(true, groups, currentStockGroupIds)
        val visibleMaterials = typedInventoryChildFilterOptions(true, visibleMaterialGroups)

        assertEquals(listOf("Bambu Lab", "eSUN"), visibleBrands.map { it.second })
        assertEquals(listOf("PETG Basic"), visibleMaterials.map { it.leafName })
        assertTrue(visibleBrands.none { it.second == "Polymaker" })
        assertTrue(visibleMaterials.none { it.leafName == "ABS" || it.leafName == "PLA" })
    }

    @Test
    fun typedFilterOptionsAreRefreshedFromStockWithoutChangingPartsTreeBehavior() {
        val groups = listOf(bambuPetg, esunPetg, unusedEsunAbs)
        val parents = listOf("brand-bambu" to "Bambu Lab", "brand-esun" to "eSUN")

        val remainingStockIds = setOf("bambu-petg")
        assertEquals(
            listOf("Bambu Lab"),
            typedInventoryExistingParentFilterOptions(parents, groups, remainingStockIds).map { it.second },
        )
        assertEquals(
            listOf("PETG Basic"),
            typedInventoryChildFilterOptions(
                true,
                typedInventoryExistingChildFilterGroups(true, groups, remainingStockIds),
            ).map { it.leafName },
        )

        // Part shelf/slot choices continue to follow the configured warehouse tree.
        assertEquals(groups, typedInventoryExistingChildFilterGroups(false, groups, remainingStockIds))
    }

    @Test
    fun partsKeepUniqueStorageSlotIdsAndCombineWithShelf() {
        val shelfA = GroupOption("slot-a", "shelf-a", "A 架", "1 层", "零件仓库 / A 架 / 1 层")
        val shelfB = GroupOption("slot-b", "shelf-b", "B 架", "1 层", "零件仓库 / B 架 / 1 层")
        val options = typedInventoryChildFilterOptions(false, listOf(shelfA, shelfB))

        assertEquals(listOf("slot-a", "slot-b"), options.map { typedInventoryChildFilterKey(false, it) })
        assertEquals("零件仓库 / A 架 / 1 层", typedInventoryChildFilterLabel(false, shelfA))
        assertTrue(typedInventoryGroupMatchesFilters(false, shelfA, "shelf-a", "slot-a"))
        assertFalse(typedInventoryGroupMatchesFilters(false, shelfB, "shelf-a", "slot-a"))
        assertTrue(typedInventoryGroupMatchesFilters(false, shelfB, "shelf-b", "slot-b"))
    }
}

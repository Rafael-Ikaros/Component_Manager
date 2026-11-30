package com.componentvault.android.ui.screen

import com.componentvault.android.data.WarehouseTreeRepository.GroupOption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TypedInventoryFilterSemanticsTest {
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

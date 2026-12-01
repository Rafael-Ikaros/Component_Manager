package com.componentvault.android.ui.screen

import android.content.Context
import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import java.util.Locale
import com.componentvault.android.R
import com.componentvault.android.model.StockMovementRecord

/** A configuration snapshot that can also be used by IO callbacks and PNG rendering. */
internal class FeatureText(context: Context) {
    private val localizedContext = context.createConfigurationContext(Configuration(context.resources.configuration))
    val languageTag: String = localizedContext.resources.configuration.locales[0].toLanguageTag()

    fun get(@StringRes resource: Int, vararg args: Any?): String =
        if (args.isEmpty()) localizedContext.getString(resource)
        else localizedContext.getString(resource, *args)

    fun displayUnit(unit: String): String =
        if (unit == "件") get(R.string.feature_pcs_50) else unit

    fun displayGroupPath(path: String): String = path.split(" / ").mapIndexed { index, segment ->
        if (index != 0) return@mapIndexed segment
        val it = segment
        if (languageTag.startsWith("zh")) it else when (it) {
            "耗材仓库" -> get(R.string.warehouse_filament)
            "零件仓库" -> get(R.string.warehouse_parts)
            "元件仓库", "立创元器件库" -> get(R.string.warehouse_components)
            else -> it
        }
    }.joinToString(" / ")

    fun displayStockReason(reason: String): String = when (reason) {
        "零件分类转移", "Parts category transfer" -> get(R.string.feature_parts_category_transfer_18)
        "RFID 批量导入初始入库", "Initial stock from batch RFID import" -> get(R.string.feature_initial_stock_from_batch_rfid_import_40)
        "初始耗材入库", "Initial filament stock" -> get(R.string.feature_initial_filament_stock_44)
        "编辑耗材调整余量", "Remaining weight adjusted when editing filament" -> get(R.string.feature_remaining_weight_adjusted_when_editing_filament_45)
        "零件初始入库", "Initial parts stock" -> get(R.string.feature_initial_parts_stock_51)
        "耗材库存变动", "Filament stock change" -> get(R.string.feature_filament_stock_change_55)
        "零件库存变动", "Parts stock change" -> get(R.string.feature_parts_stock_change_58)
        "耗材使用消耗", "Filament use" -> get(R.string.feature_filament_use_127)
        "耗材余量调整", "Filament weight adjustment" -> get(R.string.feature_filament_weight_adjustment_135)
        "零件出库", "Parts stock out" -> get(R.string.feature_parts_stock_out_148)
        "零件入库", "Parts stock in" -> get(R.string.feature_parts_stock_in_151)
        "零件库存调整", "Parts stock adjustment" -> get(R.string.feature_parts_stock_adjustment_152)
        else -> reason
    }

    fun movementQuantity(movement: StockMovementRecord): String? {
        val label = movement.typedQuantityLabel ?: return null
        if (label == "分类转移") return get(R.string.feature_parts_category_transfer_18)
        val unit = movement.quantityUnit.orEmpty()
        return if (unit == "件" && label.endsWith(" $unit")) label.removeSuffix(unit) + displayUnit(unit) else label
    }

    companion object {
        fun forLanguage(context: Context, languageTag: String): FeatureText {
            val configuration = Configuration(context.resources.configuration).apply {
                setLocale(Locale.forLanguageTag(languageTag))
            }
            return FeatureText(context.createConfigurationContext(configuration))
        }
    }
}

@Composable
internal fun rememberFeatureText(): FeatureText {
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    return remember(context, configuration) { FeatureText(context.createConfigurationContext(Configuration(configuration))) }
}

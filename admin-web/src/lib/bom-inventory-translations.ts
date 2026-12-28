import type { Translator } from "./i18n.tsx";

const bomServerTranslations = {
  "工作表没有表头。": "The worksheet has no header row.",
  "BOM 必须包含数量列，以及料号、型号或名称列之一。": "Include a quantity column and at least one SKU, model or name column in the BOM.",
  "BOM 数据行超过 5000 行限制。": "The BOM exceeds the limit of 5,000 data rows.",
  "没有可用的 BOM 需求行。": "The BOM has no usable lines.",
  "无法读取 BOM；请检查 CSV 格式和 UTF-8 编码。": "Could not read the BOM. Check the CSV format and UTF-8 encoding.",
  "BOM 文件超过 32 MiB 限制。": "BOM file exceeds the 32 MiB limit.",
  "无法读取 BOM 工作簿。": "Unable to read the BOM workbook.",
  "支持的 BOM 格式为 .xlsx、.xlsm 和 .csv。": "Supported BOM formats are .xlsx, .xlsm and .csv.",
  "仓库访问范围已变更。请重新加载 BOM 工作区并预览。": "Warehouse access changed; reload the BOM workspace and preview again.",
  "该请求编号已用于另一笔 BOM 出库。": "request_id was already used for a different BOM issue.",
  "BOM 包含未匹配行或库存不足。请刷新预览后再出库。": "BOM has unmatched lines or insufficient stock. Refresh the preview before issuing.",
  "出库时发现一个 BOM 元件已被移除。": "A BOM component was removed during issue.",
  "BOM 预览后库存已变更。请刷新预览并重新核对。": "Inventory changed after the BOM preview. Refresh and review again.",
  "BOM 需求超过可用库存。": "BOM demand exceeds available inventory.",
  "库位分配库存不足。": "Allocated inventory is insufficient.",
  "BOM 出库因库存数据冲突而失败。": "BOM issue failed due to an inventory data conflict.",
} as const;

export const bomInventoryTranslations = {
  ...bomServerTranslations,
  "第 {row} 行数量必须是正整数且不超过 {maximum}。": "Quantity on row {row} must be a positive integer up to {maximum}.",
  "第 {row} 行 BOM 字段超出限制。": "A BOM field on row {row} exceeds its limit.",
  "物理库位": "Physical location",
  "料号、名称、品牌、参数、封装或库位": "SKU, name, brand, specification, package or location",
  "元件种类": "Component type",
  "请选择元件种类和对应封装。": "Select a component type and its package.",
  "按规格生成名称": "Suggest name from specifications",
  "规格不足，请手动填写名称。": "Enter a name when specifications are unavailable.",
  "无法生成名称。": "Unable to suggest a name.",
  "无法确认当前库存范围，请重新加载页面。": "Could not verify the current inventory scope. Reload the page.",
  "正在确认当前库存范围…": "Verifying the current inventory scope…",
  "新项目": "New project",
  "搜索库存元件": "Search stock components",
  "料号、型号、名称或封装": "SKU, model, name or package",
  "关闭": "Close",
  "正在搜索…": "Searching…",
  "没有找到库存元件。": "No stock components found.",
  "有多条精确匹配，请核对后选择。": "Several components match exactly. Review them and select one.",
  "库存 {count}": "In stock: {count}",
  "库位名称不可用": "Location name unavailable",
  "未知库位": "Unknown location",
  "正在加载库位…": "Loading location…",
  "已识别 {count} 条 BOM 需求行。": "BOM lines imported: {count}.",
  "库存匹配预览已更新，尚未修改库存。": "Stock match preview updated. Inventory will change when you confirm the issue.",
  "服务端回执不完整，无法确认出库结果。": "The server returned an incomplete receipt. The stock issue is unconfirmed.",
  "BOM 预设已保存，可同步到其他设备。": "BOM preset saved. It can sync to other devices.",
  "已载入预设「{name}」。": "Loaded preset “{name}”.",
  "BOM 配料与出库": "BOM kitting and stock issue",
  "导入 BOM，匹配库存元件，查看库位和缺料。确认后可一次性出库。": "Import a BOM and match it against inventory. Review locations and shortages before issuing stock in one batch.",
  "操作失败": "Action failed",
  "BOM 出库完成": "BOM stock issue complete",
  "已出库元件种类：{count}": "Component types issued: {count}",
  "生成库存流水：{count}": "Stock movements recorded: {count}",
  "准备下一批": "Prepare next batch",
  "正在提交 BOM 出库": "Submitting BOM stock issue",
  "BOM 出库结果待确认": "BOM stock issue unconfirmed",
  "可以重试原出库请求并获取同一批次的结果。": "Retry the original request to retrieve the result for the same batch.",
  "重试原出库请求": "Retry original issue",
  "项目与 BOM 来源": "Project and BOM source",
  "支持 XLSX、XLSM 和 CSV，也可手工添加需求行或载入预设。": "Import XLSX, XLSM or CSV files, add lines manually or load a saved preset.",
  "项目名称": "Project name",
  "导入 BOM 文件": "Import BOM file",
  "BOM 需求行": "BOM lines",
  "有料号时按料号匹配。未填料号时，按型号和已填写的封装匹配。": "Matching uses the SKU if provided. Otherwise, it uses the model and any package specified.",
  "添加行": "Add line",
  "立创料号 / SKU": "LCSC part number / SKU",
  "名称 / 参数": "Name / specification",
  "电阻 10 kΩ": "10 kΩ resistor",
  "型号 / MPN": "Model / MPN",
  "更换库存元件": "Change stock component",
  "手动选料": "Select component",
  "恢复自动匹配": "Use automatic matching",
  "已有手动匹配，预览可核对元件。": "A component was selected manually. Run a preview to verify it.",
  "删除第 {count} 行": "Remove line {count}",
  "参考位号（可选）": "Reference designators (optional)",
  "将此 BOM 行标记为不参与出库": "Exclude this BOM line from stock issue",
  "生产套数和每套数量必须是有效的正整数。": "Enter valid positive integers for production sets and quantity per set.",
  "匹配库存并预览": "Preview stock matches",
  "预设名称": "Preset name",
  "保存预设": "Save preset",
  "库存匹配结果": "Stock match results",
  "匹配成功": "Matched",
  "未匹配": "Unmatched",
  "缺料行": "Lines with shortages",
  "需求": "Requirement",
  "匹配库存元件": "Matched stock component",
  "请求数量": "Required quantity",
  "可用数量": "Available quantity",
  "缺料": "Shortage",
  "已排除": "Excluded",
  "多条精确匹配，请手动选料": "Multiple exact matches. Select a component.",
  "之前选择的元件不存在，请重新选料": "The selected component is no longer available. Select another.",
  "选料": "Select component",
  "不出库": "Excluded",
  "确认出库时，系统会核对库存版本和数量，并在同一事务中提交全部库存变动。": "The system rechecks stock versions and quantities before committing all movements in one transaction.",
  "确认 BOM 批量出库": "Confirm BOM stock issue",
} as const;

const bomServerMessageKeys = Object.keys(bomServerTranslations) as (keyof typeof bomServerTranslations)[];

export function translateBomServerMessage(message: string, t: Translator): string {
  const key = bomServerMessageKeys.find((item) => item === message || bomServerTranslations[item] === message);
  if (key) return t(key);

  const quantityError = /^第 (\d+) 行数量必须是正整数且不超过 (\d+)。$/.exec(message);
  if (quantityError) {
    return t("第 {row} 行数量必须是正整数且不超过 {maximum}。")
      .replace("{row}", quantityError[1])
      .replace("{maximum}", quantityError[2]);
  }

  const fieldError = /^第 (\d+) 行 BOM 字段超出限制。$/.exec(message);
  if (fieldError) return t("第 {row} 行 BOM 字段超出限制。").replace("{row}", fieldError[1]);
  return message;
}

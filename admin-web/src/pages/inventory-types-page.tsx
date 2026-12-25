import { useEffect, useId, useLayoutEffect, useMemo, useRef, useState, type FormEvent, type MouseEventHandler, type ReactNode } from "react";
import { Archive, ImagePlus, RefreshCw, Trash2, X } from "lucide-react";
import { Link } from "react-router-dom";

import { ComponentPhoto } from "@/components/component-photo";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAdminResource } from "@/hooks/use-admin-resource";
import { useAuth } from "@/hooks/use-auth";
import { deleteJson, downloadInventoryPack, importInventoryPack, postJson, putJson } from "@/lib/api";
import { formatDateTime } from "@/lib/format";
import { formatCount, translateServerText, useI18n, type MessageKey } from "@/lib/i18n";
import { filamentBackground, filamentColors, localPhotoKey, remoteImageUrl } from "@/lib/inventory-media";
import {
  filamentClassification, filamentMovementName, filterOptions, inventoryLeaves, matchesInventoryQuery, typedInventoryAccess,
  type InventoryGroup, type InventoryLeaf,
} from "@/lib/typed-inventory";
import type { AdminSettingsResponse } from "@/lib/types";

type Filament = {
  id: string; group_id: string | null; material: string; brand: string; color_name: string;
  color_hex: string | null; color_stops_json?: string | null; min_stock_g?: string; diameter_mm: string;
  initial_weight_g: string; remaining_weight_g: string; spool_weight_g: string | null; sku: string | null; note: string | null;
};
type MiscItem = {
  id: string; sku: string | null; name: string; description: string | null; image_url: string | null;
  group_id: string | null; unit: string; quantity: number; min_stock: number;
};
type MovementType = "inbound" | "outbound" | "adjustment";
type DisplayMovementType = MovementType | "transfer";
type Movement = {
  id: string; item_id: string; item_name?: string | null; movement_type: MovementType;
  display_movement_type?: DisplayMovementType | null; source_location_name?: string | null;
  quantity: string; unit: string; reason: string; note?: string | null; happened_at: string;
};
type InventoryType = "filament" | "misc";
type InventoryDialog =
  | { type: "filament-editor"; item?: Filament }
  | { type: "part-editor"; item?: MiscItem }
  | { type: "movement"; id: string; name: string; unit: string; needsDestination: boolean }
  | { type: "archive"; id: string; name: string }
  | { type: "restore" };

const selectClass = "min-h-11 w-full rounded-md border bg-background px-3";
const unassignedFilter = "unassigned";
const emptyGroups: InventoryGroup[] = [];
const emptyFilaments: Filament[] = [];
const emptyParts: MiscItem[] = [];
const movementLabels = { inbound: "入库", outbound: "出库 / 消耗", adjustment: "调整 / 转移", transfer: "调拨" } as const;
const webMovementReasons = { inbound: "Web 入库", outbound: "Web 出库", adjustment: "库存调整 / 分类转移" } as const;

const builtInMovementReasons = new Map<string, MessageKey>([
  ...Object.values(webMovementReasons).map((reason): [string, MessageKey] => [reason, reason]),
  ["导入耗材初始入库", "导入耗材初始入库"],
  ["编辑耗材时调整余量", "编辑耗材时调整余量"],
  ["初始入库", "初始入库"],
]);

export function InventoryTypesPage({ initialTab = "filament" }: { initialTab?: InventoryType }) {
  const { session, identity } = useAuth();
  const { t, locale } = useI18n();
  const [showBackup, setShowBackup] = useState(false);
  const [dialog, setDialog] = useState<InventoryDialog | null>(null);
  const [query, setQuery] = useState("");
  const [brandFilter, setBrandFilter] = useState("");
  const [materialFilter, setMaterialFilter] = useState("");
  const [categoryFilter, setCategoryFilter] = useState("");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<MessageKey | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [restoreMode, setRestoreMode] = useState<"merge" | "replace">("merge");
  const [packFile, setPackFile] = useState<File | null>(null);
  const inFlight = useRef(false);
  const packInput = useRef<HTMLInputElement>(null);
  const pageTitle = useRef<HTMLHeadingElement>(null);
  const dialogOpener = useRef<HTMLButtonElement | null>(null);

  const isFilament = initialTab === "filament";
  const settings = useAdminResource<AdminSettingsResponse>("/admin-api/settings");
  const inventoryEnabled = settings.data?.web_inventory_enabled === true;
  const access = typedInventoryAccess(identity, inventoryEnabled);
  const canUseBackup = access.exportPack || access.restorePermission;
  const backupVisible = showBackup && canUseBackup;
  const groupsResource = useAdminResource<{ items: InventoryGroup[] }>(access.read ? "/admin-api/inventory/groups?inventory_type=misc" : null);
  const filaments = useAdminResource<{ items: Filament[] }>(access.read && isFilament ? "/admin-api/inventory/filaments" : null);
  const miscellaneous = useAdminResource<{ items: MiscItem[] }>(access.read && !isFilament ? "/admin-api/inventory/misc" : null);
  const movements = useAdminResource<{ items: Movement[] }>(access.read ? "/admin-api/inventory/movements?inventory_type=" + initialTab + "&limit=100" : null);
  const activeItems = isFilament ? filaments : miscellaneous;
  const groups = groupsResource.data?.items ?? emptyGroups;
  const filamentRows = filaments.data?.items ?? emptyFilaments;
  const partRows = miscellaneous.data?.items ?? emptyParts;
  const leaves = useMemo(() => inventoryLeaves(groups, isFilament ? "filament-warehouse-root" : "misc-warehouse-root"), [groups, isFilament]);
  const leafOptions = [...leaves.values()];
  const classifiedFilaments = useMemo(() => filamentRows.map((item) => ({ item, ...filamentClassification(item, leaves) })), [filamentRows, leaves]);
  const classifiedParts = useMemo(() => partRows.map((item) => ({ item, leaf: item.group_id ? leaves.get(item.group_id) : undefined })), [partRows, leaves]);
  const brands = filterOptions(classifiedFilaments.map(({ brand }) => brand), locale);
  const materials = filterOptions(classifiedFilaments.map(({ material }) => material), locale);
  const partCategories = new Map(classifiedParts.flatMap(({ leaf }) => leaf ? [[leaf.topId, leaf.topName] as const] : []));
  const hasUnassignedParts = classifiedParts.some(({ leaf }) => !leaf);
  const activeBrand = brands.includes(brandFilter) ? brandFilter : "";
  const activeMaterial = materials.includes(materialFilter) ? materialFilter : "";
  const activeCategory = partCategories.has(categoryFilter) || (categoryFilter === unassignedFilter && hasUnassignedParts) ? categoryFilter : "";
  const filamentsByBrand = new Map<string, (typeof classifiedFilaments)[number][]>();
  const partsByCategory = new Map<string, MiscItem[]>();
  for (const filament of classifiedFilaments) {
    const { item, brand, material, path } = filament;
    if ((!activeBrand || brand === activeBrand) && (!activeMaterial || material === activeMaterial)
      && matchesInventoryQuery(query, brand, material, path, item.brand, item.material, item.color_name, item.sku, item.note)) {
      const rows = filamentsByBrand.get(brand);
      if (rows) rows.push(filament);
      else filamentsByBrand.set(brand, [filament]);
    }
  }
  for (const { item, leaf } of classifiedParts) {
    const category = leaf?.topId ?? unassignedFilter;
    if ((!activeCategory || category === activeCategory) && matchesInventoryQuery(query, item.name, item.sku, item.description, leaf?.path)) {
      const rows = partsByCategory.get(category);
      if (rows) rows.push(item);
      else partsByCategory.set(category, [item]);
    }
  }
  const names = new Map<string, string>(isFilament
    ? classifiedFilaments.map(({ item, materialLabel }) => [item.id, filamentName(item, materialLabel)])
    : partRows.map((item) => [item.id, item.name]));
  const dialogVisible = dialog && (dialog.type === "archive" ? access.archive : dialog.type === "restore" ? access.restorePack : access.write);

  function refreshInventory() {
    return Promise.all([groupsResource.reload(), activeItems.reload(), movements.reload()]);
  }

  async function perform(action: () => Promise<unknown>, success: MessageKey, refresh = true): Promise<boolean> {
    if (inFlight.current) return false;
    inFlight.current = true;
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      await action();
      setMessage(success);
      if (refresh) await refreshInventory();
      return true;
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
      return false;
    } finally {
      inFlight.current = false;
      setBusy(false);
    }
  }

  function openDialog(value: InventoryDialog, trigger: HTMLButtonElement) {
    dialogOpener.current = trigger;
    setError(null);
    setDialog(value);
  }

  function closeDialog() {
    setError(null);
    setDialog(null);
  }

  function restoreDialogFocus() {
    const opener = dialogOpener.current;
    if (opener?.isConnected && !opener.disabled) opener.focus();
    else pageTitle.current?.focus();
  }

  async function saveFilament(payload: Record<string, unknown>, id?: string) {
    if (!session || !access.write) return;
    const success = await perform(() => id
      ? putJson(session, "/admin-api/inventory/filaments/" + encodeURIComponent(id), payload)
      : postJson(session, "/admin-api/inventory/filaments", payload), id ? "耗材信息已更新。" : "已导入一卷耗材。");
    if (success) closeDialog();
  }

  async function savePart(payload: Record<string, unknown>, id?: string) {
    if (!session || !access.write) return;
    const success = await perform(() => id
      ? putJson(session, "/admin-api/inventory/misc/" + encodeURIComponent(id), payload)
      : postJson(session, "/admin-api/inventory/misc", payload), id ? "零件信息已更新。" : "零件已入库。");
    if (success) closeDialog();
  }

  async function recordMovement(id: string, type: MovementType, quantity: string, destination: string) {
    if (!session || !access.write) return;
    const path = "/admin-api/inventory/" + (isFilament ? "filaments" : "misc") + "/" + encodeURIComponent(id) + "/movements";
    const success = await perform(() => postJson(session, path, {
      movement_type: type,
      quantity,
      reason: webMovementReasons[type],
      destination_group_id: destination || null,
    }), "库存流水已记录。");
    if (success) closeDialog();
  }

  async function archiveItem(id: string) {
    if (!session || !access.archive) return;
    const path = "/admin-api/inventory/" + (isFilament ? "filaments" : "misc") + "/" + encodeURIComponent(id);
    const success = await perform(() => deleteJson(session, path), isFilament ? "耗材已归档。" : "零件已归档。");
    if (success) closeDialog();
  }

  async function restorePack() {
    if (!session || !packFile || !access.restorePack) return;
    const success = await perform(() => importInventoryPack(session, packFile, restoreMode),
      restoreMode === "merge" ? "PACK 合并导入完成。" : "PACK 完整恢复完成。");
    if (success) {
      setPackFile(null);
      if (packInput.current) packInput.current.value = "";
      closeDialog();
    }
  }

  function toggleBackup() {
    setError(null);
    setMessage(null);
    setShowBackup(!showBackup);
    setPackFile(null);
  }

  const loading = activeItems.loading || groupsResource.loading;
  const listError = activeItems.error || groupsResource.error;
  const filteredCount = isFilament ? filamentsByBrand.size : partsByCategory.size;
  const itemCount = isFilament ? filamentRows.length : partRows.length;
  const inactiveNotice = settings.error ? "无法确认服务端 Web 写入设置。"
    : inventoryEnabled ? "当前账户没有库存写入权限。" : "服务端未启用 Web 库存操作。你仍可搜索、筛选和查看库存详情。";

  return <section className="space-y-4 lg:space-y-6">
    <header className="flex flex-wrap items-center justify-between gap-3">
      <div>
        <h2 ref={pageTitle} tabIndex={-1} className="text-2xl font-semibold tracking-tight lg:text-3xl">
          {t(backupVisible ? "库存备份恢复" : isFilament ? "耗材库存" : "零件库存")}
        </h2>
        {!backupVisible && access.read && <p className="mt-1 text-sm text-muted-foreground">{t(isFilament ? "按照耗材品牌分组，库位由设置中的耗材仓库树管理。" : "按照仓库树的一级分类分组，具体库位选择对应二级分类。")}</p>}
      </div>
      <div className="flex flex-wrap gap-2">
        {!backupVisible && access.read && access.write && <Button className="min-h-11" variant="outline" disabled={busy}
          onClick={(event) => openDialog({ type: isFilament ? "filament-editor" : "part-editor" }, event.currentTarget)}>
          {t(isFilament ? "导入耗材" : "导入零件")}
        </Button>}
        {canUseBackup && <Button className="min-h-11" variant="outline" disabled={busy} onClick={toggleBackup}>
          <Archive className="mr-2 h-4 w-4" />{t(backupVisible ? "返回库存" : "备份恢复")}
        </Button>}
      </div>
    </header>

    {!dialogVisible && error && <OperationError error={error} />}
    {message && <Alert role="status"><AlertDescription>{t(message)}</AlertDescription></Alert>}

    {!backupVisible && !access.read && <Alert><AlertDescription>{t("当前账户没有查看库存的权限。")}</AlertDescription></Alert>}
    {!backupVisible && access.read && <>
      {!settings.loading && !access.write && !access.archive &&
        <Alert><AlertTitle>{t("当前为只读模式")}</AlertTitle><AlertDescription>{t(inactiveNotice)}</AlertDescription></Alert>}
      {!groupsResource.loading && !groupsResource.error && leafOptions.length === 0 && access.write &&
        <Alert>
          <AlertTitle>{t(isFilament ? "尚未配置耗材二级库位" : "尚未配置零件一级 / 二级分类")}</AlertTitle>
          <AlertDescription><WarehouseHelp /></AlertDescription>
        </Alert>}
      <div className="grid gap-3 sm:grid-cols-[minmax(0,2fr)_minmax(0,1fr)] lg:grid-cols-[minmax(0,2fr)_minmax(0,1fr)_minmax(0,1fr)]">
        <Field label={t(isFilament ? "搜索耗材" : "搜索零件")}>
          <Input className="min-h-11" type="search" value={query} onChange={(event) => setQuery(event.target.value)}
            placeholder={t(isFilament ? "品牌、材料、颜色、SKU 或库位" : "名称、编号、描述或库位")} />
        </Field>
        {isFilament ? <>
          <Field label={t("品牌")}><select className={selectClass} value={activeBrand} onChange={(event) => setBrandFilter(event.target.value)}>
            <option value="">{t("全部品牌")}</option>
            {brands.map((brand) => <option key={brand} value={brand}>{brand}</option>)}
          </select></Field>
          <Field label={t("材料类型")}><select className={selectClass} value={activeMaterial} onChange={(event) => setMaterialFilter(event.target.value)}>
            <option value="">{t("全部材料")}</option>
            {materials.map((material) => <option key={material} value={material}>{material}</option>)}
          </select></Field>
        </> : <Field label={t("分类")}><select className={selectClass} value={activeCategory} onChange={(event) => setCategoryFilter(event.target.value)}>
          <option value="">{t("全部分类")}</option>
          {[...partCategories].sort(([, a], [, b]) => a.localeCompare(b, locale)).map(([id, name]) => <option key={id} value={id}>{name}</option>)}
          {hasUnassignedParts && <option value={unassignedFilter}>{t("待分配分类")}</option>}
        </select></Field>}
      </div>

      {listError ? <OperationError error={listError} /> : loading ? <p role="status" className="text-sm text-muted-foreground">{t("正在加载库存…")}</p>
        : filteredCount === 0 ? <Card><CardContent className="py-8 text-center text-sm text-muted-foreground">
          {t(itemCount ? "没有符合搜索或筛选条件的记录。" : isFilament ? "暂无耗材记录。" : "暂无零件记录。")}
        </CardContent></Card> : isFilament ? [...filamentsByBrand].sort(([a], [b]) => a.localeCompare(b, locale)).map(([name, items]) =>
          <Card key={name}>
            <CardHeader>
              <CardTitle>{name || t("待分配分类")}</CardTitle>
              <CardDescription>{t("{count} 卷耗材").replace("{count}", formatCount(items.length, locale))}</CardDescription>
            </CardHeader>
            <CardContent>
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>{t("颜色")}</TableHead><TableHead>{t("材料 / 线径")}</TableHead>
                    <TableHead>{t("余量")}</TableHead><TableHead>{t("初始净重")}</TableHead>
                    {(access.write || access.archive) && <TableHead>{t("操作")}</TableHead>}
                  </TableRow>
                </TableHeader>
                <TableBody>{items.map(({ item, materialLabel }) => <TableRow key={item.id}>
                  <TableCell><div className="flex items-center gap-2">
                    <span aria-hidden="true" className="h-8 w-12 shrink-0 rounded-sm border border-black/20"
                      style={{ background: filamentBackground(item.color_stops_json, item.color_hex) }} />
                    <FilamentProgressGauge item={item} />
                    <span>{item.color_name}</span>
                  </div></TableCell>
                  <TableCell>
                    <div className="font-medium">{materialLabel}</div>
                    <div className="mt-0.5 whitespace-nowrap text-xs tabular-nums text-muted-foreground">{item.diameter_mm} mm</div>
                  </TableCell>
                  <TableCell className="tabular-nums">{filamentRemainingPercent(item)}</TableCell>
                  <TableCell className="tabular-nums">{item.initial_weight_g} g</TableCell>
                  {(access.write || access.archive) && <TableCell><div className="flex flex-wrap gap-1.5">
                    {access.write && <>
                      <Button size="sm" variant="outline" className="min-h-11" disabled={busy}
                        onClick={(event) => openDialog({ type: "filament-editor", item }, event.currentTarget)}>{t("编辑")}</Button>
                      <Button size="sm" variant="outline" className="min-h-11" disabled={busy}
                        onClick={(event) => openDialog({ type: "movement", id: item.id, name: filamentName(item, materialLabel), unit: "g", needsDestination: false }, event.currentTarget)}>{t("消耗")}</Button>
                    </>}
                    {access.archive && <ArchiveButton disabled={busy} name={filamentName(item, materialLabel)}
                      onClick={(event) => openDialog({ type: "archive", id: item.id, name: filamentName(item, materialLabel) }, event.currentTarget)} />}
                  </div></TableCell>}
                </TableRow>)}</TableBody>
              </Table>
            </CardContent>
          </Card>) : [...partsByCategory].sort(([a], [b]) => Number(a === unassignedFilter) - Number(b === unassignedFilter)
            || (partCategories.get(a) ?? "").localeCompare(partCategories.get(b) ?? "", locale)).map(([category, items]) =>
          <Card key={category}>
            <CardHeader>
              <CardTitle>{partCategories.get(category) ?? t("待分配分类")}</CardTitle>
              <CardDescription>{t("{count} 项零件").replace("{count}", formatCount(items.length, locale))}</CardDescription>
            </CardHeader>
            <CardContent><div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">
              {items.map((item) => {
                const leaf = item.group_id ? leaves.get(item.group_id) : undefined;
                const needsDestination = !!item.group_id && !leaf;
                const openMovement: MouseEventHandler<HTMLButtonElement> = (event) =>
                  openDialog({ type: "movement", id: item.id, name: item.name, unit: item.unit, needsDestination }, event.currentTarget);
                return <div key={item.id} className="flex min-w-0 gap-3 rounded-lg border p-3">
                  <PartPhoto value={item.image_url} name={item.name} />
                  <div className="min-w-0 flex-1">
                    <div className="break-words font-medium">{item.name}</div>
                    <div className="mt-1 break-words text-xs text-muted-foreground">{item.sku || t("无编号")} · {leaf?.path ?? t("未分配分类")}</div>
                    <div className="mt-2 text-sm tabular-nums">{item.quantity} {item.unit}
                      <span className="ml-2 text-xs text-muted-foreground">{t("最低库存")} {item.min_stock}</span>
                    </div>
                    {(access.write || access.archive) && <div className="mt-2 flex flex-wrap gap-1.5">
                      {access.write && <>
                        <Button size="sm" variant="outline" className="min-h-11" disabled={busy}
                          onClick={needsDestination ? openMovement : (event) => openDialog({ type: "part-editor", item }, event.currentTarget)}>
                          {t(leaf ? "编辑" : "选择仓库分类")}
                        </Button>
                        {!needsDestination && <Button size="sm" variant="outline" className="min-h-11" disabled={busy} onClick={openMovement}>{t("出入库")}</Button>}
                      </>}
                      {access.archive && <ArchiveButton disabled={busy} name={item.name}
                        onClick={(event) => openDialog({ type: "archive", id: item.id, name: item.name }, event.currentTarget)} />}
                    </div>}
                  </div>
                </div>;
              })}
            </div></CardContent>
          </Card>)}

      <Card>
        <CardHeader><CardTitle>{t(isFilament ? "近期耗材库存流水" : "近期零件库存流水")}</CardTitle></CardHeader>
        <CardContent>
          {movements.error ? <OperationError error={movements.error} />
            : movements.loading ? <p role="status" className="text-sm text-muted-foreground">{t("正在加载库存流水…")}</p>
            : movements.data?.items.length ? <Table>
              <TableHeader><TableRow>
                <TableHead>{t(isFilament ? "耗材" : "零件名称")}</TableHead><TableHead>{t("操作")}</TableHead>
                <TableHead>{t("数量")}</TableHead><TableHead>{t("原因")}</TableHead><TableHead>{t("时间")}</TableHead>
              </TableRow></TableHeader>
              <TableBody>{movements.data.items.map((item) => {
                const reason = builtInMovementReasons.get(item.reason);
                const currentName = names.get(item.item_id);
                const name = isFilament ? filamentMovementName(item, currentName) : item.item_name || currentName;
                return <TableRow key={item.id}>
                  <TableCell>{name || t("库存记录已不可用")}</TableCell>
                  <TableCell>{t(movementLabels[item.display_movement_type ?? item.movement_type] ?? "库存调整")}</TableCell>
                  <TableCell className="tabular-nums">{item.quantity} {item.unit}</TableCell>
                  <TableCell>{reason ? t(reason) : item.reason}</TableCell>
                  <TableCell>{formatDateTime(item.happened_at, locale)}</TableCell>
                </TableRow>;
              })}</TableBody>
            </Table> : <p className="text-sm text-muted-foreground">{t("暂无库存流水。")}</p>}
        </CardContent>
      </Card>
    </>}

    {backupVisible && <Card>
      <CardHeader>
        <CardTitle>{t("PACK 完整备份")}</CardTitle>
        <CardDescription>{t("包含元件、仓库树、分类规则、耗材、零件、库存流水及 BOM 预设。旧版分类树将在恢复时规范到新的仓库树层级。")}</CardDescription>
      </CardHeader>
      <CardContent className="space-y-4">
        {access.exportPack && <Button className="min-h-11" disabled={busy || !session}
          onClick={() => session && void perform(() => downloadInventoryPack(session), "PACK 备份已生成。", false)}>
          <Archive className="mr-2 h-4 w-4" />{t("导出完整 PACK")}
        </Button>}
        {access.restorePack ? <>
          <div className="grid gap-2 sm:grid-cols-[minmax(0,1fr)_minmax(9rem,auto)_auto] sm:items-end">
            <Field label={t("选择 PACK 文件")}><Input ref={packInput} className="min-h-11" type="file" accept=".pack,application/zip" disabled={busy}
              onChange={(event) => setPackFile(event.target.files?.[0] ?? null)} /></Field>
            <Field label={t("导入方式")}><select className={selectClass} value={restoreMode} disabled={busy}
              onChange={(event) => setRestoreMode(event.target.value === "replace" ? "replace" : "merge")}>
              <option value="merge">{t("合并导入")}</option><option value="replace">{t("完整恢复")}</option>
            </select></Field>
            <Button className="min-h-11" disabled={busy || !packFile || !session}
              onClick={(event) => restoreMode === "replace" ? openDialog({ type: "restore" }, event.currentTarget) : void restorePack()}>
              {t("导入并验证")}
            </Button>
          </div>
          <p className="text-xs text-muted-foreground">{t("合并导入按记录 ID 合并，现有较新记录优先；完整恢复会替换当前账户库存数据。")}</p>
        </> : access.restorePermission && !settings.loading && <p className="text-sm text-muted-foreground">
          {t(settings.error ? "无法确认服务端 Web 写入设置。" : "服务端未启用 Web 库存操作，无法恢复备份。")}
        </p>}
      </CardContent>
    </Card>}

    {(access.read || backupVisible) && <div className="flex justify-end">
      <Button variant="ghost" size="sm" className="min-h-11" disabled={busy || settings.loading || (access.read && loading)}
        onClick={() => void Promise.all([settings.reload(), refreshInventory()])}>
        <RefreshCw className="mr-2 h-4 w-4" />{t("刷新库存数据")}
      </Button>
    </div>}

    {dialogVisible && dialog && <>
      {dialog.type === "filament-editor" && <InventoryModal title={t(dialog.item ? "编辑耗材记录" : "导入耗材")}
        busy={busy} error={error} onClose={closeDialog} restoreFocus={restoreDialogFocus} wide>
        <FilamentEditor item={dialog.item} leaves={leaves} busy={busy} onError={setError} onSubmit={saveFilament} onCancel={closeDialog} />
      </InventoryModal>}
      {dialog.type === "part-editor" && <InventoryModal title={t(dialog.item ? "编辑零件记录" : "导入零件")}
        busy={busy} error={error} onClose={closeDialog} restoreFocus={restoreDialogFocus} wide>
        <PartEditor item={dialog.item} leaves={leaves} busy={busy} onSubmit={savePart} onCancel={closeDialog} />
      </InventoryModal>}
      {dialog.type === "movement" && <InventoryModal title={t(isFilament ? "耗材出库 / 调整" : "零件出入库 / 分类调整")} description={dialog.name}
        busy={busy} error={error} onClose={closeDialog} restoreFocus={restoreDialogFocus}>
        <MovementForm isFilament={isFilament} unit={dialog.unit} leaves={leafOptions} needsDestination={dialog.needsDestination}
          busy={busy} onCancel={closeDialog} onSubmit={(type, quantity, destination) => void recordMovement(dialog.id, type, quantity, destination)} />
      </InventoryModal>}
      {dialog.type === "archive" && <InventoryModal title={t(isFilament ? "归档耗材" : "归档零件")}
        description={t("确定归档「{name}」吗？该记录将从库存列表中移除。").replace("{name}", () => dialog.name)}
        busy={busy} error={error} onClose={closeDialog} restoreFocus={restoreDialogFocus}>
        <ConfirmActions busy={busy} label={t("确认归档")} onCancel={closeDialog} onConfirm={() => void archiveItem(dialog.id)} />
      </InventoryModal>}
      {dialog.type === "restore" && <InventoryModal title={t("完整恢复")}
        description={t("完整恢复会替换当前账户的库存、分类、耗材、零件和 BOM 数据。建议先导出当前 PACK 备份。")}
        busy={busy} error={error} onClose={closeDialog} restoreFocus={restoreDialogFocus}>
        <ConfirmActions busy={busy} label={t("确认完整恢复")} onCancel={closeDialog} onConfirm={() => void restorePack()} />
      </InventoryModal>}
    </>}
  </section>;
}

function OperationError({ error }: { error: string }) {
  const { locale, t } = useI18n();
  return <Alert variant="destructive" role="alert">
    <AlertTitle>{t("操作失败")}</AlertTitle>
    <AlertDescription className="break-words">{translateServerText(error, locale)}</AlertDescription>
  </Alert>;
}

function ArchiveButton({ disabled, name, onClick }: { disabled: boolean; name: string; onClick: MouseEventHandler<HTMLButtonElement> }) {
  const { t } = useI18n();
  const label = t("归档 {name}").replace("{name}", () => name);
  return <Button size="icon" variant="ghost" className="h-11 w-11" aria-label={label} title={label}
    disabled={disabled} onClick={onClick}><Trash2 className="h-4 w-4" aria-hidden="true" /></Button>;
}

function ConfirmActions({ busy, label, onCancel, onConfirm }: { busy: boolean; label: string; onCancel: () => void; onConfirm: () => void }) {
  const { t } = useI18n();
  return <div className="flex flex-wrap justify-end gap-2">
    <Button className="min-h-11" variant="outline" disabled={busy} data-dialog-focus onClick={onCancel}>{t("取消")}</Button>
    <Button className="min-h-11" variant="destructive" disabled={busy} onClick={onConfirm}>{label}</Button>
  </div>;
}

function InventoryModal({ title, description, busy, error, onClose, restoreFocus, wide, children }: {
  title: string; description?: string; busy: boolean; error: string | null; onClose: () => void;
  restoreFocus: () => void; wide?: boolean; children: ReactNode;
}) {
  const { t } = useI18n();
  const dialog = useRef<HTMLDialogElement>(null);
  const backdropPointerDown = useRef(false);
  const titleId = useId();
  const descriptionId = useId();
  useLayoutEffect(() => {
    const element = dialog.current;
    if (!element) return;
    element.showModal();
    (element.querySelector<HTMLElement>("[data-dialog-focus]") ??
      element.querySelector<HTMLElement>("[data-dialog-title]"))?.focus({ preventScroll: true });
    return () => {
      if (element.open) element.close();
      window.requestAnimationFrame(() => {
        if (document.activeElement === document.body) restoreFocus();
      });
    };
  }, []);
  useEffect(() => {
    if (error) dialog.current?.querySelector("[role=alert]")?.scrollIntoView({ block: "nearest" });
  }, [error]);
  return <dialog ref={dialog} aria-labelledby={titleId} aria-describedby={description ? descriptionId : undefined} aria-busy={busy}
    className={"mx-auto my-3 max-h-[calc(100dvh-1.5rem)] w-[calc(100%-1.5rem)] overflow-y-auto overscroll-contain rounded-xl border bg-card text-card-foreground shadow-xl backdrop:bg-slate-950/40 sm:m-auto " + (wide ? "max-w-4xl" : "max-w-lg")}
    onCancel={(event) => { event.preventDefault(); if (!busy) onClose(); }}
    onPointerDown={(event) => { backdropPointerDown.current = event.target === event.currentTarget; }}
    onClick={(event) => {
      const fromBackdrop = backdropPointerDown.current;
      backdropPointerDown.current = false;
      if (fromBackdrop && event.target === event.currentTarget && !busy) onClose();
    }}>
    <div className="space-y-4 p-4 sm:p-6">
      <header className="flex items-start justify-between gap-3">
        <div className="min-w-0">
          <h3 id={titleId} data-dialog-title tabIndex={-1} className="break-words text-lg font-semibold">{title}</h3>
          {description && <p id={descriptionId} className="mt-1 break-words text-sm text-muted-foreground">{description}</p>}
        </div>
        <Button variant="ghost" size="icon" className="h-11 w-11 shrink-0" aria-label={t("关闭")}
          disabled={busy} onClick={onClose}><X className="h-4 w-4" aria-hidden="true" /></Button>
      </header>
      {error && <OperationError error={error} />}
      {children}
    </div>
  </dialog>;
}

function Field({ label, children, className = "" }: { label: string; children: ReactNode; className?: string }) {
  return <label className={"block min-w-0 space-y-1 text-sm " + className}><span className="block">{label}</span>{children}</label>;
}

function WarehouseHelp() {
  const { t } = useI18n();
  return <>{t("请先创建所需的分类和二级库位。")} <Link className="underline" to="/settings">{t("设置中的仓库树管理")}</Link></>;
}

function LeafOptions({ leaves }: { leaves: Iterable<InventoryLeaf> }) {
  return <>{Array.from(leaves, (leaf) => <option key={leaf.id} value={leaf.id}>{leaf.path}</option>)}</>;
}

function readField(fields: FormData, name: string): string {
  return String(fields.get(name) ?? "");
}

function FilamentEditor({ item, leaves, busy, onError, onSubmit, onCancel }: {
  item?: Filament; leaves: Map<string, InventoryLeaf>; busy: boolean; onError: (error: string) => void;
  onSubmit: (payload: Record<string, unknown>, id?: string) => void; onCancel: () => void;
}) {
  const { t } = useI18n();
  const [groupId, setGroupId] = useState(item?.group_id ?? "");
  const [color, setColor] = useState(item?.color_hex ?? "#ffffff");
  const [weight, setWeight] = useState(item?.initial_weight_g ?? "1000");
  const leaf = leaves.get(groupId);
  const classification = filamentClassification({ brand: item?.brand ?? "", material: item?.material ?? "", group_id: groupId || null }, leaves);
  const brand = classification.brand;
  const material = classification.material;
  const colors = item ? filamentColors(item.color_stops_json, item.color_hex) : [];
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!leaf) return;
    const fields = new FormData(event.currentTarget);
    const remaining = readField(fields, "remaining_weight_g");
    const stops = readField(fields, "gradient").split(/[,，\s]+/).filter(Boolean);
    if (stops.length && (stops.length < 2 || stops.length > 16 || stops.some((stop) => !/^#[0-9a-fA-F]{6}$/.test(stop)))) {
      onError(t("渐变色需要 2 至 16 个 HEX 色值，用逗号分隔。"));
      return;
    }
    if (remaining === "" || Number(weight) <= 0 || Number(remaining) < 0 || Number(remaining) > Number(weight)) {
      onError(t("当前余量必须在 0 到该卷初始净重之间。"));
      return;
    }
    onSubmit({
      group_id: leaf.id,
      material,
      brand,
      color_name: readField(fields, "color_name"),
      color_hex: /^#[0-9a-fA-F]{6}$/.test(color) ? color : null,
      color_stops_json: stops.length ? JSON.stringify(stops) : null,
      min_stock_g: readField(fields, "min_stock_g") || "0",
      diameter_mm: readField(fields, "diameter_mm"),
      initial_weight_g: weight,
      remaining_weight_g: remaining,
      spool_weight_g: readField(fields, "spool_weight_g") || null,
      sku: readField(fields, "sku") || null,
      note: readField(fields, "note") || null,
    }, item?.id);
  }
  return <form onSubmit={submit}>
    <fieldset disabled={busy} className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
      <Field label={t("耗材库位（品牌 / 材料类型）")} className="sm:col-span-2 lg:col-span-3">
        <select className={selectClass} value={leaf ? groupId : ""} onChange={(event) => setGroupId(event.target.value)} required>
          <option value="">{t("请选择已配置的耗材库位")}</option><LeafOptions leaves={leaves.values()} />
        </select>
      </Field>
      <Field label={t("品牌")}><Input className="min-h-11" value={brand || item?.brand || ""} readOnly /></Field>
      <Field label={t("材料类型")}><Input className="min-h-11" value={material || item?.material || ""} readOnly /></Field>
      <Field label={t("颜色名称")}><Input className="min-h-11" name="color_name" defaultValue={item?.color_name} required /></Field>
      <div className="space-y-1 text-sm"><span className="block">{t("颜色 HEX")}</span><div className="flex gap-2">
        <Input className="h-11 w-16 px-1" type="color" value={/^#[0-9a-fA-F]{6}$/.test(color) ? color : "#ffffff"}
          onChange={(event) => setColor(event.target.value)} aria-label={t("颜色取色轮")} />
        <Input className="min-h-11" aria-label={t("颜色 HEX 值")} value={color} onChange={(event) => setColor(event.target.value)} />
      </div></div>
      <Field label={t("渐变色 HEX（逗号分隔，留空为单色）")}>
        <Input className="min-h-11" name="gradient" defaultValue={colors.length > 1 ? colors.join(", ") : ""} placeholder="#FF0000, #0000FF" />
      </Field>
      <Field label={t("初始净重（g）")}><Input className="min-h-11" type="number" min="0.1" step="any" value={weight} onChange={(event) => setWeight(event.target.value)} required /></Field>
      <Field label={t("当前余量（g）")}><Input className="min-h-11" name="remaining_weight_g" type="number" min="0" max={weight} step="any" defaultValue={item?.remaining_weight_g ?? "1000"} required /></Field>
      <Field label={t("线径（mm）")}><Input className="min-h-11" name="diameter_mm" type="number" min="0.01" step="any" defaultValue={item?.diameter_mm ?? "1.75"} required /></Field>
      <Field label={t("耗材 SKU")}><Input className="min-h-11" name="sku" defaultValue={item?.sku ?? ""} /></Field>
      <Field label={t("空卷重量（g）")}><Input className="min-h-11" name="spool_weight_g" type="number" min="0" step="any" defaultValue={item?.spool_weight_g ?? ""} /></Field>
      <Field label={t("最低库存（g）")}><Input className="min-h-11" name="min_stock_g" type="number" min="0" step="any" defaultValue={item?.min_stock_g ?? "0"} /></Field>
      <Field label={t("备注")}><Input className="min-h-11" name="note" defaultValue={item?.note ?? ""} /></Field>
      <div className="flex flex-wrap gap-2 sm:col-span-2 lg:col-span-3">
        <Button className="min-h-11" type="submit" disabled={!leaf}>{t(item ? "保存修改" : "确认导入耗材")}</Button>
        <Button className="min-h-11" type="button" variant="outline" onClick={onCancel}>{t("取消")}</Button>
      </div>
    </fieldset>
    <p className="mt-4 text-xs text-muted-foreground"><WarehouseHelp /></p>
  </form>;
}

function PartEditor({ item, leaves, busy, onSubmit, onCancel }: {
  item?: MiscItem; leaves: Map<string, InventoryLeaf>; busy: boolean;
  onSubmit: (payload: Record<string, unknown>, id?: string) => void; onCancel: () => void;
}) {
  const { t } = useI18n();
  const [groupId, setGroupId] = useState(item?.group_id ?? "");
  const [name, setName] = useState(item?.name ?? "");
  const [imageUrl, setImageUrl] = useState(item?.image_url ?? "");
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!leaves.has(groupId) || !name.trim()) return;
    const fields = new FormData(event.currentTarget);
    onSubmit({
      name: name.trim(),
      sku: readField(fields, "sku") || null,
      description: readField(fields, "description") || null,
      image_url: imageUrl.trim() || null,
      unit: readField(fields, "unit"),
      quantity: Number(readField(fields, "quantity")),
      min_stock: Number(readField(fields, "min_stock")),
      group_id: groupId,
    }, item?.id);
  }
  return <form onSubmit={submit}>
    <fieldset disabled={busy} className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
      <Field label={t("零件名称")}><Input className="min-h-11" value={name} onChange={(event) => setName(event.target.value)} required /></Field>
      <Field label={t("编号")}><Input className="min-h-11" name="sku" defaultValue={item?.sku ?? ""} /></Field>
      <Field label={t("仓库分类库位（一级 / 二级）")}>
        <select className={selectClass} value={leaves.has(groupId) ? groupId : ""} onChange={(event) => setGroupId(event.target.value)}
          required disabled={!!item?.group_id}>
          <option value="">{t("请选择已配置的零件库位")}</option><LeafOptions leaves={leaves.values()} />
        </select>
        {item?.group_id && <span className="block text-xs text-muted-foreground">{t("已有分类的零件请使用“出入库 / 分类调整”更改仓库分类，以保留调整流水。")}</span>}
      </Field>
      <Field label={t("数量")}><Input className="min-h-11" name="quantity" type="number" min="0" step="1" defaultValue={item?.quantity ?? 0} required readOnly={!!item} /></Field>
      <Field label={t("计量单位")}><Input className="min-h-11" name="unit" defaultValue={item?.unit ?? t("件")} required /></Field>
      <Field label={t("最低库存")}><Input className="min-h-11" name="min_stock" type="number" min="0" step="1" defaultValue={item?.min_stock ?? 0} /></Field>
      <Field label={t("图片地址（HTTP / HTTPS）")}><Input className="min-h-11" value={imageUrl} onChange={(event) => setImageUrl(event.target.value)} placeholder="https://…" /></Field>
      <Field label={t("描述")}><Input className="min-h-11" name="description" defaultValue={item?.description ?? ""} /></Field>
      {imageUrl.trim() && <div className="flex items-end gap-3"><PartPhoto value={imageUrl} name={name} /><span className="text-xs text-muted-foreground">{t("图片预览")}</span></div>}
      <div className="flex flex-wrap gap-2 sm:col-span-2 lg:col-span-3">
        <Button className="min-h-11" type="submit" disabled={!leaves.has(groupId) || !name.trim()}>{t(item ? "保存修改" : "确认导入零件")}</Button>
        <Button className="min-h-11" type="button" variant="outline" onClick={onCancel}>{t("取消")}</Button>
      </div>
    </fieldset>
    <p className="mt-4 text-xs text-muted-foreground"><WarehouseHelp /></p>
  </form>;
}

function MovementForm({ isFilament, unit, leaves, needsDestination, busy, onCancel, onSubmit }: {
  isFilament: boolean; unit: string; leaves: InventoryLeaf[]; needsDestination: boolean; busy: boolean;
  onCancel: () => void; onSubmit: (type: MovementType, quantity: string, destination: string) => void;
}) {
  const { t } = useI18n();
  const [type, setType] = useState<MovementType>(needsDestination ? "adjustment" : "outbound");
  const [quantity, setQuantity] = useState(isFilament ? "100" : needsDestination ? "0" : "1");
  const [destination, setDestination] = useState("");
  function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    onSubmit(type, quantity, destination);
  }
  return <form onSubmit={submit}>
    <fieldset disabled={busy} className="space-y-3">
      <Field label={t("操作")}>
        <select className={selectClass} value={type} onChange={(event) => setType(event.target.value as MovementType)}>
          {!isFilament && <option value="inbound">{t("入库")}</option>}
          <option value="outbound">{t("出库 / 消耗")}</option><option value="adjustment">{t("调整 / 转移")}</option>
        </select>
      </Field>
      <Field label={t("数量（{unit}）").replace("{unit}", () => unit)}>
        <Input className="min-h-11" type="number" min={type === "adjustment" ? undefined : isFilament ? "0.1" : "1"}
          step={isFilament ? "any" : "1"} value={quantity} onChange={(event) => setQuantity(event.target.value)} required />
      </Field>
      {!isFilament && <Field label={t("目标二级分类")}>
        <select className={selectClass} value={destination} onChange={(event) => setDestination(event.target.value)} required={needsDestination}>
          <option value="">{t(needsDestination ? "请选择已配置的零件库位" : "保持当前分类")}</option><LeafOptions leaves={leaves} />
        </select>
      </Field>}
      <div className="flex flex-wrap justify-end gap-2">
        <Button className="min-h-11" type="button" variant="outline" onClick={onCancel}>{t("取消")}</Button>
        <Button className="min-h-11" type="submit">{t("确认操作")}</Button>
      </div>
    </fieldset>
  </form>;
}

function PartPhoto({ value, name }: { value: string | null; name: string }) {
  const { t } = useI18n();
  const key = localPhotoKey(value);
  if (key) return <ComponentPhoto photoKey={key} name={name} kind="part" compact />;
  const url = remoteImageUrl(value);
  return url ? <img src={url} alt={t("{name}预览").replace("{name}", () => name)} loading="lazy"
    className="h-16 w-16 shrink-0 rounded-md border bg-white object-contain sm:h-20 sm:w-20" />
    : <div className="flex h-16 w-16 shrink-0 items-center justify-center rounded-md border bg-muted text-muted-foreground sm:h-20 sm:w-20">
      <ImagePlus className="h-6 w-6" aria-hidden="true" />
    </div>;
}

function filamentName(item: Filament, materialLabel: string): string {
  return [item.brand, materialLabel, item.color_name].filter(Boolean).join(" · ");
}

function filamentRemainingPercent(item: Filament): string {
  const initial = Number(item.initial_weight_g);
  const remaining = Number(item.remaining_weight_g);
  if (!Number.isFinite(initial) || !Number.isFinite(remaining) || initial <= 0 || remaining < 0) return "—";
  return ((remaining / initial) * 100).toFixed(1) + "%";
}

function FilamentProgressGauge({ item }: { item: Filament }) {
  const { t } = useI18n();
  const initial = Number(item.initial_weight_g);
  const remaining = Number(item.remaining_weight_g);
  const fraction = Number.isFinite(initial) && Number.isFinite(remaining) && initial > 0 && remaining >= 0
    ? Math.max(0, Math.min(1, remaining / initial)) : 0;
  return <div className="relative h-8 w-3 shrink-0 overflow-hidden rounded-sm border border-slate-400 bg-slate-200"
    role="img" aria-label={t("该卷耗材剩余 {percent}").replace("{percent}", filamentRemainingPercent(item))}>
    <div className="absolute inset-x-0 bottom-0" style={{ height: fraction * 100 + "%", background: filamentBackground(item.color_stops_json, item.color_hex, "to top") }} />
    {[25, 50, 75].map((tick) => <span key={tick} className="absolute inset-x-0 h-px bg-slate-600/35" style={{ bottom: tick + "%" }} />)}
    {fraction > 0 && <span className="absolute inset-x-0 h-px bg-white shadow-[0_0_0_1px_#1e293b]"
      style={{ bottom: "clamp(1px, " + fraction * 100 + "%, calc(100% - 2px))" }} />}
  </div>;
}

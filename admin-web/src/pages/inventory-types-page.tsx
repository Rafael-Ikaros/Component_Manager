import { useMemo, useState, type FormEvent, type ReactNode } from "react";
import { Archive, ImagePlus, RefreshCw, Trash2, X } from "lucide-react";
import { Link } from "react-router-dom";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAdminResource } from "@/hooks/use-admin-resource";
import { useAuth } from "@/hooks/use-auth";
import { ComponentPhoto } from "@/components/component-photo";
import { filamentBackground, filamentColors, localPhotoKey, remoteImageUrl } from "@/lib/inventory-media";
import { deleteJson, downloadInventoryPack, importInventoryPack, postJson, putJson } from "@/lib/api";

type Group = { id: string; inventory_type: "component" | "misc"; parent_id: string | null; name: string; source: string; source_key: string | null; sort_order: number; updated_at: string; assigned_components?: number; item_count?: number };
type Filament = { id: string; group_id: string | null; material: string; brand: string; color_name: string; color_hex: string | null; color_stops_json?: string | null; min_stock_g?: string; diameter_mm: string; initial_weight_g: string; remaining_weight_g: string; spool_weight_g: string | null; sku: string | null; note: string | null };
type MiscItem = { id: string; sku: string | null; name: string; description: string | null; image_url: string | null; group_id: string | null; group_name?: string | null; unit: string; quantity: number; min_stock: number };
type InventoryTab = "filament" | "misc" | "backup";
type Props = { initialTab?: "filament" | "misc" };

export function InventoryTypesPage({ initialTab = "filament" }: Props) {
  const { session } = useAuth();
  const [tab, setTab] = useState<InventoryTab>(initialTab);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [showForm, setShowForm] = useState(false);
  const [filamentGroup, setFilamentGroup] = useState("");
  const [brand, setBrand] = useState("");
  const [material, setMaterial] = useState("");
  const [colorName, setColorName] = useState("");
  const [colorHex, setColorHex] = useState("#ffffff");
  const [gradientStops, setGradientStops] = useState("");
  const [minStockGrams, setMinStockGrams] = useState("0");
  const [weight, setWeight] = useState("1000");
  const [remainingWeight, setRemainingWeight] = useState("1000");
  const [filamentSku, setFilamentSku] = useState("");
  const [spoolWeight, setSpoolWeight] = useState("");
  const [filamentNote, setFilamentNote] = useState("");
  const [editingFilamentId, setEditingFilamentId] = useState<string | null>(null);
  const [diameter, setDiameter] = useState("1.75");
  const [miscName, setMiscName] = useState("");
  const [miscSku, setMiscSku] = useState("");
  const [miscUnit, setMiscUnit] = useState("件");
  const [miscQuantity, setMiscQuantity] = useState("0");
  const [miscDescription, setMiscDescription] = useState("");
  const [miscImageUrl, setMiscImageUrl] = useState("");
  const [miscMinStock, setMiscMinStock] = useState("0");
  const [miscGroup, setMiscGroup] = useState("");
  const [editingMiscId, setEditingMiscId] = useState<string | null>(null);
  const [movementItem, setMovementItem] = useState("");
  const [movementType, setMovementType] = useState<"inbound" | "outbound" | "adjustment">("outbound");
  const [movementQuantity, setMovementQuantity] = useState("100");
  const [movementDestination, setMovementDestination] = useState("");
  const [restoreMode, setRestoreMode] = useState<"merge" | "replace">("merge");
  const [packFile, setPackFile] = useState<File | null>(null);

  const groupsResource = useAdminResource<{ items: Group[] }>("/admin-api/inventory/groups?inventory_type=misc");
  const filaments = useAdminResource<{ items: Filament[] }>("/admin-api/inventory/filaments");
  const miscellaneous = useAdminResource<{ items: MiscItem[] }>("/admin-api/inventory/misc");
  const movements = useAdminResource<{ items: Array<{ id: string; inventory_type: string; item_id: string; movement_type: string; quantity: string; unit: string; reason: string; happened_at: string }> }>(`/admin-api/inventory/movements?inventory_type=${tab === "misc" ? "misc" : "filament"}&limit=100`);
  const groups = groupsResource.data?.items ?? [];
  const filamentLeafGroups = useMemo(() => groups.filter((group) => rootOf(group, groups) === "filament-warehouse-root" && depthOf(group, groups) === 2), [groups]);
  const miscTopGroups = useMemo(() => groups.filter((group) => group.parent_id === "misc-warehouse-root"), [groups]);
  const miscLeafGroups = useMemo(() => groups.filter((group) => rootOf(group, groups) === "misc-warehouse-root" && depthOf(group, groups) === 2), [groups]);
  const filamentsByBrand = useMemo(() => {
    const result = new Map<string, Filament[]>();
    for (const item of filaments.data?.items ?? []) result.set(item.brand || "待分配分类", [...(result.get(item.brand || "待分配分类") ?? []), item]);
    return [...result.entries()].sort(([a], [b]) => a.localeCompare(b, "zh-CN"));
  }, [filaments.data]);
  const miscItemsByTopGroup = useMemo(() => {
    const result = new Map<string, MiscItem[]>();
    for (const item of miscellaneous.data?.items ?? []) {
      const leaf = groups.find((group) => group.id === item.group_id);
      const top = leaf?.parent_id ?? "unassigned";
      result.set(top, [...(result.get(top) ?? []), item]);
    }
    return result;
  }, [groups, miscellaneous.data]);

  async function refreshAll() {
    await Promise.all([groupsResource.reload(), filaments.reload(), miscellaneous.reload(), movements.reload()]);
  }

  async function perform(action: () => Promise<unknown>, success: string) {
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      await action();
      setMessage(success);
      await refreshAll();
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  }

  function chooseFilamentGroup(groupId: string) {
    setFilamentGroup(groupId);
    const leaf = groups.find((group) => group.id === groupId);
    const parent = groups.find((group) => group.id === leaf?.parent_id);
    setBrand(parent?.name ?? "");
    setMaterial(leaf?.name ?? "");
  }

  async function addFilament(event: FormEvent) {
    event.preventDefault();
    if (!session || !filamentGroup) return;
    const initial = Number(weight);
    const remaining = Number(remainingWeight);
    const stops = gradientStops.trim() ? gradientStops.split(/[,，\s]+/).filter(Boolean) : [];
    if (stops.length && (stops.length < 2 || stops.length > 16 || stops.some((color) => !/^#[0-9a-fA-F]{6}$/.test(color)))) {
      setError("渐变色需要 2 至 16 个 HEX 色值，用逗号分隔。"); return;
    }
    if (!Number.isFinite(initial) || !Number.isFinite(remaining) || initial <= 0 || remaining < 0 || remaining > initial) {
      setError("当前余量必须在 0 到该卷初始净重之间（不能超过 100%）。如需新增耗材，请使用“导入耗材”创建另一卷记录。");
      return;
    }
    const payload = {
      group_id: filamentGroup,
      material,
      brand,
      color_name: colorName,
      color_hex: /^#[0-9a-fA-F]{6}$/.test(colorHex) ? colorHex : null,
      color_stops_json: stops.length ? JSON.stringify(stops) : null,
      min_stock_g: minStockGrams,
      diameter_mm: diameter,
      initial_weight_g: weight,
      remaining_weight_g: remainingWeight,
      spool_weight_g: spoolWeight || null,
      sku: filamentSku || null,
      note: filamentNote || null,
    };
    await perform(() => editingFilamentId
      ? putJson(session, `/admin-api/inventory/filaments/${editingFilamentId}`, payload)
      : postJson(session, "/admin-api/inventory/filaments", payload), editingFilamentId ? "耗材信息已更新。" : "已导入一卷耗材。");
    resetFilamentForm();
  }

  function resetFilamentForm() {
    setFilamentGroup(""); setBrand(""); setMaterial(""); setColorName(""); setColorHex("#ffffff");
    setGradientStops(""); setMinStockGrams("0");
    setWeight("1000"); setRemainingWeight("1000"); setFilamentSku(""); setSpoolWeight("");
    setFilamentNote(""); setDiameter("1.75"); setEditingFilamentId(null); setShowForm(false);
  }

  function editFilament(item: Filament) {
    setEditingFilamentId(item.id); setFilamentGroup(item.group_id ?? ""); setMaterial(item.material); setBrand(item.brand);
    setColorName(item.color_name); setColorHex(item.color_hex ?? "#ffffff"); setWeight(item.initial_weight_g);
    setGradientStops(filamentColors(item.color_stops_json, item.color_hex).length > 1 ? filamentColors(item.color_stops_json, item.color_hex).join(", ") : "");
    setMinStockGrams(item.min_stock_g ?? "0");
    setRemainingWeight(item.remaining_weight_g); setDiameter(item.diameter_mm); setFilamentSku(item.sku ?? "");
    setSpoolWeight(item.spool_weight_g ?? ""); setFilamentNote(item.note ?? ""); setShowForm(true);
  }

  async function addMisc(event: FormEvent) {
    event.preventDefault();
    if (!session || !miscGroup) return;
    const payload = {
      name: miscName, sku: miscSku || null, description: miscDescription || null,
      image_url: miscImageUrl.trim() || null, unit: miscUnit,
      quantity: Number(miscQuantity), min_stock: Number(miscMinStock), group_id: miscGroup,
    };
    await perform(() => editingMiscId
      ? putJson(session, `/admin-api/inventory/misc/${editingMiscId}`, payload)
      : postJson(session, "/admin-api/inventory/misc", payload), editingMiscId ? "零件信息已更新。" : "零件已入库。");
    resetMiscForm();
  }

  function resetMiscForm() {
    setEditingMiscId(null); setMiscName(""); setMiscSku(""); setMiscQuantity("0"); setMiscUnit("件");
    setMiscGroup(""); setMiscDescription(""); setMiscImageUrl(""); setMiscMinStock("0"); setShowForm(false);
  }

  function editMisc(item: MiscItem) {
    setEditingMiscId(item.id); setMiscName(item.name); setMiscSku(item.sku ?? ""); setMiscQuantity(String(item.quantity));
    setMiscUnit(item.unit); setMiscGroup(item.group_id ?? ""); setMiscDescription(item.description ?? "");
    setMiscImageUrl(item.image_url ?? ""); setMiscMinStock(String(item.min_stock ?? 0)); setShowForm(true);
  }

  async function recordMovement(event: FormEvent) {
    event.preventDefault();
    if (!session) return;
    const isFilament = tab === "filament";
    const effectiveMovementType = isFilament && movementType === "inbound" ? "outbound" : movementType;
    const path = isFilament ? `/admin-api/inventory/filaments/${movementItem}/movements` : `/admin-api/inventory/misc/${movementItem}/movements`;
    await perform(() => postJson(session, path, {
      movement_type: effectiveMovementType,
      quantity: movementQuantity,
      reason: effectiveMovementType === "inbound" ? "Web 入库" : effectiveMovementType === "outbound" ? "Web 出库" : "库存调整 / 分类转移",
      destination_group_id: !isFilament ? (movementDestination || null) : null,
    }), "库存流水已记录。");
    setMovementQuantity(isFilament ? "100" : "1");
  }

  async function restorePack() {
    if (!session || !packFile) return;
    if (restoreMode === "replace" && !window.confirm("完整恢复会替换当前账户的库存、分类、耗材、零件和 BOM 数据。建议先导出当前 PACK 备份。继续吗？")) return;
    await perform(() => importInventoryPack(session, packFile, restoreMode), restoreMode === "merge" ? "PACK 合并导入完成。" : "PACK 完整恢复完成。");
    setPackFile(null);
  }

  const currentFilament = filaments.data?.items.find((item) => item.id === movementItem);
  const currentMisc = miscellaneous.data?.items.find((item) => item.id === movementItem);
  const isFilament = tab === "filament";

  return <section className="space-y-4 lg:space-y-6">
    <header className="flex flex-wrap items-center justify-between gap-3">
      <div><h2 className="text-2xl font-semibold tracking-tight lg:text-3xl">{tab === "backup" ? "库存备份恢复" : isFilament ? "耗材库存" : "零件库存"}</h2>
        {tab !== "backup" ? <p className="mt-1 text-sm text-muted-foreground">{isFilament ? "按照耗材品牌分组，库位由设置中的耗材仓库树管理。" : "按照仓库树的一级分类分组，具体库位选择对应二级分类。"}</p> : null}
      </div>
      <div className="flex flex-wrap gap-2">
        {tab !== "backup" ? <Button variant="outline" onClick={() => { setShowForm(true); setError(null); }}>{isFilament ? "导入耗材" : "导入零件"}</Button> : null}
        <Button variant="outline" onClick={() => { setTab(tab === "backup" ? initialTab : "backup"); setShowForm(false); setMovementItem(""); }}><Archive className="mr-2 h-4 w-4"/>{tab === "backup" ? "返回库存" : "备份恢复"}</Button>
      </div>
    </header>

    {error ? <Alert variant="destructive"><AlertTitle>操作失败</AlertTitle><AlertDescription>{error}</AlertDescription></Alert> : null}
    {message ? <Alert><AlertDescription>{message}</AlertDescription></Alert> : null}

    {showForm && tab !== "backup" ? <div className="fixed inset-0 z-40 flex items-center justify-center overflow-y-auto bg-black/40 p-3" role="presentation" onMouseDown={(event) => { if (event.target === event.currentTarget) resetForm(); }}>
      <Card className="my-auto w-full max-w-4xl shadow-xl" role="dialog" aria-modal="true" aria-labelledby="inventory-import-title">
        <CardHeader className="flex flex-row items-start justify-between gap-3"><div><CardTitle id="inventory-import-title">{isFilament ? (editingFilamentId ? "编辑耗材记录" : "导入耗材") : (editingMiscId ? "编辑零件记录" : "导入零件")}</CardTitle><CardDescription>从已配置的仓库树选择分类库位；缺少分类时请先在设置中创建。</CardDescription></div><Button variant="ghost" size="icon" aria-label="关闭" onClick={resetForm}><X className="h-4 w-4"/></Button></CardHeader>
        <CardContent>
          {isFilament ? <form className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3" onSubmit={addFilament}>
            <label className="space-y-1 text-sm sm:col-span-2 lg:col-span-3"><span>耗材库位（品牌 / 材料类型）</span><select className="min-h-10 w-full rounded-md border bg-background px-3" value={filamentGroup} onChange={(event) => chooseFilamentGroup(event.target.value)} required><option value="">请选择已配置的耗材库位</option>{filamentLeafGroups.map((group) => <option key={group.id} value={group.id}>{groupPath(group, groups)}</option>)}</select></label>
            <Field label="品牌"><Input value={brand} readOnly required /></Field>
            <Field label="材料类型"><Input value={material} readOnly required /></Field>
            <Field label="颜色名称"><Input value={colorName} onChange={(event) => setColorName(event.target.value)} required /></Field>
            <label className="space-y-1 text-sm"><span>颜色 HEX</span><div className="flex gap-2"><Input className="h-10 w-16 px-1" type="color" value={colorHex} onChange={(event) => setColorHex(event.target.value)} aria-label="颜色取色轮"/><Input aria-label="颜色 HEX 值" value={colorHex} onChange={(event) => setColorHex(event.target.value)} /></div></label>
            <Field label="渐变色 HEX（逗号分隔，留空为单色）"><Input value={gradientStops} onChange={(event) => setGradientStops(event.target.value)} placeholder="#FF0000, #0000FF" /></Field>
            <Field label="初始净重（g）"><Input value={weight} onChange={(event) => setWeight(event.target.value)} type="number" min="1" step="0.1" required /></Field>
            <Field label="当前余量（g）"><Input value={remainingWeight} onChange={(event) => setRemainingWeight(event.target.value)} type="number" min="0" max={weight} step="0.1" required /></Field>
            <Field label="线径（mm）"><Input value={diameter} onChange={(event) => setDiameter(event.target.value)} type="number" min="0.1" step="0.01" required /></Field>
            <Field label="耗材 SKU"><Input value={filamentSku} onChange={(event) => setFilamentSku(event.target.value)} /></Field>
            <Field label="空卷重量（g）"><Input value={spoolWeight} onChange={(event) => setSpoolWeight(event.target.value)} type="number" min="0" step="0.1" /></Field>
            <Field label="最低库存（g）"><Input value={minStockGrams} onChange={(event) => setMinStockGrams(event.target.value)} type="number" min="0" step="0.1" /></Field>
            <Field label="备注"><Input value={filamentNote} onChange={(event) => setFilamentNote(event.target.value)} /></Field>
            <div className="flex items-end gap-2 sm:col-span-2 lg:col-span-3"><Button type="submit" disabled={busy || !session || !filamentGroup || !brand || !material || !colorName.trim()}>{editingFilamentId ? "保存修改" : "确认导入耗材"}</Button>{editingFilamentId ? <Button type="button" variant="outline" onClick={resetFilamentForm}>取消编辑</Button> : null}</div>
          </form> : <form className="grid gap-3 sm:grid-cols-2 lg:grid-cols-3" onSubmit={addMisc}>
            <Field label="零件名称"><Input value={miscName} onChange={(event) => setMiscName(event.target.value)} required /></Field>
            <Field label="编号"><Input value={miscSku} onChange={(event) => setMiscSku(event.target.value)} /></Field>
            <label className="space-y-1 text-sm"><span>仓库分类库位（一级 / 二级）</span><select className="min-h-10 w-full rounded-md border bg-background px-3" value={miscGroup} onChange={(event) => setMiscGroup(event.target.value)} required disabled={!!editingMiscId && !!miscellaneous.data?.items.find((item) => item.id === editingMiscId)?.group_id}><option value="">请选择已配置的零件库位</option>{miscLeafGroups.map((group) => <option key={group.id} value={group.id}>{groupPath(group, groups)}</option>)}</select>{editingMiscId && miscellaneous.data?.items.find((item) => item.id === editingMiscId)?.group_id ? <span className="block text-xs text-muted-foreground">已有分类的零件请使用“出入库 / 分类调整”更改仓库分类，以保留调整流水。</span> : null}</label>
            <Field label="数量"><Input value={miscQuantity} onChange={(event) => setMiscQuantity(event.target.value)} type="number" min="0" step="1" required readOnly={!!editingMiscId}/></Field>
            <Field label="计量单位"><Input value={miscUnit} onChange={(event) => setMiscUnit(event.target.value)} required /></Field>
            <Field label="最低库存"><Input value={miscMinStock} onChange={(event) => setMiscMinStock(event.target.value)} type="number" min="0" step="1" /></Field>
            <Field label="图片地址（HTTP / HTTPS）"><Input value={miscImageUrl} onChange={(event) => setMiscImageUrl(event.target.value)} placeholder="https://..." /></Field>
            <Field label="描述"><Input value={miscDescription} onChange={(event) => setMiscDescription(event.target.value)} /></Field>
            {miscImageUrl.trim() ? <div className="flex items-end gap-3"><PartPhoto value={miscImageUrl} name={miscName}/><span className="text-xs text-muted-foreground">图片预览</span></div> : null}
            <div className="flex items-end gap-2 sm:col-span-2 lg:col-span-3"><Button type="submit" disabled={busy || !session || !miscName.trim() || !miscGroup}>{editingMiscId ? "保存修改" : "确认导入零件"}</Button>{editingMiscId ? <Button type="button" variant="outline" onClick={resetMiscForm}>取消编辑</Button> : null}</div>
          </form>}
          <p className="mt-4 text-xs text-muted-foreground">没有合适的一级或二级分类？请前往 <Link className="underline" to="/settings">设置中的仓库树管理</Link> 新建后返回刷新。</p>
        </CardContent>
      </Card>
    </div> : null}

    {tab === "filament" ? <>
      {filamentGroupsEmpty(filamentLeafGroups.length) ? <EmptyGroups label="耗材二级库位" /> : null}
      {filamentsByBrand.length === 0 ? <Card><CardContent className="py-8 text-center text-sm text-muted-foreground">暂无耗材记录。使用右上角“导入耗材”添加。</CardContent></Card> : filamentGroupsByBrandView(filamentsByBrand)}
      {movementItem && isFilament ? <MovementCard title="耗材出库 / 调整" unit="g" itemName={currentFilament?.color_name ?? "耗材"} value={movementQuantity} onValue={setMovementQuantity} movementType={movementType} onType={setMovementType} allowInbound={false} busy={busy} onCancel={() => setMovementItem("")} onSubmit={recordMovement}/> : null}
    </> : null}

    {tab === "misc" ? <>
      {miscTopGroups.length === 0 || miscLeafGroups.length === 0 ? <EmptyGroups label="零件一级 / 二级分类" /> : null}
      {miscTopGroups.map((top) => {
        const items = miscItemsByTopGroup.get(top.id) ?? [];
        if (items.length === 0) return null;
        return <Card key={top.id}><CardHeader><CardTitle>{top.name}</CardTitle><CardDescription>{items.length} 项零件</CardDescription></CardHeader><CardContent><div className="grid gap-3 sm:grid-cols-2 xl:grid-cols-3">{items.map((item) => <div key={item.id} className="flex min-w-0 gap-3 rounded-lg border p-3">
          <PartPhoto value={item.image_url} name={item.name}/>
          <div className="min-w-0 flex-1"><div className="truncate font-medium">{item.name}</div><div className="mt-1 text-xs text-muted-foreground">{item.sku || "无编号"} · {groupPath(groups.find((group) => group.id === item.group_id), groups)}</div><div className="mt-2 tabular-nums text-sm">{item.quantity} {item.unit}<span className="ml-2 text-xs text-muted-foreground">最低库存 {item.min_stock}</span></div><div className="mt-2 flex flex-wrap gap-1"><Button size="sm" variant="outline" onClick={() => editMisc(item)}>编辑</Button><Button size="sm" variant="outline" onClick={() => { setMovementItem(item.id); setMovementType("outbound"); setMovementDestination(item.group_id ?? ""); }}>出入库</Button><Button size="sm" variant="ghost" onClick={() => session && void perform(() => deleteJson(session, `/admin-api/inventory/misc/${item.id}`), "零件已归档。")}><Trash2 className="h-4 w-4"/></Button></div></div>
        </div>)}</div></CardContent></Card>;
      })}
      {(miscItemsByTopGroup.get("unassigned")?.length ?? 0) > 0 ? <Card><CardHeader><CardTitle>待分配分类</CardTitle><CardDescription>这些旧记录尚未匹配到有效的二级库位。创建仓库分类后，可以直接为每条记录重新分配。</CardDescription></CardHeader><CardContent><div className="space-y-2">{(miscItemsByTopGroup.get("unassigned") ?? []).map((item) => <div key={item.id} className="flex flex-wrap items-center justify-between gap-2 rounded-md border p-3"><div className="flex min-w-0 items-center gap-3"><PartPhoto value={item.image_url} name={item.name}/><div className="min-w-0"><div className="truncate font-medium">{item.name}</div><div className="text-xs text-muted-foreground">{item.sku || "无编号"} · {item.quantity} {item.unit}</div></div></div><Button size="sm" variant="outline" onClick={() => editMisc(item)}>选择仓库分类</Button></div>)}</div></CardContent></Card> : null}
      {movementItem && !isFilament ? <><MovementCard title="零件出入库 / 分类调整" unit={currentMisc?.unit ?? "件"} itemName={currentMisc?.name ?? "零件"} value={movementQuantity} onValue={setMovementQuantity} movementType={movementType} onType={setMovementType} busy={busy} onCancel={() => setMovementItem("")} onSubmit={recordMovement}/>
        <label className="block max-w-md space-y-1 text-sm"><span>目标二级分类</span><select className="min-h-10 w-full rounded-md border bg-background px-3" value={movementDestination} onChange={(event) => setMovementDestination(event.target.value)}><option value="">保持当前分类</option>{miscLeafGroups.map((group) => <option key={group.id} value={group.id}>{groupPath(group, groups)}</option>)}</select></label>
      </> : null}
    </> : null}

    {tab === "backup" ? <Card>
      <CardHeader><CardTitle>PACK 完整备份</CardTitle><CardDescription>包含元件、仓库树、分类规则、耗材、零件、库存流水及 BOM 预设。旧版分类树将在恢复时规范到新的仓库树层级。</CardDescription></CardHeader>
      <CardContent className="space-y-4">
        <Button disabled={busy || !session} onClick={() => session && void perform(() => downloadInventoryPack(session), "PACK 备份已生成。")}><Archive className="mr-2 h-4 w-4"/>导出完整 PACK</Button>
        <div className="grid gap-2 sm:grid-cols-[minmax(0,1fr)_180px_auto] sm:items-end">
          <label className="space-y-1 text-sm"><span className="font-medium">选择 PACK 文件</span><Input type="file" accept=".pack,application/zip" onChange={(event) => setPackFile(event.target.files?.[0] ?? null)}/></label>
          <label className="space-y-1 text-sm"><span className="font-medium">导入方式</span><select className="min-h-10 w-full rounded-md border bg-background px-3" value={restoreMode} onChange={(event) => setRestoreMode(event.target.value as "merge" | "replace")}><option value="merge">合并导入</option><option value="replace">完整恢复</option></select></label>
          <Button disabled={busy || !packFile || !session} onClick={() => void restorePack()}>导入并验证</Button>
        </div>
        <p className="text-xs text-muted-foreground">合并导入按记录 ID 合并，现有较新记录优先；完整恢复会替换当前账户库存数据。</p>
      </CardContent>
    </Card> : null}

    {tab !== "backup" ? <Card><CardHeader><CardTitle>近期{isFilament ? "耗材" : "零件"}库存流水</CardTitle></CardHeader><CardContent>
      {movements.data?.items.length ? <div className="overflow-x-auto"><Table><TableHeader><TableRow><TableHead>物品 ID</TableHead><TableHead>操作</TableHead><TableHead>数量</TableHead><TableHead>原因</TableHead><TableHead>时间</TableHead></TableRow></TableHeader><TableBody>{movements.data.items.map((item) => <TableRow key={item.id}><TableCell className="font-mono text-xs">{item.item_id}</TableCell><TableCell>{item.movement_type === "inbound" ? "入库" : item.movement_type === "outbound" ? "出库 / 消耗" : "调整 / 转移"}</TableCell><TableCell>{item.quantity} {isFilament ? "g" : "件"}</TableCell><TableCell>{item.reason}</TableCell><TableCell>{item.happened_at}</TableCell></TableRow>)}</TableBody></Table></div> : <p className="text-sm text-muted-foreground">暂无库存流水。</p>}
    </CardContent></Card> : null}
    <div className="flex justify-end"><Button variant="ghost" size="sm" onClick={() => void refreshAll()} disabled={busy}><RefreshCw className="mr-2 h-4 w-4"/>刷新库存数据</Button></div>
  </section>;

  function resetForm() { if (isFilament) resetFilamentForm(); else resetMiscForm(); }

  function filamentGroupsByBrandView(entries: [string, Filament[]][]) {
    return entries.map(([name, items]) => <Card key={name}><CardHeader><CardTitle>{name}</CardTitle><CardDescription>{items.length} 卷耗材</CardDescription></CardHeader><CardContent><div className="overflow-x-auto"><Table><TableHeader><TableRow><TableHead>颜色</TableHead><TableHead>材料 / 线径</TableHead><TableHead>余量</TableHead><TableHead>初始净重</TableHead><TableHead>操作</TableHead></TableRow></TableHeader><TableBody>{items.map((item) => <TableRow key={item.id}><TableCell><div className="flex items-center gap-1"><span className="inline-block h-8 w-12 shrink-0 rounded-sm border border-black/20" style={{ background: filamentBackground(item.color_stops_json, item.color_hex) }}/><FilamentProgressGauge item={item}/><span className="ml-1">{item.color_name}</span></div></TableCell><TableCell>{item.material} · {item.diameter_mm} mm</TableCell><TableCell className="tabular-nums">{filamentRemainingPercent(item)}</TableCell><TableCell className="tabular-nums">{item.initial_weight_g} g</TableCell><TableCell><Button size="sm" variant="outline" onClick={() => editFilament(item)}>编辑</Button> <Button size="sm" variant="outline" onClick={() => { setMovementItem(item.id); setMovementType("outbound"); }}>消耗</Button> <Button size="sm" variant="ghost" onClick={() => session && void perform(() => deleteJson(session, `/admin-api/inventory/filaments/${item.id}`), "耗材已归档。")}><Trash2 className="h-4 w-4"/></Button></TableCell></TableRow>)}</TableBody></Table></div></CardContent></Card>);
  }
}

function PartPhoto({ value, name }: { value: string | null; name: string }) {
  const key = localPhotoKey(value);
  if (key) return <ComponentPhoto photoKey={key} name={name} kind="part" compact/>;
  const url = remoteImageUrl(value);
  return url ? <img src={url} alt={`${name}预览`} loading="lazy" className="h-20 w-20 shrink-0 rounded-md border bg-white object-contain"/>
    : <div className="flex h-20 w-20 shrink-0 items-center justify-center rounded-md border bg-muted text-muted-foreground"><ImagePlus className="h-6 w-6"/></div>;
}

function EmptyGroups({ label }: { label: string }) {
  return <Alert><AlertTitle>尚未配置{label}</AlertTitle><AlertDescription>请在 <Link className="underline" to="/settings">设置中的仓库树管理</Link> 创建一级分类和对应二级库位，随后返回此处刷新。</AlertDescription></Alert>;
}

function filamentGroupsEmpty(count: number) { return count === 0; }

function Field({ label, children }: { label: string; children: ReactNode }) {
  return <label className="space-y-1 text-sm"><span>{label}</span>{children}</label>;
}

function depthOf(group: Group, groups: Group[]): number {
  let depth = 0;
  let current: Group | undefined = group;
  const seen = new Set<string>();
  while (current?.parent_id && !seen.has(current.id)) {
    seen.add(current.id);
    depth += 1;
    current = groups.find((item) => item.id === current?.parent_id);
  }
  return depth;
}

function rootOf(group: Group, groups: Group[]): string | null {
  let current: Group | undefined = group;
  const seen = new Set<string>();
  while (current && !seen.has(current.id)) {
    if (["lcsc-component-library", "filament-warehouse-root", "misc-warehouse-root"].includes(current.id)) return current.id;
    seen.add(current.id);
    current = groups.find((item) => item.id === current?.parent_id);
  }
  return null;
}

function groupPath(group: Group | undefined, groups: Group[]): string {
  if (!group) return "未分配分类";
  const parts = [group.name];
  let current = group;
  const seen = new Set<string>([group.id]);
  while (current.parent_id) {
    const parent = groups.find((item) => item.id === current.parent_id);
    if (!parent || seen.has(parent.id)) break;
    seen.add(parent.id);
    if (!["misc-warehouse-root", "filament-warehouse-root", "lcsc-component-library"].includes(parent.id)) parts.unshift(parent.name);
    current = parent;
  }
  return parts.join(" / ");
}

function filamentRemainingPercent(item: Filament): string {
  const initial = Number(item.initial_weight_g);
  const remaining = Number(item.remaining_weight_g);
  if (!Number.isFinite(initial) || !Number.isFinite(remaining) || initial <= 0 || remaining < 0) return "--";
  return `${((remaining / initial) * 100).toFixed(1)}%`;
}

function filamentGaugeTrackColor(hex: string | null): string {
  const source = /^#[0-9a-fA-F]{6}$/.test(hex ?? "") ? hex!.slice(1) : "FFFFFF";
  const red = Number.parseInt(source.slice(0, 2), 16) / 255;
  const green = Number.parseInt(source.slice(2, 4), 16) / 255;
  const blue = Number.parseInt(source.slice(4, 6), 16) / 255;
  const max = Math.max(red, green, blue);
  const min = Math.min(red, green, blue);
  const delta = max - min;
  let hue = 0;
  if (delta !== 0) {
    if (max === red) hue = 60 * (((green - blue) / delta) % 6);
    else if (max === green) hue = 60 * ((blue - red) / delta + 2);
    else hue = 60 * ((red - green) / delta + 4);
  }
  if (hue < 0) hue += 360;
  const saturation = max === 0 ? 18 : (delta / max) * 72;
  return `hsl(${(hue + 180) % 360} ${Math.max(18, Math.min(78, saturation))}% 12%)`;
}

function FilamentProgressGauge({ item }: { item: Filament }) {
  const initial = Number(item.initial_weight_g);
  const remaining = Number(item.remaining_weight_g);
  const fraction = Number.isFinite(initial) && Number.isFinite(remaining) && initial > 0 && remaining >= 0
    ? Math.max(0, Math.min(1, remaining / initial))
    : 0;
  const color = filamentColors(item.color_stops_json, item.color_hex)[0];
  const ticks = [0, 25, 50, 75, 100];
  return <div className="flex h-9 items-center" title={`该卷耗材剩余 ${filamentRemainingPercent(item)}`} aria-label={`该卷耗材剩余 ${filamentRemainingPercent(item)}`}>
    <div className="relative h-8 w-3 overflow-hidden rounded-[3px] border border-white/70 shadow-sm" style={{ backgroundColor: filamentGaugeTrackColor(color) }}>
      <div className="absolute bottom-0 left-0 right-0 rounded-[2px]" style={{ height: `${fraction * 100}%`, background: filamentBackground(item.color_stops_json, item.color_hex, "to top") }}/>
      {ticks.map((tick) => <span key={tick} className="absolute left-0 right-0 h-px bg-white/90" style={{ bottom: `${tick}%` }}/>) }
    </div>
  </div>;
}

function MovementCard({ title, unit, itemName, value, onValue, movementType, onType, allowInbound = true, busy, onCancel, onSubmit }: {
  title: string; unit: string; itemName: string; value: string; onValue: (value: string) => void;
  movementType: "inbound" | "outbound" | "adjustment"; onType: (value: "inbound" | "outbound" | "adjustment") => void;
  allowInbound?: boolean;
  busy: boolean; onCancel: () => void; onSubmit: (event: FormEvent) => void;
}) {
  const selectedType = !allowInbound && movementType === "inbound" ? "outbound" : movementType;
  return <Card><CardHeader><CardTitle>{title}</CardTitle><CardDescription>{itemName}</CardDescription></CardHeader><CardContent><form className="flex flex-wrap items-end gap-2" onSubmit={onSubmit}>
    <label className="space-y-1 text-sm"><span>操作</span><select className="block min-h-10 rounded-md border bg-background px-3" value={selectedType} onChange={(event) => onType(event.target.value as "inbound" | "outbound" | "adjustment")}>{allowInbound ? <option value="inbound">入库</option> : null}<option value="outbound">出库 / 消耗</option><option value="adjustment">调整</option></select></label>
    <Field label={`数量（${unit}）`}><Input className="w-36" type="number" min={selectedType === "adjustment" ? undefined : "0.1"} step="0.1" value={value} onChange={(event) => onValue(event.target.value)} required /></Field>
    <Button type="submit" disabled={busy}>确认操作</Button><Button type="button" variant="outline" onClick={onCancel}>取消</Button>
  </form></CardContent></Card>;
}

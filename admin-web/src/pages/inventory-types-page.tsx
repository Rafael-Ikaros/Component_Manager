import { useMemo, useState, type FormEvent, type ReactNode } from "react";
import { Archive, Printer, RefreshCw, Trash2 } from "lucide-react";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAdminResource } from "@/hooks/use-admin-resource";
import { useAuth } from "@/hooks/use-auth";
import { deleteJson, downloadInventoryPack, importInventoryPack, postJson, putJson } from "@/lib/api";

type Group = { id: string; inventory_type: "component" | "misc"; parent_id: string | null; name: string; source: string; source_key: string | null; sort_order: number; updated_at: string; assigned_components?: number; item_count?: number };
type Filament = { id: string; material: string; brand: string; color_name: string; color_hex: string | null; diameter_mm: string; initial_weight_g: string; remaining_weight_g: string; spool_weight_g: string | null; sku: string | null; note: string | null };
type MiscItem = { id: string; sku: string | null; name: string; description: string | null; group_id: string | null; group_name?: string | null; unit: string; quantity: number; min_stock: number };
type Tab = "filament" | "misc" | "backup";

export function InventoryTypesPage() {
  const { session } = useAuth();
  const [tab, setTab] = useState<Tab>("filament");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [material, setMaterial] = useState("PLA");
  const [brand, setBrand] = useState("");
  const [colorName, setColorName] = useState("");
  const [colorHex, setColorHex] = useState("#ffffff");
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
  const [miscMinStock, setMiscMinStock] = useState("0");
  const [miscGroup, setMiscGroup] = useState("");
  const [editingMiscId, setEditingMiscId] = useState<string | null>(null);
  const [movementItem, setMovementItem] = useState("");
  const [movementType, setMovementType] = useState<"inbound" | "outbound" | "adjustment">("outbound");
  const [movementQuantity, setMovementQuantity] = useState("100");
  const [movementDestination, setMovementDestination] = useState("");
  const [restoreMode, setRestoreMode] = useState<"merge" | "replace">("merge");
  const [packFile, setPackFile] = useState<File | null>(null);

  const miscGroups = useAdminResource<{ items: Group[] }>("/admin-api/inventory/groups?inventory_type=misc");
  const filaments = useAdminResource<{ items: Filament[] }>("/admin-api/inventory/filaments");
  const miscellaneous = useAdminResource<{ items: MiscItem[] }>("/admin-api/inventory/misc");
  const movements = useAdminResource<{ items: Array<{ id: string; inventory_type: string; item_id: string; movement_type: string; quantity: string; unit: string; reason: string; happened_at: string }> }>("/admin-api/inventory/movements?limit=100");
  const groupRows = miscGroups.data?.items ?? [];
  const miscLeafGroups = useMemo(() => groupRows.filter((group) => rootOf(group, groupRows) === "misc-warehouse-root" && depthOf(group, groupRows) === 2), [groupRows]);
  const groupName = useMemo(() => new Map(groupRows.map((item) => [item.id, item.name])), [groupRows]);

  async function refreshAll() {
    await Promise.all([miscGroups.reload(), filaments.reload(), miscellaneous.reload(), movements.reload()]);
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

  async function addFilament(event: FormEvent) {
    event.preventDefault();
    if (!session) return;
    const payload = {
      material,
      brand,
      color_name: colorName,
      color_hex: /^#[0-9a-fA-F]{6}$/.test(colorHex) ? colorHex : null,
      diameter_mm: diameter,
      initial_weight_g: weight,
      remaining_weight_g: remainingWeight,
      spool_weight_g: spoolWeight || null,
      sku: filamentSku || null,
      note: filamentNote || null,
    };
    await perform(() => editingFilamentId
      ? putJson(session, `/admin-api/inventory/filaments/${editingFilamentId}`, payload)
      : postJson(session, "/admin-api/inventory/filaments", payload), editingFilamentId ? "耗材信息已更新。" : "耗材已入库。");
    resetFilamentForm();
  }

  function resetFilamentForm() {
    setBrand(""); setColorName(""); setColorHex("#ffffff"); setWeight("1000"); setRemainingWeight("1000");
    setFilamentSku(""); setSpoolWeight(""); setFilamentNote(""); setDiameter("1.75"); setEditingFilamentId(null);
  }

  function editFilament(item: Filament) {
    setEditingFilamentId(item.id); setMaterial(item.material); setBrand(item.brand); setColorName(item.color_name);
    setColorHex(item.color_hex ?? "#ffffff"); setWeight(item.initial_weight_g); setRemainingWeight(item.remaining_weight_g);
    setDiameter(item.diameter_mm); setFilamentSku(item.sku ?? ""); setSpoolWeight(item.spool_weight_g ?? ""); setFilamentNote(item.note ?? "");
  }

  async function addMisc(event: FormEvent) {
    event.preventDefault();
    if (!session) return;
    const payload = {
      name: miscName, sku: miscSku || null, description: miscDescription || null, unit: miscUnit,
      quantity: Number(miscQuantity), min_stock: Number(miscMinStock), group_id: miscGroup || null,
    };
    await perform(() => editingMiscId
      ? putJson(session, `/admin-api/inventory/misc/${editingMiscId}`, payload)
      : postJson(session, "/admin-api/inventory/misc", payload), editingMiscId ? "其他零件信息已更新。" : "其他零件已入库。");
    resetMiscForm();
  }

  function resetMiscForm() {
    setEditingMiscId(null); setMiscName(""); setMiscSku(""); setMiscQuantity("0"); setMiscUnit("件");
    setMiscGroup(""); setMiscDescription(""); setMiscMinStock("0");
  }

  function editMisc(item: MiscItem) {
    setEditingMiscId(item.id); setMiscName(item.name); setMiscSku(item.sku ?? ""); setMiscQuantity(String(item.quantity));
    setMiscUnit(item.unit); setMiscGroup(item.group_id ?? ""); setMiscDescription(item.description ?? ""); setMiscMinStock(String(item.min_stock ?? 0));
  }

  async function recordMovement(event: FormEvent) {
    event.preventDefault();
    if (!session) return;
    const isFilament = tab === "filament";
    const path = isFilament ? `/admin-api/inventory/filaments/${movementItem}/movements` : `/admin-api/inventory/misc/${movementItem}/movements`;
    await perform(() => postJson(session, path, {
      movement_type: movementType,
      quantity: movementQuantity,
      reason: movementType === "inbound" ? "Web 入库" : movementType === "outbound" ? "Web 出库" : "库存调整 / 分类转移",
      destination_group_id: !isFilament ? (movementDestination || null) : null,
    }), "库存流水已记录。");
    setMovementQuantity(isFilament ? "100" : "1");
  }

  async function restorePack() {
    if (!session || !packFile) return;
    if (restoreMode === "replace" && !window.confirm("完整恢复会替换当前账户的库存、分类、耗材、其他零件和 BOM 数据。建议先导出当前 PACK 备份。继续吗？")) return;
    await perform(() => importInventoryPack(session, packFile, restoreMode), restoreMode === "merge" ? "PACK 合并导入完成。" : "PACK 完整恢复完成。");
    setPackFile(null);
  }

  const currentFilament = filaments.data?.items.find((item) => item.id === movementItem);
  const currentMisc = miscellaneous.data?.items.find((item) => item.id === movementItem);

  return <section className="space-y-4 lg:space-y-6">
    <header className="space-y-2">
      <h2 className="text-2xl font-semibold tracking-tight lg:text-3xl">耗材库存</h2>
    </header>
    {error ? <Alert variant="destructive"><AlertTitle>操作失败</AlertTitle><AlertDescription>{error}</AlertDescription></Alert> : null}
    {message ? <Alert><AlertDescription>{message}</AlertDescription></Alert> : null}
    <div className="flex flex-wrap gap-2">
      <Button variant={tab === "filament" ? "default" : "outline"} onClick={() => { setTab("filament"); setMovementItem(""); }}><Printer className="mr-2 h-4 w-4"/>3D 打印耗材</Button>
      <Button variant={tab === "misc" ? "default" : "outline"} onClick={() => { setTab("misc"); setMovementItem(""); }}><Archive className="mr-2 h-4 w-4"/>其他零件</Button>
      <Button variant={tab === "backup" ? "default" : "outline"} onClick={() => { setTab("backup"); setMovementItem(""); }}><RefreshCw className="mr-2 h-4 w-4"/>备份恢复</Button>
    </div>

    {tab === "filament" ? <>
      <Card>
        <CardHeader><CardTitle>{editingFilamentId ? "编辑 3D 打印耗材" : "3D 打印耗材入库"}</CardTitle><CardDescription>每卷耗材按品牌和材料类型自动归入仓库树。重量单位为克。</CardDescription></CardHeader>
        <CardContent><form className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4" onSubmit={addFilament}>
          <label className="space-y-1 text-sm"><span>材料类型</span><select className="min-h-10 w-full rounded-md border bg-background px-3" value={material} onChange={(event) => setMaterial(event.target.value)}>{["PLA", "PLA+", "PETG", "ABS", "ASA", "TPU", "PA", "PC", "PVA", "其他"].map((value) => <option key={value}>{value}</option>)}</select></label>
          <Field label="品牌"><Input value={brand} onChange={(event) => setBrand(event.target.value)} required /></Field>
          <Field label="颜色名称"><Input value={colorName} onChange={(event) => setColorName(event.target.value)} required /></Field>
          <label className="space-y-1 text-sm"><span>颜色 HEX</span><div className="flex gap-2"><Input className="h-10 w-16 px-1" type="color" value={colorHex} onChange={(event) => setColorHex(event.target.value)} aria-label="颜色取色轮"/><Input aria-label="颜色 HEX 值" value={colorHex} onChange={(event) => setColorHex(event.target.value)} /></div></label>
          <Field label="初始净重（g）"><Input value={weight} onChange={(event) => setWeight(event.target.value)} type="number" min="1" step="0.1" required /></Field>
          <Field label="当前余量（g）"><Input value={remainingWeight} onChange={(event) => setRemainingWeight(event.target.value)} type="number" min="0" step="0.1" required /></Field>
          <Field label="线径（mm）"><Input value={diameter} onChange={(event) => setDiameter(event.target.value)} type="number" min="0.1" step="0.01" required /></Field>
          <Field label="耗材 SKU"><Input value={filamentSku} onChange={(event) => setFilamentSku(event.target.value)} /></Field>
          <Field label="空卷重量（g）"><Input value={spoolWeight} onChange={(event) => setSpoolWeight(event.target.value)} type="number" min="0" step="0.1" /></Field>
          <Field label="备注"><Input value={filamentNote} onChange={(event) => setFilamentNote(event.target.value)} /></Field>
          <div className="flex flex-wrap items-end gap-2"><Button type="submit" disabled={busy || !session || !brand.trim() || !colorName.trim()}>{editingFilamentId ? "保存修改" : "添加耗材卷"}</Button>{editingFilamentId ? <Button type="button" variant="outline" onClick={resetFilamentForm}>取消编辑</Button> : null}</div>
        </form></CardContent>
      </Card>
      <Card><CardHeader><CardTitle>3D 打印耗材库存</CardTitle></CardHeader><CardContent>
        {(filaments.data?.items.length ?? 0) === 0 ? <p className="text-sm text-muted-foreground">暂无 3D 打印耗材。</p> : <div className="overflow-x-auto"><Table><TableHeader><TableRow><TableHead>材料 / 线径</TableHead><TableHead>品牌</TableHead><TableHead>颜色</TableHead><TableHead>当前余量</TableHead><TableHead>初始净重</TableHead><TableHead>操作</TableHead></TableRow></TableHeader><TableBody>{filaments.data?.items.map((item) => <TableRow key={item.id}><TableCell>{item.material} · {item.diameter_mm} mm</TableCell><TableCell>{item.brand}</TableCell><TableCell><span className="mr-2 inline-block h-4 w-4 rounded-full border align-middle" style={{ backgroundColor: item.color_hex ?? "#ddd" }}/>{item.color_name}</TableCell><TableCell className="tabular-nums">{item.remaining_weight_g} g</TableCell><TableCell className="tabular-nums">{item.initial_weight_g} g</TableCell><TableCell><Button size="sm" variant="outline" onClick={() => editFilament(item)}>编辑</Button> <Button size="sm" variant="outline" onClick={() => { setMovementItem(item.id); setMovementType("outbound"); }}>消耗</Button> <Button size="sm" variant="ghost" onClick={() => session && void perform(() => deleteJson(session, `/admin-api/inventory/filaments/${item.id}`), "耗材已归档。")}><Trash2 className="h-4 w-4"/></Button></TableCell></TableRow>)}</TableBody></Table></div>}
      </CardContent></Card>
      {movementItem && tab === "filament" ? <MovementCard title="耗材出入库 / 消耗" unit="g" itemName={currentFilament?.color_name ?? "耗材"} value={movementQuantity} onValue={setMovementQuantity} movementType={movementType} onType={setMovementType} busy={busy} onCancel={() => setMovementItem("")} onSubmit={recordMovement}/> : null}
    </> : null}

    {tab === "misc" ? <>
      <Card>
        <CardHeader><CardTitle>{editingMiscId ? "编辑其他零件" : "其他零件入库"}</CardTitle><CardDescription>分类层级在设置中的仓库树管理里维护。</CardDescription></CardHeader>
        <CardContent><form className="grid gap-3 sm:grid-cols-2 lg:grid-cols-4" onSubmit={addMisc}>
          <Field label="物品名称"><Input value={miscName} onChange={(event) => setMiscName(event.target.value)} required /></Field>
          <Field label="编号"><Input value={miscSku} onChange={(event) => setMiscSku(event.target.value)} /></Field>
          <Field label="数量"><Input value={miscQuantity} onChange={(event) => setMiscQuantity(event.target.value)} type="number" min="0" step="1" required readOnly={!!editingMiscId}/></Field>
          <Field label="计量单位"><Input value={miscUnit} onChange={(event) => setMiscUnit(event.target.value)} required /></Field>
          <Field label="最低库存"><Input value={miscMinStock} onChange={(event) => setMiscMinStock(event.target.value)} type="number" min="0" step="1" /></Field>
          <Field label="描述"><Input value={miscDescription} onChange={(event) => setMiscDescription(event.target.value)} /></Field>
          <label className="space-y-1 text-sm"><span>二级分类</span><select className="min-h-10 w-full rounded-md border bg-background px-3" value={miscGroup} onChange={(event) => setMiscGroup(event.target.value)} disabled={!!editingMiscId} required><option value=""></option>{miscLeafGroups.map((group) => <option key={group.id} value={group.id}>{groupPath(group, groupRows)}</option>)}</select></label>
          <div className="flex flex-wrap items-end gap-2"><Button type="submit" disabled={busy || !session || !miscName.trim() || !miscGroup}>{editingMiscId ? "保存修改" : "入库"}</Button>{editingMiscId ? <Button type="button" variant="outline" onClick={resetMiscForm}>取消编辑</Button> : null}</div>
        </form></CardContent>
      </Card>
      <Card><CardHeader><CardTitle>其他零件库存</CardTitle></CardHeader><CardContent>
        {(miscellaneous.data?.items.length ?? 0) === 0 ? <p className="text-sm text-muted-foreground">暂无其他零件。</p> : <div className="overflow-x-auto"><Table><TableHeader><TableRow><TableHead>物品</TableHead><TableHead>编号</TableHead><TableHead>分类</TableHead><TableHead>数量</TableHead><TableHead>单位</TableHead><TableHead>操作</TableHead></TableRow></TableHeader><TableBody>{miscellaneous.data?.items.map((item) => <TableRow key={item.id}><TableCell className="font-medium">{item.name}</TableCell><TableCell>{item.sku || ""}</TableCell><TableCell>{item.group_name || groupPath(groupRows.find((group) => group.id === item.group_id), groupRows)}</TableCell><TableCell className="tabular-nums">{item.quantity}</TableCell><TableCell>{item.unit}</TableCell><TableCell><Button size="sm" variant="outline" onClick={() => editMisc(item)}>编辑</Button> <Button size="sm" variant="outline" onClick={() => { setMovementItem(item.id); setMovementType("outbound"); setMovementDestination(item.group_id ?? ""); }}>出入库</Button> <Button size="sm" variant="ghost" onClick={() => session && void perform(() => deleteJson(session, `/admin-api/inventory/misc/${item.id}`), "其他零件已归档。")}><Trash2 className="h-4 w-4"/></Button></TableCell></TableRow>)}</TableBody></Table></div>}
      </CardContent></Card>
      {movementItem && tab === "misc" ? <><MovementCard title="其他零件出入库 / 分类调整" unit={currentMisc?.unit ?? "件"} itemName={currentMisc?.name ?? "其他零件"} value={movementQuantity} onValue={setMovementQuantity} movementType={movementType} onType={setMovementType} busy={busy} onCancel={() => setMovementItem("")} onSubmit={recordMovement}/>
        <label className="block max-w-md space-y-1 text-sm"><span>目标二级分类</span><select className="min-h-10 w-full rounded-md border bg-background px-3" value={movementDestination} onChange={(event) => setMovementDestination(event.target.value)}><option value="">保持当前分类</option>{miscLeafGroups.map((group) => <option key={group.id} value={group.id}>{groupPath(group, groupRows)}</option>)}</select></label>
      </> : null}
    </> : null}

    {tab === "backup" ? <Card>
      <CardHeader><CardTitle>PACK 完整备份</CardTitle><CardDescription>包含元件、仓库树、分类规则、3D 打印耗材、其他零件、库存流水及 BOM 预设。旧版本备份会在恢复时自动迁移至新的仓库树。</CardDescription></CardHeader>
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

    <Card><CardHeader><CardTitle>近期库存流水</CardTitle><CardDescription>最近 100 条耗材和其他零件操作记录。</CardDescription></CardHeader><CardContent>
      {movements.data?.items.length ? <div className="overflow-x-auto"><Table><TableHeader><TableRow><TableHead>类型</TableHead><TableHead>物品 ID</TableHead><TableHead>操作</TableHead><TableHead>数量</TableHead><TableHead>原因</TableHead><TableHead>时间</TableHead></TableRow></TableHeader><TableBody>{movements.data.items.map((item) => <TableRow key={item.id}><TableCell>{item.inventory_type === "filament" ? "3D 打印耗材" : "其他零件"}</TableCell><TableCell className="font-mono text-xs">{item.item_id}</TableCell><TableCell>{item.movement_type === "inbound" ? "入库" : item.movement_type === "outbound" ? "出库 / 消耗" : "调整 / 转移"}</TableCell><TableCell>{item.quantity} {item.unit}</TableCell><TableCell>{item.reason}</TableCell><TableCell>{item.happened_at}</TableCell></TableRow>)}</TableBody></Table></div> : <p className="text-sm text-muted-foreground">暂无库存流水。</p>}
    </CardContent></Card>
    <div className="flex justify-end"><Button variant="ghost" size="sm" onClick={() => void refreshAll()} disabled={busy}><RefreshCw className="mr-2 h-4 w-4"/>刷新库存数据</Button></div>
  </section>;
}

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
  if (!group) return "";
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

function MovementCard({ title, unit, itemName, value, onValue, movementType, onType, busy, onCancel, onSubmit }: {
  title: string; unit: string; itemName: string; value: string; onValue: (value: string) => void;
  movementType: "inbound" | "outbound" | "adjustment"; onType: (value: "inbound" | "outbound" | "adjustment") => void;
  busy: boolean; onCancel: () => void; onSubmit: (event: FormEvent) => void;
}) {
  return <Card><CardHeader><CardTitle>{title}</CardTitle><CardDescription>{itemName}</CardDescription></CardHeader><CardContent><form className="flex flex-wrap items-end gap-2" onSubmit={onSubmit}>
    <label className="space-y-1 text-sm"><span>操作</span><select className="block min-h-10 rounded-md border bg-background px-3" value={movementType} onChange={(event) => onType(event.target.value as "inbound" | "outbound" | "adjustment")}><option value="inbound">入库</option><option value="outbound">出库 / 消耗</option><option value="adjustment">调整</option></select></label>
    <Field label={`数量（${unit}）`}><Input className="w-36" type="number" min={movementType === "adjustment" ? undefined : "0.1"} step="0.1" value={value} onChange={(event) => onValue(event.target.value)} required /></Field>
    <Button type="submit" disabled={busy}>确认操作</Button><Button type="button" variant="outline" onClick={onCancel}>取消</Button>
  </form></CardContent></Card>;
}

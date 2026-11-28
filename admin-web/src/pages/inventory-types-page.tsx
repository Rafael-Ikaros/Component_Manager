import { useMemo, useState, type FormEvent } from "react";
import { Archive, ChevronDown, Folder, FolderPlus, Package, Printer, RefreshCw, Trash2 } from "lucide-react";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAdminResource } from "@/hooks/use-admin-resource";
import { useAuth } from "@/hooks/use-auth";
import { deleteJson, downloadInventoryPack, importInventoryPack, postJson, putJson } from "@/lib/api";
import { useI18n } from "@/lib/i18n";

type Group = { id: string; inventory_type: "component" | "misc"; parent_id: string | null; name: string; source: string; source_key: string | null; sort_order: number; updated_at: string; assigned_components?: number; item_count?: number };
type Filament = { id: string; material: string; brand: string; color_name: string; color_hex: string | null; diameter_mm: string; initial_weight_g: string; remaining_weight_g: string; spool_weight_g: string | null; sku: string | null; note: string | null };
type MiscItem = { id: string; sku: string | null; name: string; description: string | null; group_id: string | null; group_name?: string | null; unit: string; quantity: number; min_stock: number };
type Tab = "component" | "filament" | "misc" | "backup";
type MigrationPreview = { total_components: number; pending_components: number; already_classified: number; unclassified: number; suggested_groups: Record<string, number> };

export function InventoryTypesPage() {
  useI18n();
  const { session } = useAuth();
  const [tab, setTab] = useState<Tab>("component");
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [groupType, setGroupType] = useState<"component" | "misc">("component");
  const [newGroupName, setNewGroupName] = useState("");
  const [newGroupParent, setNewGroupParent] = useState("lcsc-component-library");
  const [ruleTarget, setRuleTarget] = useState("");
  const [ruleKeywords, setRuleKeywords] = useState("");
  const [ruleField, setRuleField] = useState<"category_contains" | "package_contains" | "name_contains" | "sku_prefix">("category_contains");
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
  const [editingMiscId, setEditingMiscId] = useState<string | null>(null);
  const [diameter, setDiameter] = useState("1.75");
  const [miscName, setMiscName] = useState("");
  const [miscSku, setMiscSku] = useState("");
  const [miscUnit, setMiscUnit] = useState("件");
  const [miscQuantity, setMiscQuantity] = useState("0");
  const [miscDescription, setMiscDescription] = useState("");
  const [miscMinStock, setMiscMinStock] = useState("0");
  const [miscGroup, setMiscGroup] = useState("");
  const [movementItem, setMovementItem] = useState("");
  const [movementType, setMovementType] = useState<"inbound" | "outbound" | "adjustment">("outbound");
  const [movementQuantity, setMovementQuantity] = useState("100");
  const [movementDestination, setMovementDestination] = useState("");
  const [restoreMode, setRestoreMode] = useState<"merge" | "replace">("merge");
  const [packFile, setPackFile] = useState<File | null>(null);

  const componentGroups = useAdminResource<{ items: Group[] }>("/admin-api/inventory/groups?inventory_type=component");
  const miscGroups = useAdminResource<{ items: Group[] }>("/admin-api/inventory/groups?inventory_type=misc");
  const filaments = useAdminResource<{ items: Filament[] }>("/admin-api/inventory/filaments");
  const miscellaneous = useAdminResource<{ items: MiscItem[] }>("/admin-api/inventory/misc");
  const rules = useAdminResource<{ items: Array<{ id: string; group_id: string; priority: number; matcher: Record<string, string[]> }> }>("/admin-api/inventory/rules");
  const migration = useAdminResource<MigrationPreview>("/admin-api/inventory/classification-migration/preview");
  const movements = useAdminResource<{ items: Array<{ id: string; inventory_type: string; item_id: string; movement_type: string; quantity: string; unit: string; reason: string; happened_at: string }> }>("/admin-api/inventory/movements?limit=100");
  const groups = groupType === "component" ? componentGroups : miscGroups;
  const activeGroups = groups.data?.items ?? [];
  const allGroups = [...(componentGroups.data?.items ?? []), ...(miscGroups.data?.items ?? [])];
  const groupName = useMemo(() => new Map(allGroups.map((item) => [item.id, item.name])), [allGroups]);

  const componentDepth = (groupId: string) => {
    let depth = 0;
    let current = componentGroups.data?.items.find((item) => item.id === groupId);
    const seen = new Set<string>();
    while (current?.parent_id && !seen.has(current.id)) {
      seen.add(current.id);
      depth += 1;
      current = componentGroups.data?.items.find((item) => item.id === current?.parent_id);
    }
    return depth;
  };
  const selectableParents = groupType === "component"
    ? activeGroups.filter((group) => componentDepth(group.id) <= 1)
    : activeGroups;

  async function refreshAll() {
    await Promise.all([componentGroups.reload(), miscGroups.reload(), filaments.reload(), miscellaneous.reload(), rules.reload(), migration.reload(), movements.reload()]);
  }
  async function perform(action: () => Promise<unknown>, success: string) {
    setBusy(true); setError(null); setMessage(null);
    try { await action(); setMessage(success); await refreshAll(); }
    catch (reason) { setError(reason instanceof Error ? reason.message : String(reason)); }
    finally { setBusy(false); }
  }

  async function createGroup(event: FormEvent) {
    event.preventDefault();
    const name = newGroupName.trim(); if (!name) return;
    const id = `${groupType}-${crypto.randomUUID()}`;
    await perform(() => postJson(session!, "/admin-api/inventory/groups", {
      id, inventory_type: groupType,
      parent_id: groupType === "component" ? (newGroupParent || "lcsc-component-library") : (newGroupParent || null),
      name, source: "custom", sort_order: 0,
    }), "分类区域已创建。");
    setNewGroupName(""); setNewGroupParent(groupType === "component" ? "lcsc-component-library" : "");
  }

  async function createRule(event: FormEvent) {
    event.preventDefault();
    const values = ruleKeywords.split(/[，,;；]/).map((value) => value.trim()).filter(Boolean);
    if (!ruleTarget || !values.length) return;
    await perform(() => postJson(session!, "/admin-api/inventory/rules", {
      group_id: ruleTarget, priority: 50, matcher: { [ruleField]: values }, enabled: true,
    }), "自动分类规则已保存。");
    setRuleKeywords("");
  }

  async function migrateOldComponents() {
    if (!session || !window.confirm("将按照元件类别和封装识别旧库存，为尚未人工指定分类的元件建立分类关系。现有库存、数量、流水和物理库位都会保留。继续吗？")) return;
    setBusy(true); setError(null); setMessage(null);
    try {
      const result = await postJson<{ migrated: number; skipped: number }>(session, "/admin-api/inventory/classification-migration/apply", {});
      await refreshAll();
      setMessage(`分类迁移完成：${result.migrated} 个元件已分类，${result.skipped} 个元件保留原状态或待人工分类。`);
    } catch (reason) { setError(reason instanceof Error ? reason.message : String(reason)); }
    finally { setBusy(false); }
  }



  function printGroupLabel(group: Group) {
    const popup = window.open("", "_blank", "width=520,height=620");
    if (!popup) { setError("浏览器阻止了打印窗口，请允许此站点打开弹出窗口。"); return; }
    const title = escapeHtml(group.name);
    const parentNames: string[] = [];
    let parent = activeGroups.find((item) => item.id === group.parent_id);
    while (parent) { parentNames.unshift(parent.name); parent = activeGroups.find((item) => item.id === parent?.parent_id); }
    const path = escapeHtml([...parentNames, group.name].join(" / "));
    popup.document.open();
    popup.document.write(`<!doctype html><html><head><meta charset="utf-8"><title>${title}</title><style>@page{size:60mm 35mm;margin:2mm}body{font-family:Arial,sans-serif;margin:0}.label{width:56mm;height:31mm;display:flex;flex-direction:column;justify-content:center;gap:3mm;box-sizing:border-box}.kind{font-size:8pt;color:#555}.name{font-size:16pt;font-weight:700;overflow-wrap:anywhere}.path{font-size:7pt;color:#555;overflow-wrap:anywhere}</style></head><body><article class="label"><div class="kind">${group.inventory_type === "component" ? "COMPONENT CATEGORY" : "MISC STORAGE AREA"}</div><div class="name">${title}</div><div class="path">${path}</div></article><script>window.onload=()=>window.print()<\/script></body></html>`);
    popup.document.close();
  }

  async function addFilament(event: FormEvent) {
    event.preventDefault();
    const payload = { material, brand, color_name: colorName, color_hex: colorHex, diameter_mm: diameter,
      initial_weight_g: weight, remaining_weight_g: remainingWeight, spool_weight_g: spoolWeight || null, sku: filamentSku || null, note: filamentNote || null };
    await perform(() => editingFilamentId
      ? putJson(session!, `/admin-api/inventory/filaments/${editingFilamentId}`, payload)
      : postJson(session!, "/admin-api/inventory/filaments", payload), editingFilamentId ? "耗材信息已更新。" : "耗材已入库。");
    setBrand(""); setColorName(""); setWeight("1000"); setRemainingWeight("1000"); setFilamentSku(""); setSpoolWeight(""); setFilamentNote(""); setEditingFilamentId(null);
  }

  function editFilament(item: Filament) {
    setEditingFilamentId(item.id); setMaterial(item.material); setBrand(item.brand); setColorName(item.color_name);
    setColorHex(item.color_hex ?? "#ffffff"); setWeight(item.initial_weight_g); setRemainingWeight(item.remaining_weight_g); setDiameter(item.diameter_mm);
    setFilamentSku(item.sku ?? ""); setSpoolWeight(item.spool_weight_g ?? ""); setFilamentNote(item.note ?? "");
  }

  async function addMisc(event: FormEvent) {
    event.preventDefault();
    const payload = { name: miscName, sku: miscSku || null, description: miscDescription || null, unit: miscUnit, quantity: Number(miscQuantity), min_stock: Number(miscMinStock), group_id: miscGroup || null };
    await perform(() => editingMiscId
      ? putJson(session!, `/admin-api/inventory/misc/${editingMiscId}`, payload)
      : postJson(session!, "/admin-api/inventory/misc", payload), editingMiscId ? "零散物品信息已更新。" : "零散物品已入库。");
    setMiscName(""); setMiscSku(""); setMiscQuantity("0"); setMiscDescription(""); setMiscMinStock("0"); setEditingMiscId(null);
  }

  function editMisc(item: MiscItem) {
    setEditingMiscId(item.id); setMiscName(item.name); setMiscSku(item.sku ?? ""); setMiscQuantity(String(item.quantity));
    setMiscUnit(item.unit); setMiscGroup(item.group_id ?? ""); setMiscDescription(item.description ?? ""); setMiscMinStock(String(item.min_stock ?? 0));
  }

  async function recordMovement(event: FormEvent) {
    event.preventDefault();
    const isFilament = tab === "filament";
    const path = isFilament ? `/admin-api/inventory/filaments/${movementItem}/movements` : `/admin-api/inventory/misc/${movementItem}/movements`;
    await perform(() => postJson(session!, path, {
      movement_type: movementType, quantity: movementQuantity,
      reason: movementType === "inbound" ? "Web 入库" : movementType === "outbound" ? "Web 出库" : "库存调整 / 区域转移",
      destination_group_id: !isFilament ? (movementDestination || null) : null,
    }), "库存流水已记录。");
    setMovementQuantity(isFilament ? "100" : "1");
  }

  async function restorePack() {
    if (!session || !packFile) return;
    if (restoreMode === "replace" && !window.confirm("完整恢复会替换当前账户的库存、分类、耗材、零散物品和 BOM 数据。建议先导出当前 PACK 备份。继续吗？")) return;
    await perform(() => importInventoryPack(session, packFile, restoreMode), restoreMode === "merge" ? "PACK 合并导入完成。" : "PACK 完整恢复完成。");
    setPackFile(null);
  }


  return <section className="space-y-4 lg:space-y-6">
    <header className="space-y-2">
      <h2 className="text-2xl font-semibold tracking-tight lg:text-3xl">多类型库存</h2>
      <p className="max-w-3xl text-sm text-slate-600">电子元器件分类树、3D 打印耗材和零散物品使用独立的数据模型，并通过同一账户同步。</p>
    </header>
    {error ? <Alert variant="destructive"><AlertTitle>操作失败</AlertTitle><AlertDescription>{error}</AlertDescription></Alert> : null}
    {message ? <Alert><AlertDescription>{message}</AlertDescription></Alert> : null}
    <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
      <Button variant={tab === "component" ? "default" : "outline"} onClick={() => { setTab("component"); setGroupType("component"); setNewGroupParent("lcsc-component-library"); }}><Package className="mr-2 h-4 w-4"/>元件分类</Button>
      <Button variant={tab === "filament" ? "default" : "outline"} onClick={() => setTab("filament")}><Printer className="mr-2 h-4 w-4"/>3D 耗材</Button>
      <Button variant={tab === "misc" ? "default" : "outline"} onClick={() => { setTab("misc"); setGroupType("misc"); setNewGroupParent(""); }}><Archive className="mr-2 h-4 w-4"/>零散物品</Button>
      <Button variant={tab === "backup" ? "default" : "outline"} onClick={() => setTab("backup")}><RefreshCw className="mr-2 h-4 w-4"/>备份恢复</Button>
    </div>

    {tab === "component" || tab === "misc" ? <>
      <Card>
        <CardHeader><CardTitle>{tab === "component" ? "元器件分类树" : "零散物品区域树"}</CardTitle><CardDescription>{tab === "component" ? "固定使用“元件库 → 元件类型 → 元件封装”三级结构。元件类型和封装均可自定义，不依赖外部分类接口。" : "零散物品使用独立的区域树，可按房间、柜子、抽屉和盒子建立层级。"}</CardDescription></CardHeader>
        <CardContent className="space-y-4">
          <form className="grid gap-2 sm:grid-cols-[minmax(0,1fr)_minmax(0,1fr)_auto]" onSubmit={createGroup}>
            <Input value={newGroupName} onChange={(e) => setNewGroupName(e.target.value)} placeholder="新分类 / 区域名称" required />
            <select className="min-h-10 rounded-md border bg-background px-3 text-sm" value={newGroupParent} onChange={(e) => setNewGroupParent(e.target.value)}>
              {groupType === "misc" ? <option value="">创建根区域</option> : null}
              {selectableParents.map((group) => <option key={group.id} value={group.id}>{group.parent_id ? `${groupName.get(group.parent_id) ?? ""} / ` : ""}{group.name}{group.id === "lcsc-component-library" ? "（添加元件类型）" : groupType === "component" ? "（添加封装）" : ""}</option>)}
            </select>
            <Button type="submit" disabled={busy || !newGroupName.trim()}><FolderPlus className="mr-2 h-4 w-4"/>新建</Button>
          </form>
          <GroupTree items={activeGroups} parentId={null} depth={0}
            onDelete={(id) => void perform(() => deleteJson(session!, `/admin-api/inventory/groups/${id}`), "分类已删除。")}
            onRename={(group) => {
              const name = window.prompt("输入新的分类名称", group.name)?.trim();
              if (!name || name === group.name) return;
              void perform(() => putJson(session!, `/admin-api/inventory/groups/${group.id}`, { parent_id: group.parent_id, name, sort_order: group.sort_order, expected_updated_at: group.updated_at }), "分类名称已更新。");
            }}
            onPrint={printGroupLabel} />
        </CardContent>
      </Card>
      {tab === "component" ? <>
        <Card>
          <CardHeader><CardTitle>自动分类规则</CardTitle><CardDescription>规则优先于默认识别。多个关键词以逗号分隔，命中后仍可在分类树中人工调整元件归属。</CardDescription></CardHeader>
          <CardContent className="space-y-3">
            <form className="grid gap-2 sm:grid-cols-[minmax(0,1fr)_180px_minmax(0,1fr)_auto]" onSubmit={createRule}>
              <select className="min-h-10 rounded-md border bg-background px-3 text-sm" value={ruleTarget} onChange={(e) => setRuleTarget(e.target.value)}><option value="">选择目标分类</option>{componentGroups.data?.items.map((group) => <option key={group.id} value={group.id}>{group.name}</option>)}</select>
              <select className="min-h-10 rounded-md border bg-background px-3 text-sm" value={ruleField} onChange={(e) => setRuleField(e.target.value as typeof ruleField)}><option value="category_contains">元件类别关键词</option><option value="package_contains">封装关键词</option><option value="name_contains">名称关键词</option><option value="sku_prefix">料号前缀</option></select>
              <Input value={ruleKeywords} onChange={(e) => setRuleKeywords(e.target.value)} placeholder="例如：Resistor, 电阻" required />
              <Button type="submit" disabled={busy || !ruleTarget || !ruleKeywords.trim()}>新增规则</Button>
            </form>
            {rules.data?.items.length ? <ul className="divide-y">{rules.data.items.map((rule) => <li key={rule.id} className="flex flex-wrap items-center justify-between gap-2 py-2 text-sm"><span>{groupName.get(rule.group_id) || rule.group_id} · {Object.entries(rule.matcher).map(([key, values]) => `${key}: ${values.join(" / ")}`).join("; ")}</span><Button size="sm" variant="ghost" onClick={() => void perform(() => deleteJson(session!, `/admin-api/inventory/rules/${rule.id}`), "分类规则已删除。")}><Trash2 className="mr-1 h-3.5 w-3.5"/>删除</Button></li>)}</ul> : <p className="text-sm text-muted-foreground">暂无自定义规则，系统会使用默认类别和封装识别。</p>}
          </CardContent>
        </Card>
        {migration.data && migration.data.pending_components > 0 ? <Card>
          <CardHeader><CardTitle>旧版库存分类迁移</CardTitle><CardDescription>检测到尚未建立新版分类关系的元件。迁移只建立分类关系，不会调整数量和物理库位。</CardDescription></CardHeader>
          <CardContent className="flex flex-wrap items-center justify-between gap-3"><p className="text-sm text-muted-foreground">待分类 {migration.data.pending_components} / {migration.data.total_components} 个，无法识别 {migration.data.unclassified} 个。</p><Button onClick={() => void migrateOldComponents()} disabled={busy}>预览统计后执行自动迁移</Button></CardContent>
        </Card> : null}
      </> : null}
      {tab === "misc" ? <Card>
        <CardHeader><CardTitle>{editingMiscId ? "编辑零散物品" : "零散物品入库"}</CardTitle></CardHeader>
        <CardContent>
          <form className="grid gap-2 sm:grid-cols-2 lg:grid-cols-5" onSubmit={addMisc}>
            <Input value={miscName} onChange={(e) => setMiscName(e.target.value)} placeholder="物品名称" required />
            <Input value={miscSku} onChange={(e) => setMiscSku(e.target.value)} placeholder="编号（可选）" />
            <Input value={miscQuantity} onChange={(e) => setMiscQuantity(e.target.value)} type="number" min="0" step="1" placeholder={editingMiscId ? "当前数量（通过出入库调整）" : "数量"} required readOnly={!!editingMiscId} />
            <Input value={miscUnit} onChange={(e) => setMiscUnit(e.target.value)} placeholder="单位" required />
            <Input value={miscMinStock} onChange={(e) => setMiscMinStock(e.target.value)} type="number" min="0" step="1" placeholder="最低库存预警" />
            <Input value={miscDescription} onChange={(e) => setMiscDescription(e.target.value)} placeholder="描述（可选）" />
            <select className="min-h-10 rounded-md border bg-background px-3 text-sm" value={miscGroup} onChange={(e) => setMiscGroup(e.target.value)} disabled={!!editingMiscId}><option value="">未分配区域</option>{(miscGroups.data?.items ?? []).map((g) => <option key={g.id} value={g.id}>{g.name}</option>)}</select>
            <Button type="submit" disabled={busy || !miscName.trim()}>{editingMiscId ? "保存修改" : "入库物品"}</Button>
            {editingMiscId ? <Button type="button" variant="outline" onClick={() => { setEditingMiscId(null); setMiscName(""); setMiscSku(""); setMiscQuantity("0"); setMiscDescription(""); setMiscMinStock("0"); }}>取消编辑</Button> : null}
          </form>
        </CardContent>
      </Card> : null}
    </> : null}

    {tab === "filament" ? <>
      <Card>
        <CardHeader><CardTitle>3D 打印耗材入库</CardTitle><CardDescription>按每卷耗材跟踪材料、品牌、颜色及剩余净重。重量单位为克。</CardDescription></CardHeader>
        <CardContent><form className="grid gap-2 sm:grid-cols-2 lg:grid-cols-4" onSubmit={addFilament}>
          <select className="min-h-10 rounded-md border bg-background px-3 text-sm" value={material} onChange={(e) => setMaterial(e.target.value)}>{["PLA","PLA+","PETG","ABS","ASA","TPU","PA","PC","PVA","其他"].map((v) => <option key={v}>{v}</option>)}</select>
          <Input value={brand} onChange={(e) => setBrand(e.target.value)} placeholder="品牌" required />
          <Input value={colorName} onChange={(e) => setColorName(e.target.value)} placeholder="颜色名称" required />
          <div className="flex gap-2"><Input className="w-14 px-1" type="color" value={colorHex} onChange={(e) => setColorHex(e.target.value)} aria-label="颜色预览"/><Input value={colorHex} onChange={(e) => setColorHex(e.target.value)} placeholder="#ffffff"/></div>
          <Input value={weight} onChange={(e) => setWeight(e.target.value)} type="number" min="1" step="0.1" placeholder="净重（g）" required />
          <Input value={diameter} onChange={(e) => setDiameter(e.target.value)} type="number" min="0.1" step="0.01" placeholder="线径（mm）" required />
          <Input value={remainingWeight} onChange={(e) => setRemainingWeight(e.target.value)} type="number" min="0" step="0.1" placeholder="当前余量（g）" required />
          <Input value={filamentSku} onChange={(e) => setFilamentSku(e.target.value)} placeholder="耗材 SKU（可选）" />
          <Input value={spoolWeight} onChange={(e) => setSpoolWeight(e.target.value)} type="number" min="0" step="0.1" placeholder="空卷重量（g，可选）" />
          <Input value={filamentNote} onChange={(e) => setFilamentNote(e.target.value)} placeholder="备注（可选）" />
          <Button type="submit" disabled={busy || !brand.trim() || !colorName.trim()}>{editingFilamentId ? "保存耗材修改" : "添加耗材卷"}</Button>
          {editingFilamentId ? <Button type="button" variant="outline" onClick={() => { setEditingFilamentId(null); setBrand(""); setColorName(""); setWeight("1000"); setRemainingWeight("1000"); }}>取消编辑</Button> : null}
        </form></CardContent>
      </Card>
      <Card><CardHeader><CardTitle>当前耗材</CardTitle></CardHeader><CardContent>
        {(filaments.data?.items.length ?? 0) === 0 ? <p className="text-sm text-muted-foreground">暂无耗材库存。</p> : <div className="overflow-x-auto"><Table><TableHeader><TableRow><TableHead>材料</TableHead><TableHead>品牌</TableHead><TableHead>颜色</TableHead><TableHead>剩余重量</TableHead><TableHead>入库重量</TableHead><TableHead>操作</TableHead></TableRow></TableHeader><TableBody>{filaments.data?.items.map((item) => <TableRow key={item.id}><TableCell>{item.material} · {item.diameter_mm} mm</TableCell><TableCell>{item.brand}</TableCell><TableCell><span className="mr-2 inline-block h-4 w-4 rounded-full border align-middle" style={{ backgroundColor: item.color_hex ?? "#ddd" }}/>{item.color_name}</TableCell><TableCell className="tabular-nums">{item.remaining_weight_g} g</TableCell><TableCell className="tabular-nums">{item.initial_weight_g} g</TableCell><TableCell><Button size="sm" variant="outline" onClick={() => editFilament(item)}>编辑</Button> <Button size="sm" variant="outline" onClick={() => { setMovementItem(item.id); setMovementType("outbound"); }}>消耗</Button> <Button size="sm" variant="ghost" onClick={() => void perform(() => deleteJson(session!, `/admin-api/inventory/filaments/${item.id}`), "耗材已归档。")}><Trash2 className="h-4 w-4"/></Button></TableCell></TableRow>)}</TableBody></Table></div>}
      </CardContent></Card>
      {movementItem && tab === "filament" ? <MovementCard title="耗材出入库 / 消耗" unit="g" itemName={filaments.data?.items.find((x) => x.id === movementItem)?.color_name ?? "耗材"} value={movementQuantity} onValue={setMovementQuantity} movementType={movementType} onType={setMovementType} busy={busy} onCancel={() => setMovementItem("")} onSubmit={(event) => { event.preventDefault(); void recordMovement(event); setMovementItem(""); }} /> : null}
    </> : null}

    {tab === "misc" ? <>
      <Card><CardHeader><CardTitle>零散物品库存</CardTitle></CardHeader><CardContent>
        {(miscellaneous.data?.items.length ?? 0) === 0 ? <p className="text-sm text-muted-foreground">暂无零散物品。</p> : <div className="overflow-x-auto"><Table><TableHeader><TableRow><TableHead>物品</TableHead><TableHead>编号</TableHead><TableHead>区域</TableHead><TableHead>数量</TableHead><TableHead>单位</TableHead><TableHead>操作</TableHead></TableRow></TableHeader><TableBody>{miscellaneous.data?.items.map((item) => <TableRow key={item.id}><TableCell className="font-medium">{item.name}</TableCell><TableCell>{item.sku || "—"}</TableCell><TableCell>{item.group_name || groupName.get(item.group_id ?? "") || "未分配"}</TableCell><TableCell className="tabular-nums">{item.quantity}</TableCell><TableCell>{item.unit}</TableCell><TableCell><Button size="sm" variant="outline" onClick={() => editMisc(item)}>编辑</Button> <Button size="sm" variant="outline" onClick={() => { setMovementItem(item.id); setMovementType("outbound"); setMovementDestination(item.group_id ?? ""); }}>出入库</Button> <Button size="sm" variant="ghost" onClick={() => void perform(() => deleteJson(session!, `/admin-api/inventory/misc/${item.id}`), "物品已归档。")}><Trash2 className="h-4 w-4"/></Button></TableCell></TableRow>)}</TableBody></Table></div>}
      </CardContent></Card>
      {movementItem && tab === "misc" ? <><MovementCard title="零散物品出入库 / 区域调整" unit={miscellaneous.data?.items.find((x) => x.id === movementItem)?.unit ?? "件"} itemName={miscellaneous.data?.items.find((x) => x.id === movementItem)?.name ?? "物品"} value={movementQuantity} onValue={setMovementQuantity} movementType={movementType} onType={setMovementType} busy={busy} onCancel={() => setMovementItem("")} onSubmit={(event) => { event.preventDefault(); void recordMovement(event); setMovementItem(""); }} />
        <label className="block max-w-md space-y-1 text-sm"><span>目标区域（选择后可配合“库存调整”移动物品）</span><select className="min-h-10 w-full rounded-md border bg-background px-3" value={movementDestination} onChange={(e) => setMovementDestination(e.target.value)}><option value="">保持当前区域</option>{(miscGroups.data?.items ?? []).map((group) => <option key={group.id} value={group.id}>{group.name}</option>)}</select></label>
      </> : null}
    </> : null}

    {tab === "backup" ? <Card>
      <CardHeader><CardTitle>PACK 完整备份</CardTitle><CardDescription>包含元器件、库位、分类树、分类规则、耗材、零散物品、库存流水及 BOM 预设。旧 Excel 备份仍可在 Android 原有备份入口导入。</CardDescription></CardHeader>
      <CardContent className="space-y-4">
        <Button disabled={busy || !session} onClick={() => void perform(() => downloadInventoryPack(session!), "PACK 备份已生成。")}><Archive className="mr-2 h-4 w-4"/>导出完整 PACK</Button>
        <div className="grid gap-2 sm:grid-cols-[minmax(0,1fr)_180px_auto] sm:items-end">
          <label className="space-y-1 text-sm"><span className="font-medium">选择 PACK 文件</span><Input type="file" accept=".pack,application/zip" onChange={(e) => setPackFile(e.target.files?.[0] ?? null)}/></label>
          <label className="space-y-1 text-sm"><span className="font-medium">导入方式</span><select className="min-h-10 w-full rounded-md border bg-background px-3" value={restoreMode} onChange={(e) => setRestoreMode(e.target.value as "merge" | "replace")}><option value="merge">合并导入</option><option value="replace">完整恢复</option></select></label>
          <Button disabled={busy || !packFile || !session} onClick={() => void restorePack()}>导入并验证</Button>
        </div>
        <p className="text-xs text-muted-foreground">合并导入按记录 ID 合并，现有较新记录优先；完整恢复会替换当前账户库存数据。服务端会验证清单、文件哈希、数据结构及关联约束。</p>
      </CardContent>
    </Card> : null}

    <Card><CardHeader><CardTitle>近期库存流水</CardTitle><CardDescription>耗材与零散物品最近 100 条操作记录。</CardDescription></CardHeader><CardContent>
      {movements.data?.items.length ? <div className="overflow-x-auto"><Table><TableHeader><TableRow><TableHead>类型</TableHead><TableHead>物品 ID</TableHead><TableHead>操作</TableHead><TableHead>数量</TableHead><TableHead>原因</TableHead><TableHead>时间</TableHead></TableRow></TableHeader><TableBody>{movements.data.items.map((item) => <TableRow key={item.id}><TableCell>{item.inventory_type === "filament" ? "3D 耗材" : "零散物品"}</TableCell><TableCell className="font-mono text-xs">{item.item_id}</TableCell><TableCell>{item.movement_type === "inbound" ? "入库" : item.movement_type === "outbound" ? "出库 / 消耗" : "调整 / 转移"}</TableCell><TableCell>{item.quantity} {item.unit}</TableCell><TableCell>{item.reason}</TableCell><TableCell>{item.happened_at}</TableCell></TableRow>)}</TableBody></Table></div> : <p className="text-sm text-muted-foreground">暂无新类型库存流水。</p>}
    </CardContent></Card>
    <div className="flex justify-end"><Button variant="ghost" size="sm" onClick={() => void refreshAll()} disabled={busy}><RefreshCw className="mr-2 h-4 w-4"/>刷新库存数据</Button></div>
  </section>;
}

function GroupTree({ items, parentId, depth, onDelete, onRename, onPrint }: { items: Group[]; parentId: string | null; depth: number; onDelete: (id: string) => void; onRename: (group: Group) => void; onPrint: (group: Group) => void }) {
  const children = items.filter((group) => group.parent_id === parentId);
  if (!children.length) return parentId === null ? <p className="text-sm text-muted-foreground">暂无自定义分类，默认分类会自动显示。</p> : null;
  return <ul className="space-y-1">{children.map((group) => {
    const hasChildren = items.some((item) => item.parent_id === group.id);
    return <li key={group.id}>
      <div className="flex min-h-10 items-center gap-2 rounded-md border bg-card px-3" style={{ marginLeft: `${depth * 18}px` }}>
        {hasChildren ? <ChevronDown className="h-4 w-4 text-muted-foreground"/> : <Folder className="h-4 w-4 text-muted-foreground"/>}
        <span className="min-w-0 flex-1">
          <span className="block truncate text-sm font-medium">{group.name}</span>
        </span>
        <span className="text-xs text-muted-foreground">{group.inventory_type === "component" ? `${group.assigned_components ?? 0} 个元件` : `${group.item_count ?? 0} 件物品`}</span>
        {group.source === "builtin" ? <span className="rounded bg-muted px-1.5 py-0.5 text-[10px] text-muted-foreground">内置分类</span> : null}
        <Button size="icon" variant="ghost" className="h-8 w-8" aria-label="重命名分类" disabled={group.id === "lcsc-component-library"} onClick={() => onRename(group)}><FolderPlus className="h-3.5 w-3.5"/></Button>
        <Button size="icon" variant="ghost" className="h-8 w-8" aria-label="打印分类标签" onClick={() => onPrint(group)}><Printer className="h-3.5 w-3.5"/></Button>
        {group.source !== "builtin" && group.id !== "lcsc-component-library" ? <Button size="icon" variant="ghost" className="h-8 w-8" aria-label="删除分类" onClick={() => onDelete(group.id)}><Trash2 className="h-3.5 w-3.5"/></Button> : null}
      </div>
      <GroupTree items={items} parentId={group.id} depth={depth + 1} onDelete={onDelete} onRename={onRename} onPrint={onPrint}/>
    </li>;
  })}</ul>;
}

function escapeHtml(value: string) { return value.replace(/[&<>"']/g, (character) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;", "'": "&#39;" })[character] ?? character); }

function MovementCard({ title, unit, itemName, value, onValue, movementType, onType, busy, onCancel, onSubmit }: { title: string; unit: string; itemName: string; value: string; onValue: (value: string) => void; movementType: "inbound" | "outbound" | "adjustment"; onType: (value: "inbound" | "outbound" | "adjustment") => void; busy: boolean; onCancel: () => void; onSubmit: (event: FormEvent) => void }) {
  return <Card><CardHeader><CardTitle>{title}</CardTitle><CardDescription>{itemName}</CardDescription></CardHeader><CardContent><form className="flex flex-wrap items-end gap-2" onSubmit={onSubmit}>
    <label className="space-y-1 text-sm"><span>操作</span><select className="block min-h-10 rounded-md border bg-background px-3" value={movementType} onChange={(e) => onType(e.target.value as "inbound" | "outbound" | "adjustment")}><option value="inbound">入库</option><option value="outbound">出库 / 消耗</option><option value="adjustment">调整</option></select></label>
    <label className="space-y-1 text-sm"><span>数量（{unit}）</span><Input className="w-36" type="number" min={movementType === "adjustment" ? undefined : "0.1"} step="0.1" value={value} onChange={(e) => onValue(e.target.value)} required/></label>
    <Button type="submit" disabled={busy}>确认操作</Button><Button type="button" variant="outline" onClick={onCancel}>取消</Button>
  </form></CardContent></Card>;
}

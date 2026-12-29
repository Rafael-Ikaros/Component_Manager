import { currentTranslation, formatCount, useI18n } from "@/lib/i18n";
import { useEffect, useId, useMemo, useRef, useState, type FormEvent } from "react";
import { RefreshCw } from "lucide-react";
import { useLocation, useNavigate } from "react-router-dom";

import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { useAuth } from "@/hooks/use-auth";
import { ApiError, deleteJson, postJson, putJson } from "@/lib/api";
import {
  clearPendingRequest, loadPendingRequest, pendingStorageKey, requestForPayload, savePendingRequest, shouldRetainPending,
} from "@/lib/pending-request";
import type { AdminComponentDetail, AdminStorageLocation } from "@/lib/types";
import { useAdminResource } from "@/hooks/use-admin-resource";
import { purchaseAmount } from "@/lib/purchase-amount";

interface InventoryActionsProps {
  scope: "create" | "component";
  enabled: boolean;
  component: AdminComponentDetail | null;
  locations: AdminStorageLocation[];
  onChanged: (component?: AdminComponentDetail) => void;
  onLocationsChanged?: () => void;
  onDeleted?: () => void;
}

type ComponentGroup = { id: string; name: string; parent_id: string | null; inventory_type: string };

const emptyComponent = {
  sku: "", name: "", category: "", package_name: "", description: "", min_stock: 0,
  type_group_id: "", package_group_id: "",
};

export function InventoryActions({ scope, enabled, component, locations, onChanged, onLocationsChanged, onDeleted }: InventoryActionsProps) {
  const { t, locale } = useI18n();
  const { identity, logout, session } = useAuth();
  const groupResource = useAdminResource<{ items: ComponentGroup[] }>("/admin-api/inventory/groups?inventory_type=component");
  const groupRows = groupResource.data?.items ?? [];
  const typeGroups = groupRows.filter((group) => group.parent_id === "lcsc-component-library");
  const navigate = useNavigate();
  const route = useLocation();
  const [createDraft, setCreateDraft] = useState(emptyComponent);
  const [createLocation, setCreateLocation] = useState("");
  const [createByPackage, setCreateByPackage] = useState(false);
  const [locationDraft, setLocationDraft] = useState<{ id: string; name: string } | null>(null);
  const [createdLocation, setCreatedLocation] = useState<AdminStorageLocation | null>(null);
  const [inboundByPackage, setInboundByPackage] = useState(false);
  const packageGroups = groupRows.filter((group) => group.parent_id === createDraft.type_group_id);
  const [editDraft, setEditDraft] = useState(emptyComponent);
  const [movement, setMovement] = useState({ movement_type: "inbound", quantity: 1, reason: currentTranslation("库存操作"), note: "", location_id: "" });
  const [busy, setBusy] = useState<string | null>(null);
  const [purchaseValue, setPurchaseValue] = useState("");
  const [purchaseMode, setPurchaseMode] = useState<"total" | "unit">("total");
  const [inventoryAmount, setInventoryAmount] = useState("");
  const [notice, setNotice] = useState<{ kind: "success" | "error"; text: string } | null>(null);
  const [recoverableMovement, setRecoverableMovement] = useState<ReturnType<typeof loadPendingRequest>>(null);
  const memoryPending = useRef(new Map<string, NonNullable<ReturnType<typeof loadPendingRequest>>>());
  const previousComponentId = useRef<string | null>(null);
  const [createPanel, setCreatePanel] = useState<"component" | null>(null);
  const [componentPanel, setComponentPanel] = useState<"edit" | "movement" | "delete" | "cost" | null>(null);
  const movementTypeId = useId();
  const purchaseModeId = useId();
  const typeGroupFieldId = useId();
  const packageGroupFieldId = useId();

  useEffect(() => {
    if (!component) return;
    if (previousComponentId.current !== component.id) {
      setComponentPanel(null);
      setPurchaseValue("");
      setInventoryAmount("");
      previousComponentId.current = component.id;
    }
    setEditDraft({
      sku: component.sku, name: component.name, category: component.category,
      package_name: component.package_name, description: component.description ?? "",
      min_stock: component.min_stock, type_group_id: "", package_group_id: "",
    });
    setMovement((value) => ({ ...value, location_id: "" }));
    setInboundByPackage(false);
  }, [component]);

  useEffect(() => {
    if (!session || !component) {
      setRecoverableMovement(null);
      return;
    }
    const key = pendingStorageKey(session.apiBaseUrl, `movement:${component.id}`, identity?.account_id);
    setRecoverableMovement(loadPendingRequest(key) ?? memoryPending.current.get(key) ?? null);
  }, [component, identity?.account_id, session]);

  const physicalLocations = locations.filter((item) => item.kind === "physical");
  if (createdLocation && !physicalLocations.some((item) => item.id === createdLocation.id)) {
    physicalLocations.push(createdLocation);
  }
  const outboundLocations = useMemo(() => {
    if (!component?.inventory_managed) return [];
    const quantities = new Map(component.allocations.map((item) => [item.location_id, item.quantity]));
    return locations.filter((item) => (quantities.get(item.id) ?? 0) > 0);
  }, [component, locations]);
  const movementLocations = movement.movement_type === "inbound" ? physicalLocations : outboundLocations;
  const movementLocation = movement.location_id || movementLocations.find((item) => item.id === component?.location)?.id || "";

  async function submit<T>(key: string, payload: object, request: (body: object) => Promise<T>, done: (value: T) => void) {
    if (!session) return;
    const storageKey = pendingStorageKey(session.apiBaseUrl, key, identity?.account_id);
    const previous = loadPendingRequest(storageKey) ?? memoryPending.current.get(storageKey) ?? null;
    const pending = requestForPayload(previous, payload);
    memoryPending.current.set(storageKey, pending);
    const persisted = savePendingRequest(storageKey, pending);
    if (key.startsWith("movement:")) setRecoverableMovement(pending);
    setBusy(key);
    setNotice(null);
    try {
      const value = await request({ ...payload, request_id: pending.requestId });
      clearPendingRequest(storageKey);
      memoryPending.current.delete(storageKey);
      if (key.startsWith("movement:")) setRecoverableMovement(null);
      done(value);
    } catch (error) {
      if (error instanceof ApiError && !shouldRetainPending(error.status)) {
        clearPendingRequest(storageKey);
        memoryPending.current.delete(storageKey);
        if (key.startsWith("movement:")) setRecoverableMovement(null);
      }
      if (error instanceof ApiError && error.status === 401) {
        logout();
        navigate("/login", { replace: true, state: { from: `${route.pathname}${route.search}`, reason: t("登录已失效，请重新验证 API 令牌。") } });
        return;
      }
      if (error instanceof ApiError && error.status === 409) onChanged();
      const baseText = error instanceof ApiError ? error.message : t("操作失败，请稍后重试。");
      const text = !persisted && error instanceof ApiError && error.status === 0
        ? `${baseText} ${t("浏览器无法保存恢复信息，请保持本页打开并使用原表单重试。")}`
        : baseText;
      setNotice({ kind: "error", text });
    } finally {
      setBusy(null);
    }
  }


  function createComponent(event: FormEvent) {
    event.preventDefault();
    const selectedType = typeGroups.find((group) => group.id === createDraft.type_group_id);
    const selectedPackage = packageGroups.find((group) => group.id === createDraft.package_group_id);
    if (!selectedType || !selectedPackage) {
      setNotice({ kind: "error", text: t("请选择元件种类和对应封装。") });
      return;
    }
    const payload = {
      sku: createDraft.sku.trim(), name: createDraft.name.trim(), category: selectedType.name,
      package_name: selectedPackage.name, description: createDraft.description.trim() || null,
      min_stock: Number(createDraft.min_stock), package_group_id: selectedPackage.id,
      location_id: createByPackage ? selectedPackage.id : createLocation,
    };
    void submit<AdminComponentDetail>("create-component", payload, (body) => postJson(session!, "/admin-api/components", body), (value) => {
      setCreateDraft(emptyComponent);
      setCreateLocation("");
      setCreateByPackage(false);
      setCreatePanel(null);
      setNotice({ kind: "success", text: `${t("已创建")} ${value.sku}${t("，初始库存为 0。")}` });
      onChanged(value);
    });
  }

  async function suggestCreateName() {
    if (!session || createDraft.name.trim()) return;
    const draft = createDraft;
    const category = typeGroups.find((group) => group.id === draft.type_group_id)?.name;
    const packageName = packageGroups.find((group) => group.id === draft.package_group_id)?.name;
    if (!category || !packageName) return;
    setBusy("suggest-name");
    setNotice(null);
    try {
      const result = await postJson<{ name: string | null; description: string }>(session, "/admin-api/components/name-preview", {
        sku: draft.sku.trim(), category, package_name: packageName, description: draft.description,
      });
      if (result.name) {
        const name = result.name;
        setCreateDraft((current) => current === draft ? { ...current, name, description: result.description } : current);
      } else {
        setNotice({ kind: "error", text: t("规格不足，请手动填写名称。") });
      }
    } catch (error) {
      setNotice({ kind: "error", text: error instanceof Error ? error.message : t("无法生成名称。") });
    } finally {
      setBusy(null);
    }
  }

  function createPhysicalLocation(event: FormEvent) {
    event.preventDefault();
    if (!locationDraft) return;
    const payload = { id: locationDraft.id.trim(), name: locationDraft.name.trim() };
    if (!payload.id || !payload.name) return;
    void submit<AdminStorageLocation>("create-storage-location", payload, (body) => postJson(session!, "/admin-api/storage-locations", body), (value) => {
      setCreatedLocation(value);
      setCreateLocation(value.id);
      setLocationDraft(null);
      setNotice({ kind: "success", text: t("库位已创建，可以用于新元件和入库。") });
      onLocationsChanged?.();
    });
  }

  function updateComponent(event: FormEvent) {
    event.preventDefault();
    if (!component) return;
    const payload = { expected_updated_at: component.updated_at, sku: editDraft.sku.trim(), name: editDraft.name.trim(), category: editDraft.category.trim(), package_name: editDraft.package_name.trim(), description: editDraft.description.trim() || null, min_stock: Number(editDraft.min_stock) };
    void submit<AdminComponentDetail>(`edit:${component.id}`, payload, (body) => putJson(session!, `/admin-api/components/${encodeURIComponent(component.id)}`, body), (value) => {
      setNotice({ kind: "success", text: t("元器件资料已保存。") });
      onChanged(value);
    });
  }

  function removeComponent() {
    if (!component) return;
    const payload = { expected_updated_at: component.updated_at };
    void submit<{ id: string; deleted: boolean }>(
      `delete:${component.id}`,
      payload,
      (body) => deleteJson(session!, `/admin-api/components/${encodeURIComponent(component.id)}`, body),
      () => onDeleted?.(),
    );
  }

  function applyMovement(event: FormEvent) {
    event.preventDefault();
    if (!component) return;
    if (recoverableMovement) {
      setNotice({ kind: "error", text: t("请先恢复并确认上一笔库存操作，再发起新的入出库。") });
      return;
    }
    const payload: Record<string, unknown> = {
      expected_updated_at: component.updated_at,
      movement_type: movement.movement_type,
      quantity: Number(movement.quantity),
      reason: movement.reason.trim(),
      note: movement.note.trim() || null,
    };
    try {
      payload.purchase_amount = movement.movement_type === "inbound"
        ? purchaseAmount(purchaseValue, Number(movement.quantity), purchaseMode) : null;
    } catch {
      setNotice({ kind: "error", text: t("金额必须为非负数，最多8位小数。") });
      return;
    }
    const usePackageLocation = component.inventory_managed && movement.movement_type === "inbound" && inboundByPackage;
    payload.location_id = component.inventory_managed && !usePackageLocation ? movementLocation : null;
    if (usePackageLocation) payload.use_package_location = true;
    void submit<AdminComponentDetail>(`movement:${component.id}`, payload, (body) => postJson(session!, `/admin-api/components/${encodeURIComponent(component.id)}/movements`, body), (value) => {
      setNotice({ kind: "success", text: `${movement.movement_type === "inbound" ? t("入库") : t("出库")}${t("完成，当前库存")}${formatCount(value.quantity, locale)}${t("。")}` });
      setMovement((item) => ({ ...item, quantity: 1, note: "", location_id: "" }));
      setPurchaseValue("");
      onChanged(value);
    });
  }

  function backfillCost(event: FormEvent) {
    event.preventDefault();
    if (!component) return;
    let total: string | null;
    try { total = purchaseAmount(inventoryAmount, component.quantity, "total"); }
    catch { total = null; }
    if (total === null) {
      setNotice({ kind: "error", text: t("金额必须为非负数，最多8位小数。") });
      return;
    }
    void submit<AdminComponentDetail>(`cost:${component.id}`, {
      expected_updated_at: component.updated_at, inventory_amount: total,
    }, (body) => postJson(session!, `/admin-api/components/${encodeURIComponent(component.id)}/cost`, body), (value) => {
      setInventoryAmount("");
      setComponentPanel(null);
      setNotice({ kind: "success", text: t("当前库存成本已保存，数量与历史采购记录未改变。") });
      onChanged(value);
    });
  }

  function recoverMovement() {
    if (!component || !recoverableMovement) return;
    const payload = JSON.parse(recoverableMovement.payload) as Record<string, unknown>;
    void submit<AdminComponentDetail>(`movement:${component.id}`, payload, (body) => postJson(session!, `/admin-api/components/${encodeURIComponent(component.id)}/movements`, body), (value) => {
      setNotice({ kind: "success", text: `${t("已通过原请求编号核对操作结果，当前库存")}${formatCount(value.quantity, locale)}${t("。")}` });
      onChanged(value);
    });
  }

  if (!enabled) {
    return scope === "create" ? <Alert><AlertTitle>{t("当前为只读模式")}</AlertTitle><AlertDescription>{t("服务端未启用 Web 库存操作。你仍可搜索、筛选和查看库存详情。")}</AlertDescription></Alert> : null;
  }

  if (scope === "create") return (
    <div className="space-y-5">
      {notice ? <Alert variant={notice.kind === "error" ? "destructive" : "default"}><AlertTitle>{notice.kind === "error" ? t("操作未完成") : t("操作完成")}</AlertTitle><AlertDescription>{notice.text}</AlertDescription></Alert> : null}
      <Card className="bg-white/90"><CardContent className="flex flex-wrap gap-2 pt-6">
        <Button type="button" variant={createPanel === "component" ? "default" : "outline"} onClick={() => setCreatePanel(createPanel === "component" ? null : "component")}>{createPanel === "component" ? t("收起新建元器件") : t("新建元器件")}</Button>
      </CardContent></Card>
      {createPanel === "component" ? <Card className="bg-white/90"><CardHeader className="flex flex-row items-center justify-between gap-3"><CardTitle>{t("新建元器件")}</CardTitle><Button type="button" size="sm" variant="ghost" onClick={() => setCreatePanel(null)}>{t("取消")}</Button></CardHeader><CardContent>
          <form className="grid gap-3 sm:grid-cols-2" onSubmit={createComponent}>
            <TextField label={t("料号")} required value={createDraft.sku} onChange={(value) => setCreateDraft({ ...createDraft, sku: value })} />
            <TextField label={t("名称")} value={createDraft.name} onChange={(value) => setCreateDraft({ ...createDraft, name: value })} />
            <Button type="button" variant="outline" onClick={() => void suggestCreateName()}
              disabled={Boolean(busy) || Boolean(createDraft.name.trim()) || !createDraft.package_group_id}>
              {t("按规格生成名称")}
            </Button>
            <Field label={t("元件种类")} labelFor={typeGroupFieldId}><select id={typeGroupFieldId} className="h-11 w-full rounded-xl border bg-white px-3 text-sm" value={createDraft.type_group_id} onChange={(event) => setCreateDraft({ ...createDraft, type_group_id: event.target.value, package_group_id: "" })} required><option value=""></option>{typeGroups.map((group) => <option key={group.id} value={group.id}>{group.name}</option>)}</select></Field>
            <Field label={t("封装")} labelFor={packageGroupFieldId}><select id={packageGroupFieldId} className="h-11 w-full rounded-xl border bg-white px-3 text-sm" value={createDraft.package_group_id} onChange={(event) => setCreateDraft({ ...createDraft, package_group_id: event.target.value })} required disabled={!createDraft.type_group_id}><option value=""></option>{packageGroups.map((group) => <option key={group.id} value={group.id}>{group.name}</option>)}</select></Field>
            <TextField label={t("最低库存")} type="number" min="0" required value={String(createDraft.min_stock)} onChange={(value) => setCreateDraft({ ...createDraft, min_stock: Number(value) })} />
            <TextField label={t("说明（可选）")} value={createDraft.description} onChange={(value) => setCreateDraft({ ...createDraft, description: value })} />
            <label className="flex items-center gap-2 sm:col-span-2"><input type="checkbox" checked={createByPackage} onChange={(event) => setCreateByPackage(event.target.checked)} />{t("按种类和封装入库")}</label>
            {!createByPackage ? <LocationSelect label={t("物理库位")} required locations={physicalLocations} value={createLocation} onChange={setCreateLocation} /> : null}
            {!createByPackage && !locationDraft ? <Button type="button" variant="outline" onClick={() => setLocationDraft({ id: "", name: "" })}>{t("新建实物库位")}</Button> : null}
            <Button className="min-h-11 sm:col-span-2" disabled={busy !== null || groupResource.loading || !packageGroups.length || !createDraft.package_group_id}>{busy === "create-component" ? t("正在保存…") : t("创建元器件")}</Button>
          </form>
          {locationDraft && !createByPackage ? <form className="mt-4 grid gap-3 border-t pt-4 sm:grid-cols-2" onSubmit={createPhysicalLocation}>
            <TextField label={t("库位编码")} maxLength={120} required value={locationDraft.id} onChange={(id) => setLocationDraft({ ...locationDraft, id })} />
            <TextField label={t("库位名称")} maxLength={200} required value={locationDraft.name} onChange={(name) => setLocationDraft({ ...locationDraft, name })} />
            <Button disabled={busy !== null}>{t("创建库位")}</Button>
            <Button type="button" variant="outline" disabled={busy !== null} onClick={() => setLocationDraft(null)}>{t("取消")}</Button>
          </form> : null}
        </CardContent></Card> : null}
    </div>
  );

  if (!component) return null;
  const projectedQuantity = movement.movement_type === "inbound"
    ? component.quantity + Number(movement.quantity || 0)
    : Math.max(0, component.quantity - Number(movement.quantity || 0));
  return (
    <div className="mt-5 space-y-4 border-t pt-5">
      {notice ? <Alert variant={notice.kind === "error" ? "destructive" : "default"}><AlertTitle>{notice.kind === "error" ? t("操作未完成") : t("操作完成")}</AlertTitle><AlertDescription>{notice.text}</AlertDescription></Alert> : null}
      {recoverableMovement ? <Alert><AlertTitle>{t("有一笔结果未确认的库存操作")}</AlertTitle><AlertDescription className="space-y-3"><p>{t("请先恢复上一笔操作。系统会识别这次重试，不会重复增加或扣减库存。你也可以先刷新详情核对最新库存。")}</p><div className="flex flex-wrap gap-2"><Button type="button" size="sm" disabled={busy !== null} onClick={recoverMovement}>{t("恢复上次操作")}</Button><Button type="button" size="sm" variant="outline" disabled={busy !== null} onClick={() => onChanged()}>{t("刷新库存详情")}</Button></div></AlertDescription></Alert> : null}
      <div className="flex flex-wrap gap-2">
        <Button type="button" variant={componentPanel === "edit" ? "default" : "outline"} onClick={() => setComponentPanel(componentPanel === "edit" ? null : "edit")}>{componentPanel === "edit" ? t("收起编辑") : t("编辑资料")}</Button>
        <Button type="button" variant={componentPanel === "movement" ? "default" : "outline"} onClick={() => setComponentPanel(componentPanel === "movement" ? null : "movement")}>{componentPanel === "movement" ? t("收起入出库") : t("办理入出库")}</Button>
        <Button type="button" disabled={busy !== null || component.quantity === 0 || recoverableMovement !== null} variant={componentPanel === "cost" ? "default" : "outline"} onClick={() => setComponentPanel(componentPanel === "cost" ? null : "cost")}>{t("补录当前库存成本")}</Button>
        <Button type="button" variant={componentPanel === "delete" ? "destructive" : "outline"} onClick={() => setComponentPanel(componentPanel === "delete" ? null : "delete")}>{t("删除元器件")}</Button>
      </div>
      {componentPanel === "delete" ? <Card className="border-red-200 bg-red-50/70"><CardHeader><CardTitle>{t("删除元器件")} {component.sku}</CardTitle></CardHeader><CardContent className="space-y-4"><p className="text-sm">{t("删除后，此元件将从当前账户的库存列表中移除，并同步到客户端。历史流水仍会保留。")}</p><div className="flex flex-wrap gap-2"><Button type="button" variant="destructive" disabled={busy !== null} onClick={removeComponent}>{busy === `delete:${component.id}` ? t("正在删除…") : t("确认删除")}</Button><Button type="button" variant="outline" disabled={busy !== null} onClick={() => setComponentPanel(null)}>{t("取消")}</Button></div></CardContent></Card> : null}
      {componentPanel === "edit" ? <Card className="bg-slate-50/70"><CardHeader className="flex flex-row items-center justify-between gap-3"><CardTitle>{t("编辑")} {component.sku}</CardTitle><Button type="button" size="sm" variant="ghost" onClick={() => setComponentPanel(null)}>{t("取消")}</Button></CardHeader><CardContent>
          <form className="grid gap-3 sm:grid-cols-2" onSubmit={updateComponent}>
            <TextField label={t("料号")} required value={editDraft.sku} onChange={(value) => setEditDraft({ ...editDraft, sku: value })} />
            <TextField label={t("名称")} required value={editDraft.name} onChange={(value) => setEditDraft({ ...editDraft, name: value })} />
            <TextField label={t("分类")} required value={editDraft.category} onChange={(value) => setEditDraft({ ...editDraft, category: value })} />
            <TextField label={t("封装")} required value={editDraft.package_name} onChange={(value) => setEditDraft({ ...editDraft, package_name: value })} />
            <TextField label={t("最低库存")} type="number" min="0" required value={String(editDraft.min_stock)} onChange={(value) => setEditDraft({ ...editDraft, min_stock: Number(value) })} />
            <TextField label={t("说明（可选）")} value={editDraft.description} onChange={(value) => setEditDraft({ ...editDraft, description: value })} />
            <Button className="min-h-11 sm:col-span-2" disabled={busy !== null}>{busy === `edit:${component.id}` ? t("正在保存…") : t("保存资料")}</Button>
          </form>
        </CardContent></Card> : null}
      {componentPanel === "cost" ? <Card className="bg-slate-50/70"><CardHeader><CardTitle>{t("补录当前库存成本")}</CardTitle></CardHeader><CardContent>
        <form className="space-y-3" onSubmit={backfillCost}>
          <p className="text-sm">{t("仅对当前剩余库存估值，不修改数量或历史采购记录。")}</p>
          <p className="text-sm">{t("当前数量")}: {formatCount(component.quantity, locale)}</p>
          <TextField label={t("当前库存总成本（CNY）")} inputMode="decimal" required pattern="[0-9]+([.][0-9]{1,8})?" value={inventoryAmount} onChange={setInventoryAmount} />
          <div className="flex gap-2"><Button disabled={busy !== null || recoverableMovement !== null}>{t("确认补录")}</Button><Button type="button" variant="outline" disabled={busy !== null} onClick={() => setComponentPanel(null)}>{t("取消")}</Button></div>
        </form>
      </CardContent></Card> : null}
      {componentPanel === "movement" ? <Card className="bg-slate-50/70"><CardHeader className="flex flex-row items-center justify-between gap-3"><CardTitle>{t("库存入出库")}</CardTitle><Button type="button" size="sm" variant="ghost" onClick={() => setComponentPanel(null)}>{t("取消")}</Button></CardHeader><CardContent>
          {!component.inventory_managed ? <p className="mb-4 text-sm text-muted-foreground">{t("这是旧版库存记录，入出库仍使用兼容库存模式。")}</p> : null}
          <form className="grid gap-3 sm:grid-cols-2" onSubmit={applyMovement}>
            <Field label={t("操作")} labelFor={movementTypeId}><select id={movementTypeId} className="h-11 w-full rounded-xl border bg-white px-3 text-sm" value={movement.movement_type} onChange={(event) => setMovement({ ...movement, movement_type: event.target.value, location_id: "" })}><option value="inbound">{t("入库")}</option><option value="outbound">{t("出库")}</option></select></Field>
            <TextField label={t("数量")} type="number" min="1" required value={String(movement.quantity)} onChange={(value) => setMovement({ ...movement, quantity: Number(value) })} />
            {movement.movement_type === "inbound" ? <>
              <Field label={t("购买金额依据")} labelFor={purchaseModeId}><select id={purchaseModeId} className="h-11 w-full rounded-xl border bg-white px-3 text-sm" value={purchaseMode} onChange={(event) => { setPurchaseMode(event.target.value as "total" | "unit"); setPurchaseValue(""); }}><option value="total">{t("商品总金额")}</option><option value="unit">{t("购买单价")}</option></select></Field>
              <TextField label={purchaseMode === "unit" ? t("购买单价（CNY）") : t("商品总金额（CNY）")} inputMode="decimal" pattern="[0-9]+([.][0-9]{1,8})?" value={purchaseValue} onChange={setPurchaseValue} />
              <p className="text-sm text-muted-foreground sm:col-span-2">{t("留空表示成本未知，明确填写0表示赠品。不含运费、PCB和加工费。")}</p>
              <p className="text-sm sm:col-span-2" aria-live="polite">{t("本次商品金额（CNY）")}: {(() => { try { return purchaseAmount(purchaseValue, movement.quantity, purchaseMode) ?? t("成本未知"); } catch { return t("请核对金额与数量"); } })()}</p>
            </> : null}
            {component.inventory_managed && movement.movement_type === "inbound" ? <label className="flex items-center gap-2 sm:col-span-2"><input type="checkbox" checked={inboundByPackage} onChange={(event) => setInboundByPackage(event.target.checked)} />{t("按种类和封装入库")}</label> : null}
            {component.inventory_managed && (movement.movement_type === "outbound" || !inboundByPackage) ? <LocationSelect label={t(movement.movement_type === "inbound" ? "物理库位" : "库位")} required locations={movementLocations} allocations={component.allocations} value={movementLocation} onChange={(value) => setMovement({ ...movement, location_id: value })} /> : null}
            <TextField label={t("原因")} required value={movement.reason} onChange={(value) => setMovement({ ...movement, reason: value })} />
            <TextField label={t("备注（可选）")} className="sm:col-span-2" value={movement.note} onChange={(value) => setMovement({ ...movement, note: value })} />
            <p className="rounded-xl bg-white p-3 text-sm font-medium sm:col-span-2" aria-live="polite">{t("总库存预计：")}{formatCount(component.quantity, locale)} → {formatCount(projectedQuantity, locale)}</p>
            <Button className="min-h-11 sm:col-span-2" disabled={busy !== null || recoverableMovement !== null || (component.inventory_managed && movementLocations.length === 0 && !(movement.movement_type === "inbound" && inboundByPackage))}>{busy?.startsWith("movement:") ? <RefreshCw className="mr-2 h-4 w-4 animate-spin" /> : null}{recoverableMovement ? t("请先处理上次操作") : `${t("确认")}${movement.movement_type === "inbound" ? t("入库") : t("出库")}`}</Button>
          </form>
        </CardContent></Card> : null}
    </div>
  );
}

function Field({ label, labelFor, className, children }: { label: string; labelFor: string; className?: string; children: React.ReactNode }) {
  return <div className={`space-y-1.5 ${className ?? ""}`}><label htmlFor={labelFor} className="block text-sm font-medium">{label}</label>{children}</div>;
}

function TextField({ label, value, onChange, className, ...input }: { label: string; value: string; onChange: (value: string) => void; className?: string } & Omit<React.InputHTMLAttributes<HTMLInputElement>, "value" | "onChange">) {
  const id = useId();
  return <Field label={label} labelFor={id} className={className}><Input id={id} value={value} onChange={(event) => onChange(event.target.value)} {...input} /></Field>;
}

function LocationSelect({ label, locations, allocations = [], value, onChange, required }: { label: string; locations: AdminStorageLocation[]; allocations?: Array<{ location_id: string; quantity: number }>; value: string; onChange: (value: string) => void; required?: boolean }) {
  const { t, locale } = useI18n();
  const quantities = new Map(allocations.map((item) => [item.location_id, item.quantity]));
  const id = useId();
  const physical = locations.filter((location) => location.kind === "physical");
  const packages = locations.filter((location) => location.kind === "package");
  const historical = locations.filter((location) => location.kind === "needs_review" || !location.kind);
  const option = (location: AdminStorageLocation) => <option key={location.id} value={location.id}>{location.name}{quantities.has(location.id) ? ` (${formatCount(quantities.get(location.id)!, locale)})` : ""}</option>;
  return <Field label={label} labelFor={id}><select id={id} required={required} className="h-11 w-full rounded-xl border bg-white px-3 text-sm" value={value} onChange={(event) => onChange(event.target.value)}>
    <option value=""></option>
    {physical.map(option)}
    {packages.length > 0 ? <optgroup label={t("自动分类库位")}>{packages.map(option)}</optgroup> : null}
    {historical.length > 0 ? <optgroup label={t("待核对库位")}>{historical.map(option)}</optgroup> : null}
  </select></Field>;
}

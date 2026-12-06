import { useMemo, useState, type ChangeEvent } from "react";
import { Link } from "react-router-dom";
import { ChevronRight, FileUp, PackageCheck, Plus, Save, Trash2 } from "lucide-react";
import { BomComponentPicker, type BomCandidate } from "@/components/layout/bom-component-picker";
import { newBomLine, useBomDraft, type BomIssueReceipt } from "@/components/layout/bom-workspace";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { useAdminResource } from "@/hooks/use-admin-resource";
import { useAuth } from "@/hooks/use-auth";
import { ApiError, importBomFile, postJson } from "@/lib/api";
import { BOM_PRESETS_PATH, hasBomPermission } from "@/lib/bom-navigation";
import { translateBomServerMessage } from "@/lib/bom-inventory-translations";
import { loadPresetLine, presetSourceRows, type BomLine, type PresetLine } from "@/lib/bom-preset-draft";
import { clearPendingRequest, loadPendingRequest, requestForPayload, savePendingRequest, shouldRetainPending } from "@/lib/pending-request";
import { formatCount, useI18n } from "@/lib/i18n";
import { createRequestId } from "@/lib/request-id";
import type { AdminStorageLocation } from "@/lib/types";

type PreviewLine = { line_id: string; sku: string | null; name: string | null; model: string | null; package_name: string | null; quantity_per_set: number; requested: number; excluded: boolean; matched: boolean; match_status?: string; candidates?: BomCandidate[]; available: number; shortage: number; reference: string | null; component: null | { id: string; sku: string; name: string; category: string; package_name: string; updated_at: string; inventory_managed: boolean; allocations: { location_id: string; quantity: number }[] } };
type BomPreview = { project_name: string; production_sets: number; lines: PreviewLine[]; matched_count: number; unmatched_count: number; shortage_count: number; can_issue: boolean; total_requested: number };
type PresetContent = { project_name: string; production_sets: number; lines: PresetLine[] };
type PresetResponse = { presets: Array<{ id: string; name: string; deleted: boolean; content: PresetContent | null }> };

export function BomManagementPage() {
  const { session, identity } = useAuth();
  const { t, locale } = useI18n();
  const canWriteBom = hasBomPermission(identity, "bom.write");
  const canIssueBom = hasBomPermission(identity, "bom.issue");
  const presets = useAdminResource<PresetResponse>("/admin-api/bom-presets");
  const {
    projectName, setProjectName, productionSets, setProductionSets, lines, setLines, presetName, setPresetName,
    issueStorageKey, pendingIssue, setPendingIssue, issueReceipt, setIssueReceipt, issueInFlight, scope,
  } = useBomDraft();
  const [preview, setPreview] = useState<BomPreview | null>(null);
  const [busy, setBusy] = useState(false);
  const [message, setMessage] = useState<string | null>(null);
  const [picker, setPicker] = useState<{ id: string; candidates: BomCandidate[] } | null>(null);
  const [error, setError] = useState<string | null>(null);
  const canReadLocations = identity?.role === "admin" || identity?.permissions?.includes("inventory.read") === true;
  const hasAllocations = preview?.lines.some((line) => line.component?.allocations.length);
  const locations = useAdminResource<AdminStorageLocation[]>(
    canReadLocations && hasAllocations ? "/admin-api/storage-locations" : null,
  );
  const locationNames = useMemo(
    () => new Map(locations.data?.map((location) => [location.id, location.name])),
    [locations.data],
  );
  const count = (value: number) => formatCount(value, locale);
  const locationFallback = !canReadLocations || locations.error
    ? t("库位名称不可用")
    : locations.data ? t("未知库位") : t("正在加载库位…");

  const countsValid = Number.isInteger(Number(productionSets)) && Number(productionSets) > 0 && lines.every((line) =>
    Number.isInteger(line.quantity_per_set) && line.quantity_per_set > 0 && line.quantity_per_set * Number(productionSets) <= 2147483647,
  );
  const payload = useMemo(() => ({ project_name: projectName.trim(), production_sets: Number(productionSets), lines: lines.map(({ component_label: _label, source_rows: _sources, ...line }) => line) }), [projectName, productionSets, lines]);

  function changeLine(id: string, patch: Partial<BomLine>) {
    setLines((current) => current.map((line) => line.id === id ? { ...line, ...patch } : line));
    setPreview(null);
  }

  async function importFile(event: ChangeEvent<HTMLInputElement>) {
    const file = event.target.files?.[0];
    if (!file || !session || !canWriteBom) return;
    setBusy(true); setError(null); setMessage(null);
    try {
      const imported = await importBomFile<{ source_name: string; project_name: string; production_sets: number; lines: BomLine[] }>(session, file);
      setProjectName(imported.project_name); setProductionSets(String(imported.production_sets)); setLines(imported.lines.map((line) => ({ ...line, sku: line.sku ?? "", name: line.name ?? "", model: line.model ?? "", package_name: line.package_name ?? "", reference: line.reference ?? "" })));
      setPicker(null);
      setPreview(null);
      setMessage(t("已识别 {count} 条 BOM 需求行。").replace("{count}", count(imported.lines.length)));
    } catch (reason) { setError(reason instanceof Error ? reason.message : String(reason)); }
    finally { setBusy(false); event.target.value = ""; }
  }

  async function runPreview() {
    if (!session || !canWriteBom || !countsValid || issueReceipt) return;
    setBusy(true); setError(null); setMessage(null);
    try {
      const result = await postJson<BomPreview>(session, `/admin-api/bom/preview?expected_scope=${encodeURIComponent(scope)}`, payload);
      setPreview(result); setMessage(t("库存匹配预览已更新，尚未修改库存。"));
    } catch (reason) { setError(reason instanceof Error ? reason.message : String(reason)); }
    finally { setBusy(false); }
  }

  async function issue() {
    if (!session || !canIssueBom || issueInFlight.current) return;
    let request = loadPendingRequest(issueStorageKey) ?? pendingIssue;
    if (!request) {
      if (!preview?.can_issue) return;
      const expected_updated_at = Object.fromEntries(preview.lines.flatMap((line) =>
        line.component ? [[line.component.id, line.component.updated_at]] : [],
      ));
      request = requestForPayload(null, { ...payload, expected_updated_at }, () => `web-bom-${createRequestId()}`);
      savePendingRequest(issueStorageKey, request);
      setPendingIssue(request);
    }

    const requestId = request.requestId;
    function clearIssue() {
      if (loadPendingRequest(issueStorageKey)?.requestId === requestId) clearPendingRequest(issueStorageKey);
      setPendingIssue((current) => current?.requestId === requestId ? null : current);
    }
    issueInFlight.current = true;
    setPreview(null);
    setIssueReceipt(null);
    setBusy(true); setError(null); setMessage(null);
    try {
      const result = await postJson<BomIssueReceipt>(session, `/admin-api/bom/issue?expected_scope=${encodeURIComponent(scope)}`, {
        ...JSON.parse(request.payload), request_id: requestId,
      });
      if (!Array.isArray(result?.issued)) throw new Error(t("服务端回执不完整，无法确认出库结果。"));
      clearIssue();
      setIssueReceipt(result);
    } catch (reason) {
      if (reason instanceof ApiError && !shouldRetainPending(reason.status)
        && reason.status !== 401 && reason.status !== 403) clearIssue();
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      issueInFlight.current = false;
      setBusy(false);
    }
  }

  async function savePreset() {
    if (!session || !canWriteBom || !presetName.trim()) return;
    setBusy(true); setError(null); setMessage(null);
    try {
      await postJson(session, "/admin-api/bom/presets", { id: `web-preset-${createRequestId()}`, name: presetName.trim(), content: {
        ...payload,
        lines: payload.lines.map((line, index) => ({ ...line, source_rows: presetSourceRows(lines[index]) })),
      } });
      setMessage(t("BOM 预设已保存，可同步到其他设备。")); setPresetName(""); await presets.reload();
    } catch (reason) { setError(reason instanceof Error ? reason.message : String(reason)); }
    finally { setBusy(false); }
  }

  function loadPreset(id: string) {
    const preset = presets.data?.presets.find((item) => item.id === id);
    if (!preset?.content) return;
    setProjectName(preset.content.project_name); setProductionSets(String(preset.content.production_sets));
    setLines(preset.content.lines.map(loadPresetLine));
    setPicker(null); setPreview(null);
    setMessage(t("已载入预设「{name}」。").replace("{name}", () => preset.name));
  }

  return <section className="space-y-4 lg:space-y-6">
    <header className="space-y-2">
      <h2 className="text-2xl font-semibold tracking-tight lg:text-3xl">{t("BOM 配料与出库")}</h2>
      <p className="max-w-3xl text-sm text-slate-600">{t("导入 BOM，匹配库存元件，查看库位和缺料。确认后可一次性出库。")}</p>
    </header>
    {!canWriteBom ? <Alert><AlertDescription>{t("当前账户不能导入、预览或保存 BOM。")}</AlertDescription></Alert> : null}
    {error ? <Alert variant="destructive"><AlertTitle>{t("操作失败")}</AlertTitle><AlertDescription>{translateBomServerMessage(error, t)}</AlertDescription></Alert> : null}
    {message ? <Alert><AlertDescription>{message}</AlertDescription></Alert> : null}
    {issueReceipt ? <Alert>
      <AlertTitle>{t("BOM 出库完成")}</AlertTitle>
      <AlertDescription>
        {issueReceipt.project_name} · {t("已出库元件种类：{count}").replace("{count}", count(issueReceipt.issued.length))}
        {issueReceipt.movement_count === undefined ? null : <> · {t("生成库存流水：{count}").replace("{count}", count(issueReceipt.movement_count))}</>}
      </AlertDescription>
      <Button className="mt-2" variant="outline" onClick={() => { setIssueReceipt(null); setPreview(null); setMessage(null); }}>
        {t("准备下一批")}
      </Button>
    </Alert> : null}
    {pendingIssue ? <Alert>
      <AlertTitle>{t(busy ? "正在提交 BOM 出库" : "BOM 出库结果待确认")}</AlertTitle>
      <AlertDescription>{t("可以重试原出库请求并获取同一批次的结果。")}</AlertDescription>
      <Button className="mt-2" variant="outline" onClick={() => void issue()} disabled={busy || !canIssueBom}>{t("重试原出库请求")}</Button>
    </Alert> : null}

    <Card>
      <CardHeader><CardTitle>{t("项目与 BOM 来源")}</CardTitle><CardDescription>{t("支持 XLSX、XLSM 和 CSV，也可手工添加需求行或载入预设。")}</CardDescription></CardHeader>
      <CardContent className="grid gap-3 md:grid-cols-3">
        <label className="space-y-1 text-sm"><span className="font-medium">{t("项目名称")}</span><Input value={projectName} disabled={busy} onChange={(event) => { setProjectName(event.target.value); setPreview(null); }}/></label>
        <label className="space-y-1 text-sm"><span className="font-medium">{t("生产套数")}</span><Input type="number" min="1" step="1" value={productionSets} disabled={busy} onChange={(event) => { setProductionSets(event.target.value); setPreview(null); }}/></label>
        <label className="space-y-1 text-sm"><span className="font-medium">{t("导入 BOM 文件")}</span><Input type="file" accept=".xlsx,.xlsm,.csv" onChange={(event) => void importFile(event)} disabled={busy || !canWriteBom}/></label>
        <div className="space-y-1 md:col-span-3">
          <div className="flex flex-wrap items-center justify-between gap-x-2">
            <label htmlFor="bom-load-preset" className="text-sm font-medium">{t("载入已有预设")}</label>
            <Link to={BOM_PRESETS_PATH} className="inline-flex min-h-11 items-center gap-0.5 rounded-sm text-sm font-medium text-primary underline-offset-4 hover:underline focus-visible:outline focus-visible:outline-2 focus-visible:outline-ring lg:hidden">
              {t("查看已保存预设")}<ChevronRight aria-hidden="true" className="h-4 w-4 shrink-0" />
            </Link>
          </div>
          <select id="bom-load-preset" className="min-h-10 w-full rounded-md border bg-background px-3 text-sm" defaultValue="" disabled={busy} onChange={(event) => loadPreset(event.target.value)}>
            <option value="">{t("选择 BOM 预设")}</option>
            {(presets.data?.presets ?? []).filter((preset) => !preset.deleted && preset.content).map((preset) =>
              <option key={preset.id} value={preset.id}>{preset.name} · {preset.content?.project_name}</option>
            )}
          </select>
        </div>
      </CardContent>
    </Card>

    <Card>
      <CardHeader className="flex-row flex-wrap items-center justify-between gap-2 space-y-0"><div><CardTitle>{t("BOM 需求行")}</CardTitle><CardDescription>{t("有料号时按料号匹配。未填料号时，按型号和已填写的封装匹配。")}</CardDescription></div><Button variant="outline" size="sm" disabled={busy || !canWriteBom} onClick={() => { setLines((current) => [...current, newBomLine()]); setPreview(null); }}><Plus className="mr-1 h-4 w-4"/>{t("添加行")}</Button></CardHeader>
      <CardContent className="space-y-3">
        <fieldset disabled={busy} className="min-w-0 space-y-3">
        {lines.map((line, index) => <div key={line.id} className="grid gap-2 rounded-lg border p-3 md:grid-cols-[1fr_1fr_1fr_1fr_110px_1fr_44px]">
          <label className="space-y-1 text-xs"><span>{t("立创料号 / SKU")}</span><Input value={line.sku} onChange={(event) => changeLine(line.id, { sku: event.target.value })} placeholder="Cxxxx"/></label>
          <label className="space-y-1 text-xs"><span>{t("名称 / 参数")}</span><Input value={line.name} onChange={(event) => changeLine(line.id, { name: event.target.value })} placeholder={t("电阻 10 kΩ")}/></label>
          <label className="space-y-1 text-xs"><span>{t("型号 / MPN")}</span><Input value={line.model} onChange={(event) => changeLine(line.id, { model: event.target.value })}/></label>
          <label className="space-y-1 text-xs"><span>{t("封装")}</span><Input value={line.package_name} onChange={(event) => changeLine(line.id, { package_name: event.target.value })}/></label>
          <label className="space-y-1 text-xs"><span>{t("每套数量")}</span><Input type="number" min="1" step="1" value={line.quantity_per_set || ""} onChange={(event) => changeLine(line.id, { quantity_per_set: Number(event.target.value) })}/></label>
          <div className="flex flex-wrap items-end gap-1">
            <Button variant="outline" size="sm" disabled={!canWriteBom || !!line.excluded}
              onClick={() => setPicker({ id: line.id, candidates: preview?.lines.find((result) => result.line_id === line.id)?.candidates ?? [] })}>
              {t(line.component_id != null ? "更换库存元件" : "手动选料")}
            </Button>
            {line.component_id != null ? <Button variant="ghost" size="sm" disabled={!canWriteBom}
              onClick={() => { changeLine(line.id, { component_id: null, component_label: undefined }); setPicker(null); }}>{t("恢复自动匹配")}</Button> : null}
          </div>
          {line.component_id != null ? <p className="break-all text-xs text-muted-foreground md:col-span-7">
            {line.component_label || t("已有手动匹配，预览可核对元件。")}
          </p> : null}
          {picker?.id === line.id && canWriteBom && !line.excluded ? <div className="min-w-0 md:col-span-7">
            <BomComponentPicker key={line.id} candidates={picker.candidates} onCancel={() => setPicker(null)}
              onSelect={(candidate) => {
                changeLine(line.id, { component_id: candidate.id, component_label: `${candidate.sku} · ${candidate.name}` });
                setPicker(null);
              }} />
          </div> : null}
          <div className="flex items-end"><Button variant="ghost" size="icon" aria-label={t("删除第 {count} 行").replace("{count}", count(index + 1))} disabled={lines.length === 1} onClick={() => { setLines((current) => current.filter((item) => item.id !== line.id)); setPreview(null); }}><Trash2 className="h-4 w-4"/></Button></div>
          <label className="space-y-1 text-xs md:col-span-7"><span>{t("参考位号（可选）")}</span><Input value={line.reference} onChange={(event) => changeLine(line.id, { reference: event.target.value })} placeholder="R1, R2, C3"/></label>
          <label className="flex items-center gap-2 text-xs md:col-span-7"><input type="checkbox" checked={!!line.excluded} onChange={(event) => changeLine(line.id, { excluded: event.target.checked })}/>{t("将此 BOM 行标记为不参与出库")}</label>
        </div>)}
        </fieldset>
        {!countsValid ? <p role="status" className="text-sm text-destructive">{t("生产套数和每套数量必须是有效的正整数。")}</p> : null}
        <div className="flex flex-wrap items-end gap-2 border-t pt-3">
          <Button onClick={() => void runPreview()} disabled={busy || !!pendingIssue || !!issueReceipt || !canWriteBom || !countsValid || !projectName.trim() || !lines.length}><FileUp className="mr-2 h-4 w-4"/>{t("匹配库存并预览")}</Button>
          <Input className="max-w-xs" value={presetName} onChange={(event) => setPresetName(event.target.value)} placeholder={t("预设名称")} aria-label={t("预设名称")}/>
          <Button variant="outline" onClick={() => void savePreset()} disabled={busy || !canWriteBom || !countsValid || !projectName.trim() || !presetName.trim()}><Save className="mr-2 h-4 w-4"/>{t("保存预设")}</Button>
        </div>
      </CardContent>
    </Card>

    {preview ? <Card>
      <CardHeader>
        <CardTitle>{t("库存匹配结果")}</CardTitle>
        <CardDescription>
          {preview.project_name} · {t("生产套数")}: {count(preview.production_sets)} · {t("总需求")}: {count(preview.total_requested)}
        </CardDescription>
      </CardHeader>
      <CardContent className="space-y-3">
        <div className="grid grid-cols-2 gap-2 md:grid-cols-4">
          <Metric label={t("匹配成功")} value={count(preview.matched_count)}/>
          <Metric label={t("未匹配")} value={count(preview.unmatched_count)}/>
          <Metric label={t("缺料行")} value={count(preview.shortage_count)}/>
          <Metric label={t("总需求")} value={count(preview.total_requested)}/>
        </div>
        {canReadLocations && hasAllocations && locations.error ? <Alert variant="destructive">
          <AlertTitle>{t("无法读取库位")}</AlertTitle>
          <AlertDescription className="flex flex-wrap items-center justify-between gap-2">
            <span>{locations.error}</span>
            <Button variant="outline" size="sm" onClick={() => void locations.reload()}>{t("重试")}</Button>
          </AlertDescription>
        </Alert> : null}
        <div className="overflow-x-auto">
          <Table>
            <TableHeader>
              <TableRow>
                <TableHead>{t("需求")}</TableHead>
                <TableHead>{t("匹配库存元件")}</TableHead>
                <TableHead>{t("请求数量")}</TableHead>
                <TableHead>{t("可用数量")}</TableHead>
                <TableHead>{t("缺料")}</TableHead>
                <TableHead>{t("物理库位")}</TableHead>
              </TableRow>
            </TableHeader>
            <TableBody>
              {preview.lines.map((line) => <TableRow key={line.line_id}>
                <TableCell className="min-w-40">
                  <div className="font-medium">{line.sku || line.name || line.model || line.line_id}</div>
                  <div className="text-xs text-muted-foreground">{line.reference || line.package_name || ""}</div>
                </TableCell>
                <TableCell className="min-w-44">
                  {line.component ? <>
                    <div className="font-medium">{line.component.name}</div>
                    <div className="text-xs text-muted-foreground">{line.component.sku} · {line.component.package_name}</div>
                  </> : line.excluded ? t("已排除")
                    : line.match_status === "ambiguous" ? t("多条精确匹配，请手动选料")
                    : line.match_status === "stale_selection" ? t("之前选择的元件不存在，请重新选料")
                    : t("未匹配")}
                  {!line.component && !line.excluded && canWriteBom ? <Button
                    type="button" size="sm" variant="ghost" disabled={busy} className="block px-0 text-primary underline"
                    onClick={() => setPicker({ id: line.line_id, candidates: line.candidates ?? [] })}
                  >{t("选料")}</Button> : null}
                </TableCell>
                <TableCell>{line.excluded ? t("不出库") : count(line.requested)}</TableCell>
                <TableCell>{count(line.available)}</TableCell>
                <TableCell className={line.shortage ? "font-semibold text-destructive" : "text-muted-foreground"}>{count(line.shortage)}</TableCell>
                <TableCell className="min-w-36">
                  {line.component?.allocations.length ? <ul className="space-y-1">
                    {line.component.allocations.map((allocation) => <li key={allocation.location_id}>
                      {locationNames.get(allocation.location_id) ?? locationFallback}: {count(allocation.quantity)}
                    </li>)}
                  </ul> : <span className="text-muted-foreground">
                    {line.component ? t("未提供独立库位分配") : "—"}
                  </span>}
                </TableCell>
              </TableRow>)}
            </TableBody>
          </Table>
        </div>
        <div className="flex flex-wrap items-center justify-between gap-3">
          <p className="text-sm text-muted-foreground">{t("确认出库时，系统会核对库存版本和数量，并在同一事务中提交全部库存变动。")}</p>
          <Button onClick={() => void issue()} disabled={busy || !!pendingIssue || !canIssueBom || !preview.can_issue}>
            <PackageCheck className="mr-2 h-4 w-4"/>{t("确认 BOM 批量出库")}
          </Button>
        </div>
      </CardContent>
    </Card> : null}
  </section>;
}

function Metric({ label, value }: { label: string; value: string }) {
  return <div className="rounded-lg border p-3"><p className="text-xs text-muted-foreground">{label}</p><p className="text-xl font-semibold tabular-nums">{value}</p></div>;
}

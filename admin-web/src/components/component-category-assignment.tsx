import { useEffect, useMemo, useState } from "react";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { useAdminResource } from "@/hooks/use-admin-resource";
import { useAuth } from "@/hooks/use-auth";
import { useI18n } from "@/lib/i18n";
import { putJson } from "@/lib/api";

type Group = { id: string; name: string; parent_id: string | null; inventory_type: string; deleted: number };
type AssignmentResponse = {
  assignment: { group_id: string; classification_method: string; confidence: number | null } | null;
  suggestion: { group_id: string; method: string; confidence: number } | null;
};

export function ComponentCategoryAssignment({ componentId, enabled }: { componentId: string; enabled: boolean }) {
  const { t, locale } = useI18n();
  const { session } = useAuth();
  const groups = useAdminResource<{ items: Group[] }>("/admin-api/inventory/groups?inventory_type=component");
  const assignment = useAdminResource<AssignmentResponse>(`/admin-api/inventory/components/${encodeURIComponent(componentId)}/assignment`);
  const [selected, setSelected] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const flat = useMemo(() => packageGroups(groups.data?.items ?? [], locale), [groups.data, locale]);

  useEffect(() => {
    const value = assignment.data?.assignment?.group_id ?? assignment.data?.suggestion?.group_id ?? "";
    setSelected(value);
  }, [componentId, assignment.data]);

  async function save() {
    if (!session || !enabled || busy || assignment.loading || !selected) return;
    setBusy(true); setError(null); setMessage(null);
    try {
      await putJson(session, `/admin-api/inventory/components/${encodeURIComponent(componentId)}/assignment`, { group_id: selected });
      await assignment.reload();
      setMessage(t("已更新封装归属。"));
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally { setBusy(false); }
  }

  return <Card className="mt-4">
    <CardHeader><CardTitle className="text-base">{t("库存分类")}</CardTitle><CardDescription>{t("按本地元件类型与封装分类节点归档。自动分类结果可以在此人工调整。")}</CardDescription></CardHeader>
    <CardContent className="space-y-2">
      <div className="flex flex-wrap items-end gap-2">
        <label className="min-w-0 flex-1 space-y-1 text-sm"><span>{t("元件封装")}</span>
          <select className="min-h-10 w-full rounded-md border bg-background px-3" value={selected} onChange={(event) => setSelected(event.target.value)} disabled={!enabled || busy || groups.loading || assignment.loading}>
            <option value="">{t("选择分类")}</option>
            {flat.map((item) => <option key={item.id} value={item.id}>{item.path}</option>)}
          </select>
        </label>
        <Button onClick={() => void save()} disabled={!enabled || busy || assignment.loading || !selected || selected === assignment.data?.assignment?.group_id}>{t("保存封装")}</Button>
      </div>
      <p className="text-xs text-muted-foreground">
        {assignment.data?.assignment ? `${t("当前封装：")}${flat.find((item) => item.id === assignment.data?.assignment?.group_id)?.path ?? t("已分配")}` : assignment.data?.suggestion ? `${t("建议封装：")}${flat.find((item) => item.id === assignment.data?.suggestion?.group_id)?.path ?? t("待确认")}` : t("尚未分配封装。")}
      </p>
      {error ? <p role="alert" className="text-sm text-destructive">{error}</p> : null}
      {message ? <p role="status" className="text-sm text-emerald-700">{message}</p> : null}
    </CardContent>
  </Card>;
}

function packageGroups(items: Group[], locale: string) {
  const types = new Map(items.filter((item) => item.parent_id === "lcsc-component-library").map((type) => [type.id, type.name]));
  return items
    .filter((item) => item.parent_id && types.has(item.parent_id))
    .map((item) => ({
      id: item.id,
      path: `${types.get(item.parent_id!)} / ${item.name}`,
    }))
    .sort((a, b) => a.path.localeCompare(b.path, locale));
}

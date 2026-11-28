import { useEffect, useMemo, useState } from "react";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { useAdminResource } from "@/hooks/use-admin-resource";
import { useAuth } from "@/hooks/use-auth";
import { putJson } from "@/lib/api";

type Group = { id: string; name: string; parent_id: string | null; inventory_type: string; deleted: number };
type AssignmentResponse = {
  assignment: { group_id: string; classification_method: string; confidence: number | null } | null;
  suggestion: { group_id: string; method: string; confidence: number } | null;
};

export function ComponentCategoryAssignment({ componentId, enabled }: { componentId: string; enabled: boolean }) {
  const { session } = useAuth();
  const groups = useAdminResource<{ items: Group[] }>("/admin-api/inventory/groups?inventory_type=component");
  const assignment = useAdminResource<AssignmentResponse>(`/admin-api/inventory/components/${encodeURIComponent(componentId)}/assignment`);
  const [selected, setSelected] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const flat = useMemo(() => flattenGroups(groups.data?.items ?? []), [groups.data]);

  useEffect(() => {
    const value = assignment.data?.assignment?.group_id ?? assignment.data?.suggestion?.group_id ?? "";
    if (value) setSelected(value);
  }, [assignment.data]);

  async function save() {
    if (!session || !selected) return;
    setBusy(true); setError(null); setMessage(null);
    try {
      await putJson(session, `/admin-api/inventory/components/${encodeURIComponent(componentId)}/assignment`, { group_id: selected });
      await assignment.reload();
      setMessage("已保存人工分类，后续自动分类不会覆盖此选择。");
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally { setBusy(false); }
  }

  return <Card className="mt-4">
    <CardHeader><CardTitle className="text-base">库存分类</CardTitle><CardDescription>按本地元件类型与封装分类节点归档。自动分类结果可以在此人工调整。</CardDescription></CardHeader>
    <CardContent className="space-y-2">
      <div className="flex flex-wrap items-end gap-2">
        <label className="min-w-0 flex-1 space-y-1 text-sm"><span>目标分类</span>
          <select className="min-h-10 w-full rounded-md border bg-background px-3" value={selected} onChange={(event) => setSelected(event.target.value)} disabled={!enabled || groups.loading}>
            <option value="">选择分类</option>
            {flat.map((item) => <option key={item.id} value={item.id}>{"　".repeat(item.depth)}{item.name}</option>)}
          </select>
        </label>
        <Button onClick={() => void save()} disabled={!enabled || busy || !selected || selected === assignment.data?.assignment?.group_id}>保存分类</Button>
      </div>
      <p className="text-xs text-muted-foreground">
        {assignment.data?.assignment ? `当前方式：${assignment.data.assignment.classification_method === "manual" ? "人工指定" : assignment.data.assignment.classification_method === "rule" ? "自定义规则" : "自动识别"}` : assignment.data?.suggestion ? `建议分类：${flat.find((item) => item.id === assignment.data?.suggestion?.group_id)?.name ?? "待确认"}，置信度 ${assignment.data.suggestion.confidence}%` : "尚无分类建议，请手动选择。"}
      </p>
      {error ? <p role="alert" className="text-sm text-destructive">{error}</p> : null}
      {message ? <p role="status" className="text-sm text-emerald-700">{message}</p> : null}
    </CardContent>
  </Card>;
}

function flattenGroups(items: Group[]) {
  const output: Array<Group & { depth: number }> = [];
  const visit = (parentId: string | null, depth: number, seen: Set<string>) => {
    items.filter((item) => item.parent_id === parentId && !seen.has(item.id))
      .sort((a, b) => a.name.localeCompare(b.name, "zh-CN"))
      .forEach((item) => {
        output.push({ ...item, depth });
        const next = new Set(seen); next.add(item.id); visit(item.id, depth + 1, next);
      });
  };
  visit(null, 0, new Set());
  return output;
}

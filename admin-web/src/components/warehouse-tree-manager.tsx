import { useMemo, useState, type FormEvent } from "react";
import { Folder, FolderPlus, Trash2 } from "lucide-react";

import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { useAdminResource } from "@/hooks/use-admin-resource";
import { useAuth } from "@/hooks/use-auth";
import { deleteJson, postJson, putJson } from "@/lib/api";

type WarehouseGroup = {
  id: string;
  inventory_type: "component" | "misc";
  parent_id: string | null;
  name: string;
  source: string;
  source_key: string | null;
  sort_order: number;
  updated_at: string;
  assigned_components?: number;
  item_count?: number;
};

const ROOTS = [
  { id: "lcsc-component-library", label: "元件仓库" },
  { id: "filament-warehouse-root", label: "耗材仓库" },
  { id: "misc-warehouse-root", label: "零件仓库" },
] as const;

export function WarehouseTreeManager() {
  const { session } = useAuth();
  const componentGroups = useAdminResource<{ items: WarehouseGroup[] }>("/admin-api/inventory/groups?inventory_type=component");
  const miscGroups = useAdminResource<{ items: WarehouseGroup[] }>("/admin-api/inventory/groups?inventory_type=misc");
  const [name, setName] = useState("");
  const [parentId, setParentId] = useState<string>(ROOTS[0].id);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [message, setMessage] = useState<string | null>(null);
  const groups = useMemo(() => [...(componentGroups.data?.items ?? []), ...(miscGroups.data?.items ?? [])], [componentGroups.data, miscGroups.data]);

  function depthOf(group: WarehouseGroup): number {
    let depth = 0;
    let current: WarehouseGroup | undefined = group;
    const seen = new Set<string>();
    while (current?.parent_id && !seen.has(current.id)) {
      seen.add(current.id);
      depth += 1;
      current = groups.find((item) => item.id === current?.parent_id);
    }
    return depth;
  }

  function rootOf(group: WarehouseGroup): string | null {
    let current: WarehouseGroup | undefined = group;
    const seen = new Set<string>();
    while (current && !seen.has(current.id)) {
      if (ROOTS.some((root) => root.id === current?.id)) return current.id;
      seen.add(current.id);
      current = groups.find((item) => item.id === current?.parent_id);
    }
    return null;
  }

  const parents = groups.filter((group) => rootOf(group) !== null && depthOf(group) < 2);

  async function reload() {
    await Promise.all([componentGroups.reload(), miscGroups.reload()]);
  }

  async function run(action: () => Promise<unknown>, success: string) {
    if (!session) return;
    setBusy(true);
    setError(null);
    setMessage(null);
    try {
      await action();
      await reload();
      setMessage(success);
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : String(reason));
    } finally {
      setBusy(false);
    }
  }

  async function addGroup(event: FormEvent) {
    event.preventDefault();
    const parent = groups.find((group) => group.id === parentId);
    const value = name.trim();
    if (!parent || !value || !session) return;
    await run(() => postJson(session, "/admin-api/inventory/groups", {
      id: `warehouse-${crypto.randomUUID()}`,
      inventory_type: parent.inventory_type,
      parent_id: parent.id,
      name: value,
      source: "custom",
      sort_order: 0,
    }), "仓库分类已创建。");
    setName("");
  }

  async function renameGroup(group: WarehouseGroup) {
    const nextName = window.prompt("输入新的分类名称", group.name)?.trim();
    if (!nextName || nextName === group.name || !session) return;
    await run(() => putJson(session, `/admin-api/inventory/groups/${group.id}`, {
      parent_id: group.parent_id,
      name: nextName,
      sort_order: group.sort_order,
      expected_updated_at: group.updated_at,
    }), "仓库分类名称已更新。");
  }

  async function removeGroup(group: WarehouseGroup) {
    if (!session || !window.confirm(`确定删除“${group.name}”吗？含有子分类或库存记录的分类无法删除。`)) return;
    await run(() => deleteJson(session, `/admin-api/inventory/groups/${group.id}`), "仓库分类已删除。");
  }

  return (
    <div className="space-y-4">
      <p className="text-sm text-muted-foreground">总仓库包含三个固定分支。元件按“种类 → 封装”管理，耗材按“品牌 → 种类”管理，其他零件按“一级分类 → 二级分类”管理。</p>
      {error ? <Alert variant="destructive"><AlertDescription>{error}</AlertDescription></Alert> : null}
      {message ? <Alert><AlertDescription>{message}</AlertDescription></Alert> : null}
      <form className="grid gap-2 sm:grid-cols-[minmax(0,1fr)_minmax(0,1fr)_auto]" onSubmit={addGroup}>
        <label className="space-y-1 text-sm"><span>分类名称</span><Input value={name} onChange={(event) => setName(event.target.value)} required /></label>
        <label className="space-y-1 text-sm"><span>上级分类</span><select className="min-h-10 w-full rounded-md border bg-background px-3 text-sm" value={parentId} onChange={(event) => setParentId(event.target.value)}>
          {parents.map((group) => <option key={group.id} value={group.id}>{"　".repeat(depthOf(group))}{group.name}</option>)}
        </select></label>
        <Button className="self-end" type="submit" disabled={busy || !session || !name.trim() || !parents.length}><FolderPlus className="mr-2 h-4 w-4"/>添加分类</Button>
      </form>
      <div className="space-y-3">
        <div className="rounded-lg border bg-muted/30 px-3 py-2 font-semibold">总仓库</div>
        {ROOTS.map((root) => {
          const rootGroup = groups.find((group) => group.id === root.id);
          return <div key={root.id} className="space-y-1">
            <div className="flex min-h-11 items-center gap-2 rounded-md border bg-card px-3">
              <Folder className="h-4 w-4 text-muted-foreground" />
              <span className="flex-1 text-sm font-semibold">{rootGroup?.name ?? root.label}</span>
              <span className="text-xs text-muted-foreground">仓库</span>
            </div>
            {rootGroup ? groups.filter((group) => group.parent_id === rootGroup.id).sort((a, b) => a.name.localeCompare(b.name, "zh-CN")).map((group) => <WarehouseTreeBranch key={group.id} group={group} groups={groups} depth={1} onRename={renameGroup} onDelete={removeGroup}/>) : null}
          </div>;
        })}
      </div>
    </div>
  );
}

function WarehouseTreeBranch({ group, groups, depth, onRename, onDelete }: {
  group: WarehouseGroup;
  groups: WarehouseGroup[];
  depth: number;
  onRename: (group: WarehouseGroup) => void;
  onDelete: (group: WarehouseGroup) => void;
}) {
  const children = groups.filter((item) => item.parent_id === group.id).sort((a, b) => a.name.localeCompare(b.name, "zh-CN"));
  const rootId = (() => {
    let current: WarehouseGroup | undefined = group;
    const seen = new Set<string>();
    while (current && !seen.has(current.id)) {
      if (ROOTS.some((root) => root.id === current?.id)) return current.id;
      seen.add(current.id);
      current = groups.find((item) => item.id === current?.parent_id);
    }
    return null;
  })();
  const levelLabel = rootId === "lcsc-component-library"
    ? depth === 1 ? "元件种类" : "元件封装"
    : rootId === "filament-warehouse-root"
      ? depth === 1 ? "耗材品牌" : "耗材种类"
      : depth === 1 ? "自定义一级分类" : "自定义二级分类";

  return <div className="space-y-1">
    <div className="flex min-h-10 items-center gap-2 rounded-md border bg-card px-3" style={{ marginLeft: `${depth * 20}px` }}>
      <Folder className="h-4 w-4 text-muted-foreground" />
      <span className="min-w-0 flex-1 truncate text-sm">{group.name}</span>
      <span className="hidden text-xs text-muted-foreground sm:inline">{levelLabel}</span>
      <Button size="sm" variant="ghost" onClick={() => onRename(group)}>重命名</Button>
      <Button size="icon" variant="ghost" aria-label="删除分类" onClick={() => onDelete(group)}><Trash2 className="h-4 w-4"/></Button>
    </div>
    {children.map((child) => <WarehouseTreeBranch key={child.id} group={child} groups={groups} depth={depth + 1} onRename={onRename} onDelete={onDelete}/>) }
  </div>;
}

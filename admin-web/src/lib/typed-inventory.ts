import type { AccountIdentity, AccountPermission } from "./types.ts";

export type InventoryGroup = { id: string; parent_id: string | null; name: string };
export type InventoryLeaf = InventoryGroup & { topId: string; topName: string; path: string };

export function typedInventoryAccess(identity: AccountIdentity | null, webWrites: boolean) {
  const allows = (permission: AccountPermission) => identity?.role === "admin" || identity?.permissions?.includes(permission) === true;
  return {
    read: allows("inventory.read"),
    write: webWrites && allows("inventory.write"),
    archive: webWrites && allows("inventory.delete"),
    exportPack: allows("backup.export"),
    restorePack: webWrites && allows("backup.restore"),
    restorePermission: allows("backup.restore"),
  };
}

export function inventoryLeaves(groups: InventoryGroup[], rootId: string): Map<string, InventoryLeaf> {
  const groupsById = new Map(groups.map((group) => [group.id, group]));
  const leaves = new Map<string, InventoryLeaf>();
  for (const group of groups) {
    const parent = group.parent_id ? groupsById.get(group.parent_id) : undefined;
    if (parent?.parent_id === rootId) {
      leaves.set(group.id, { ...group, topId: parent.id, topName: parent.name, path: `${parent.name} / ${group.name}` });
    }
  }
  return leaves;
}

export function filamentClassification(item: { brand: string; material: string; group_id: string | null }, leaves: Map<string, InventoryLeaf>) {
  const leaf = item.group_id ? leaves.get(item.group_id) : undefined;
  return {
    brand: leaf?.topName ?? item.brand.trim(),
    material: leaf?.name ?? item.material.trim(),
    path: leaf?.path,
  };
}

export function matchesInventoryQuery(query: string, ...fields: Array<string | null | undefined>): boolean {
  const normalized = query.trim().toLowerCase();
  return !normalized || fields.some((value) => value?.toLowerCase().includes(normalized));
}

export function filterOptions(values: string[], locale: string): string[] {
  return [...new Set(values.filter(Boolean))].sort((a, b) => a.localeCompare(b, locale));
}

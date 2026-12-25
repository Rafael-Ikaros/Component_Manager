import type { AccountIdentity, AccountPermission } from "./types.ts";

export type InventoryGroup = { id: string; parent_id: string | null; name: string; source_key?: string | null };
export type InventoryLeaf = InventoryGroup & { topId: string; topName: string; path: string };

export function isPartsLocationGroup(group: Pick<InventoryGroup, "source_key">): boolean {
  return Boolean(group.source_key?.startsWith("parts-location:"));
}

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
    if (parent?.id === "misc-warehouse-root" && parent.id === rootId && group.source_key?.startsWith("parts-location:")) {
      leaves.set(group.id, { ...group, topId: parent.id, topName: parent.name, path: group.name });
    } else if (parent?.parent_id === rootId) {
      leaves.set(group.id, { ...group, topId: parent.id, topName: parent.name, path: `${parent.name} / ${group.name}` });
    }
  }
  return leaves;
}

function profileMaterial(profile: string, brand: string): string {
  if (/^Bambu(?: Lab)?$/i.test(brand)) return profile.replace(/^Bambu(?:[ \t]+Lab)?[ \t]+/i, "");
  const prefix = `${brand} `;
  return brand && profile.toLowerCase().startsWith(prefix.toLowerCase())
    ? profile.slice(prefix.length).trimStart()
    : profile;
}

export function filamentClassification(
  item: { brand: string; material: string; group_id: string | null; note?: string | null },
  leaves: Map<string, InventoryLeaf>,
) {
  const leaf = item.group_id ? leaves.get(item.group_id) : undefined;
  const storedMaterial = item.material.trim();
  const material = leaf?.name ?? storedMaterial;
  const baseLabel = !storedMaterial || material.toLowerCase().startsWith(`${storedMaterial.toLowerCase()} `)
    ? material
    : storedMaterial;
  const bambuProfile = item.note
    ?.match(/^[ \t]*Bambu[ \t]+配置[ \t]*[:：][ \t]*([^\r\n]+)/im)?.[1]
    ?.split(/A1[ \t]+自动建档/, 1)[0].trim();
  const detailedMaterial = bambuProfile && profileMaterial(bambuProfile, item.brand.trim());
  const materialLabel = baseLabel && detailedMaterial?.toLowerCase().startsWith(`${baseLabel.toLowerCase()} `)
    ? detailedMaterial
    : baseLabel;
  return {
    brand: leaf?.topName ?? item.brand.trim(),
    material,
    materialLabel,
    path: leaf?.path,
  };
}

export function filamentMovementName(
  movement: { item_name?: string | null; note?: string | null }, currentName?: string,
): string | null | undefined {
  const printProfile = movement.note?.match(
    /^[ \t]*(?:AMS[ \t]+\d+[ \t]+Tray[ \t]+\d+|External(?:[ \t]*Spool)?)[ \t]*·[ \t]*([^·\r\n]+)[ \t]*·[ \t]*(#[\da-f]{6})[ \t]*\r?$/im,
  );
  if (!printProfile) return currentName || movement.item_name;

  const [, rawProfile, printColor] = printProfile;
  const profile = rawProfile.trim();
  const [brand, , ...colorParts] = movement.item_name?.split(" · ") ?? [];
  const material = profileMaterial(profile, brand ?? "");
  const recordedName = brand && material !== profile ? `${brand} · ${material}` : profile;
  return `${recordedName} · ${colorParts.join(" · ") || printColor}`;
}

export function matchesInventoryQuery(query: string, ...fields: Array<string | null | undefined>): boolean {
  const normalized = query.trim().toLowerCase();
  return !normalized || fields.some((value) => value?.toLowerCase().includes(normalized));
}

export function filterOptions(values: string[], locale: string): string[] {
  return [...new Set(values.filter(Boolean))].sort((a, b) => a.localeCompare(b, locale));
}

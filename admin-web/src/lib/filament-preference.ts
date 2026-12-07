export const FILAMENT_INVENTORY_KEY = "component-vault-enable-filament-inventory";

export type StorageLike = Pick<Storage, "getItem" | "setItem">;

export function loadFilamentInventoryPreferenceFrom(getStorage: () => StorageLike): boolean {
  try {
    return getStorage().getItem(FILAMENT_INVENTORY_KEY) === "true";
  } catch {
    return false;
  }
}

export function saveFilamentInventoryPreferenceFrom(
  enabled: boolean,
  getStorage: () => StorageLike,
): void {
  try {
    getStorage().setItem(FILAMENT_INVENTORY_KEY, enabled ? "true" : "false");
  } catch {
    // Preference still works in-memory for this tab when storage is unavailable.
  }
}

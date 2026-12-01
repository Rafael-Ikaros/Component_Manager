import type { AccountIdentity, AccountPermission } from "./types.ts";

export const BOM_PATH = "/bom";
export const BOM_PRESETS_PATH = "/bom-presets";

export function isBomPath(pathname: string): boolean {
  const path = pathname.toLowerCase().replace(/\/+$/, "");
  return path === BOM_PATH || path === BOM_PRESETS_PATH;
}

export function hasBomPermission(
  identity: Pick<AccountIdentity, "role" | "permissions"> | null,
  permission: Extract<AccountPermission, `bom.${string}`>,
): boolean {
  return identity?.role === "admin" || identity?.permissions?.includes(permission) === true;
}

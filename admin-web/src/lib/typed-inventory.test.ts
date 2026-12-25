import assert from "node:assert/strict";
import test from "node:test";

import { filamentClassification, filterOptions, inventoryLeaves, isPartsLocationGroup, matchesInventoryQuery, typedInventoryAccess } from "./typed-inventory.ts";
import type { AccountIdentity } from "./types.ts";

test("typed inventory checks independent permissions and leaves PACK export available with writes disabled", () => {
  const identity: AccountIdentity = {
    server_id: "server", account_id: "account", name: "Test operator", role: "operator",
    permissions: ["inventory.read", "inventory.delete", "backup.export"],
  };
  assert.deepEqual(typedInventoryAccess(identity, true), {
    read: true, write: false, archive: true, exportPack: true, restorePack: false, restorePermission: false,
  });
  assert.deepEqual(typedInventoryAccess({ ...identity, role: "admin" }, false), {
    read: true, write: false, archive: false, exportPack: true, restorePack: false, restorePermission: true,
  });
  assert.deepEqual(typedInventoryAccess({ ...identity, permissions: ["inventory.read", "inventory.write", "backup.restore"] }, true), {
    read: true, write: true, archive: false, exportPack: false, restorePack: true, restorePermission: true,
  });
});

test("filament filters include names stored on legacy spools without a current warehouse leaf", () => {
  const leaves = inventoryLeaves([
    { id: "filament", parent_id: null, name: "Filament" },
    { id: "brand", parent_id: "filament", name: "Current brand" },
    { id: "material", parent_id: "brand", name: "Current material" },
    { id: "other", parent_id: "misc", name: "Other warehouse" },
    { id: "wrong-leaf", parent_id: "other", name: "Bolt" },
    { id: "orphan", parent_id: "missing-parent", name: "Orphan" },
  ], "filament");
  assert.deepEqual([...leaves.keys()], ["material"]);
  const legacy = { brand: " Legacy Brand ", material: "PETG", group_id: null };
  const current = filamentClassification({ ...legacy, group_id: "material" }, leaves);
  const unassigned = filamentClassification(legacy, leaves);
  assert.deepEqual(filterOptions([current.brand, unassigned.brand, unassigned.brand, ""], "en"), ["Current brand", "Legacy Brand"]);
  assert.deepEqual(filterOptions([current.material, unassigned.material], "en"), ["Current material", "PETG"]);
  assert.equal(filamentClassification({ ...legacy, group_id: "wrong-leaf" }, leaves).brand, "Legacy Brand");
  assert.equal(matchesInventoryQuery("  CURRENT BRAND / current ", current.path), true);
  assert.equal(matchesInventoryQuery("legacy", unassigned.brand, unassigned.path), true);
  assert.equal(matchesInventoryQuery("missing", current.path, null), false);
});

test("parts-location groups are identified as non-parent leaves directly under misc-warehouse-root", () => {
  assert.equal(isPartsLocationGroup({ source_key: "parts-location:SHELF-A" }), true);
  assert.equal(isPartsLocationGroup({ source_key: "parts-location:" }), true);
  assert.equal(isPartsLocationGroup({ source_key: "custom" }), false);
  assert.equal(isPartsLocationGroup({ source_key: null }), false);
  assert.equal(isPartsLocationGroup({}), false);

  const leaves = inventoryLeaves([
    { id: "misc-warehouse-root", parent_id: null, name: "其他零件" },
    { id: "parts-loc-a", parent_id: "misc-warehouse-root", name: "工作台 A (A)", source_key: "parts-location:A" },
    { id: "misc-area", parent_id: "misc-warehouse-root", name: "紧固件" },
    { id: "misc-leaf", parent_id: "misc-area", name: "M3 螺丝" },
  ], "misc-warehouse-root");
  assert.deepEqual([...leaves.keys()], ["parts-loc-a", "misc-leaf"]);
  assert.equal(leaves.get("parts-loc-a")?.path, "工作台 A (A)");
  assert.equal(leaves.get("misc-leaf")?.path, "紧固件 / M3 螺丝");
});

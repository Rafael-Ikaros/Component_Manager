import assert from "node:assert/strict";
import test from "node:test";
import { BOM_PATH, BOM_PRESETS_PATH, hasBomPermission, isBomPath } from "./bom-navigation.ts";

test("both deep links are in the same BOM workspace without matching similarly named paths", () => {
  assert.equal(BOM_PATH, "/bom");
  assert.equal(BOM_PRESETS_PATH, "/bom-presets");
  for (const path of [BOM_PATH, BOM_PRESETS_PATH, "/BOM/", "/bom-presets/"]) {
    assert.equal(isBomPath(path), true);
  }
  for (const path of ["/", "/inventory", "/bom-export", "/bom-presets/extra"]) {
    assert.equal(isBomPath(path), false);
  }
});

test("BOM read visibility never implies write or issue permissions", () => {
  const readOnly = { role: "viewer", permissions: ["bom.read"] } satisfies NonNullable<Parameters<typeof hasBomPermission>[0]>;
  assert.equal(hasBomPermission(readOnly, "bom.read"), true);
  assert.equal(hasBomPermission(readOnly, "bom.write"), false);
  assert.equal(hasBomPermission(readOnly, "bom.issue"), false);
  const authorAccess = { role: "user", permissions: ["bom.read", "bom.write"] } satisfies NonNullable<Parameters<typeof hasBomPermission>[0]>;
  assert.equal(hasBomPermission(authorAccess, "bom.write"), true);
  assert.equal(hasBomPermission(authorAccess, "bom.issue"), false);
  assert.equal(hasBomPermission({ role: "viewer", permissions: ["inventory.read"] }, "bom.read"), false);
  assert.equal(hasBomPermission({ role: "viewer" }, "bom.read"), false);
  assert.equal(hasBomPermission(null, "bom.read"), false);
  assert.equal(hasBomPermission({ role: "admin" }, "bom.issue"), true);
});

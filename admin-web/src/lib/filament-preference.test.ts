import assert from "node:assert/strict";
import test from "node:test";

import {
  FILAMENT_INVENTORY_KEY,
  loadFilamentInventoryPreferenceFrom,
  saveFilamentInventoryPreferenceFrom,
} from "./filament-preference.ts";

function memoryStorage(initial: Record<string, string> = {}) {
  const data = new Map(Object.entries(initial));
  return {
    getItem: (key: string) => data.get(key) ?? null,
    setItem: (key: string, value: string) => {
      data.set(key, value);
    },
  };
}

test("filament inventory preference defaults to disabled when unset or invalid", () => {
  assert.equal(loadFilamentInventoryPreferenceFrom(() => memoryStorage()), false);
  assert.equal(
    loadFilamentInventoryPreferenceFrom(() => memoryStorage({ [FILAMENT_INVENTORY_KEY]: "yes" })),
    false,
  );
});

test("filament inventory preference persists enabled and disabled states", () => {
  const store = memoryStorage();
  saveFilamentInventoryPreferenceFrom(true, () => store);
  assert.equal(store.getItem(FILAMENT_INVENTORY_KEY), "true");
  assert.equal(loadFilamentInventoryPreferenceFrom(() => store), true);

  saveFilamentInventoryPreferenceFrom(false, () => store);
  assert.equal(store.getItem(FILAMENT_INVENTORY_KEY), "false");
  assert.equal(loadFilamentInventoryPreferenceFrom(() => store), false);
});

test("filament inventory preference falls back safely when storage throws", () => {
  const broken = () => {
    throw new Error("storage blocked");
  };
  assert.equal(loadFilamentInventoryPreferenceFrom(broken), false);
  assert.doesNotThrow(() => saveFilamentInventoryPreferenceFrom(true, broken));
});

import assert from "node:assert/strict";
import test from "node:test";
import { loadPresetLine, presetSourceRows, type PresetLine } from "./bom-preset-draft.ts";

const nativeLine: PresetLine = {
  id: "native-row", sku: "C123", name: null, model: null, package_name: null,
  quantity_per_set: 2, selection: "explicit-component", excluded: true,
  source_rows: [
    { sheet_name: "Board", row_number: 7, quantity_per_set: 1, fields: { "Ref Des": "R1", Comment: "10k" } },
    { sheet_name: "Board", row_number: 8, quantity_per_set: 1, fields: { "参考位号": "R2", Comment: "10k" } },
  ],
};

test("loading a native preset preserves exclusions and explicit and automatic selections", () => {
  const manual = loadPresetLine(nativeLine);
  assert.equal(manual.component_id, "explicit-component");
  assert.equal(manual.excluded, true);
  assert.equal(manual.reference, "R1, R2");
  assert.deepEqual(presetSourceRows(manual), nativeLine.source_rows);
  const automatic = loadPresetLine({ ...nativeLine, selection: null, excluded: false });
  assert.equal(automatic.component_id, null);
  assert.equal(automatic.excluded, false);
});

test("updating or clearing designators preserves other native source fields", () => {
  const line = loadPresetLine(nativeLine);
  const changed = presetSourceRows({ ...line, reference: "R7,R8" });
  assert.deepEqual(changed.map(row => row.fields), [{ Comment: "10k", reference: "R7,R8" }, { Comment: "10k" }]);
  assert.equal(loadPresetLine({ ...nativeLine, source_rows: changed }).reference, "R7,R8");
  const cleared = presetSourceRows({ ...line, reference: "" });
  assert.deepEqual(cleared.map(row => row.fields), [{ Comment: "10k" }, { Comment: "10k" }]);
});

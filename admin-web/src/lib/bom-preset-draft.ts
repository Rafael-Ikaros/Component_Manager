type SourceRow = { sheet_name: string; row_number: number; quantity_per_set: number; fields: Record<string, string> };

export type PresetLine = {
  id: string;
  sku: string | null;
  name: string | null;
  model: string | null;
  package_name: string | null;
  quantity_per_set: number;
  selection: string | null;
  excluded: boolean;
  source_rows: SourceRow[];
};

export type BomLine = {
  id: string;
  sku: string;
  name: string;
  model: string;
  package_name: string;
  quantity_per_set: number;
  reference: string;
  component_id?: string | null;
  component_label?: string;
  excluded?: boolean;
  source_rows?: SourceRow[];
};

function isReferenceField(key: string) {
  return ["reference", "references", "refdes", "designator", "位号", "参考位号"].includes(key.trim().toLowerCase().replace(/[\s_\-/().#]+/g, ""));
}

function sourceReference(rows: SourceRow[]) {
  return rows.flatMap((row) => Object.entries(row.fields)
    .filter(([key]) => isReferenceField(key))
    .map(([, value]) => value.trim()).filter(Boolean)).join(", ");
}

export function loadPresetLine(line: PresetLine): BomLine {
  return {
    id: line.id, sku: line.sku ?? "", name: line.name ?? "", model: line.model ?? "",
    package_name: line.package_name ?? "", quantity_per_set: line.quantity_per_set,
    reference: sourceReference(line.source_rows), component_id: line.selection,
    excluded: line.excluded, source_rows: line.source_rows,
  };
}

export function presetSourceRows(line: BomLine) {
  const rows = line.source_rows ?? [];
  const reference = line.reference.trim();
  if (sourceReference(rows) === reference) return rows;
  return rows.map((row, index) => ({
    ...row,
    fields: {
      ...Object.fromEntries(Object.entries(row.fields).filter(([key]) => !isReferenceField(key))),
      ...(index === 0 && reference ? { reference } : {}),
    },
  }));
}

from __future__ import annotations

from datetime import datetime, timezone
from io import BytesIO
import json
from pathlib import Path
import re
import sqlite3
from uuid import uuid4

from fastapi import APIRouter, Depends, File, HTTPException, Query, UploadFile
from pydantic import BaseModel, Field, model_validator

from .accounts import Account
from .admin.operations import _canonical_payload, _now_datetime_after, AdminOperationConflict
from .auth import require_token
from .bom_presets import BomPresetContent, BomPresetSourceRow
from .bom_matching import candidate_summary, load_inventory_matcher
from .config import Settings, get_settings
from .costs import movement_cost
from .database import get_db
from .repositories import save_sync_payload_in_transaction
from .schemas import ComponentPayload, PushRequest, StockMovementPayload
from .storage import load_allocations

router = APIRouter(prefix="/admin-api/bom", tags=["bom-management"], dependencies=[Depends(require_token)])
MAX_BOM_BYTES = 32 * 1024 * 1024
_INT_LIMIT = 2**31 - 1
_SCOPE_CHANGED = "Warehouse access changed; reload the BOM workspace and preview again."


class BomLineDraft(BaseModel):
    id: str = Field(default_factory=lambda: str(uuid4()))
    sku: str | None = Field(default=None, max_length=120)
    name: str | None = Field(default=None, max_length=300)
    model: str | None = Field(default=None, max_length=200)
    package_name: str | None = Field(default=None, max_length=120)
    component_id: str | None = None
    quantity_per_set: int = Field(gt=0, le=2147483647, strict=True)
    reference: str | None = None
    excluded: bool = False


class BomDraft(BaseModel):
    project_name: str = Field(min_length=1, max_length=200)
    production_sets: int = Field(default=1, gt=0, le=100000, strict=True)
    lines: list[BomLineDraft] = Field(min_length=1, max_length=10000)

    @model_validator(mode="after")
    def unique_ids(self):
        ids = [line.id for line in self.lines]
        if len(ids) != len(set(ids)):
            raise ValueError("BOM line IDs must be unique.")
        if any(line.quantity_per_set * self.production_sets > _INT_LIMIT for line in self.lines):
            raise ValueError("BOM demand exceeds the 32-bit integer range.")
        return self


class BomIssueDraft(BomDraft):
    request_id: str = Field(min_length=8, max_length=120)
    expected_updated_at: dict[str, str] = Field(default_factory=dict)


@router.get("/candidates")
def search_bom_candidates(q: str = Query(min_length=1, max_length=200),
                          db: sqlite3.Connection = Depends(get_db)):
    return {"items": [candidate_summary(row) for row in load_inventory_matcher(db).search(q)]}


def _preview(db: sqlite3.Connection, draft: BomDraft) -> dict[str, object]:
    matcher = load_inventory_matcher(db)
    output = []
    for line in draft.lines:
        requested = line.quantity_per_set * draft.production_sets
        if line.excluded:
            output.append({"line_id": line.id, "sku": line.sku, "name": line.name, "model": line.model,
                           "package_name": line.package_name, "quantity_per_set": line.quantity_per_set,
                           "requested": requested, "excluded": True, "matched": False, "available": 0,
                           "shortage": 0, "component": None, "reference": line.reference})
            continue
        match_status = "manual" if line.component_id is not None else "unmatched"
        candidates = []
        if line.component_id is not None:
            component = matcher.by_id.get(line.component_id)
            if component is None:
                match_status = "stale_selection"
        else:
            kind, candidates = matcher.exact(line.sku, line.model, line.package_name)
            component = candidates[0] if len(candidates) == 1 else None
            match_status = kind if component is not None else "ambiguous" if candidates else "unmatched"
        if component is None:
            output.append({"line_id": line.id, "sku": line.sku, "name": line.name, "model": line.model,
                           "package_name": line.package_name, "quantity_per_set": line.quantity_per_set,
                           "requested": requested, "excluded": False, "matched": False, "available": 0,
                           "shortage": requested, "component": None, "reference": line.reference,
                           "match_status": match_status,
                           "candidates": [candidate_summary(row) for row in candidates[:50]]})
            continue
        available = int(component["quantity"])
        allocations = [dict(item) for item in load_allocations(db, component["id"])] if component["inventory_managed"] else []
        output.append({"line_id": line.id, "sku": line.sku, "name": line.name, "model": line.model,
                       "package_name": line.package_name, "quantity_per_set": line.quantity_per_set,
                       "requested": requested, "excluded": False, "matched": True, "available": available,
                       "shortage": max(0, requested - available), "match_status": match_status, "component": {
                           "id": component["id"], "sku": component["sku"], "name": component["name"],
                           "category": component["category"], "package_name": component["package_name"],
                           "updated_at": component["updated_at"], "inventory_managed": bool(component["inventory_managed"]),
                           "allocations": allocations,
                       }, "reference": line.reference})

    # Allocate each component's stock once, in BOM order.
    remaining_by_component: dict[str, int] = {}
    for result in output:
        component = result["component"]
        if component is not None:
            component_id = component["id"]
            remaining = remaining_by_component.get(component_id, result["available"])
            result["available"] = remaining
            result["shortage"] = max(0, result["requested"] - remaining)
            remaining_by_component[component_id] = max(0, remaining - result["requested"])
    return {
        "project_name": draft.project_name,
        "production_sets": draft.production_sets,
        "lines": output,
        "line_count": len(output),
        "matched_count": sum(1 for line in output if line["matched"]),
        "unmatched_count": sum(1 for line in output if not line["matched"] and not line["excluded"]),
        "shortage_count": sum(1 for line in output if line["shortage"] > 0),
        "can_issue": bool(remaining_by_component) and all(line["shortage"] == 0 for line in output),
        "total_requested": sum(line["requested"] for line in output if not line["excluded"]),
    }


# Mirror the default Android BomRowsMapper aliases (separate SKU from MPN).
_IMPORT_ALIASES = {
    "sku": "sku 料号 立创编号 物料编码 物料编号 产品编码 productcode partnumber lcscpart supplierpart supplierpartnumber 元件编号",
    "model": "model mpn 型号 制造商料号 manufacturerpart manufacturerpartnumber",
    "package_name": "package packagecase 封装 封装规格 footprint encapstandard",
    "quantity_per_set": "qty quantity 数量 用量 单套用量 需求数量 单套数量",
    "name": "name 名称 品名 元件名称 description 描述 comment value 器件名称 参数",
    "reference": "reference references refdes designator 位号 参考位号",
}
_IMPORT_FIELDS = {alias: field for field, aliases in _IMPORT_ALIASES.items() for alias in aliases.split()}


def _header_key(value: object) -> str:
    return re.sub(r"[\s_\-/().#]+", "", str(value or "").strip().lower())


def _parse_import_rows(iterator) -> list[dict]:
    for _, row in iterator:
        if any(value is not None and str(value).strip() for value in row):
            headers = row
            break
    else:
        raise HTTPException(422, "工作表没有表头。")
    columns: dict[str, int] = {}
    for index, header in enumerate(headers):
        if field := _IMPORT_FIELDS.get(_header_key(header)):
            columns.setdefault(field, index)
    if "quantity_per_set" not in columns or not columns.keys() & {"sku", "model", "name"}:
        raise HTTPException(422, "BOM 必须包含数量列，以及料号、型号或名称列之一。")

    lines = []
    for row_number, row in iterator:
        if not any(value is not None and str(value).strip() for value in row):
            continue
        if len(lines) >= 5000:
            raise HTTPException(422, "BOM 数据行超过 5000 行限制。")
        values = {}
        for field, column in columns.items():
            cell = row[column] if column < len(row) else None
            values[field] = str(cell).strip() if cell is not None else ""
        quantity = values.pop("quantity_per_set")
        if not re.fullmatch(r"[1-9][0-9]{0,9}", quantity) or int(quantity) > _INT_LIMIT:
            raise HTTPException(422, f"第 {row_number} 行数量必须是正整数且不超过 {_INT_LIMIT}。")
        try:
            lines.append(BomLineDraft(
                id=f"line-{row_number}", quantity_per_set=int(quantity),
                **{field: value or None for field, value in values.items()},
            ).model_dump())
        except ValueError as error:
            raise HTTPException(422, f"第 {row_number} 行 BOM 字段超出限制。") from error
    if not lines:
        raise HTTPException(422, "没有可用的 BOM 需求行。")
    return lines


@router.post("/import")
async def import_bom(file: UploadFile = File(...)) -> dict[str, object]:
    raw = await file.read(MAX_BOM_BYTES + 1)
    if len(raw) > MAX_BOM_BYTES:
        raise HTTPException(413, "BOM file exceeds the 32 MiB limit.")
    suffix = (file.filename or "").lower()
    if suffix.endswith(".csv"):
        import csv
        from io import StringIO
        try:
            contents = raw.decode("utf-8-sig")
            header = next((line for line in contents.splitlines() if line.strip()), "")
            delimiter = "\t" if header.count("\t") > header.count(",") else ","
            lines = _parse_import_rows(enumerate(csv.reader(StringIO(contents), delimiter=delimiter, strict=True), 1))
        except (UnicodeError, csv.Error) as error:
            raise HTTPException(422, "无法读取 BOM；请检查 CSV 格式和 UTF-8 编码。") from error
    elif suffix.endswith((".xlsx", ".xlsm")):
        try:
            from openpyxl import load_workbook
            workbook = load_workbook(BytesIO(raw), read_only=True, data_only=False)
            try:
                sheet = next((sheet for sheet in workbook.worksheets if sheet.sheet_state == "visible"), workbook.worksheets[0])
                lines = _parse_import_rows(enumerate(sheet.iter_rows(values_only=True), 1))
            finally:
                workbook.close()
        except HTTPException:
            raise
        except Exception as error:
            raise HTTPException(422, "Unable to read the BOM workbook.") from error
    else:
        raise HTTPException(415, "Supported BOM formats are .xlsx, .xlsm and .csv.")

    return {"source_name": file.filename or "BOM", "project_name": (file.filename or "BOM").rsplit(".", 1)[0],
            "production_sets": 1, "lines": lines}


@router.post("/preview")
def preview_bom(draft: BomDraft, db: sqlite3.Connection = Depends(get_db),
                account: Account = Depends(require_token), expected_scope: str | None = Query(None, max_length=160)):
    if expected_scope is not None and expected_scope != account.inventory_scope:
        raise HTTPException(409, _SCOPE_CHANGED)
    return _preview(db, draft)


@router.post("/issue")
def issue_bom(draft: BomIssueDraft, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db),
              account: Account = Depends(require_token), expected_scope: str | None = Query(None, max_length=160)):
    if not settings.web_inventory_enabled:
        raise HTTPException(403, "Web inventory editing is disabled.")
    if expected_scope is not None and expected_scope != account.inventory_scope:
        raise HTTPException(409, _SCOPE_CHANGED)
    registry = "main"
    if expected_scope is not None and Path(account.database_path).resolve() != Path(settings.database_path).resolve():
        db.execute("ATTACH DATABASE ? AS warehouse_registry", (settings.database_path,))
        registry = "warehouse_registry"
    canonical = _canonical_payload(draft)
    try:
        with db:
            db.execute("BEGIN IMMEDIATE")
            if expected_scope is not None:
                access = db.execute(f"SELECT shared,generation FROM {registry}.warehouse_access WHERE id=1").fetchone()
                current_scope = f"{'shared' if access['shared'] else account.account_id}:{access['generation']}"
                if expected_scope != current_scope:
                    raise AdminOperationConflict(_SCOPE_CHANGED)
            receipt = db.execute("SELECT operation,target_id,payload_json FROM admin_operation_receipts WHERE request_id=?", (draft.request_id,)).fetchone()
            if receipt is not None:
                if receipt["operation"] != "bom_issue" or receipt["payload_json"] != canonical:
                    raise AdminOperationConflict("request_id was already used for a different BOM issue.")
                result = json.loads(receipt["target_id"])
                if isinstance(result, list):
                    result = {"issued": result}
                return {"project_name": draft.project_name, "replayed": True, **result}
            preview = _preview(db, draft)
            if not preview["can_issue"]:
                raise AdminOperationConflict("BOM has unmatched lines or insufficient stock. Refresh the preview before issuing.")
            demand: dict[str, int] = {}
            references: dict[str, list[str]] = {}
            for line, result in zip(draft.lines, preview["lines"]):
                if line.excluded:
                    continue
                component_id = result["component"]["id"]
                demand[component_id] = demand.get(component_id, 0) + int(result["requested"])
                references.setdefault(component_id, []).append(str(result.get("reference") or line.sku or line.name or line.id))
            components = []
            movements = []
            issued = []
            for component_id, quantity in demand.items():
                row = db.execute("SELECT * FROM components WHERE id=? AND deleted=0", (component_id,)).fetchone()
                if row is None:
                    raise AdminOperationConflict("A BOM component was removed during issue.")
                expected = draft.expected_updated_at.get(component_id)
                if not expected or expected != row["updated_at"]:
                    raise AdminOperationConflict("Inventory changed after the BOM preview. Refresh and review again.")
                if quantity > int(row["quantity"]):
                    raise AdminOperationConflict("BOM demand exceeds available inventory.")
                new_quantity = int(row["quantity"]) - quantity
                managed = bool(row["inventory_managed"])
                allocations = load_allocations(db, component_id) if managed else None
                consumed_by_location: list[tuple[str, int]] = []
                if allocations is not None:
                    remaining = quantity
                    updated_allocations = [item.model_copy() for item in allocations]
                    for item in sorted(updated_allocations, key=lambda value: (-value.quantity, value.location_id)):
                        if remaining <= 0:
                            break
                        take = min(item.quantity, remaining)
                        if take:
                            item.quantity -= take
                            consumed_by_location.append((item.location_id, take))
                            remaining -= take
                    if remaining:
                        raise AdminOperationConflict("Allocated inventory is insufficient.")
                    allocations = updated_allocations
                now = _now_datetime_after(str(row["updated_at"]))
                original_unit_cost = row["inventory_unit_cost"]
                unit_cost, cost_amount = movement_cost(int(row["quantity"]), original_unit_cost, quantity, None, False)
                components.append(ComponentPayload(
                    id=component_id, sku=str(row["sku"]), name=str(row["name"]), category=str(row["category"]),
                    package_name=str(row["package_name"]), location=str(row["location"]), description=row["description"],
                    inventory_unit_cost=unit_cost, quantity=new_quantity, min_stock=int(row["min_stock"]),
                    updated_at=now, allocations=allocations, base_updated_at=expected if managed else None,
                ))
                if consumed_by_location:
                    for location_id, used in consumed_by_location:
                        # A split issue records only this location's share, valued at
                        # the same pre-issue average even when stock reaches zero.
                        _, location_cost = movement_cost(int(row["quantity"]), original_unit_cost, used, None, False)
                        movements.append(StockMovementPayload(
                            id=f"web-bom-{uuid4()}", component_id=component_id, movement_type="outbound", quantity=used,
                            cost_amount=location_cost,
                            reason=f"BOM 出库：{draft.project_name}", note="位号/需求：" + ", ".join(references.get(component_id, [])),
                            happened_at=now, updated_at=now, location_id=location_id,
                        ))
                else:
                    movements.append(StockMovementPayload(
                        id=f"web-bom-{uuid4()}", component_id=component_id, movement_type="outbound", quantity=quantity,
                        cost_amount=cost_amount,
                        reason=f"BOM 出库：{draft.project_name}", note="位号/需求：" + ", ".join(references.get(component_id, [])),
                        happened_at=now, updated_at=now,
                    ))
                issued.append({"component_id": component_id, "sku": row["sku"], "name": row["name"], "quantity": quantity, "remaining": new_quantity})
            # Legacy scalar stock and managed allocations require different
            # protocol versions. Save both groups in this same transaction.
            for protocol in (0, 1):
                batch = [component for component in components
                         if int(component.allocations is not None) == protocol]
                if not batch:
                    continue
                component_ids = {component.id for component in batch}
                payload = PushRequest(device_id="admin-web-bom", cost_protocol=1, inventory_protocol=protocol,
                                      components=batch,
                                      stock_movements=[move for move in movements if move.component_id in component_ids])
                save_sync_payload_in_transaction(db, payload)
            result = {"issued": issued, "movement_count": len(movements)}
            target = json.dumps(result, ensure_ascii=False, separators=(",", ":"))
            db.execute("INSERT INTO admin_operation_receipts(request_id,operation,target_id,payload_json,created_at) VALUES(?,?,?,?,?)",
                       (draft.request_id, "bom_issue", target, canonical, datetime.now(timezone.utc).isoformat()))
            return {"project_name": draft.project_name, "replayed": False, **result}
    except (AdminOperationConflict, ValueError) as error:
        raise HTTPException(409, str(error)) from error
    except sqlite3.IntegrityError as error:
        raise HTTPException(409, "BOM issue failed due to an inventory data conflict.") from error


class BomPresetLineDraft(BomLineDraft):
    source_rows: list[BomPresetSourceRow] = Field(default_factory=list)


class BomPresetDraftContent(BomDraft):
    lines: list[BomPresetLineDraft] = Field(min_length=1, max_length=5000)


class BomPresetDraft(BaseModel):
    id: str = Field(min_length=1, max_length=120)
    name: str = Field(min_length=1, max_length=200)
    content: BomPresetDraftContent


@router.post("/presets")
def save_bom_preset(draft: BomPresetDraft, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    if not settings.web_inventory_enabled:
        raise HTTPException(403, "Web inventory editing is disabled.")
    now = datetime.now(timezone.utc).isoformat()
    content = {
        "schema_version": 1,
        "project_name": draft.content.project_name,
        "production_sets": draft.content.production_sets,
        "source_name": "Web BOM editor",
        "file_sha256": "",
        "available_sheets": [{"name": "BOM", "index": 0, "hidden": False}],
        "selected_sheet": {"name": "BOM", "index": 0, "hidden": False},
        "warnings": [],
        "lines": [{
            "id": line.id, "sku": line.sku, "name": line.name, "model": line.model,
            "package_name": line.package_name, "quantity_per_set": line.quantity_per_set,
            "selection": line.component_id, "excluded": line.excluded,
            "source_rows": line.source_rows or ([BomPresetSourceRow(
                sheet_name="BOM", row_number=index, quantity_per_set=line.quantity_per_set,
                fields={"reference": line.reference.strip()},
            )] if line.reference and line.reference.strip() else []),
        } for index, line in enumerate(draft.content.lines, 2)],
    }
    try:
        validated = BomPresetContent.model_validate(content)
    except Exception as error:
        raise HTTPException(422, "BOM preset content is invalid.") from error
    with db:
        db.execute("""INSERT INTO bom_presets(id,name,updated_at,deleted,content_json) VALUES(?,?,?,0,?)
            ON CONFLICT(id) DO UPDATE SET name=excluded.name,updated_at=excluded.updated_at,deleted=0,content_json=excluded.content_json""",
            (draft.id, draft.name.strip(), now, json.dumps(validated.model_dump(), ensure_ascii=False)))
    return {"id": draft.id, "name": draft.name.strip(), "updated_at": now}

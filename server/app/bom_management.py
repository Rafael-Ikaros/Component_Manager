from __future__ import annotations

from datetime import datetime, timezone
from io import BytesIO
import json
import sqlite3
from uuid import uuid4

from fastapi import APIRouter, Depends, File, HTTPException, UploadFile
from pydantic import BaseModel, Field, model_validator

from .admin.operations import _canonical_payload, _now_datetime_after, _require_version, AdminOperationConflict
from .auth import require_token
from .config import Settings, get_settings
from .costs import movement_cost
from .database import get_db
from .repositories import save_sync_payload_in_transaction
from .schemas import ComponentPayload, PushRequest, StockMovementPayload
from .storage import load_allocations

router = APIRouter(prefix="/admin-api/bom", tags=["bom-management"], dependencies=[Depends(require_token)])
MAX_BOM_BYTES = 32 * 1024 * 1024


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
        return self


class BomIssueDraft(BomDraft):
    request_id: str = Field(min_length=8, max_length=120)
    expected_updated_at: dict[str, str] = Field(default_factory=dict)


def _active_component(db: sqlite3.Connection, line: BomLineDraft):
    if line.component_id:
        return db.execute("SELECT * FROM components WHERE id=? AND deleted=0", (line.component_id,)).fetchone()
    if line.sku:
        row = db.execute("SELECT * FROM components WHERE sku=? AND deleted=0", (line.sku.strip(),)).fetchone()
        if row is not None:
            return row
    terms = [line.model, line.name]
    for term in terms:
        if term and term.strip():
            row = db.execute("SELECT * FROM components WHERE name=? AND deleted=0 ORDER BY updated_at DESC LIMIT 1", (term.strip(),)).fetchone()
            if row is not None:
                return row
    return None


def _preview(db: sqlite3.Connection, draft: BomDraft) -> dict[str, object]:
    output = []
    for line in draft.lines:
        requested = line.quantity_per_set * draft.production_sets
        if line.excluded:
            output.append({"line_id": line.id, "sku": line.sku, "name": line.name, "model": line.model,
                           "package_name": line.package_name, "quantity_per_set": line.quantity_per_set,
                           "requested": requested, "excluded": True, "matched": False, "available": 0,
                           "shortage": 0, "component": None, "reference": line.reference})
            continue
        component = _active_component(db, line)
        if component is None:
            output.append({"line_id": line.id, "sku": line.sku, "name": line.name, "model": line.model,
                           "package_name": line.package_name, "quantity_per_set": line.quantity_per_set,
                           "requested": requested, "excluded": False, "matched": False, "available": 0,
                           "shortage": requested, "component": None, "reference": line.reference})
            continue
        available = int(component["quantity"])
        allocations = [dict(item) for item in load_allocations(db, component["id"])] if component["inventory_managed"] else []
        output.append({"line_id": line.id, "sku": line.sku, "name": line.name, "model": line.model,
                       "package_name": line.package_name, "quantity_per_set": line.quantity_per_set,
                       "requested": requested, "excluded": False, "matched": True, "available": available,
                       "shortage": max(0, requested - available), "component": {
                           "id": component["id"], "sku": component["sku"], "name": component["name"],
                           "category": component["category"], "package_name": component["package_name"],
                           "updated_at": component["updated_at"], "inventory_managed": bool(component["inventory_managed"]),
                           "allocations": allocations,
                       }, "reference": line.reference})

    # Several BOM rows may point to the same stock item. Availability must be
    # checked against their combined demand, otherwise the preview can claim
    # that every row is satisfiable while issue() later rejects the total.
    grouped: dict[str, list[int]] = {}
    for index, result in enumerate(output):
        component = result.get("component")
        if component is not None and not result["excluded"]:
            grouped.setdefault(str(component["id"]), []).append(index)
    for indexes in grouped.values():
        total_requested = sum(int(output[index]["requested"]) for index in indexes)
        available = int(output[indexes[0]]["available"])
        aggregate_shortage = max(0, total_requested - available)
        if aggregate_shortage:
            output[indexes[0]]["shortage"] = max(int(output[indexes[0]]["shortage"]), aggregate_shortage)
    return {
        "project_name": draft.project_name,
        "production_sets": draft.production_sets,
        "lines": output,
        "line_count": len(output),
        "matched_count": sum(1 for line in output if line["matched"]),
        "unmatched_count": sum(1 for line in output if not line["matched"] and not line["excluded"]),
        "shortage_count": sum(1 for line in output if line["shortage"] > 0),
        "can_issue": all(line["shortage"] == 0 for line in output),
        "total_requested": sum(line["requested"] for line in output if not line["excluded"]),
    }


@router.post("/import")
async def import_bom(file: UploadFile = File(...)) -> dict[str, object]:
    raw = await file.read(MAX_BOM_BYTES + 1)
    if len(raw) > MAX_BOM_BYTES:
        raise HTTPException(413, "BOM file exceeds the 32 MiB limit.")
    suffix = (file.filename or "").lower()
    if suffix.endswith(".csv"):
        import csv
        from io import StringIO
        rows = list(csv.DictReader(StringIO(raw.decode("utf-8-sig"))))
    elif suffix.endswith(".xlsx") or suffix.endswith(".xlsm"):
        try:
            from openpyxl import load_workbook
            workbook = load_workbook(BytesIO(raw), read_only=True, data_only=True)
        except Exception as error:
            raise HTTPException(422, "Unable to read the BOM workbook.") from error
        sheet = workbook.active
        iterator = sheet.iter_rows(values_only=True)
        headers = [str(value or "").strip() for value in next(iterator, ())]
        rows = [dict(zip(headers, values)) for values in iterator]
        workbook.close()
    else:
        raise HTTPException(415, "Supported BOM formats are .xlsx, .xlsm and .csv.")

    def get(row: dict, *keys: str):
        normalized = {str(key or "").strip().casefold(): value for key, value in row.items()}
        for key in keys:
            value = normalized.get(key.casefold())
            if value is not None and str(value).strip():
                return str(value).strip()
        return ""

    lines = []
    for index, row in enumerate(rows, 1):
        sku = get(row, "LCSC Part #", "LCSC Part", "SKU", "料号", "立创编号", "元件编号", "型号")
        name = get(row, "Comment", "Value", "Name", "Description", "名称", "器件名称", "参数")
        package = get(row, "Footprint", "Package", "封装", "封装规格")
        model = get(row, "Manufacturer Part", "MPN", "Model", "制造商料号", "型号")
        qty = get(row, "Quantity", "Qty", "数量", "单套数量", "用量") or "1"
        reference = get(row, "Designator", "Reference", "RefDes", "位号")
        try:
            quantity = int(float(qty))
        except (ValueError, TypeError):
            quantity = 0
        if not any((sku, name, model)):
            continue
        lines.append({"id": f"line-{index}", "sku": sku or None, "name": name or None, "model": model or None,
                      "package_name": package or None, "quantity_per_set": max(1, quantity), "reference": reference or None})
    if not lines:
        raise HTTPException(422, "No BOM component rows could be recognized.")
    return {"source_name": file.filename or "BOM", "project_name": (file.filename or "BOM").rsplit(".", 1)[0],
            "production_sets": 1, "lines": lines}


@router.post("/preview")
def preview_bom(draft: BomDraft, db: sqlite3.Connection = Depends(get_db)):
    return _preview(db, draft)


@router.post("/issue")
def issue_bom(draft: BomIssueDraft, settings: Settings = Depends(get_settings), db: sqlite3.Connection = Depends(get_db)):
    if not settings.web_inventory_enabled:
        raise HTTPException(403, "Web inventory editing is disabled.")
    canonical = _canonical_payload(draft)
    try:
        with db:
            db.execute("BEGIN IMMEDIATE")
            receipt = db.execute("SELECT operation,target_id,payload_json FROM admin_operation_receipts WHERE request_id=?", (draft.request_id,)).fetchone()
            if receipt is not None:
                if receipt["operation"] != "bom_issue" or receipt["payload_json"] != canonical:
                    raise AdminOperationConflict("request_id was already used for a different BOM issue.")
                return {"project_name": draft.project_name, "replayed": True, "issued": json.loads(receipt["target_id"])}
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
            target = json.dumps(issued, ensure_ascii=False, separators=(",", ":"))
            db.execute("INSERT INTO admin_operation_receipts(request_id,operation,target_id,payload_json,created_at) VALUES(?,?,?,?,?)",
                       (draft.request_id, "bom_issue", target, canonical, datetime.now(timezone.utc).isoformat()))
            return {"project_name": draft.project_name, "replayed": False, "issued": issued, "movement_count": len(movements)}
    except (AdminOperationConflict, ValueError) as error:
        raise HTTPException(409, str(error)) from error
    except sqlite3.IntegrityError as error:
        raise HTTPException(409, "BOM issue failed due to an inventory data conflict.") from error


class BomPresetDraft(BaseModel):
    id: str = Field(min_length=1, max_length=120)
    name: str = Field(min_length=1, max_length=200)
    content: BomDraft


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
            "selection": line.component_id, "excluded": line.excluded, "source_rows": [],
        } for line in draft.content.lines],
    }
    try:
        from .bom_presets import BomPresetContent
        validated = BomPresetContent.model_validate(content)
    except Exception as error:
        raise HTTPException(422, "BOM preset content is invalid.") from error
    with db:
        db.execute("""INSERT INTO bom_presets(id,name,updated_at,deleted,content_json) VALUES(?,?,?,0,?)
            ON CONFLICT(id) DO UPDATE SET name=excluded.name,updated_at=excluded.updated_at,deleted=0,content_json=excluded.content_json""",
            (draft.id, draft.name.strip(), now, json.dumps(validated.model_dump(), ensure_ascii=False)))
    return {"id": draft.id, "name": draft.name.strip(), "updated_at": now}

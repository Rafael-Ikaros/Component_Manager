from io import BytesIO

import pytest
from openpyxl import Workbook

from test_admin_inventory_writes import HEADERS, _client


INVENTORY = [
    ("a", "C123", "手工显示名", "0603", "型号： ABC-1"),
    ("b", "C456", "ABC-1", "0805", "Model: ABC-1"),
    ("c", "C789", "ABC-1", "0603", "无型号字段"),
    ("d", "C246", "另一个显示名", "SOT-23", "型号：XYZ"),
    ("e", "C135", "仅这个名字", "0603", ""),
]

# Candidate IDs from Android's BomInventoryMatcher on the same active inventory.
CASES = [
    ({"sku": " c123 "}, "exact_sku", "a"),
    ({"sku": "C000", "model": "ABC-1", "package_name": "0603"}, "unmatched", None),
    ({"model": " abc-1 ", "package_name": "0603"}, "exact_model_and_package", "a"),
    ({"model": "ABC-1", "package_name": "0805"}, "exact_model_and_package", "b"),
    ({"model": "ABC-1", "package_name": "1206"}, "unmatched", None),
    ({"model": "ABC-1"}, "ambiguous", None),
    ({"model": " xyz "}, "exact_model", "d"),
    ({"name": "仅这个名字", "package_name": "0603"}, "unmatched", None),
    ({"component_id": "b", "sku": "C123"}, "manual", "b"),
    ({"component_id": "missing", "sku": "C123"}, "stale_selection", None),
    ({"component_id": "", "sku": "C123"}, "stale_selection", None),
    ({"component_id": None, "sku": "C123"}, "exact_sku", "a"),
]


def seed(client):
    result = client.post("/sync/push", headers=HEADERS, json={
        "device_id": "bom-parity-fixture",
        "components": [
            {"id": id, "sku": sku, "name": name, "category": "Test", "package_name": package,
             "location": "A", "description": description, "quantity": 5, "min_stock": 0,
             "updated_at": "2026-01-01T00:00:00Z"}
            for id, sku, name, package, description in INVENTORY
        ],
    })
    assert result.status_code == 200, result.text


def test_matches_android_exact_rules_and_manual_candidate_search(tmp_path, monkeypatch):
    with _client(tmp_path, monkeypatch, True) as client:
        seed(client)
        payload = {"project_name": "BOM parity", "lines": [
            {"id": str(i), "quantity_per_set": 1, **line}
            for i, (line, _, _) in enumerate(CASES)
        ]}
        response = client.post("/admin-api/bom/preview", headers=HEADERS, json=payload)
        assert response.status_code == 200, response.text
        results = response.json()["lines"]
        for actual, (_, status, component) in zip(results, CASES, strict=True):
            assert actual["match_status"] == status
            assert (actual["component"]["id"] if actual["component"] else None) == component
        assert {item["id"] for item in results[5]["candidates"]} == {"a", "b"}
        search = client.get("/admin-api/bom/candidates", headers=HEADERS, params={"q": "  abc-1 "})
        assert search.status_code == 200, search.text
        assert [item["id"] for item in search.json()["items"]] == ["a", "b", "c"]


@pytest.mark.parametrize("quantities,shortages", [
    ((3, 3), [0, 1]),
    ((6, 6), [1, 6]),
])
def test_duplicate_demand_and_all_excluded_cannot_issue(tmp_path, monkeypatch, quantities, shortages):
    with _client(tmp_path, monkeypatch, True) as client:
        seed(client)
        payload = {"project_name": "Same component", "lines": [
            {"id": "sku", "sku": "C123", "quantity_per_set": quantities[0]},
            {"id": "model", "model": "ABC-1", "package_name": "0603", "quantity_per_set": quantities[1]},
        ]}
        response = client.post("/admin-api/bom/preview", headers=HEADERS, json=payload)
        assert response.status_code == 200, response.text
        assert not response.json()["can_issue"]
        assert [line["shortage"] for line in response.json()["lines"]] == shortages
        for line in payload["lines"]:
            line["excluded"] = True
        assert not client.post("/admin-api/bom/preview", headers=HEADERS, json=payload).json()["can_issue"]


@pytest.mark.parametrize("fmt", ["csv", "xlsx"])
def test_import_supplier_part_mapping_and_name_only_line(tmp_path, monkeypatch, fmt):
    data = [
        ["Supplier Part", "Manufacturer Part", "Footprint", "Comment", "Quantity", "Designator"],
        ["C123", "ABC-1", "0603", "capacitor", 2, "C1,C2"],
        ["", "", "", "Test-Point", 1, "TP1"],
    ]
    if fmt == "csv":
        import csv
        from io import StringIO

        output = StringIO()
        csv.writer(output).writerows(data)
        contents = output.getvalue().encode("utf-8-sig")
    else:
        wb = Workbook()
        for row in data:
            wb.active.append(row)
        output = BytesIO()
        wb.save(output)
        wb.close()
        contents = output.getvalue()
    with _client(tmp_path, monkeypatch, True) as client:
        response = client.post("/admin-api/bom/import", headers=HEADERS, files={"file": (f"board.{fmt}", contents)})
        assert response.status_code == 200, response.text
        first, second = response.json()["lines"]
        assert (first["sku"], first["model"], first["quantity_per_set"], first["reference"]) == ("C123", "ABC-1", 2, "C1,C2")
        assert (second["sku"], second["model"], second["name"]) == (None, None, "Test-Point")


@pytest.mark.parametrize("quantity", ["", "0", "-2", "1.5", "=2", "2147483648"])
def test_import_never_turns_a_bad_quantity_into_one(tmp_path, monkeypatch, quantity):
    with _client(tmp_path, monkeypatch, True) as client:
        contents = f"型号,封装,数量\nABC-1,0603,{quantity}\n".encode()
        response = client.post("/admin-api/bom/import", headers=HEADERS, files={"file": ("board.csv", contents)})
        assert response.status_code == 422, response.text
        assert "第 2 行" in response.json()["detail"]


def test_web_preset_interoperates_with_native_selection_exclusion_and_source_rows(tmp_path, monkeypatch):
    native_source = {
        "sheet_name": "Board", "row_number": 7, "quantity_per_set": 2,
        "fields": {"参考位号": "R1,R2", "Comment": "10k"},
    }
    with _client(tmp_path, monkeypatch, True) as client:
        seed(client)
        draft = {"project_name": "Native-compatible preset", "lines": [
            {"id": "skip", "sku": "C123", "quantity_per_set": 2, "component_id": "b",
             "excluded": True, "reference": "R1,R2", "source_rows": [native_source]},
            {"id": "auto", "sku": "C123", "quantity_per_set": 1, "reference": "R3"},
        ]}
        result = client.post("/admin-api/bom/presets", headers=HEADERS, json={
            "id": "web-preset-test", "name": "Preset test", "content": draft,
        })
        assert result.status_code == 200, result.text
        presets = client.get("/admin-api/bom-presets", headers=HEADERS).json()["presets"]
        skipped, auto = presets[0]["content"]["lines"]
        assert (skipped["excluded"], skipped["selection"], skipped["source_rows"]) == (True, "b", [native_source])
        assert (auto["excluded"], auto["selection"]) == (False, None)
        assert auto["source_rows"] == [{
            "sheet_name": "BOM", "row_number": 3, "quantity_per_set": 1,
            "fields": {"reference": "R3"},
        }]

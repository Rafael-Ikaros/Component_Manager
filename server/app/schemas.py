from __future__ import annotations

from datetime import datetime
import json
import re
from typing import Literal

from pydantic import (
    BaseModel,
    ConfigDict,
    Field,
    SecretStr,
    field_validator,
    model_validator,
)

from .costs import decimal_text
from .build_info import BUILD_REVISION, BUILD_VERSION


class HealthResponse(BaseModel):
    status: str
    server_time: datetime
    cost_protocol: int = 1
    order_source_protocol: Literal[1] = 1
    inventory_protocol: int = 1
    bom_preset_protocol: int = 1
    photo_protocol: int = 1
    typed_inventory_protocol: int = 1
    filament_rfid_protocol: int = 1
    version: str = BUILD_VERSION
    revision: str = BUILD_REVISION


class SyncTokenStatus(BaseModel):
    status: str
    server_time: datetime
    cost_protocol: int = 1
    order_source_protocol: Literal[1] = 1
    inventory_protocol: int = 1
    bom_preset_protocol: int = 1
    photo_protocol: int = 1
    typed_inventory_protocol: int = 1
    filament_rfid_protocol: int = 1


class StorageLocationPayload(BaseModel):
    id: str = Field(min_length=1, max_length=120)
    name: str = Field(min_length=1, max_length=200)
    updated_at: datetime
    deleted: bool = False


class AllocationPayload(BaseModel):
    location_id: str = Field(min_length=1, max_length=120)
    quantity: int = Field(ge=0, le=2147483647, strict=True)


class ComponentPayload(BaseModel):
    id: str = Field(min_length=1)
    sku: str = Field(min_length=1, max_length=120)
    # SQLite stores TEXT without a 200-character boundary. Imported legacy rows
    # can contain a full English description here, so sync accepts them without
    # truncating or rewriting business data.
    name: str = Field(min_length=1, max_length=4000)
    category: str = Field(min_length=1, max_length=120)
    package_name: str = Field(min_length=1, max_length=120)
    # Empty location represents a deliberately unassigned component. Do not
    # synthesize a default warehouse location during sync serialization.
    location: str = Field(max_length=120)
    description: str | None = None
    quantity: int = Field(ge=0, le=2147483647, strict=True)
    min_stock: int = Field(default=0, ge=0, le=2147483647, strict=True)
    updated_at: datetime
    deleted: bool = False
    allocations: list[AllocationPayload] | None = None
    base_updated_at: datetime | None = None
    inventory_unit_cost: str | None = None

    @field_validator("inventory_unit_cost", mode="before")
    @classmethod
    def validate_cost(cls, value):
        return decimal_text(value, 16)

    @model_validator(mode="after")
    def validate_allocations(self) -> ComponentPayload:
        if self.quantity == 0 and self.inventory_unit_cost is not None:
            raise ValueError("Empty inventory must have unknown unit cost.")
        if self.allocations is not None:
            ids = [item.location_id for item in self.allocations]
            if not ids or len(ids) != len(set(ids)):
                raise ValueError("Allocations require unique non-empty locations.")
            if sum(item.quantity for item in self.allocations) != self.quantity:
                raise ValueError("Allocation quantities must equal component quantity.")
            if self.quantity > 2147483647:
                raise ValueError("Inventory exceeds the supported quantity range.")
        return self


class StockMovementPayload(BaseModel):
    id: str = Field(min_length=1)
    component_id: str = Field(min_length=1)
    movement_type: Literal["inbound", "outbound", "adjustment", "transfer"]
    quantity: int = Field(ge=-2147483647, le=2147483647, strict=True)
    reason: str = Field(min_length=1, max_length=160)
    note: str | None = None
    happened_at: datetime
    updated_at: datetime
    deleted: bool = False
    location_id: str | None = None
    destination_location_id: str | None = None

    purchase_amount: str | None = None
    cost_amount: str | None = None
    source_ref: str | None = Field(default=None, pattern=r"^lcsc-order:v1:[0-9a-f]{64}$", max_length=78)

    @field_validator("purchase_amount", mode="before")
    @classmethod
    def validate_purchase(cls, value):
        return decimal_text(value, 8)

    @field_validator("cost_amount", mode="before")
    @classmethod
    def validate_cost_amount(cls, value):
        return decimal_text(value, 16, signed=True)

    @model_validator(mode="after")
    def validate_transfer(self) -> StockMovementPayload:
        if self.purchase_amount is not None and self.movement_type != "inbound":
            raise ValueError("Only purchase inbound movements accept purchase_amount.")
        if self.movement_type == "transfer" and (
            self.quantity <= 0 or not self.location_id
            or not self.destination_location_id
            or self.location_id == self.destination_location_id
        ):
            raise ValueError("Transfer requires positive quantity and distinct locations.")
        return self


class InventoryGroupPayload(BaseModel):
    id: str = Field(min_length=1, max_length=120)
    inventory_type: Literal["component", "misc"]
    parent_id: str | None = Field(default=None, max_length=120)
    name: str = Field(min_length=1, max_length=200)
    source: Literal["custom", "builtin"] = "custom"
    source_key: str | None = Field(default=None, max_length=240)
    sort_order: int = Field(default=0, ge=-100000, le=100000)
    updated_at: datetime
    deleted: bool = False

    @model_validator(mode="before")
    @classmethod
    def normalize_legacy_group_origin(cls, values):
        # Older phones may sync categories that originated in the removed
        # external directory. Keep their local node and parent link, but strip
        # the external source marker and identifier.
        if isinstance(values, dict) and values.get("source") == "lcsc-baseline":
            values = dict(values)
            values["source"] = "custom"
            source_key = values.get("source_key")
            if isinstance(source_key, str) and source_key.startswith("lcsc:"):
                values["source_key"] = None
        return values


class InventoryGroupRulePayload(BaseModel):
    id: str = Field(min_length=1, max_length=120)
    group_id: str
    priority: int = Field(default=100, ge=0, le=100000)
    matcher_json: str
    enabled: bool = True
    updated_at: datetime
    deleted: bool = False


class ComponentGroupAssignmentPayload(BaseModel):
    component_id: str
    group_id: str
    classification_method: Literal["manual", "automatic", "rule"] = "manual"
    confidence: int | None = Field(default=None, ge=0, le=100)
    updated_at: datetime
    deleted: bool = False


class FilamentPayload(BaseModel):
    id: str = Field(min_length=1, max_length=120)
    material: str = Field(min_length=1, max_length=80)
    brand: str = Field(min_length=1, max_length=120)
    color_name: str = Field(min_length=1, max_length=120)
    color_hex: str | None = None
    color_stops_json: str | None = None
    rfid_tag_uids_json: str | None = None
    min_stock_g: str = "0"
    diameter_mm: str = "1.75"
    initial_weight_g: str
    remaining_weight_g: str
    spool_weight_g: str | None = None
    sku: str | None = None
    note: str | None = None
    group_id: str | None = None
    updated_at: datetime
    deleted: bool = False

    @field_validator("rfid_tag_uids_json")
    @classmethod
    def validate_rfid_tags(cls, value):
        from .filament_rfid import normalize_tags
        return normalize_tags(value)

    @field_validator("color_stops_json")
    @classmethod
    def validate_color_stops(cls, value: str | None):
        if value is None or not value.strip():
            return None
        try:
            stops = json.loads(value)
        except (TypeError, json.JSONDecodeError) as error:
            raise ValueError("Invalid filament color stops.") from error
        if not isinstance(stops, list) or not 2 <= len(stops) <= 16 or any(
            not isinstance(stop, str) or re.fullmatch(r"#[0-9a-fA-F]{6}", stop) is None for stop in stops
        ):
            raise ValueError("Filament gradients require 2 to 16 HEX color stops.")
        return json.dumps([stop.upper() for stop in stops], separators=(",", ":"))

    @model_validator(mode="after")
    def validate_weights(self):
        from decimal import Decimal, InvalidOperation
        try:
            initial, remaining = Decimal(self.initial_weight_g), Decimal(self.remaining_weight_g)
            diameter = Decimal(self.diameter_mm)
            minimum = Decimal(self.min_stock_g)
        except (InvalidOperation, ValueError) as error:
            raise ValueError("Invalid filament numeric value.") from error
        if not initial.is_finite() or not remaining.is_finite() or not diameter.is_finite() or not minimum.is_finite() or initial <= 0 or remaining < 0 or remaining > initial or diameter <= 0 or minimum < 0:
            raise ValueError("Invalid filament weights, minimum stock or diameter.")
        return self


class MiscInventoryPayload(BaseModel):
    id: str = Field(min_length=1, max_length=120)
    sku: str | None = None
    name: str = Field(min_length=1, max_length=300)
    description: str | None = None
    image_url: str | None = None
    group_id: str | None = None
    unit: str = "件"
    quantity: int = Field(ge=0, le=2147483647, strict=True)
    min_stock: int = Field(default=0, ge=0, le=2147483647, strict=True)
    updated_at: datetime
    deleted: bool = False


class TypedInventoryMovementPayload(BaseModel):
    id: str = Field(min_length=1, max_length=120)
    inventory_type: Literal["filament", "misc"]
    item_id: str
    movement_type: Literal["inbound", "outbound", "adjustment"]
    quantity: str
    unit: str
    reason: str
    note: str | None = None
    source_group_id: str | None = None
    destination_group_id: str | None = None
    happened_at: datetime
    updated_at: datetime
    deleted: bool = False


class PushRequest(BaseModel):
    device_id: str = Field(min_length=1)
    components: list[ComponentPayload] = Field(default_factory=list)
    stock_movements: list[StockMovementPayload] = Field(default_factory=list)
    cost_protocol: Literal[0, 1] = 0
    inventory_protocol: Literal[0, 1] = 0
    order_source_protocol: Literal[0, 1] = 0
    storage_locations: list[StorageLocationPayload] = Field(default_factory=list)
    typed_inventory_protocol: Literal[0, 1] = 0
    inventory_groups: list[InventoryGroupPayload] = Field(default_factory=list)
    inventory_group_rules: list[InventoryGroupRulePayload] = Field(default_factory=list)
    component_group_assignments: list[ComponentGroupAssignmentPayload] = Field(default_factory=list)
    filament_inventory: list[FilamentPayload] = Field(default_factory=list)
    misc_inventory: list[MiscInventoryPayload] = Field(default_factory=list)
    typed_inventory_movements: list[TypedInventoryMovementPayload] = Field(default_factory=list)


class PushResponse(BaseModel):
    order_source_protocol: Literal[1] = 1
    accepted_components: int
    accepted_stock_movements: int
    accepted_typed_inventory: int = 0
    server_time: datetime


class PullResponse(BaseModel):
    server_time: datetime
    sync_cursor: int = Field(ge=0)
    components: list[ComponentPayload] = Field(default_factory=list)
    stock_movements: list[StockMovementPayload] = Field(default_factory=list)
    cost_protocol: int = 1
    order_source_protocol: Literal[1] = 1
    inventory_protocol: int = 1
    storage_locations: list[StorageLocationPayload] = Field(default_factory=list)
    typed_inventory_protocol: int = 1
    inventory_groups: list[InventoryGroupPayload] = Field(default_factory=list)
    inventory_group_rules: list[InventoryGroupRulePayload] = Field(default_factory=list)
    component_group_assignments: list[ComponentGroupAssignmentPayload] = Field(default_factory=list)
    filament_inventory: list[FilamentPayload] = Field(default_factory=list)
    misc_inventory: list[MiscInventoryPayload] = Field(default_factory=list)
    typed_inventory_movements: list[TypedInventoryMovementPayload] = Field(default_factory=list)


class AdminMetricSnapshot(BaseModel):
    component_count: int
    total_units: int
    low_stock_count: int
    movement_count: int


class AdminComponentRecord(BaseModel):
    id: str
    sku: str
    name: str
    category: str
    location: str
    quantity: int
    min_stock: int
    updated_at: datetime
    status: str


class AdminLowStockRecord(BaseModel):
    id: str
    sku: str
    name: str
    location: str
    quantity: int
    min_stock: int
    updated_at: datetime


class AdminMovementRecord(BaseModel):
    id: str
    sku: str
    component_name: str
    movement_type: Literal["inbound", "outbound", "adjustment", "transfer"]
    quantity: int
    reason: str
    note: str | None = None
    happened_at: datetime
    updated_at: datetime


class AdminKeyValueItem(BaseModel):
    label: str
    value: str


class AdminDashboardResponse(BaseModel):
    metrics: AdminMetricSnapshot
    recent_components: list[AdminComponentRecord] = Field(default_factory=list)
    sync_notes: list[str] = Field(default_factory=list)


class AdminInventoryResponse(BaseModel):
    metrics: AdminMetricSnapshot
    low_stock_components: list[AdminLowStockRecord] = Field(default_factory=list)
    recent_components: list[AdminComponentRecord] = Field(default_factory=list)
    inventory_rules: list[AdminKeyValueItem] = Field(default_factory=list)


class AdminComponentListItem(BaseModel):
    photo_key: str | None = None
    photo_available: bool = False
    id: str
    sku: str
    name: str
    category: str
    package_name: str
    location: str
    quantity: int
    min_stock: int
    updated_at: datetime
    low_stock: bool


class AdminComponentListResponse(BaseModel):
    items: list[AdminComponentListItem] = Field(default_factory=list)
    page: int
    page_size: int
    total: int
    page_count: int


class AdminComponentAllocation(BaseModel):
    location_id: str
    quantity: int


class AdminComponentDetail(AdminComponentListItem):
    inventory_unit_cost: str | None = None
    description: str | None = None
    allocations: list[AdminComponentAllocation] = Field(default_factory=list)
    inventory_managed: bool = False


class AdminStorageLocation(BaseModel):
    id: str
    name: str
    updated_at: datetime
    kind: Literal["physical", "package", "needs_review"] = "physical"


class AdminStorageLocationCreate(BaseModel):
    model_config = ConfigDict(extra="forbid")

    request_id: str = Field(min_length=8, max_length=120)
    id: str = Field(min_length=1, max_length=120)
    name: str = Field(min_length=1, max_length=200)

    @field_validator("request_id", "name")
    @classmethod
    def normalize_required_text(cls, value: str) -> str:
        normalized = value.strip()
        if not normalized:
            raise ValueError("Value must not be blank.")
        return normalized

    @field_validator("id")
    @classmethod
    def validate_location_code(cls, value: str) -> str:
        if not value.strip() or value != value.strip():
            raise ValueError("Location code must not be blank or padded.")
        return value


class AdminComponentCreate(BaseModel):
    model_config = ConfigDict(extra="forbid")

    request_id: str = Field(min_length=8, max_length=120)
    sku: str = Field(min_length=1, max_length=120)
    name: str = Field(default="", max_length=4000)
    category: str = Field(min_length=1, max_length=120)
    package_name: str = Field(min_length=1, max_length=120)
    description: str | None = None
    min_stock: int = Field(default=0, ge=0, le=2147483647, strict=True)
    location_id: str = Field(min_length=1, max_length=120)
    package_group_id: str | None = Field(default=None, min_length=1, max_length=120)

    @field_validator("name")
    @classmethod
    def normalize_optional_name(cls, value: str) -> str:
        return value.strip()

    @field_validator("request_id", "sku", "category", "package_name")
    @classmethod
    def normalize_required_text(cls, value: str) -> str:
        normalized = value.strip()
        if not normalized:
            raise ValueError("Value must not be blank.")
        return normalized

    @field_validator("location_id")
    @classmethod
    def validate_location_code(cls, value: str) -> str:
        if not value.strip() or value != value.strip():
            raise ValueError("Location code must not be blank or padded.")
        return value


class AdminComponentUpdate(BaseModel):
    model_config = ConfigDict(extra="forbid")

    request_id: str = Field(min_length=8, max_length=120)
    expected_updated_at: datetime
    sku: str = Field(min_length=1, max_length=120)
    name: str = Field(min_length=1, max_length=4000)
    category: str = Field(min_length=1, max_length=120)
    package_name: str = Field(min_length=1, max_length=120)
    description: str | None = None
    min_stock: int = Field(default=0, ge=0, le=2147483647, strict=True)

    @field_validator("request_id", "sku", "name", "category", "package_name")
    @classmethod
    def normalize_required_text(cls, value: str) -> str:
        normalized = value.strip()
        if not normalized:
            raise ValueError("Value must not be blank.")
        return normalized


class AdminComponentDelete(BaseModel):
    model_config = ConfigDict(extra="forbid")

    request_id: str = Field(min_length=8, max_length=120)
    expected_updated_at: datetime

    @field_validator("request_id")
    @classmethod
    def normalize_request_id(cls, value: str) -> str:
        normalized = value.strip()
        if not normalized:
            raise ValueError("Value must not be blank.")
        return normalized


class AdminComponentDeleteResult(BaseModel):
    id: str
    updated_at: datetime
    deleted: bool


class AdminComponentDeleteSelection(BaseModel):
    model_config = ConfigDict(extra="forbid")

    id: str = Field(min_length=1, max_length=120)
    expected_updated_at: datetime


class AdminComponentBulkDelete(BaseModel):
    model_config = ConfigDict(extra="forbid")

    request_id: str = Field(min_length=8, max_length=120)
    items: list[AdminComponentDeleteSelection] = Field(min_length=1, max_length=100)

    @field_validator("request_id")
    @classmethod
    def normalize_request_id(cls, value: str) -> str:
        normalized = value.strip()
        if not normalized:
            raise ValueError("Value must not be blank.")
        return normalized

    @field_validator("items")
    @classmethod
    def require_unique_components(
        cls, items: list[AdminComponentDeleteSelection]
    ) -> list[AdminComponentDeleteSelection]:
        if len({item.id for item in items}) != len(items):
            raise ValueError("Select each component only once.")
        return items


class AdminComponentBulkDeleteResult(BaseModel):
    items: list[AdminComponentDeleteResult]


class AdminStockMovementCreate(BaseModel):
    @model_validator(mode="after")
    def validate_purchase_direction(self):
        if self.purchase_amount is not None and self.movement_type != "inbound":
            raise ValueError("Only inbound movements accept purchase_amount.")
        return self

    purchase_amount: str | None = None

    @field_validator("purchase_amount", mode="before")
    @classmethod
    def validate_purchase(cls, value):
        return decimal_text(value, 8)

    model_config = ConfigDict(extra="forbid")

    request_id: str = Field(min_length=8, max_length=120)
    expected_updated_at: datetime
    movement_type: Literal["inbound", "outbound"]
    quantity: int = Field(gt=0, le=2147483647, strict=True)
    reason: str = Field(min_length=1, max_length=160)
    note: str | None = None
    location_id: str | None = Field(default=None, min_length=1, max_length=120)
    use_package_location: Literal[True] | None = None

    @field_validator("request_id", "reason")
    @classmethod
    def normalize_required_text(cls, value: str) -> str:
        normalized = value.strip()
        if not normalized:
            raise ValueError("Value must not be blank.")
        return normalized

    @field_validator("location_id")
    @classmethod
    def validate_location_code(cls, value: str | None) -> str | None:
        if value is not None and (not value.strip() or value != value.strip()):
            raise ValueError("Location code must not be blank or padded.")
        return value


class AdminInventoryCostUpdate(BaseModel):
    model_config = ConfigDict(extra="forbid")
    request_id: str = Field(min_length=8, max_length=120)
    expected_updated_at: datetime
    inventory_amount: str

    @field_validator("inventory_amount", mode="before")
    @classmethod
    def validate_inventory_amount(cls, value):
        if value is None:
            raise ValueError("Inventory amount is required.")
        return decimal_text(value, 8)


class AdminSyncResponse(BaseModel):
    metrics: AdminMetricSnapshot
    recent_movements: list[AdminMovementRecord] = Field(default_factory=list)
    sync_assumptions: list[AdminKeyValueItem] = Field(default_factory=list)
    attention_items: list[str] = Field(default_factory=list)


class AdminSettingsResponse(BaseModel):
    web_inventory_enabled: bool = False
    runtime_configuration: list[AdminKeyValueItem] = Field(default_factory=list)
    access_posture: list[AdminKeyValueItem] = Field(default_factory=list)
    next_backend_additions: list[str] = Field(default_factory=list)


class MqttConfigurationUpdate(BaseModel):
    enabled: bool = False
    host: str = Field(default="", max_length=255)
    port: int = Field(default=1883, ge=1, le=65535)
    tls: bool = False
    username: str = Field(default="", max_length=255)
    password: SecretStr | None = Field(default=None, max_length=1024)
    clear_password: bool = False
    topic_prefix: str = Field(default="component-vault", max_length=255)
    client_id: str = Field(default="component-vault-server", max_length=255)


class MqttConfigurationResponse(BaseModel):
    enabled: bool
    host: str
    port: int
    tls: bool
    username: str
    topic_prefix: str
    client_id: str
    password_configured: bool
    source: Literal["environment", "saved"]
    restart_required: bool
    message: str


class LcscLookupResponse(BaseModel):
    found: bool
    source: str = "lcsc_public_web"
    sku: str | None = None
    name: str | None = None
    mpn: str | None = None
    package_name: str | None = None
    category: str | None = None
    category_path: str | None = None
    brand: str | None = None
    description: str | None = None
    parameters: dict[str, str] = Field(default_factory=dict)
    official_url: str | None = None
    matched_by: Literal["sku", "mpn", "name"] | None = None
    confidence: Literal["exact", "fallback", "none"] = "none"
    cache_hit: bool = False


class PartLookupResponse(BaseModel):
    found: bool
    source: str = "local_rules"
    sku: str | None = None
    name: str | None = None
    mpn: str | None = None
    package_name: str | None = None
    category: str | None = None
    category_path: str | None = None
    brand: str | None = None
    description: str | None = None
    parameters: dict[str, str] = Field(default_factory=dict)
    vendor: str | None = None
    model_family: str | None = None
    official_url: str | None = None
    matched_by: str | None = None
    confidence: str = "none"
    cache_hit: bool = False
    rule_version: str | None = None


class RecognitionRulesMetaResponse(BaseModel):
    version: str
    updated_at: str | None = None
    source: str
    active_path: str
    override_path: str
    remote_url: str | None = None
    web_fallback_enabled: bool = False
    refreshed: bool = False

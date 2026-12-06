# Integration Guide

## 库存成本协议（cost_protocol=1）

`/health`、`/auth/ping` 和 `/sync/pull` 声明 `cost_protocol:1`。
新客户端必须确认该能力后才上传；缺少能力时保留本地队列并要求升级服务端。
`POST /sync/push` 增加 `cost_protocol:1`，与既有 `inventory_protocol:1` 同时使用。

- components 每项显式提供 `inventory_unit_cost`，值为非负十进制字符串或 null。
  null 表示成本未知；quantity=0 时必须为 null。币种固定 CNY。
- stock_movements 增加 `purchase_amount` 和 `cost_amount`，均为十进制字符串或 null。
  前者记录实际采购金额；后者记录本次库存结转或估值金额。显式 `"0"` 与 null 含义不同。
- 平均价最多16位小数，采购金额输入最多8位小数，均使用 HALF_EVEN 处理计算除法。
  金额不得通过 JSON 浮点数、SQLite REAL 或界面分位舍入值往返。

组件快照包含操作后的完整成本，服务端不根据任意到达顺序的历史流水二次加权。
库存版本检查、短事务和相同内容重试沿用原协议；并发冲突保留待处理操作，不自动合并采购金额。
没有声明成本能力的旧请求不会清除已有成本字段；若其修改已有成本元件的数量，返回明确的升级冲突。
只更新名称、分类等资料且数量不变时继续保留成本。业务规则见[购买价格与材料成本](inventory-cost.md)。

`POST /admin-api/components/{id}/cost` 在 Web 库存写入启用后补录当前库存成本，
沿用当前账户认证与 Cookie/CSRF。请求为 `{request_id, expected_updated_at, inventory_amount}`，
其中 inventory_amount 是非负 CNY 当前库存总额字符串，最多8位小数；只接受非零当前库存。
按当前数量计算均价并写零数量 adjustment 流水。原成本未知时 cost_amount 是初始估值总额，
原成本已知时是估值差额（可负），reason/note 标识其含义，不将它标为采购支出。
同请求号重试幂等，版本过期返回冲突，数量及库位不变。

Web 入库 `POST /admin-api/components/{id}/movements` 可提供 `purchase_amount` 商品总额字符串；
留空为未知，明确 `"0"` 为赠品，出库不能携带采购金额。

## 立创订单来源协议（order_source_protocol=1）

`/health`、`/auth/ping`、`/sync/push` 响应和 `/sync/pull` 声明 `order_source_protocol:1`。
新客户端发现旧服务器不支持时，不上传包含已知订单来源的批次，并保留本地库存和队列；无来源批次仍可按现有库存及成本协议同步。

启用该协议的客户端在 push 根对象送 `order_source_protocol:1`，仅对已识别的订单入库流水送 `source_ref`：
`lcsc-order:v1:` 加小写十六进制 SHA-256，输入为 UTF-8 的「订单号 + U+001F + 原始 C 料号（大写）」。
未知来源**省略**字段；旧客户端重试省略时保留已存字段，显式清除或改键会被拒绝。

服务端按账户保持来源键唯一，软删除不释放键。原样重试保留同一流水；同源异流水返回 HTTP 409，
`detail` 含 `code: duplicate_order_source`、`message`、`source_ref` 和 `movement_id`（已有或同包先出现的流水）。
拒绝整包，不接受已包含重复增量的库存快照。客户端应保留本地待同步记录并拉取复核，不能把 409 当作成功回执。
启用该协议时，完全等价的组件快照不能顺带新增非零库存流水。新版本净零操作、零数量估值仍按原规则处理；补传更早的无来源历史时，必须明确以已确认的同一组件版本为基线（`base_updated_at == updated_at`）。

## 网页更新作业（管理员）

按[部署说明](server-web-update.md)将独立 updater 加入原 Compose 项目，指定原项目目录并挂载同一数据卷。Compose 项目名用于定位原服务。启用后由管理员选择渠道并明确创建作业。未部署 updater 时，由部署者更新配套 API/Web 镜像。

`GET /admin-api/server-update/status` 返回 enabled/current_version/current_channel/active_job/latest_job。
未配置 UPDATER_URL 时 enabled=false，不创建内部令牌或执行更新。
`POST /admin-api/server-update/jobs` 接受 `{ "channel": "dev", "request_id": "unique-job-id" }`，
返回202作业；`GET /admin-api/server-update/jobs/{id}` 查询，`POST .../{id}/retry` 重试失败作业。
全部要求管理员及现有 Cookie/CSRF 或账户密钥认证；普通账户403。作业含 id/channel/status/stage/message/
created_at/updated_at/target_version，可按id或最新状态恢复。网络未知时重试原request_id，别重复创建。
状态为queued/running/succeeded/failed，TARGET_WEB_UPDATE_UNSUPPORTED 表示目标不保留网页更新能力，
已在修改配置及容器前取消。详情见[部署说明](server-web-update.md)，不改变库存同步格式。

## 管理台批量删除与版本渠道

`POST /admin-api/components/bulk-delete` 沿用账户密钥或 Web 会话/CSRF 认证及 Web 写入开关。
请求 `{ "request_id": "unique-batch-id", "items": [{ "id": "component-id", "expected_updated_at": "2026-11-02T00:00:00Z" }] }`，每批 1–100 项且 ID 唯一；响应 `{ "items": [{ "id": "component-id", "updated_at": "...", "deleted": true }] }`。
401 未登录、403 写入未启用、404 缺少目标、409 版本/请求号冲突、422 参数错误。整批事务回滚；未知网络结果时使用相同 request_id 和内容重试。删除墓碑通过原 `/sync/pull` 返回，名称、数量、分配和历史流水不被物理删除。

`POST /admin-api/about/check-update?channel=stable|dev` 默认 stable，返回原版本字段及 `channel / image_tag / web_image_tag`；dev 包含有效开发版与更新的正式版，排除草稿，数值比较 dev.10 与 dev.9。`automatic_update` 仍为 false；接口不变更 Docker 或业务数据。开发渠道返回的 `web_image_tag: web-dev` 是旧 Web 容器的兼容标签；dev.30 起新部署按[部署教程](docker-quickstart.md)使用统一镜像，Web 以 `web` 角色启动。

## Base URL

The self-hosted server exposes HTTP endpoints under the configured base URL.
Examples in this document assume `http://localhost:8787`. Run authenticated PowerShell examples with `$apiKey` set to a key from `/setup` or your administrator. The sample sync requests use the administrator account.

## Authentication

- `GET /health` does not require authentication. It returns `status`, `server_time`,
  `inventory_protocol`, plus build `version` and `revision` in new images. These
  two diagnostic fields are additive; older servers omit them. Protocol and
  `/auth/me` identity checks remain authoritative, not a version-string comparison.
- Native clients send `Authorization: Bearer <account key>`. Sync and admin endpoints also accept `X-API-Token` or an authenticated Web session, with CSRF validation on cookie-authenticated writes. Sync requests for ordinary accounts must also send the matching `X-Component-Vault-Account-Id`.
- The setup token authenticates the administrator. Ordinary account keys resolve
  independent inventory databases and cannot access setup, logs, accounts or
  global MQTT configuration. Disabled accounts and replaced keys return 401.
- The separated `admin-web/` console exchanges its key through `POST /auth/session`
  before calling role-appropriate `/admin-api/*` routes. Native connection tests
  check both `/auth/ping` inventory capability and `/auth/me` identity without
  persisting an account binding; the binding is verified during sync.
- Native JLC import enrichment queries public catalogs directly without a
  server token. The separate server-side `GET /admin-api/part-lookup` and
  `GET /admin-api/lcsc/lookup` helpers remain authenticated.

## Deployment configuration

The `GET /` route redirects to the built-in `GET /setup` page. It is served on
the API's own origin, so initial setup does not depend on the React admin app.
`GET /setup/status` returns only `{ "configured": true | false }` anonymously.
`GET /setup/config` and `GET /setup/logs` accept the current administrator key or an administrator Web session.

`POST /setup/config` accepts `api_token`, `admin_web_origins` (an array of HTTP(S)
origins), `admin_web_url`, and `web_inventory_enabled`. The first write on an
unconfigured server requires a new key of at least 16 visible ASCII characters.
Once configured, further writes require the current administrator key or an
administrator Web session with CSRF protection. A concurrent stale first write
receives 409. Later updates can leave `api_token` empty to retain the key and
omit `admin_web_url` to retain the address. Include the intended allowed origins
and Web write switch on each save. Non-empty environment overrides lock
the corresponding field; attempts to change it receive 409. Responses never
return the token. Configuration and authentication changes take effect after a
successful atomic save; the browser supplies the new token on later requests.

The configuration response includes the effective origins, Web console URL, Web write switch,
`environment_overrides`, `config_path`, and `log_path`. The logs response contains
up to 200 recent application event lines. It does not include request bodies,
queries or credentials. File locations and recovery steps are in the
[Docker quickstart](docker-quickstart.md).

## Endpoints

### `GET /health`

Use this for smoke checks and container health probes.

```powershell
curl.exe http://localhost:8787/health
```

Response body:

```json
{
  "status": "ok",
  "server_time": "2026-11-26T06:00:00Z",
  "cost_protocol": 1,
  "order_source_protocol": 1,
  "inventory_protocol": 1,
  "bom_preset_protocol": 1,
  "photo_protocol": 1,
  "version": "v0.7.9-dev.31",
  "revision": "11c6a99c3d0c80703e96f68c7c5ecb7a5bddc18b"
}
```

In packaged API images from dev.31 onward, `version` and `revision` come from build metadata stored in the image. The Web console displays `v0.7.9-dev.31` as `dw31`. Clients continue to receive the release version.

### `POST /auth/ping`

Validates that the configured token is accepted.

```powershell
$apiKey = Read-Host "Account key"
curl.exe -X POST http://localhost:8787/auth/ping `
  -H "Authorization: Bearer $apiKey"
```

### `POST /sync/push`

Uploads the latest client-side state for synchronized entities.

Account-aware clients first call `GET /auth/me`, whose response contains
`server_id`, `account_id`, `name` and `role` (`admin` or `user`). Validate the
server/account against the local workspace before any push or pull. Send
`X-Component-Vault-Account-Id: <account_id>` on both sync routes. This header is
required for ordinary accounts (409 if missing, 403 if mismatched); legacy
administrator clients may omit it. The server always derives the database from
the key, never from this header. Cursors are scoped to a single account database.

Administrator-only account routes:

- `GET /admin-api/accounts`: array of `{account_id, name, active, role}` for ordinary accounts.
- `POST /admin-api/accounts` with `{name}`: creates an account, returns its metadata and `api_token` once.
- `PATCH /admin-api/accounts/{id}` with `{name}` and/or `{active}`: updates metadata or access, preserving inventory.
- `POST /admin-api/accounts/{id}/rotate-key`: returns `{account_id, api_token}`; the old key immediately stops authenticating.

The implicit administrator is configured through `/setup`, not these account routes.

```powershell
$body = @'
{
  "device_id": "desktop-1",
  "components": [
    {
      "id": "cmp-1",
      "sku": "ATMEGA328P-AU",
      "name": "MCU",
      "category": "Microcontroller",
      "package_name": "TQFP-32",
      "location": "Drawer A1",
      "description": "Main controller",
      "quantity": 24,
      "min_stock": 5,
      "updated_at": "2026-05-07T06:00:00Z",
      "deleted": false
    }
  ],
  "stock_movements": [
    {
      "id": "mov-1",
      "component_id": "cmp-1",
      "movement_type": "inbound",
      "quantity": 24,
      "reason": "Initial stock",
      "note": "",
      "happened_at": "2026-05-07T06:00:00Z",
      "updated_at": "2026-05-07T06:00:00Z",
      "deleted": false
    }
  ]
}
'@

Invoke-RestMethod -Method Post -Uri "http://localhost:8787/sync/push" `
  -Headers @{ Authorization = "Bearer $apiKey" } `
  -ContentType "application/json" -Body $body
```

Success response:

```json
{
  "accepted_components": 1,
  "accepted_stock_movements": 1,
  "server_time": "2026-05-07T06:00:01Z"
}
```

A push is atomic across components and stock movements. Duplicate active SKU or
missing component references return HTTP 409 and roll back the entire batch.
Legacy LWW compares UTC instants rather than timestamp text. Equal-timestamp arrivals
retain the existing last-arrival policy; retrying an identical payload does not
create duplicate entities, although the sync revision may advance.

### Multi-location inventory protocol 1

`GET /health` and authenticated `POST /auth/ping` advertise `inventory_protocol: 1`.
New native clients check this before uploading. They send the following additional fields:

```json
{
  "device_id": "desktop-1",
  "inventory_protocol": 1,
  "storage_locations": [
    {"id": "A1", "name": "Drawer A1", "updated_at": "2026-09-15T00:00:00Z", "deleted": false}
  ],
  "components": [],
  "stock_movements": []
}
```

Each component includes `allocations: [{"location_id":"A1","quantity":24}]`
and `base_updated_at` (nullable for a new record). Existing component fields are
still required. Allocations are a complete snapshot, including at least one row
for a zero-stock component, and must sum to its quantity. Codes are stable location
IDs; names are editable. All amounts are bounded integers, never supplier stock.

Existing managed records require the incoming base to equal the server's current
`updated_at` as a UTC instant. Exact identical retries are accepted. Conflicts
return HTTP 409 and roll back locations, components, movements, revisions and MQTT
outbox together. Legacy clients cannot overwrite managed records. This is an
optimistic concurrency check, not automatic reconciliation of offline deltas.

Movements may contain `location_id` and `destination_location_id`. New type
`transfer` requires a positive quantity and two different locations. It leaves
the component total unchanged. New movements accompany their component snapshot
in the same push; existing protocol-1 history cannot be rewritten. An unstocked
location can be tombstoned; a location with positive active stock cannot.

Pull responses add `inventory_protocol: 1` and the complete `storage_locations`
list, including tombstones. Locations, allocation snapshots, component/movement
rows and `sync_cursor` come from one read transaction. Existing legacy components
return `allocations: null`; new clients migrate these to a single-bin snapshot.
Clients must retain edits made after the upload snapshot and advance their base
only to the version actually acknowledged, rather than silently adopting a later
unseen remote edit. A failed push must not clear local queues.

### `GET /sync/pull`

Use `cursor=0` for the first full snapshot, then send the previous response's
`sync_cursor`. The non-negative integer cursor is issued by the server; never
convert a timestamp into it. `cursor` takes precedence over legacy `since`.

The response includes `server_time`, `sync_cursor`, `components`, and
`stock_movements`. Both collections and `sync_cursor` are read from one database
snapshot. Changes accepted after that snapshot are returned by the next pull,
even if their client `updated_at` is old because the device was offline.

Omitting both parameters also returns a full snapshot. Legacy `since` is still
accepted and compares UTC instants, but its timestamp semantics cannot discover
all late offline writes. Updated native clients fall back to full pulls when an
older server omits `sync_cursor`. Apply all returned entities successfully before
persisting the new cursor; clear it when changing servers.

```powershell
curl.exe "http://localhost:8787/sync/pull?cursor=0" `
  -H "Authorization: Bearer $apiKey"
```

### `GET /admin-api/dashboard`

Returns the top-level read-only admin snapshot used by the separated web
console.

```powershell
curl.exe http://localhost:8787/admin-api/dashboard `
  -H "Authorization: Bearer $apiKey"
```

### `GET /admin-api/inventory`

Returns low-stock watchlist data plus the latest server-side component rows.

### `GET /admin-api/components` and `GET /admin-api/components/{id}`

Both endpoints require the existing bearer token and read inventory.
The overview endpoint above is unchanged.

The list accepts `q` (up to 200 characters, using [normalized inventory search](#库存参数检索)),
optional `low_stock=true|false`, `page`
(1..1,000,000, default 1), and `page_size` (1..100, default 25). It excludes deleted
components and sorts by `updated_at DESC, id ASC`. Pagination is offset-based;
concurrent inventory changes may shift later pages, so refresh to reconcile them.

The response contains `items`, `page`, `page_size`, `total` and `page_count`.
Each item exposes `id`, `sku`, `name`, `category`, `package_name`, `location`,
`quantity`, `min_stock`, `updated_at`, `low_stock`, `photo_key` and `photo_available`. An empty result has no items
and `page_count=0`. Out-of-range page numbers can return an empty page.

The detail endpoint returns the same component fields plus `description`,
`inventory_managed`, `inventory_unit_cost` (decimal string or null), and
`allocations` (`location_id`, `quantity`), or 404 for
missing/deleted components.
Empty allocations mean no independent allocation data was provided, not zero
component quantity. Invalid query values return 422; missing/invalid tokens 401.

```powershell
curl.exe "http://localhost:8787/admin-api/components?q=C70565&page=1&page_size=20" `
  -H "Authorization: Bearer <API_TOKEN>"
```

### `GET /admin-api/sync`

Returns recent stock movement activity and sync posture details for the admin
console.

### `GET /admin-api/settings`

Returns runtime configuration and operational endpoint details used by the
admin console. `web_inventory_enabled` tells the UI whether inventory write
controls may be shown. The default is `false`.

### Optional Web inventory writes

The following endpoints require the normal bearer token. Write endpoints also
require `WEB_INVENTORY_ENABLED=true`; when the flag is false they return HTTP 403:

- `GET /admin-api/storage-locations`: list active locations; this read remains available.
- `POST /admin-api/storage-locations`: create `{request_id,id,name}`.
- `POST /admin-api/components`: create a zero-stock component at an explicitly
  selected `location_id`.
- `PUT /admin-api/components/{id}`: edit metadata without accepting quantity or
  allocation fields.
- `POST /admin-api/components/{id}/movements`: record an `inbound` or `outbound`
  movement.

Create, edit, and movement requests use a caller-generated `request_id` of 8–120
characters. Edit and movement requests also require the component's current
`expected_updated_at`. A successful retry with the same operation, target, and
canonical payload returns the current entity state without repeating the write.
Reusing the ID with different content, a stale expected version, a duplicate SKU,
or insufficient stock returns HTTP 409. Missing targets return 404; malformed or
extra write fields return 422.

New Web components start at quantity zero and contain one zero-quantity allocation
for the chosen active location. The component's compatibility `location` field
stores the location code; use the location list to display its name. Managed
inventory inbound can add an allocation at any active location; outbound requires
an existing allocation with enough quantity. Legacy `inventory_managed=false`
rows retain their scalar quantity and original location text: omit `location_id`
to adjust them in place. The server never guesses a legacy allocation.

The receipt, component snapshot, allocation changes, movement, sync revision, and
MQTT outbox entry commit in one short SQLite transaction. Retries return current
state rather than promising a stored response snapshot.

### `GET /admin-api/part-lookup`

Looks up hybrid recognition metadata for JLC/LCSC imports and other supplier
payloads. The server first applies bundled or refreshed rule-pack matches using
`sku`, `mpn`, `name`, `brand`, `package_hint`, and `source_type`. When
`ENABLE_WEB_FALLBACK_RESOLVERS=true` and the request includes `sku`, `mpn`,
or `name`, the server may merge metadata from international LCSC public pages.
If the public request fails, the rule result still applies.

Canonical `name` should be treated as unresolved when blank. Clients should not
silently replace it with `mpn` or `sku`; those remain reference fields until
the user or the server confirms a real part name.

Query parameters:

- `sku`: LCSC/JLC part number such as `C30926`
- `mpn`: manufacturer part number such as `0603B104K500NT`
- `name`: optional product title or OCR text fragment
- `brand`: optional vendor or brand hint
- `package_hint`: optional package text such as `0603` or `SOT-23`
- `source_type`: optional source marker such as `JlcQr`, `JlcText`, or `SupplierOcr`

At least one of `sku`, `mpn`, `name`, `brand`, or `package_hint` is required.

```powershell
curl.exe "http://localhost:8787/admin-api/part-lookup?sku=C30926&mpn=0603B104K500NT&source_type=JlcQr" `
  -H "Authorization: Bearer $apiKey"
```

Typical success response from bundled rules only:

```json
{
  "found": true,
  "source": "local_rules",
  "sku": "C30926",
  "mpn": "0603B104K500NT",
  "package_name": "0603",
  "category": "Capacitor / MLCC",
  "vendor": "Generic",
  "model_family": "MLCC",
  "official_url": "https://www.lcsc.com/product-detail/C30926.html",
  "matched_by": "jlc_generic_mlcc",
  "confidence": "medium",
  "cache_hit": false,
  "rule_version": "2026.05.10.2"
}
```

If public-web fallback is enabled and both sources match, the `source` field
becomes `lcsc_public_web+local_rules`. The response can fill `name`, `brand`,
or `category_path` while keeping local package or family inference.

### `GET /admin-api/recognition-rules/meta`

Returns information about the active server-side recognition rule pack.

```powershell
curl.exe http://localhost:8787/admin-api/recognition-rules/meta `
  -H "Authorization: Bearer $apiKey"
```

Typical response:

```json
{
  "version": "2026.05.10.2",
  "updated_at": "2026-05-10T12:00:00Z",
  "source": "bundled",
  "active_path": ".../server/app/recognition_rules.json",
  "override_path": ".../data/recognition_rules_cache.json",
  "remote_url": null,
  "web_fallback_enabled": false,
  "refreshed": false
}
```

### `POST /admin-api/recognition-rules/refresh`

Refreshes the cached server-side rule pack from `IMPORT_RULES_REMOTE_URL` when
that environment variable is configured. If no remote URL is configured, the
endpoint returns the active metadata without changing the bundled rule pack.

```powershell
curl.exe -X POST http://localhost:8787/admin-api/recognition-rules/refresh `
  -H "Authorization: Bearer $apiKey"
```

### `GET /admin-api/lcsc/lookup`

Queries international LCSC public pages directly for JLC/LCSC parts. This
authenticated compatibility endpoint returns supplier metadata without
merging local rules. It needs no supplier credentials and is independent of
`ENABLE_WEB_FALLBACK_RESOLVERS`.

Query parameters:

- `sku`: LCSC/JLC part number such as `C30926`
- `mpn`: manufacturer part number such as `0603B104K500NT`
- `name`: optional fallback product name for search matching

At least one of `sku`, `mpn`, or `name` is required.

```powershell
curl.exe "http://localhost:8787/admin-api/lcsc/lookup?sku=C30926&mpn=0603B104K500NT" `
  -H "Authorization: Bearer $apiKey"
```

Typical success response:

```json
{
  "found": true,
  "source": "lcsc_public_web",
  "sku": "C30926",
  "name": "FH(Guangdong Fenghua Advanced Tech) 0603B104K500NT",
  "mpn": "0603B104K500NT",
  "package_name": "0603",
  "category": "Capacitor",
  "category_path": "Capacitors / Ceramic Capacitors",
  "brand": "FH(Guangdong Fenghua Advanced Tech)",
  "official_url": "https://www.lcsc.com/product-detail/C30926.html",
  "matched_by": "sku",
  "confidence": "exact",
  "cache_hit": false
}
```

Failure behavior:

- `422 Unprocessable Entity`: no query field was provided
- `502 Bad Gateway`: the upstream LCSC request failed
- `200 OK` with `found: false`: the public lookup returned no match

## Payload Rules

- Every synchronized entity must have `id`, `updated_at`, and `deleted`.
- `updated_at` should be an ISO 8601 UTC timestamp.
- `movement_type` must be `inbound`, `outbound`, or `adjustment`.
- `quantity` and `min_stock` must not be negative for components.
- Active components must have unique `sku`.

## Conflict Behavior

- The service keeps the newer row by comparing `updated_at`.
- Older pushed rows are ignored rather than merged field-by-field.
- Soft deletes replicate like any other entity update.

## Error Cases

- `401 Unauthorized`: bearer token missing or invalid.
- `409 Conflict`: active `sku` uniqueness violation during push.
- `422 Unprocessable Entity`: request body shape or field validation failed.
- `502 Bad Gateway`: upstream supplier lookup or rule-refresh fetch failed.

## Native direct public lookup

Android and Windows route catalog requests by UI language. Chinese queries the
domestic EasyEDA endpoint `https://pro.lceda.cn/api/eda/product/search`, matching
the exact returned C code. English uses international LCSC product pages for
exact-SKU lookup and international EasyEDA for keyword search. There is no
automatic cross-region fallback, Cookie requirement or server/OpenAPI dependency.
Neither the raw packaging QR payload nor the user's sync token is sent to the
catalog. The server-assisted recognizer remains a legacy integration endpoint,
not the normal native import path.

International page parsing accepts only matching `Product` JSON-LD, not unrelated
recommendations or page titles. Manual SKU changes invalidate a pending result
for a different SKU. User-edited fields are preserved, and packaging quantity
is independent of supplier stock. Disable direct lookups in import settings for
an offline-only workflow. Cached results expire after seven days; repeated
failed lookups in the current importer back off for thirty seconds.

Product image URLs use the existing component description field via
`商品图片：<trusted HTTPS URL>`; original category paths are also retained there.
BOM depletion and component-hub migration produce ordinary component and
stock-movement sync entities. Their batch/file idempotency markers are local
only, not new sync objects. See [BOM and migration](bom-and-migration.md) for
formats and the limits of cross-device concurrent stock operations.

## MQTT inventory state

An optional server publisher emits accepted component snapshots to
`<MQTT_TOPIC_PREFIX>/components/<percent-encoded id>/state` with retained QoS 1.
The JSON carries `event_id`, `id`, `sku`, `name`, `category`, `package_name`,
`location`, `quantity`, `min_stock`, `inventory_unit_cost` (decimal string or null), `updated_at`,
`deleted`, and `sync_revision`. Managed inventory also publishes `allocations`
containing `location_id` and `quantity`. Only the administrator's inventory is published.
No description, raw label data, or stock-delta command is included. Use quantity
as state; repeated delivery must not trigger another decrement. Deletions use
`deleted: true` retained tombstones. Offline client changes appear only after
successful sync. Existing sync request and response schemas remain unchanged.

`GET /admin-api/mqtt/status` requires administrator authentication and returns
`enabled`, `connected`, `pending`, `last_publish_at`, and `error`. Configuration,
delivery semantics, and a Home Assistant sensor example are in [MQTT](mqtt.md).

`GET /admin-api/mqtt/config` returns the editable settings plus
`password_configured`, `source`, `restart_required`, and `message`, never a
password. `POST` to the same administrator endpoint saves `enabled`, `host`,
`port`, `tls`, `username`, `topic_prefix`, `client_id`, optional `password`, and
`clear_password`. Empty/omitted password preserves the existing password;
`clear_password: true` clears it explicitly. Saved settings take effect on API
restart, override MQTT environment defaults, and do not modify inventory.

## Component-name compatibility and connection fallback

The `name` field on synchronized components accepts 1–4000 characters. This
preserves names imported as long product descriptions by previous versions;
other field constraints are unchanged. A client-only update cannot fix an old
server's 200-character limit: upgrade the server and then retry the queued sync.

Android and Windows can save an optional external/fallback URL for another route
to the same server/database. Each sync probes primary before inventory writes and
tries fallback only for DNS, connection, or timeout failure on `POST /auth/ping`.
An HTTP 401, 409 or 422 is a server response, not a signal to switch addresses.
Push and pull within a cycle always use the chosen endpoint; a failed write is not
replayed against the other address. The next cycle retries primary. No new sync
endpoint or protocol version is introduced.

The administrator key comes from the saved deployment configuration or a
non-empty `API_TOKEN` environment override. The browser exchanges the key for a
Web session Cookie. Setup and session responses omit the administrator key. For
key lookup and rotation, see the [deployment guide](docker-quickstart.md#4-api-token-在哪里).

## 库存参数检索

`GET /admin-api/components?q=...` 在 SKU、名称、分类、封装、库位和描述中匹配，
空格分词采用 AND，可跨字段；支持 NFKC 大小写、常见型号分隔符、μ/µ/u 和 Ω/ohm 归一。
保留数字之间的小数点，不做可能混淆规格的数字编辑距离推测。说明中的品牌与官方参数也可被检索。
现有分页、总数、低库存和软删除过滤行为保留，查询不修改库存记录。

## 元件参数与名称分离

`/admin-api/lcsc/lookup` 与 `/admin-api/part-lookup` 返回可选 `description` 和 `parameters`（键值对象，缺失为空对象）。参数只取上游明确值；无参数时不从型号解码。默认展示名称使用品牌和型号，长商品说明进入 `description`。

Android 和 Windows 将官方参数保存在既有元件 `description` 的参数行中，保持现有同步和备份格式；无需新增数据库字段。客户端基本信息与 Web 详情解析中英参数行，检索覆盖原值、单位及常见字段别名。已有名称不批量改写，旧记录未保存过的参数仍需要重新联网查询。

## 旧库存参数批量补全 API

所有路径位于 `/admin-api/components/spec-enrichment`，使用现有 Bearer 账户密钥或 Web 会话认证（Cookie 写请求需 CSRF），数据库从认证身份解析。写请求受 `WEB_INVENTORY_ENABLED` 控制，读请求可在只读模式下预览。

| 方法与子路径 | 行为 |
| --- | --- |
| `GET /candidates` | 返回当前账户候选总数与前 50 条 ID、SKU、名称 |
| `POST /jobs` | `{}` 处理全部候选；可传 `component_ids` 选择候选（最多 5000 个 ID）；返回 202 与任务快照 |
| `GET /jobs/active` | 返回当前账户活动任务或 `null`，用于启动超时或页面恢复 |
| `GET /jobs/{id}` | 返回状态、计数与最多 50 条结果摘要，失败项优先 |
| `POST /jobs/{id}/cancel` | 请求取消；当前查询结束后停止 |
| `POST /jobs/{id}/retry` | 新任务 ID，重试失败及取消后未处理项 |
| `POST /jobs/{id}/clear` | 清除已结束任务的内存记录，不删除业务数据 |

状态为 `queued/running/completed/cancelled`；计数含 `total/processed/updated/skipped/failed`。同账户同时只能有一项活动任务，重复启动返回 409；任务跨账户不可访问。联网在事务外执行，提交前检查元件版本；成功写入 description、updated_at 与 sync revision，增量 `/sync/pull` 可获取更新。服务重启后任务 ID 失效，需重新预览剩余候选。具体使用范围见[操作指南](parameter-enrichment.md)。

## Web session and sync observability

- `POST /auth/session` accepts `{ "api_key": "..." }` and returns `identity`, `csrf_token`, `expires_at`; it sets the HttpOnly `cv_session` cookie (12 hours). Browser calls use `credentials: include`; persist only the API address. `GET /auth/session` restores identity/CSRF; `DELETE /auth/session` revokes the session. Cookie-authenticated POST/PUT/PATCH/DELETE requires `X-CSRF-Token`. Rotating the account key, disabling/deleting the account, or expiry invalidates its sessions. Native Bearer/X-API-Token stays supported.
- `DELETE /admin-api/accounts/{account_id}` is administrator-only and deletes an ordinary account with its server database. Administrator deletion is rejected. Busy database returns 409 with account disabled so deletion can be retried; missing account returns 404. It does not erase local client copies.
- `GET /admin-api/sync/devices` returns `{items:[...]}` with device ID, first/last seen and push/pull counts. It registers on activity, not by trusting a client-provided database path. This is an activity registry, not hardware attestation.
- `GET /admin-api/sync/audit?limit=100` returns per-device direction, observed_at, status, accepted entity counts and pull cursor. For GET `/sync/pull`, clients may add `X-Component-Vault-Device-Id`; absent IDs remain null. Existing sync payloads and account-binding requirements are unchanged.
- `GET /admin-api/sync/conflicts?limit=100` returns detected conflict snapshots, submitted device_id, known server_device_id, kind, timestamp and resolutions. `POST /admin-api/sync/conflicts/{id}/resolve` accepts `{resolution:"server_kept"|"client_resubmitted",note?:string}` (note at most 1000 chars); it records a human decision only. Refresh/edit/sync from a client to actually change inventory.
- `GET /admin-api/about` reports author, build version/revision and container/source-or-service detection. `POST /admin-api/about/check-update` checks the selected channel and defaults to stable. `update_available:null` means the installed version cannot be compared. An upstream failure returns 502. An explicitly submitted [update job](#网页更新作业管理员) is required to update containers through the optional updater.

All device/audit/conflict APIs use the authenticated account inventory database. Old activity is not reconstructed. About/update checks require authentication but do not change deployment.

## 删除 Web 库存元件

`DELETE /admin-api/components/{component_id}`，请求 JSON：`{"request_id":"唯一操作ID","expected_updated_at":"详情返回的更新时间"}`。需要有效账户认证，并启用 Web 库存写入；Cookie 会话仍需 CSRF 头。返回 `{id, deleted, updated_at}`。相同请求 ID 与载荷可安全重试，版本过期返回冲突，重新读取后再确认。服务端保存删除墓碑并同步给客户端，保留流水；不会访问其他账户的库存。

## BOM 预设协议 1

`/health` 与 `/auth/ping` 返回 `bom_preset_protocol: 1` 表示支持；缺少能力的旧服务端只同步库存。客户端先完成原账户绑定与库存同步，再携带同一 Bearer Token 和 `X-Component-Vault-Account-Id` 调用 `POST /sync/bom-presets`：

```json
{"device_id":"my-device","presets":[{"id":"preset-id","name":"示例","updated_at":"2026-10-22T01:00:00Z","deleted":true,"content":null}]}
```

响应 `{server_time,bom_preset_protocol:1,presets:[...]}` 返回账户完整预设快照（含墓碑）。按 ID 合并，较新 UTC 时间覆盖；相同时间以服务器为准，客户端同步期间的新本地修改应保留待下次交换。活动预设必须提供 content，删除记录可以为 null。

content 的字段为 `schema_version:1,project_name,production_sets,source_name,file_sha256,available_sheets,selected_sheet,warnings,lines`；每行 `id,sku,name,model,package_name,quantity_per_set,selection,excluded,source_rows`。source_rows 保留工作表、原始行号、单套数量和字段字典。每套数量/套数为正整数且乘积不超过 int32；最多 5000 行。selection 为 null/空字符串/元件 ID 时分别表示自动/明确未匹配/人工指定。不得丢失空字符串或重算收到的行 ID。完整三端样例见 `test-data/bom-preset-v1.json`。

`GET /admin-api/bom-presets` 复用 Web 会话或账户 Token，返回同一结构，只能查看自己的账户。所有这些操作均不扣库存。预设失败应显示部分完成并保留本地文件，不重放已成功库存扣料。

## 元件原图同步协议（photo_protocol=1）

库存元数据按既有协议提交并应用后，客户端独立同步当前有效元件的 `本地图片：<sha256>.(png|jpg)` 引用。关联仍属于元件 description / updated_at，不增加照片版本列，不因文件未下载而删除关联。

- `GET /sync/photos`：返回 `{photo_protocol:1,max_photo_bytes:5242880,photos:[{key,available,size_bytes}]}`；只含当前账户有效元件引用的唯一 key。
- `PUT /sync/photos/{key}`：raw PNG/JPEG，Content-Type 与扩展名一致，5 MiB 上限，内容 SHA256 与 key 一致；先写临时文件，再原子归档。当前账户必须存在该引用，重复上传幂等。
- `GET /sync/photos/{key}`：原图二进制。以上接口复用 Bearer 与 `X-Component-Vault-Account-Id`，不接受客户端数据库路径。
- `GET /admin-api/component-photos/{key}`：复用 Web 登录会话读取；列表/详情附带 `photo_key` 和 `photo_available`。不把令牌放入图片 URL。

`/health`、`/auth/ping` 增加 `photo_protocol:1`。旧服务端不支持时保留本地图片并显示照片未同步。照片交换不改库存数量、库存游标或出入库流水；成功库存不因照片失败重放。每次从当前元件引用与两端文件可用情况推导剩余工作，支持无库存增量时恢复。


## 订单资料更新

认证、账户数据库隔离和 Web 会话 CSRF 规则沿用现有 `/admin-api/*`。没有改动 `/sync/push`、`/sync/pull` 格式；应用资料更新后增加既有同步版本。

- `POST /admin-api/components/order-metadata/preview`：multipart 字段 `file`，BIFF `.xls`，最大 16 MiB、500 个唯一 C 料号；只读，Web 写入关闭时仍可预览。返回 `filename`、`rows` 和 `summary`；行包含 `component_id`、`sku`、保留的 `name`、`expected_updated_at`、`source_rows`、`messages`、`status` 以及 `changes`。
- `status` 为 `ready / unchanged / unmatched / conflict`。`changes.category`、`changes.package_name` 为 `{before, after}`；`changes.parameters` 为新旧参数字典，只包含发生变化的明确参数键。冲突与未匹配项不提供可应用字段。
- `POST /admin-api/components/order-metadata/apply`：JSON `{items: [...]}`，每项带 `component_id`、`sku`、`expected_updated_at`、`request_id`、`changes`。changes 只允许 `category`、`package_name`、`parameters`；额外字段被拒绝。分类值需含中文，空值不用于清除已有资料。应用需启用 `WEB_INVENTORY_ENABLED`。
- 返回 `items` 与 `summary`，状态为 `updated / unchanged / conflict / failed`。每项独立提交，同请求 ID 与相同内容重放返回 `unchanged`，不再次增加同步版本；同 ID 改内容会冲突。失败项可复用原 ID 重试，版本冲突需重新预览。

请求示例（值为专用测试示例）：

```json
{"items":[{"component_id":"fixture-component","sku":"C100","expected_updated_at":"2026-10-28T00:00:00Z","request_id":"order-metadata-example-1","changes":{"category":"贴片电阻","parameters":{"阻值":"10kΩ","精度":"±1%"}}}]}
```

名称、SKU、数量、最低库存、库位、分配、图片及非参数备注均不属于可更新字段；不新建元件，不创建出入库流水。详见[教程](order-metadata-update.md)。

## 库存资料检查

`/admin-api/components/catalog-metadata/jobs` 使用现有账户认证与 Web 会话 CSRF 规则。
`POST` 创建只读扫描，接受 `{"mode":"missing","language":"zh-CN"}`。模式为
`missing` 或 `review`，语言为 `zh-CN` 或 `en`，空请求使用默认缺项扫描和国内来源。
`GET /active` 查询活动任务，`GET /{id}` 返回进度、结果数量及跳过或失败原因。
`GET /{id}/rows?page=1&status=ready` 每页 50 项，省略 `status` 时返回全部；
`POST /{id}/cancel`、`retry`、`clear` 管理任务。扫描覆盖当前账户的有效元件，
优先按 C 料号查询，缺少 C 料号时可按完整厂商型号和品牌匹配。

`POST /{id}/apply` 接受 `{"items":[{"component_id":"example-id","fields":["parameters"],"parameter_keys":["阻值"],"request_id":"example-request-1"}]}`，每次最多 50 项。
可选组为 `category`、`package_name`、`parameters`、`reference_price`。
`parameter_keys` 指定本次确认的参数，省略时使用预览中该元件的所有拟更新参数。
按厂商型号匹配的结果需要 `confirm_match: true`。候选值与版本取自服务端预览。
应用需启用 Web 库存操作，逐元件检查版本并以短事务写入、保存幂等回执；冲突不覆盖。
管理台跨页全选后按每批最多 50 项提交。网络中断后，重试未完成的条目并复用其请求 ID。
参数仅合并已选项。名称、SKU、图片、自由备注、数量、库位、分配、实际成本和流水保持原值，目录缺价时保留旧参考价。

价格沿用元件 description 中的五类可读行：`参考单价：`、`参考币种：`、`参考起订量：`、`价格来源：`、`价格查询时间：`，无需修改同步 schema。
预览只存内存，服务重启后重新分析；写入成功的资料由原 `/sync/pull` 传回同账户原生客户端。详见[使用步骤](parameter-enrichment.md)。

## 耗材和零件流水

`GET /admin-api/inventory/movements` 返回当前账户可读的流水。每条记录保留原有的 `item_id`、数量和流水单位，并附带可选的 `item_name`。名称来自当前物料资料，软删除后仍可读取。源记录不存在时名称为 `null`。

## 仓库切换与复核

已绑定的客户端在传输前比较 `/auth/me` 的 `inventory_scope`。即使目标为空，范围变化也要重新复核。Web BOM 的预览和出库支持可选的 `expected_scope` 查询参数，范围变化返回 HTTP 409，客户端重新载入仓库并预览。出库重试复用同一请求 ID 和确认内容。

增量推送及库存快照合并若实际删除现有记录，要求 `inventory.delete` 权限。已生效的删除可以重传。拉取遇到旧版已损坏的调拨时返回 HTTP 409，并提供需核查的流水 ID；客户端保留原有游标。详见[定向传输](INVENTORY_DIRECTIONAL_SYNC.md)和[旧库存诊断](typed-inventory-upgrade.md)。

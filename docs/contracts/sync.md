# 同步契约（HLC 字段级 LWW）· v1

本文件与 `docs/contracts/openapi.yaml` 一起构成 Android 客户端与 Flask 服务端之间的冻结契约。
接口前缀统一为 `/api/v1`。字段名、错误码、幂等语义和游标语义只允许**新增**；破坏性变更必须新开版本路径，
不得在同一路径上改语义。

> 机器可读示例：`server/tests/fixtures/api-examples.json`（同时被服务端测试回放，保证示例可执行）。

---

## 1. 账号与数据隔离

- 账号只由 `POST /auth/exchange` 创建：客户端先自行登录胖乖，拿到**短期证明**，服务端通过
  `UpstreamVerifier` 换取官方稳定 UID，账号主键是 `(provider, upstreamUid)`。
- 不存在公开注册接口；密码字段会被直接拒绝（`password_not_accepted`）。
- 服务端不保存上游令牌/证明，只保存官方 UID 与显示名。
- 所有业务实体按 `user_id` 分区；`uuid` 只是**账号内**幂等键。不同账号可以拥有相同 `uuid`，互相不可读写。

## 2. 实体与字段

只有三类实体，均为**单层**结构（文件夹不可嵌套）。

### 2.1 folder

| 字段 | 类型 | 约束 | 说明 |
| --- | --- | --- | --- |
| `uuid` | string | UUID，存储为小写 | 客户端生成，幂等键 |
| `name` | string | 1..80 字符，非空白 | 文件夹名 |
| `icon` | string \| null | `^[a-z0-9][a-z0-9_.-]{0,31}$` | 预设 SVG 标识；可清空 |
| `sortRank` | number | 有限数，\|x\| ≤ 1e9 | 排序权重，支持小数插序 |
| `deleted` | boolean | — | 墓碑标记（随同步下发） |

### 2.2 placement（首页设备卡片）

| 字段 | 类型 | 约束 | 说明 |
| --- | --- | --- | --- |
| `uuid` | string | UUID | 幂等键 |
| `folderUuid` | string \| null | UUID 或 null | null = 首页根；无效/已删文件夹会被归一 |
| `deviceKey` | string | 1..128，`^[A-Za-z0-9][A-Za-z0-9._:-]{0,127}$` | 设备稳定标识 |
| `rawName` | string | 1..120 字符 | 设备官方原名（备注为空时显示它） |
| `note` | string \| null | ≤200 字符；空串按 null 处理 | 用户备注；`null` 表示清空 |
| `deviceType` | string | `^[a-z][a-z0-9_]{0,31}$` | 规范值：`washer`、`dryer`、`water`、`shower`、`hairdryer`；客户端可扩展，未知值按通用卡片展示 |
| `sortRank` | number | 同 folder | 文件夹内/根排序 |
| `lastSeenAt` | integer \| null | 0..4102444800000（epoch ms） | 最近一次进入调用页的时间 |
| `deleted` | boolean | — | 墓碑 |

### 2.3 history（历史）

| 字段 | 类型 | 约束 |
| --- | --- | --- |
| `uuid` | string | UUID |
| `deviceKey` | string | 1..128 |
| `rawName` | string | 1..120 |
| `deviceType` | string | 同上 |
| `lastSeenAt` | integer \| null | epoch ms |
| `deleted` | boolean | 墓碑；**可由更高 HLC 重新激活** |

### 2.4 服务端只读字段

`revision`（服务器单调序号）、`updatedAt`（RFC 3339）、`deleted` 的最终值由服务端计算；
push 请求里不接受 `revision`/`updatedAt`。

## 3. 时钟：HLC

```json
{"wall": 1766232000000, "counter": 0, "deviceId": "android-7f3c1a2b"}
```

- `wall`：Unix 毫秒，`0 ≤ wall ≤ 4102444800000`（2100-01-01）。
- `counter`：同一毫秒内的逻辑计数，`0 ≤ counter ≤ 1_000_000`。
- `deviceId`：安装实例稳定标识，`^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$`。同一安装的每次写入都必须使用同一个
  `deviceId`；它是 HLC 平局裁决的一部分。
- 比较顺序：`(wall, counter, deviceId)` 按字典序逐项比较，**严格大于**才算更新。
- 客户端生成 HLC 的建议算法：`wall = max(nowMs, 本设备见过的最大 wall)`；若与上次相同毫秒则
  `counter += 1`，否则 `counter = 0`。回拨系统时间不应产生更小的 HLC。
- 服务端接受“合理未来”的 HLC：`wall ≤ 服务器当前毫秒 + PANGGUAI_HLC_MAX_FUTURE_MS`
  （默认 86400000 = 24h）；超出返回 `422 clock_skew`，details 为
  `{"serverTimeMs": …, "maxFutureOffsetMs": …}`。服务端**不钳制** wall，避免静默改写客户端时钟；
  客户端应以错误 details 或服务器时间校正后重试。2100 年绝对上限仍然生效。

## 4. 字段级 LWW

服务端为每个字段（含墓碑伪字段 `__deleted`）单独保存最后写入的 HLC。一次 push 中一个字段是否生效：

```text
stored = 该字段已保存的 HLC
incoming = 本次 change.hlc
if stored is None:                 apply
elif incoming > stored:            apply
elif incoming < stored:            ignore            → 该字段算 stale
else:                              # 完全相同的 (wall,counter,deviceId)
    if value == current_value:     no-op             → duplicate
    elif canonical_json(value) > canonical_json(current_value):
        apply                                      # 确定性平局裁决
    else:                          ignore
```

- **不同字段互不覆盖**：一个字段的旧 HLC 不会阻止另一个字段的新写入。
- 同一 HLC 且值不同的极端情况（通常说明客户端实现有误）按规范化 JSON 字符串的字典序裁决，
  所有副本得到相同结果；墓碑的 `true > false`。
- `fields` 中出现的每个字段都必须通过类型/长度校验；未知字段名一律 422（避免静默丢数据）。
- `deleted: true` 的 change **不得**同时携带 `fields`（`deleted_with_fields`）。
  `deleted: false` 必须与至少一个 `fields` 一起发送（用于历史复活）。
- `note: null`、`icon: null`、`folderUuid: null` 都是合法的“清空”意图，同样消耗一次 HLC。

## 5. push：`POST /sync/push`

请求：

```json
{
  "deviceId": "android-7f3c1a2b",
  "changes": [
    {
      "entity": "folder",
      "uuid": "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
      "hlc": {"wall": 1766232000000, "counter": 0, "deviceId": "android-7f3c1a2b"},
      "fields": {"name": "阳台", "icon": "star", "sortRank": 1}
    },
    {
      "entity": "history",
      "uuid": "eeeeeeee-eeee-4eee-8eee-eeeeeeeeeeee",
      "hlc": {"wall": 1766232000500, "counter": 0, "deviceId": "android-7f3c1a2b"},
      "deleted": true
    }
  ]
}
```

响应（200）：

```json
{
  "deviceId": "android-7f3c1a2b",
  "serverRevision": 42,
  "results": [
    {"entity": "folder", "uuid": "aaaaaaaa-…", "applied": true, "revision": 41},
    {"entity": "history", "uuid": "eeeeeeee-…", "applied": false, "reason": "stale", "revision": 39}
  ],
  "normalized": [],
  "entities": {"folders": [], "placements": [], "history": []}
}
```

语义：

- `applied=true`：至少一个字段/墓碑值被推进；`revision` 是该行当前服务器 revision。
- `applied=false` + `reason=duplicate`：重放或完全相同的 HLC 且值相同；**不消耗 revision**。
- `applied=false` + `reason=stale`：至少一个字段被更晚的 HLC 压住；状态不变。
- `entities` 返回本次触及行（含 stale/duplicate 行）的**权威当前值**，客户端应直接采用。
- `normalized` 见第 7 节；被纠偏的行也在 `entities` 中。
- 一个 push 内的多条 change 在同一事务中按数组顺序处理；`serverRevision` 是事务结束时的账号水位。
- 幂等键是 `(entity, uuid, 字段, hlc)`。同一个 change 无限次重放不会改变状态，也不会推进 revision。

失败：`413 payload_too_large`（超过 `PANGGUAI_SYNC_MAX_BYTES`）、`422 validation_failed`（结构/字段）、
`401`（令牌）、`415`（非 JSON）。整批失败即整批回滚，不存在“部分应用后报错”。

## 6. pull：`GET /sync/pull`

| 参数 | 默认 | 约束 |
| --- | --- | --- |
| `since` | 0 | ≥0；上次响应的 `nextCursor` |
| `limit` | 500 | 1..1000 |
| `entity` | 全部 | `folder,placement,history` 的子集 |

响应：

```json
{
  "serverRevision": 42,
  "since": 17,
  "nextCursor": 23,
  "hasMore": true,
  "folders": [{"entity": "folder", "uuid": "…", "name": "阳台", "icon": "star",
               "sortRank": 1.0, "deleted": false, "revision": 18,
               "updatedAt": "2026-12-20T12:00:00Z"}],
  "placements": [],
  "history": []
}
```

- 三类实体共享一个按账号单调递增的 `revision` 空间；同一页内按 `revision` 升序。
- `nextCursor` = 本页最后一行的 `revision`；没有新行时等于 `since`。
- `hasMore=true` 时必须继续用新的 `nextCursor` 拉取。
- **完整同步循环**：

```text
cursor = 本地已保存的游标（首次为 0）
loop:
    page = GET /sync/pull?since=cursor&limit=500
    按 entities 覆盖本地行（含 deleted=true 的墓碑）
    cursor = page.nextCursor
    if not page.hasMore: break
# 结束后若 page.serverRevision > cursor，可再拉一轮以追上并发写入
```

- 拉取结果是服务端已裁决的**整行当前状态**，客户端不需要也不应重放字段级 HLC 裁决。
- `serverRevision` 只增不减；`since` 大于服务器水位时返回空页，不报错。

## 7. 文件夹归一（服务端纠偏）

placement 的 `folderUuid` 指向不存在或已 `deleted` 的 folder 时：

1. 服务端把 `folderUuid` 置为 `null`（首页根）；
2. 用服务器 HLC（`deviceId="server"`，`wall = max(nowMs, 该行所有已存 HLC 的最大 wall)+1`）写入
   `folderUuid` 字段，保证该纠偏不会被旧客户端再次覆盖；
3. 在 push 响应的 `normalized` 中返回：

```json
{"entity": "placement", "uuid": "…", "field": "folderUuid",
 "from": "ffffffff-ffff-4fff-8fff-ffffffffffff", "to": null, "reason": "folder_deleted"}
```

`reason` 取值：`folder_missing`（从未同步到）、`folder_deleted`（已墓碑）。
纠偏本身会占用一个 revision，因此也会出现在增量 pull 中（即使当前 push 没有改动该行）。

删除文件夹时，服务端会**扫描该账号所有**指向它的 placement 并归一；客户端不需要自己批量改。

## 8. 墓碑与复活

- 删除实体 = 推送 `deleted: true`，不物理删除行；pull 会下发 `deleted: true`，客户端据此删除本地显示。
- 墓碑与普通字段一样带 HLC；更新字段不会清除墓碑。
- **history 复活**：推送同一 `uuid` 的 `deleted: false` + 至少一个字段 + 更高的 HLC，即可恢复；
  低 HLC 的复活无效。
- folder/placement 也接受 `deleted:false`（例如撤销误删），语义相同。
- 服务端不做物理清理；`deleted` 行会长期保留以保证收敛。

## 9. 限制与校验（默认值，可由环境变量调整）

| 项 | 默认 | 环境变量 |
| --- | --- | --- |
| 单次 push 最大 change 数 | 200 | `PANGGUAI_SYNC_MAX_CHANGES` |
| push 最大字节数 | 262144 | `PANGGUAI_SYNC_MAX_BYTES` |
| 一般 JSON 最大字节数 | 1048576 | `PANGGUAI_JSON_MAX_BYTES` |
| HLC 最大未来偏移 | 86400000 ms（24h） | `PANGGUAI_HLC_MAX_FUTURE_MS` |
| pull 单页最大 | 1000 | 固定上限 |
| 单账号 revision | 64 位整数 | — |

`uuid` 接受大写输入但存储/返回小写；`folderUuid` 同样。空字符串 `note`/`icon` 归一为 `null`。
字符串禁止控制字符（`\u0000-\u001f`，note 允许 `\n`/`\t`）。

## 10. 错误码（同步相关）

| HTTP | code | 触发 |
| --- | --- | --- |
| 401 | `missing_token` / `invalid_token` / `token_expired` / `token_revoked` / `device_revoked` | 令牌/设备 |
| 413 | `payload_too_large` | 超过字节上限 |
| 415 | `unsupported_media_type` | 非 JSON |
| 422 | `validation_failed` | 类型/长度/HLC/UUID 等 |
| 422 | `clock_skew` | `hlc.wall` 超过服务器时间 + 允许的未来偏移 |
| 422 | `unknown_field` | 顶层/change/fields 出现未知键 |
| 422 | `deleted_with_fields` | 墓碑携带字段 |
| 404 | `not_found` | 路径不存在 |

同一 `code` 的 `details` 可能新增键，客户端不得依赖 `message` 文本。

## 11. 客户端合并约定（Android）

1. 本地保存每行每字段的 HLC（与服务端同一套比较规则）。
2. 任何用户操作只生成**变化字段**，带上新的 HLC 写入 outbox。
3. 网络可用时按 outbox 顺序批量 push；收到响应后：
   - `applied=false` 或 `normalized` 中出现的行，用 `entities` 覆盖本地；
   - `applied=true` 的行也建议用 `entities` 回填 `revision/updatedAt`。
4. 定期 `pull`（含启动、回到前台、push 后）按第 6 节循环更新本地，墓碑即删除本地行。
5. 不同安装实例的 `deviceId` 必须不同，否则平局裁决会退化为按值字典序，仍能收敛但语义不直观。
6. 刷新令牌是单次使用的：并发刷新会被判定为重放并撤销整个令牌族，因此客户端必须串行化刷新。

## 12. 已知限制（v1，明确不在范围内）

- 文件夹只有一层；没有共享/协作账号。
- 没有服务端业务字段搜索、全文检索或分页排序 API；排序由客户端按 `sortRank` 完成。
- 没有强制清理墓碑的接口；保留策略由后续版本引入。
- 时钟可信度依赖设备；恶意客户端可写入未来 HLC，但受“服务器时间 + 最大未来偏移”限制，
  超出即整批拒绝且不写库。已存在的历史未来 stamp 不会自动修复（本版无部署数据迁移需求）。
- 服务端不校验设备状态（空闲/剩余时间）的真实性，只存储客户端上报的 `lastSeenAt`。

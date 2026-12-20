# 03 · 设备详情、调用页字段、状态映射与轮询

> 主要类：`com.qiekj.user.ui.activity.scan.LockingAct`（调用页/设备详情闸门）、`viewmodel.home.ScanCodeViewModel`（详情/SKU/同步）、`viewmodel.DeviceStartupVm`（启动/结束/轮询）、`ui.activity.scan.DeviceStartupAct` / `StartStatusAct` / `PayStateAct`、`entity.scan.{GoodsDetail,ShowerSync,Unlock,ShowerCmd,Cmd,AfterPay}`。

---

## 1. 调用页的接口顺序（源码直读，high）

`LockingAct.actionStart(ctx, goodsId, afterQueryState)` 之后：

```
1) POST goods/normal/details        {"goodsId": <G>}                → GoodsDetail
2) 设备可用性判定（见 §2）
   ├─ 可用/离线可蓝牙 → 继续
   └─ 不可用 → DeviceFaultAct（携带 orgId/goodsName/故障文案/machineId/故障码）→ 结束
3) POST appoint/checkMachineCanUse（仅预约场景，另一路径）
4) POST appointNew/canUseList       {"goodsId": <G>}                → ItemsList<WashReserveCanUse>
   （为空 → 继续第 5 步；否则进入券/权益选择）
5) POST goods/normal/skus           {"goodsId": <G>}                → List<Sku>（JSON 数组）
   （空 → DeviceFaultAct："无可下单程序，请联系商家处理启动"，码 4111）
6) 按 categoryCode 分流到下单页（见 02 §3）
```

补充接口（与调用页/详情相关，均在 `ApiService`）：

| 接口 | 方法 | 参数 | 用途 |
| --- | --- | --- | --- |
| `goods/normal/details` | `goodsDetails` | `goodsId` | 设备/商品详情 |
| `goods/normal/skus` | `skus` | `goodsId` | 下单程序（SKU）列表 |
| `appoint/checkMachineCanUse` | `checkMachineCanUse` | `goodsId` 等 | 预约可用性 |
| `appointNew/canUseList` | `canUseList` | `goodsId` | 可用预约/权益项 |
| `trade/check_device_status` | `deviceCheck` | `goodsId` | 下单前健康检查（`PayModeVm.healthCheck`） |
| `machine/device_is_start` | `deviceStartStatus` | `orderNo` | 查询设备是否已启动 |
| `machine/sync` | `sync` | `msgId` | 设备侧命令回执同步（`PayModeVm.deviceSync`） |
| `machine/msg/sync` | `msgSync` | `msgId` | 启动命令回执（`DeviceStartupVm.msgSync`） |
| `goods/water/sync` | `waterSync` | `skuId` | 饮水会话状态轮询 |
| `goods/shower/sync` | `showerSync` | `skuId` | 淋浴会话状态轮询 |
| `goods/endWater` | `waterEnd` | `goodsId` | 结束饮水 |
| `shower/goods/remoteEnd` | `showerEnd` | （Map） | 结束淋浴 |
| `trade/order/start` | `orderStart` | `orderNo` | 后付费开始使用 |
| `order/afterPay/creating` | `afterPayCreate` | `orderNo` | 使用结束后生成待支付单 |
| `machine/encryption/cmd` | `cmd` | （Map） | 取加密启动命令（含 BLE 指令） |
| `machine/jumpAlipayMp` | `jumpAlipayMp` | （Map） | 跳转支付宝小程序（设备页） |
| `order/pay_status` | `orderPayStatus` | `orderNo`,`payType` | 支付结果确认 |

> 细节：`goods/water/sync` 在本版注解里带前导斜杠（`@POST("/goods/water/sync")`），`goods/shower/sync` 不带；两者拼到 base 后路径一致。

---

## 2. `deviceErrorCode` → 设备可用性（源码直读，high）

`LockingAct.createObserver$lambda$3(GoodsDetail)`：

| deviceErrorCode | 客户端文案 | 归类 | 行为 |
| --- | --- | --- | --- |
| 空 / `""` | — | **可用** | `canUseList(goodsId)` 继续下单 |
| `2` | 设备工作中，请更换设备使用 | **占用（运行中）** | 进 `DeviceFaultAct` |
| `7` | 设备被预约，请更换设备使用 | **预约** | 进 `DeviceFaultAct` |
| `4204` | 设备离线，请检查设备是否通电（若刚通电需要等待约3分钟设备才可联网完成） | **离线** | 若 `isBluetooth==1` 且 `payment != before` → `isOffline=true` 继续（蓝牙通道）；否则进 `DeviceFaultAct` |
| `4107` | 设备故障，请联系商家处理 | **维护/故障** | `DeviceFaultAct` |
| `4111` | 设备已停用，请联系商家处理 | **维护/停用** | `DeviceFaultAct` |
| `4000` | 设备未绑定，请联系商家绑定后再使用 | **未配置** | `DeviceFaultAct` |
| `5023` | `deviceErrorMsg`（服务端文案）+ 营业时间（`newOpenRules` 拼串） | **非营业时间** | `DeviceFaultAct`，故障码显示 `营业时间：…` |
| `-100` | 连接超时了 | **未知/超时** | `DeviceFaultAct` |
| 其它 | `deviceErrorMsg`，为空则「设备故障，请更换设备使用」 | **未知** | `DeviceFaultAct`，故障码显示 `故障码【<code>】` |

→ 映射到任务书要求的六态：

| 目标态 | 触发条件（本版可判定） |
| --- | --- |
| 空闲 | `deviceErrorCode` 为空（并配合 SKU 非空、`shower/water sync` 无运行会话） |
| 占用 | `deviceErrorCode=="2"`，或淋浴/饮水 `workStatus==3` / `status==3,5`（会话进行中） |
| 预约 | `deviceErrorCode=="7"`；另有 `appointNew/*` 预约接口族 |
| 离线 | `deviceErrorCode=="4204"` |
| 维护 | `4107` 故障、`4111` 停用、`4000` 未绑定、`5023` 非营业时间 |
| 未知 | `-100` 及其它未列出码 |

---

## 3. 淋浴 / 饮水的运行态（`ShowerSync`，high）

实体：`com.qiekj.user.entity.scan.ShowerSync{ amount:String, identify:String, status:int, workStatus:int }`。

### 3.1 `workStatus`（`LockingAct.createObserver$lambda$8`，进入下单页前）

| workStatus | 含义（客户端分支） | 行为 |
| --- | --- | --- |
| `1` 或响应为 null | 无进行中会话 | 进 `AfterPayUseAct` 下单页 |
| `2` | 已有本人进行中会话 | `StartStatusAct.afterStart(goodsId, skuId, shopId, categoryCode, "", true)` 直接进入运行页 |
| `3` | 设备工作中（他人/其它会话） | toast「设备工作中」 |
| 其它 | 兜底 | 视作可下单（同 1） |

### 3.2 `status`（`DeviceStartupAct.createObserver$lambda$38`，运行页轮询）

| status | 含义 | 行为 |
| --- | --- | --- |
| `3` / `5` | 会话结束 | `amount>0` 且 `identify` 非空 → `order/afterPay/creating`（`afterPay(identify)`）生成待支付单；否则「使用结束」回主页 |
| `6` | 设备异常 | `PayStateAct.startFault(...)`「设备异常，请更换设备使用」 |
| 其它 | 仍在运行 | 1.5 s 后再次 `waterSync(skuId)` / `showerSync(skuId)` |

---

## 4. 剩余时间的来源、单位与可轮询性

### 4.1 来源（high）

`DeviceStartupAct.startSuccess(String time)`：

```
time ← OrderDetailsBean.getCompleteTime()            // 或 tradeOrderItem[0].getCompleTime()
end  ← DateUtils.strToLong(time, "yyyy-MM-dd HH:mm:ss")
若 now < end：CountDownTimer(end - now) 每 tick 用 SimpleDateFormat("mm:ss") 显示「剩余时间 mm:ss」
```

- **单位**：服务端时间戳字符串（秒级精度，`yyyy-MM-dd HH:mm:ss`）；客户端按毫秒差倒计时，展示 `mm:ss`。
- **不是** `GoodsDetail.remainTime`：该 int 字段在本包抽样代码中没有消费点（**unknown**，可能是其它机型/旧逻辑遗留）。
- 运行中会话的实时进度靠 `waterSync/showerSync` 的 `amount`（金额，字符串）与 `status`，而不是本地计时。

### 4.2 是否可轮询（high）

| 场景 | 接口 | 客户端节奏 | 说明 |
| --- | --- | --- | --- |
| 饮水/淋浴运行中 | `goods/water/sync`、`goods/shower/sync` | **1 500 ms** 一次，直到 `status ∈ {3,5,6}` | `DeviceStartupAct.createObserver$lambda$38$lambda$37` |
| 启动命令回执 | `machine/msg/sync` | **1 000 ms** 一次，直到 `state=="OK"`（忽略大小写）或 `code=="01"`（`AppStatus.OPEN`） | 超时保护：`sendEmptyMessageDelayed(10002, 15 000ms)` |
| 设备是否启动（一次性） | `machine/device_is_start` | 单次查询（`DeviceStartupVm.queryDeviceStart`） | 结果用于判断是否显示「启动中/使用中」 |
| 支付结果 | `order/pay_status` | 单次/重试（`PayStateVm.queryPayStatus`），另有 `order/sync` | 见 05 |
| 未支付订单 | — | `OrderDetailsAct` 本地 5 分钟倒计时（300 000 ms）后 `订单支付超时关闭` | 非轮询，纯本地计时 |

> 结论：**运行期状态可轮询**（1.5 s / 1 s），**剩余时间不可从设备详情接口获得**，只能由订单 `completeTime` 推导；未发现「剩余秒数」字段。

---

## 5. 启动 / 结束命令链路

### 5.1 在线（HTTP）路径（接口与参数 high；洗/烘归属 `trade/order/start` 为推断 medium）

```
prePay(含 payType) → 支付成功回调
  ├─ 饮水/淋浴：DeviceStartupVm.waterBleUnlock / showerUnlock
  │     HeaderMap: imei, categoryCode, lat, lng      ← 参与 orderRiskSign
  │     FieldMap : skuId, promotions, [payType], [iotBOrderNo]
  │     POST goods/water/unlock | goods/shower/unlock → Unlock{msgId, orderNo}
  │     → 轮询 machine/msg/sync {msgId}
  ├─ 洗/烘/鞋：trade/order/start {orderNo} → 轮询 machine/device_is_start / machine/sync
  └─ 后付费（先用后付）：trade/order/start；结束时 order/afterPay/creating {orderNo}
```

`machine/encryption/cmd` 返回 `Cmd{bleCmd, encryptionCmd, msgId, startCmd}`：`bleCmd` 用于蓝牙连接（`BleHelper.connect(bleCmd)`），`msgId` 用于回执轮询。调用方：`AfterPayVm.cmdNew(type, identify)`。

### 5.2 蓝牙（离线）路径（high，仅客户端侧）

- 触发条件：`GoodsDetail.isBluetooth==1` 且 `deviceErrorCode=="4204"`（离线）→ `LockingAct.isOffline=true`。
- 接口：`goods/ble/water/unlock` / `goods/ble/shower/unlock`（`bleWaterUnlock` / `bleShowerUnlock`，参数同上但走 `@FieldMap`）。
- GATT UUID 见 02 §4.3；`BleHelper.connect(cmd.getBleCmd())` 后按需写入加密码。

### 5.3 结束会话

| 设备 | 接口 | 参数 |
| --- | --- | --- |
| 饮水 | `goods/endWater`（`waterEnd`） | `goodsId` |
| 淋浴 | `shower/goods/remoteEnd`（`showerEnd`） | Map（`orderNo` 等，推断） |
| 洗/烘 | `trade/order/start` 生命周期后由服务端结算；用户端 `order/sync` 或 `order/detail` 查询 | — |

### 5.4 跳转支付宝小程序

`machine/jumpAlipayMp`（`jumpAlipayMp`）：设备页「在支付宝中使用」入口；扫码侧另见 02 §1.1 的 `alipays://...appId=2018072460764274&page=pages/skipNew/skipNew`（该 appId 是**支付宝小程序 appId**，非密钥）。

---

## 6. 证据

| 结论 | 证据位置 |
| --- | --- |
| 设备详情 → 状态码 → 分流 | `LockingAct.java`（`createObserver$lambda$3`、`lambda$7$lambda$6`） |
| 同步/启动参数 | `DeviceStartupVm.java`（`showerUnlock`、`waterBleUnlock`、`queryDeviceStart`、`msgSync`、`waterSync`、`showerSync`、`orderStart`、`afterPayCreate`、`waterEnd`） |
| 倒计时与轮询节奏 | `DeviceStartupAct.java`（`startSuccess`、`createObserver$lambda$38`、`$lambda$36`） |
| 实体字段 | `entity/scan/GoodsDetail.java`、`ShowerSync.java`、`Unlock.java`、`ShowerCmd.java`、`Cmd.java`、`AfterPay.java` |
| 接口注解 | `ApiService.java`（对应行号见 `api_endpoints.tsv`） |

## 7. 未验证 / 未知

1. `tradeMain`、`payModel`、`stockType=201` 之外的取值语义（服务端枚举未在客户端出现）。
2. `GoodsDetail.remainTime` 的消费方（未找到）。
3. 淋浴 `showerEnd` 的完整参数键（方法签名 `@FieldMap`，调用点 Map 内容未逐一展开）。
4. `machine/jumpAlipayMp` 的请求体键与返回（调用点存在，参数未展开）。
5. 「预约」态除 `deviceErrorCode=="7"` 外的判定（`appointNew/*` 族接口是否参与实时可用性，未验证）。

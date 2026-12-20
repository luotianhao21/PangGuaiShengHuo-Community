# 02 · 二维码解析、设备类型码与洗烘区分/组合

> 证据：`HomeScanCodeAct.java`、`ComUtils.java`、`ScanCodeVm.java`、`entity/home/ScanV2Bean.java`、`p003enum/GoodsTypeEnum.java`、`LockingAct.java`、`ApiService.java`（Retrofit 注解路径）。

---

## 1. 二维码/条码的解析流程（静态观察，high）

入口：`com.qiekj.user.ui.activity.scan.HomeScanCodeAct.scanCodeResult(HmsScan)`（华为 ScanKit 扫码；相册选图同样走这里）。

```
原始字符串 originalValue
  ├─ forResult 模式（被别的页面 startActivityForResult 调用）→ 原样回传，结束
  ├─ map = ComUtils.URLRequest(originalValue)      // 只取 '?' 之后，按 '&' 再按第一个 '=' 切分
  ├─ key = NQT      → scanV2("NQT",  value)
  ├─ key = IMEI     → scanV2("IMEI", value)
  ├─ key = SN       → scanV2("SN",   value)
  ├─ key = qeykid   → 长度≥8 且为偶数：每 2 字符从尾部往前拼接 => cardNo => aliSign()
  ├─ 原始串长度 == 8 → 同样「每 2 字符倒序」=> cardNo => aliSign()
  ├─ 含 "/black"                       → WebViewAct 打开原串
  ├─ 含 "//apwork.cn"                  → WebViewAct 打开 C.HZ_H5 + ('?' 之后的 query)
  ├─ 含 "tokenCoin/refundApply/refundApply" → MyTicketAct（我的券/退款）
  ├─ 含 "//h5.qiekj.com" 且 query 有 shopId → TicketBuyActivity(shopId, "")
  ├─ 含 "lease/shared" 且 query 有 sharedData（JSON: accountId, contractNo）
  │      → ScanCodeVm.leaseJoin(accountId, contractNo) → 成功后 MyDeviceAct("常用设备")
  ├─ 含 "baiduAdx/promotion" 且 query 有 promoCode → 置 agentBindEvent
  └─ 其它 → ScanCodeVm.chargeUrl(originalValue)（服务端返回 targetUrl，再跳转/提示"无效二维码"）
```

关键实现细节：

- `ComUtils.TruncateUrlPage`：明文 `if (s.contains("?")) return s.substring(s.indexOf('?')+1); else return "";`——**不带 `?` 的纯码不会进入 query 解析**，只能走裸 8 位或后续前缀分支。
- `ComUtils.URLRequest`：对 query 以 `[&]` 切分，含 `=` 的取第一个 `=` 前为键、后为值（**不 URL-decode**）；不含 `=` 的整段作为键、值为 `""`。
- 卡号还原：`qeykid`/裸 8 位均执行「从末尾每 2 字符取一次并顺序拼接」，等价于**按 2 字符块逆序**。例：`12345678 → 78563412`。
- 扫码结果 `scanV2` 的响应字段（`ScanV2Bean`）：
  `id`、`type`、`categoryCode`、`categoryName`、`shopId`、`shopWhitelist`、`mpPositionType`、`shopCanReserve`、`jumpToAlipayFlag`、`jumpToAlipayFlag2`、`jumpToDevicePageFlag`。

### 1.1 扫码结果的路由（high）

`HomeScanCodeAct.createObserver$lambda$20(ScanV2Bean)`：

| 条件 | 动作 |
| --- | --- |
| `jumpToAlipayFlag2 == true` 且已安装支付宝 | `alipayqr://platformapi/startapp?saId=10000007`（支付宝扫一扫） |
| `jumpToDevicePageFlag == true` 且已安装支付宝 | `alipays://platformapi/startapp?appId=2018072460764274&page=pages/skipNew/skipNew&query=<urlencode(deviceParams + "&fromApp=1&&keepUsing=1")>`（支付宝小程序设备页；`deviceParams` 形如 `NQT=…`/`IMEI=…`/`SN=…`） |
| 其它 | `ScanAdxGate.intercept(...)`（广告闸门）→ 通过后 `LockingAct.actionStart(ctx, scanV2Bean.id, false)` |

> `ScanV2Bean.id` 即后续设备详情使用的 **goodsId**（`LockingAct.actionStart` 第二个参数）。

### 1.2 接口

```
POST https://userapi.qiekj.com/goods/scan/v2
Content-Type: application/x-www-form-urlencoded
body: <NQT|IMEI|SN>=<扫码值>&token=<T>
resp: ApiResponse<ScanV2Bean>
```
`ApiService.scanV2(@FieldMap Map<String,String>)`；调用点 `ScanCodeVm.scanV2(key, value)`（键是变量，见上表三选一）。
错误分支：`createObserver$lambda$30$lambda$29` → `tip("无效二维码")` 并结束。

---

## 2. 设备类型码（`categoryCode`）全表（源码直读，high）

`com.qiekj.user.p003enum.GoodsTypeEnum`：

| categoryCode | 枚举 | 名称 |
| --- | --- | --- |
| `00` | `WASH_Goods` | 洗衣机 |
| `01` | `SHOE_Goods` | 洗鞋机 |
| `02` | `DRYER_Goods` | 烘干机 |
| `03` | `HAIR_Goods` | 吹风机 |
| `04` | `WATER_Goods` | 饮水机 |
| `05` | `CHARGE_Goods`（值为 `AppStatus.OPEN=="05"`） | 充电桩 |
| `08` | `SHOWER_Goods` | 淋浴 |
| `09` | `DISPENSER_Goods` | 投放器 |
| `11` | `AIRCON_Goods` | 空调 |
| `1001` | `DETERGENT` | 洗衣液 |
| `1002` | `DISINFECTANT` | 除菌液 |
| `1003` | `SOFTENER` | 柔顺剂 |

> 任务书中的四类「洗烘 / 饮水 / 淋浴 / 吹风」在本版本中的对应关系：
> **洗烘 = `00`（洗衣机）+ `02`（烘干机）两个独立类型**；饮水 = `04`；淋浴 = `08`；吹风 = `03`。
> 另有 `01` 洗鞋、`05` 充电、`09` 投放器、`11` 空调、`1001-1003` 耗材，属于同构扩展。

### 2.1 设备能力/状态相关字段（`GoodsDetail`）

| 字段 | 类型 | 用途（由消费点推断） |
| --- | --- | --- |
| `categoryCode` | String | 设备类型（上表），进入 `LockingAct` 后决定跳哪个下单页 |
| `machineId` / `imei` / `goodsId` / `shopId` / `orgId` | String | 设备与门店主键；`imei` 参与 `orderRiskSign` |
| `isBluetooth` | int | 1 = 支持蓝牙直连（离线时本地发命令） |
| `isReserve` | int | 是否支持预约 |
| `tradeMain` | int | 主交易类型（前端直接透传到下单页；取值语义未验证） |
| `payModel` | int | 支付模式（**未在任何已抽样代码中被消费**，unknown） |
| `payTypes` | `List<Integer>` | 可用支付方式（对应 `PayTypeEnum` 的 type） |
| `stockType` | int | 库存/机型细分；`201` 在吹风机页有专门分支 |
| `deviceErrorCode` / `deviceErrorMsg` | String | 设备可用性（见 03 状态映射） |
| `payment` | String | 支付位置标记（`before` 等，参与离线判定） |
| `remainTime` | int | 语义未闭合（见 03 §4，unknown） |
| `supportAppUserFinish` | boolean | 是否允许用户端结束订单 |
| `userShowUseWaterDetail` | boolean | 是否展示用水量明细（与 `extAttr.flowmeter` 配合） |
| `extAttr` | String(JSON) | `GoodsExtAttrObj`：`flowmeter`（流量计口径）等 |
| `newOpenRules` | `ArrayList<OpenRules>` | 营业时间规则（`weekRules`+`openTimes`），用于 `5023` 提示 |
| `chargingPile` | `ChargingPile` | 充电桩专属：`chargeType`（2=四轮） |
| `communication` | String | 充电桩通信方式（`pulse` 脉冲） |
| `announcementContent` | String | 公告，透传到下单页 |
| `consumerServiceVOs` | List | 客服入口 |

---

## 3. 四类设备在「扫码 → 详情 → 下单页」的分流（high）

`LockingAct.createObserver$lambda$7$lambda$6`（设备详情与 SKU 都拿到之后）：

| categoryCode | 目标页 | 关键参数 |
| --- | --- | --- |
| `04` 饮水机 | `AfterPayUseAct`（后付费下单页）；若 `afterQueryState=true` 则先 `waterSync(skuId)` 续接当前会话 | goodsId, shopId, isOffline, name, tradeMain, skus, categoryCode, orgId, imei, announcement, flowmeter |
| `08` 淋浴 | `AfterPayUseAct`；`afterQueryState=true` 时先 `showerSync(skuId)` | 同上 |
| `00` 洗衣机 / `01` 洗鞋机 | `WashSkuAct`（SKU 选择页） | skus JSON, shopId, goodsId, orgId, imei, categoryCode, announcement |
| `02` 烘干机 | `DryerSkuNewAct` | skus JSON, shopId, goodsId, orgId, imei, announcement |
| `03` 吹风机 | `HairGoodsSkuNewAct` | skus JSON, shopId, goodsId, orgId, imei, stockType, announcement |
| `05` 充电桩 | `WebViewAct` 打开 `C.CHARGE_H5`（或 `CHARGE_H5_PULSE`；`chargeType==2` → `CHARGE_FOUR_WHEEL_H5*`）+ goodsId | token/goodsId 拼在 H5 URL |
| `11` 空调 | `WebViewAct` 打开 `String.format(C.LEASE_AIRCON_H5, token, goodsId)` | 租赁空调 H5 |
| 其它 | `toast("暂不支持此设备")` 并结束 | — |

SKU 为空时：`DeviceFaultAct`，文案「无可下单程序，请联系商家处理启动」，故障码传 `4111`。

---

## 4. 洗烘「如何区分 / 如何组合」

### 4.1 区分（high）

- 洗衣与烘干是**两个 categoryCode（`00` / `02`）、两套 SKU 页面**（`WashSkuAct` / `DryerSkuNewAct`），互不复用。
- 设备详情、状态码、下单接口对两者一致（同一 `goods/normal/details` + `trade/create`），差异只在 SKU 页面与可选 `machineFunction`。

### 4.2 组合（medium，字段+接口交叉推断）

组合不是「一个设备既有洗又有烘」，而是**同一笔交易下的附加订单（attach / combine）**：

| 接口 | 方法 | 作用 |
| --- | --- | --- |
| `goods/attachList/v3` | `attachList` | 取「可附加购买」项（`AttachItem`：goodsId、skuId、categoryCode、price、tags…） |
| `goods/attachList/v2` | `attachListV2` | 旧版（仍保留） |
| `trade/combine/detail` | `attachOrderDetails` | 组合订单详情（`AttachOrder`） |
| `trade/combine/cancel` / `trade/combine/hidden` | `attachOrderCancel` / `attachOrderHidden` | 取消/隐藏组合单 |

订单/详情实体中的组合痕迹：`OrderItemBean.combineNo`、`OrderDetailsBean.combineNo`、`tradeOrderItem[]`、`OrderDetailsBean.tradeOrderItem[]`（`TradeOrderItem.compleTime` 等）。
`AttachItem` 字段：`categoryCode`、`categoryId`、`categoryName`、`description`、`extValue`、`feature`、`goodsId`、`goodsType`、`name`、`orgId`、`positionId`、`price`、`skuId`、`skuMisc`、`tags`。

> 结论表述：**洗衣与烘干在客户端是并列的两个设备类型；「洗烘组合」体现为同一 `combineNo` 下的附加订单（洗完可续烘），由 `goods/attachList/v3` 拉取可附加项、`trade/combine/*` 管理。** 具体「洗完自动转烘」的服务端编排本包内无客户端逻辑，属 unknown。

### 4.3 蓝牙（离线）通道（high，但仅客户端侧）

- 相关接口：`goods/ble/shower/unlock`、`goods/ble/water/unlock`、`machine/encryption/cmd`、`machine/msg/sync`、`machine/bluetooth/report`。
- BLE UUID（`com.qiekj.user.manager.C`）：
  - SERVICE：`EDFEC62E-9910-0BAC-5241-D8BDA6932A2F`
  - NOTIFY：`6C290D2E-1C03-ACA1-AB48-A9B908BAE79E`
  - WRITE：`772AE377-B3D2-4F8E-4042-5481D1E0098C`
- `isBluetooth==1` 且 `deviceErrorCode=="4204"`（离线）时，`LockingAct` 置 `isOffline=true` 继续走蓝牙下单（`createObserver$lambda$3`）；命令下发见 03 §5。

---

## 5. 脱敏夹具

- `fixtures/qr-samples.txt`：各类二维码/条码样例（全部占位值）。
- `fixtures/device-category-codes.json`：类型码表（含 confidence / evidence）。
- `fixtures/scan-v2.sample.json`：`goods/scan/v2` 响应结构样例（字段取自 `ScanV2Bean`，值全部占位）。

## 6. 未验证 / 未知

1. `NQT/IMEI/SN` 三类码的服务端校验规则（长度、校验位）——客户端只做非空判断。
2. `ScanV2Bean.type` / `mpPositionType` / `shopWhitelist` 的取值语义未在已抽样代码中出现消费点（unknown）。
3. `categoryCode=09`（投放器）与 `1001/1002/1003`（耗材）的下单入口未定位到客户端调用链。
4. `DeviceStartupAct` 对 `categoryCode=00/01/02` 会额外请求「微信洗衣官方号订阅状态」（`wechat/laundry/official/subscribe/status`），其业务含义未验证。

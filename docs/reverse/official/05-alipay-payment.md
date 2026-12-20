# 05 · 支付宝支付：普通支付与免密/代扣的完整客户端调用链

> 目标：把「谁调用下单接口、返回什么、Alipay SDK 类/方法、签约入口、结果由谁确认」逐环写清。
> 约束：只记录**以用户本人已有授权正常调用**的路径；不构造绕过支付确认的手段；`ALI_APP_ID`、`appSecret`、签约串中的敏感字段一律打码。

---

## 1. 总览（普通支付）

```
① trade/preview/v4        报价预览      → OrderPayPreview
② trade/create            创建交易      → OrderCreate{orderId, tradeNo, tradeType}
③ payChannelRoute/prePay  收银台渠道    → PayChannelRoute[]（可选）
   pay/ticket/getAvailablePayTypeList   → PayChannel[]（可选）
④ pay/unify/prePay        统一下单      → PrePay{gateway, prepayParam, payTypeList, exist, messageId}
⑤ AnXinPayExtKt.startAnXinPay(activity, channel, prepayParam, …)
      ├─ channel=="AliPay" 或 prepayParam.startsWith("alipay_sdk=")
      │     → AliSdkExtKt.alipay(ctx, orderInfo=prepayParam) 
      │       → new PayTask(activity).payV2(orderInfo, true)      ← 支付宝 SDK
      ├─ channel=="WxPay" → WechatSdkKt.wechatPay(...)
      └─ prepayParam.startsWith("http") → WebViewAct 打开该 URL（H5 收银台/其他渠道）
⑥ PayResult.resultStatus
      "9000" → toast「支付成功」 + 回调 true
      其它   → 回调 false（用户取消/失败）
⑦ 结果确认（服务端为准）：
      PayStateVm.queryPayStatus(orderNo, payType) → POST order/pay_status → Boolean
      或 order/sync（订单同步）；设备启动走 03 的解锁链路
```

---

## 2. 逐环细节

### ① 报价预览 `trade/preview/v4`（`OrderPayPreviewVm.orderPreview`）

- 请求体：`promotions`（已选优惠串）、`items`（SKU/数量串）、`isAutoSelectPromotion`。
- 返回 `OrderPayPreview{ originPrice, realPrice, discountPrice, items[], promotions[], purchasablePromotions[], tradeType }`。
- 用途：收银台展示与优惠计算；`realPrice` 会作为 `payPrice` 传给渠道查询。

### ② 创建交易 `trade/create`（`OrderPayPreviewVm.createOrder` / `TzjStartVm.start`）

- **必须头**：`imei`、`categoryCode`、`lat`、`lng`（`@Header` 四个参数，且参与 `orderRiskSign`，见 01 §2.2）。
- 请求体：`promotions`、`items`，并按场景追加 `appointOrderId`、`suishoubuItems`、`shippingAddressId`、`valueCouponPackChecked`。
- 返回 `OrderCreate{ orderId, tradeNo, tradeType }`。
- **关键映射（high）**：后续所有「`orderNo`」参数取 **`tradeNo`**；`orderId` 单独传给支付状态页（`OrderPayPreviewAct`：`payModeFragment.appPay(realPrice, orderCreate.getTradeNo())`、`Pair("orderNo", value.getTradeNo())`）。

### ③ 收银台渠道（可选）

| 接口 | 方法 | 参数 | 返回 |
| --- | --- | --- | --- |
| `payChannelRoute/prePay` | `getPrePayChannel` | `imei`、`goodsId`、`hitAd`、`payPrice`、`useTicket`、`shopId`、`combineOrderStatus`、`confirmSelectedStatus`、[`payType`] | `ArrayList<PayChannelRoute>` |
| `pay/ticket/getAvailablePayTypeList` | `availablePayType` | 订单相关 | `ArrayList<PayChannel>` |
| `payChannelRoute/afterPay`、`/againPay`、`/addUserAfterPayChannel` | `afterPayChannel` 等 | `shopId`、`method`、`paymentScene="1"` 等 | 渠道路由 |

渠道结果字段（`PayChannelRoute`/`PayChannel`/`PaymentModel`）：渠道码（见 §4）、名称、图标、是否默认、优惠文案。

### ④ 统一下单 `pay/unify/prePay`（`PayModeVm.prePay`）

```
PayModeVm.prePay(orderNo=tradeNo, payType, outVoucherId, againFlag, loading, thirdChannel, channelDiscountToken)
body: orderNo, payType, againFlag, [outVoucherId], [thirdChannel], [channelDiscountToken]
返回 PrePay{ exist:boolean, gateway:String, messageId:String, prepayParam:String, payTypeList:ArrayList<Integer> }
```

- `gateway`：渠道标识（与 `AnXinPay.CHANNEL_ALIPAY=="AliPay"` / `CHANNEL_WECHAT=="WxPay"` 对应）。
- `prepayParam`：**真正交给 SDK 的支付串**。支付宝为 `orderInfo`（`alipay_sdk=` 前缀形式或裸串），微信为 JSON（`partnerid/prepayid/noncestr/timestamp/paySign`，见 `WechatPayParam`）。
- `exist=true`：该订单已存在支付单（可再次拉起）。
- `payTypeList`：可用于本单的支付方式（§4 的 type 值）。

钱包支付：`pay/unify/pay`（`walletPay`）body `{orderNo, payType=2(WALLET)}` → `Pay{orderId, orderNo}`；余额不足时另有 `pay/preBalance`、`pay/withBalance`。

### ⑤ 拉起支付宝 SDK（`com.qiekj.user.extensions.AliSdkExtKt`）

| 方法 | SDK 调用 | 说明 |
| --- | --- | --- |
| `alipay(Activity, orderInfo, Function1<Boolean,Unit>)` | `new PayTask(activity).payV2(orderInfo, true)`（**子线程**，`Handler` 回主线程） | 普通支付；`resultStatus=="9000"` → `LoggerUtils.event(PAY_ALIPAY_SUC)` + toast「支付成功」+ `true` |
| `alipayWithStatus(Activity, orderInfo, Function1<String,Unit>)` | 同上，但把 `resultStatus` 原样回调 | 券包支付（`CouponPackViewModel.payWithAlipay`）使用 |
| `aliAuthLogin(Activity, authInfo)` | `new AuthTask(activity).authV2(authInfo, true)` | 支付宝**授权登录/绑定**（非支付） |
| `openAuthScheme(Activity)` | `new OpenAuthTask(act).execute("__alipaysdkdemo__", BizType.AccountAuth, {"url": "https://authweb.alipay.com/auth?auth_type=PURE_OAUTH_SDK&app_id=<REDACTED_APP_ID>&scope=auth_user&state=init"}, cb, true)` | 授权（AccountAuth） |
| `jumpBypassPassword(Activity, params)` | `new OpenAuthTask(act).execute("__alipaysdkdemo__", BizType.Deduct, {"sign_params": params}, cb, true)` | **免密/代扣签约**（Deduct） |

- 常量：`AliSdkExtKt.ALI_APP_ID = "2019…（打码）"`。
- `PayResult`（`com.qiekj.user.entity.scan.PayResult`）包装 SDK 返回 `Map`：读取 `resultStatus`；`9000` 为成功。
- 支付结果**只影响 UI 与后续查询触发**，不改写订单状态。

### ⑥ 结果确认（服务端）

| 环节 | 类/方法 | 接口 | 说明 |
| --- | --- | --- | --- |
| 客户端查询 | `PayStateVm.queryPayStatus(orderNo, payType)` | `order/pay_status` | 返回 `Boolean`；`orderNo`=tradeNo |
| 订单同步 | `PayStateVm`/`DeviceStartupVm` | `order/sync` | `OrderSync{code,messageId}` |
| 设备启动 | `DeviceStartupVm.showerUnlock/waterBleUnlock/orderStart` | 03 §5 | 支付成功后才发起 |
| 后付费入账 | `DeviceStartupVm.afterPay(identify)` | `order/afterPay/creating` | 会话结束按量生成待支付单 |
| 服务端回调 | —（客户端无） | — | 以支付宝异步通知为准，客户端不具备确认权 |

---

## 3. 免密支付 / 代扣（签约）链路

### 3.1 状态查询与签约入口

| 步骤 | 类/方法 | 接口 | 参数 | 返回 |
| --- | --- | --- | --- | --- |
| 是否已签约 | `ScanCodeVm.aliSign` / `CardPackageViewModel.aliSign` / `HairViewModel.aliSign` / `PasswordViewModel.aliSign` | `alipay/isSign` | 由调用方组装（通常为空 Map） | `Boolean` |
| 取签约串（通用） | `ScanCodeVm.signUrl` | `alipay/signUrl` | 空/订单相关 | `SingUrl{ url:String, signType:int }` |
| 取签约串（定向，后付费） | `AfterPayVm.aliSignUrl(tradeMain)` | `alipay/signUrl/pinpoint` | `tradeMain` | `SingUrl` |
| 取签约串（周期扣款，会员） | `PgVipVm.getVipSignUrl` | `alipay/periodicDeductSignUrl` | 会员套餐相关 | `SingUrl` |
| 签约详情 | `PgVipVm.getSignDetail` | `alipay/signDetail` | — | `VipSignDetail` |
| 协议/加密 | `ApiService.hzEncrypt` | `alipay/encrypt/agreement` | — | — |

### 3.2 拉起签约（`OpenAuthTask`，Deduct）

`HomeScanCodeAct.createObserver$lambda$23(SingUrl)`：

```java
String params = singUrl.getUrl().substring(singUrl.getUrl().indexOf('?') + 1);
AliSdkExtKt.jumpBypassPassword(activity, params);
  → new OpenAuthTask(act).execute("__alipaysdkdemo__", OpenAuthTask.BizType.Deduct,
        mapOf("sign_params" to params), callback, true)
```

- 只取签约 URL 的 **query 部分**作为 `sign_params`；回调仅打日志（`Log.e("AliBypassPwd", …)`），签约是否成功由服务端 `alipay/isSign` 复核。
- 扫码卡号（`qeykid`/裸 8 位）路径：`aliSign()` → `true` 则 `cardCheck(cardNo)`（`cloud/card/check`）→ 绑卡对话框 → `cardBind`（`cloud/card/bind`）；`false` 则先弹「授权开通免密支付」→ `signUrl()` → 上述 `OpenAuthTask`。

### 3.3 免密支付的下单差异

- 普通支付 `payType=13`（`ALIPAY`）；**免密支付 `payType=15`**（`ALIPAY_NOT_PASSWORD`）。
- 后付费页 `AfterPayUseAct` 初始化 `PaymentAdapter(PayTypeEnum.ALIPAY_NOT_PASSWORD.getType())`——即后付费默认按免密渠道拉起；
- `AfterPayVm.setAfterPayChannel(method)`：若 `method == PromotionTypeEnum.MARKETING_MSYQ.getType()`，把 `method` 改写为 `15`，再调 `payChannelRoute/afterPay`（`paymentScene="1"`）。
- 后付费支付同样走 `pay/unify/prePay`（`payType=15`）→ `prepayParam` → `PayTask.payV2`；差别在支付宝侧的「免密代扣」协议已在签约时建立，用户无需再次输入密码。

### 3.4 与支付宝小程序/客户的边界

- 扫码结果可要求跳支付宝：`jumpToAlipayFlag2` → `alipayqr://platformapi/startapp?saId=10000007`；`jumpToDevicePageFlag` → `alipays://platformapi/startapp?appId=2018072460764274&page=pages/skipNew/skipNew&query=…`（03/02 已述）。
- `machine/jumpAlipayMp`：设备页跳转支付宝小程序的服务端入口（参数未展开，unknown）。

---

## 4. 支付方式码（`com.qiekj.user.p003enum.PayTypeEnum`，源码直读）

| type | 枚举 | 名称 |
| --- | --- | --- |
| 13 | `ALIPAY` | 支付宝 |
| 15 | `ALIPAY_NOT_PASSWORD` | 支付宝免密 |
| 2 | `WALLET` | 钱包（余额） |
| 32 | `WECHAT` | 微信 |
| 63 | `CMB_PAY` | 招商银行 |
| 52 | `CUP_PAY` | 银联支付 |
| 53 | `CUP_UNIONPAY` | 云闪付无感支付 |
| 54 | `CUP_BOCOM` | 银联支付·交通银行 |
| 55 | `CUP_ICBC` | 银联支付·工商银行 |
| 91 | `ABC_MOBILE_PAY` | 农行掌银 |
| 33 | `WZ_PAY` | 微众银行 |
| 103 | `POST_ALIPAY` | 后付·支付宝 |
| 203 | `POST_WECHAT` | 后付·微信 |
| 1401 | `MINGGUO_PAY` | 明果一卡通 |
| 1501 | `ONE_CARD` | 一卡通 |
| 2101 | `DOUYIN_PAY` | 抖音支付 |
| `AMapException.CODE_AMAP_ENGINE_RESPONSE_DATA_ERROR` | `ZY_PAY` | 正元支付（常量引用，数值未取） |
| `ReportUtil.EXCEPTION_CODE_SERVERAUTHCLIENSCODE` | `DOUYIN_NPP_PAY` | 抖音先享后付（常量引用，数值未取） |

---

## 5. 参数与角色对照表

| 参数 | 出现位置 | 角色 |
| --- | --- | --- |
| `imei` | `trade/create` 头、`prePay` 体、`goods/*/unlock` 头 | 设备标识（同时参与风控签名） |
| `categoryCode` | 头 / 体 | 设备类型（02 §2） |
| `lat` / `lng` | 头 | 定位，参与 `orderRiskSign` |
| `items` / `promotions` | 预览、创建 | SKU 与优惠选择串 |
| `payPrice` | 渠道查询 | 实付金额（字符串，元） |
| `useTicket` | 渠道查询 | 是否用券 |
| `shopId` / `orgId` / `goodsId` | 全链路 | 门店/机构/设备主键 |
| `orderNo` | `prePay`/`pay_status`/`afterPay/creating` | **= tradeNo** |
| `payType` | `prePay`/`pay_status`/`walletPay` | §4 的 type |
| `outVoucherId` / `thirdChannel` / `channelDiscountToken` | `prePay` | 外部券、三方渠道、渠道优惠令牌 |
| `againFlag` | `prePay` | 重复支付/再次支付标记 |
| `gateway` / `prepayParam` / `payTypeList` / `exist` / `messageId` | `PrePay` 响应 | 渠道与支付串 |
| `sign_params` | `OpenAuthTask(Deduct)` | 签约参数（由 `signUrl` 返回 URL 的 query 部分） |
| `tradeMain` | `signUrl/pinpoint` | 主交易类型（定向免密） |

---

## 6. 安全与合规边界（仅记录事实）

1. 客户端没有「本地置为已支付」的路径：`PayTask` 结果只驱动提示与后续查询，订单状态以 `order/pay_status`/`order/sync`/服务端异步通知为准。
2. 免密签约必须经过支付宝 `OpenAuthTask` 的用户确认界面；本报告不提供任何跳过该确认的做法。
3. `ALI_APP_ID`、`appSecret`、`LOCATION_SECRET`、`_appid`、云验证 SDK 凭据均已在报告中打码；`appSecret` 参与签名，属敏感凭据。
4. 复刻端若需支付，应使用**用户本人已授权的支付宝账户**走同样的 `signUrl → OpenAuthTask` 与 `prePay → PayTask` 流程；不要伪造 `prepayParam`（其签名由服务端与支付宝共同校验）。

---

## 7. 证据

| 结论 | 证据位置 |
| --- | --- |
| 支付串分发与 SDK 调用 | `extensions/AnXinPayExtKt.java`、`extensions/AliSdkExtKt.java`、`extensions/AnXinPay.java` |
| 统一下单参数 | `viewmodel/PayModeVm.java`（`prePay`、`walletPay`、`getPrePayChannel`） |
| 创建交易与 tradeNo→orderNo | `ui/activity/scan/OrderPayPreviewAct.java:2049/2067/4384`、`entity/scan/OrderCreate.java` |
| 结果查询 | `viewmodel/PayStateVm.java`（`queryPayStatus`） |
| 免密签约 | `ui/activity/scan/HomeScanCodeAct.java:551-556`、`viewmodel/ScanCodeVm.java`、`viewmodel/AfterPayVm.java`（`aliSignUrl`、`setAfterPayChannel`） |
| 支付方式码 | `p003enum/PayTypeEnum.java` |
| 券包支付 | `viewmodel/CouponPackViewModel.java:462`（`alipayWithStatus`） |
| 支付宝 appId（打码） | `AliSdkExtKt.ALI_APP_ID` |

## 8. 未验证 / 未知

1. `SingUrl.signType` 的取值语义（0/1/… 对应何种签约方案）未在客户端分支中出现。
2. `alipay/encrypt/agreement`（`hzEncrypt`）与「协议号」的对应关系未闭合。
3. `prepayParam` 的 `alipay_sdk=` 前缀在何种渠道下返回（代码只做前缀判断）。
4. `wechat/laundry/official/subscribe/status` 与免密扣款的关系（仅见调用，无分支消费）。
5. 服务端异步通知与 `order/pay_status` 的最终一致性窗口（需运行期验证）。

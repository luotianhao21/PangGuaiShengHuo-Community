# 05 · 支付宝调用（社区版）

> 本节只记录**正常用户授权流程**下的调用方式。不复制任何生产密钥，不伪造支付成功，不提供绕过风控的手段。
> 所有示例值为占位符。

## 1. 结论

社区版**没有自研支付协议**，完全复用**支付宝官方 Android SDK（alipaysdk）**：

| 通道 | 组件（Manifest 中真实声明） | 用途 |
|---|---|---|
| 普通收银台 | `com.alipay.sdk.app.PayTask`（`payV2`）+ `H5PayActivity` | 用服务端下发的 `prepayParam` 唤起支付宝付款 |
| H5 收银台 | `H5PayActivity` + SDK 内置 `WebViewClient`（`alipayjsbridge://` 桥） | 无支付宝客户端时走 H5 |
| 授权 | `com.alipay.sdk.app.AuthTask` + `H5AuthActivity` / `H5OpenAuthActivity` | 获取 `auth_code`（用于免密/代扣签约） |
| 免密/预授权入口 | `APayEntranceActivity`（`ap_order_info`/`ap_session`/`ap_local_info`/`ap_target_packagename`） | 支付宝"免密支付/预授权"直达页 |
| 结果回传 | `PayResultActivity`（`singleInstance`）、`AlipayResultActivity`（`singleTask`） | SDK 内部结果回跳，`orderSuffix` 关联原请求 |

**【观察】** Manifest `queries` 只声明 4 个支付宝包名 + `tbopen` scheme
（`com.eg.android.AlipayGphone`、`...AlipayGphoneRC`、`hk.alipay.wallet`、`hk.alipay.walletRC`）
→ 客户端只探测"是否装了支付宝（含港版/RC 版）"，没有任何其他支付渠道。

---

## 2. 服务端如何下发支付参数

**【观察】** App 自有模型（未混淆，`toString` 可证）：

```java
PrePayResponse(code, msg, data)
PrePayResponse$Data(exist, messageId, gateway, prepayParam)

CreateTradeResponse(code, msg, data)
CreateTradeResponse$Data(tradeType, tradeNo, orderId)

PayResult(resultStatus, result, memo)
```

**【推断】** 完整链路：

```
goods/scan/v2            → 设备
goods/normal/skus        → 选项目/价格（skuId）
trade/create             → orderId / tradeNo / tradeType
pay/unify/prePay         → prepayParam（＝支付宝 orderString/预支付串）+ gateway + exist
        │
        ├─ gateway/exist 指示走哪种通道（推断）
        ▼
PayTask.payV2(prepayParam)  或  AuthTask（免密签约/授权）
        ▼
onActivityResult / Message → 解析 JSON → PayResult(resultStatus, result, memo)
```

- `PrePayResponse$Data.exist`：推断为"该订单是否已存在预支付单"（防重复下单）
- `PrePayResponse$Data.messageId`：与 `message/index/list` 的 `message.id` 同域（推断：支付后消息通知）
- `PrePayResponse$Data.gateway`：推断为通道/网关标识（决定 PayTask 还是 AuthTask，**未知**具体取值）

**【观察】** `pay/unify/prePay` 的方法原型 `(String, int, String)`
→ 推断为 `(orderId 或 tradeNo, payChannel:int, token)`，`payChannel` 的 1=支付宝 之类，**未知**。

---

## 3. 客户端侧的支付结果处理

**【观察】** 类 `com.srap.wash.obf.ᛱᛱᤝᛴᲁ#handleMessage`（Handler）常量：

```
pay: 
Pay
AssertionError (GSON 2.10.1): 
JSON document was not fully consumed.
支付成功
支付失败
```

→ SDK 的 `PayTask.payV2(..., true)` 通过 `Message.obj` 回传 **JSON 字符串**，
App 用 **Gson 2.10.1** 解析成 `PayResult(resultStatus, result, memo)` 再判成功/失败。

**【观察】** 类 `com.srap.wash.obf.ᛱᛱᲀᛷᲁ#ᛱᛱᛱᛱᛴ` 是"结果码 → 用户提示"映射表，常量集合：

```
支付结果确认中   支付未完成   用户取消   重复请求
参数错误        网络连接异常   系统繁忙，请稍后再试   处理成功
```

**【推断｜中等置信】** 这组文案与支付宝 `resultStatus` 标准语义一一对应：

| `resultStatus` | 文案 |
|---|---|
| `9000` | 支付成功（`支付成功` 来自 `handleMessage`） |
| `8000` / `6004` | `支付结果确认中` |
| `4000` | `支付失败` |
| `6001` | `用户取消` |
| `6002` | `网络连接异常` |
| `5000` | `重复请求` |
| `4001` | `参数错误` |
| 其他 | `系统繁忙，请稍后再试` |
| — | `处理成功`（可能是本地流程成功态，非 SDK 码） |

> **注意**：上表是"文案集合 + 支付宝标准语义"推出的对应关系，**字节码里未见到显式整数常量表**。
> 使用前必须用真实沙箱回调验证（官方文档的码表是公开的，但本包的实际分支未还原）。

---

## 4. 免密支付 / 代扣（"免密"能力）

社区版**包含免密所需的全套 SDK 组件与 token 处理**，但触发权在服务端。

**【观察 1｜SDK 的 trade_token 处理被保留】**

```
com.alipay.sdk.app.PayTask#fetchTradeToken      → pref_trade_token / trade_token / trade_token="
com.srap.wash.obf.ᛱᛲᛸᛶᛷ#ᛱᛱᛱᛱᛶ          → trade_token=" ... trade_token= ... result={ ... }
```

`trade_token` 是支付宝"免密支付/协议代扣"链路里的签约凭证；`pref_trade_token` 是本地持久化键名。
**结论（观察）**：这一路径在包内是**完整可用的 SDK 代码**，不是空壳。

**【观察 2｜免密直达页被声明】**

```
com.alipay.sdk.app.APayEntranceActivity
intent extras: ap_order_info, ap_target_packagename, ap_session, ap_local_info
日志: PgBindStarting / PgBindPay / PgWltVer / BSAStart / BSADone- / bind_pay / ts_bend / ts_pay
```

`bind_pay` / `PgBindPay` 是支付宝钱包**免密签约+支付**的内部埋点，说明该入口用于"绑定并支付"。

**【观察 3｜授权页】**

```
com.alipay.sdk.app.H5OpenAuthActivity（screenOrientation=behind, adjustResize）
com.alipay.sdk.app.H5AuthActivity
com.alipay.sdk.app.AuthTask  （含文案 去支付宝授权）
com.alipay.sdk.app.PayTask   （含文案 去支付宝付款）
```

→ **App 同时具备"付款"和"授权"两个入口文案**，即产品上区分了"直接付款"与"先授权（签约免密）再付款"。

**【推断】** `PrePayResponse.data.gateway` / `exist` 决定走哪条：
`gateway` 指示 `alipay`（PayTask）还是 `alipay_auth`（AuthTask/APayEntrance）；`exist=true` 时直接复用已有预支付单。

**【未知】** 服务端 `gateway` 的取值枚举；是否需要 `auth_code` 二次换取 `trade_token`（包内 `AuthTask` 存在但调用点未定位）。

---

## 5. 与"官方版"的差异（本次只给社区版证据）

| 维度 | 社区版（本次观察） | 官方版（待官方版报告） |
|---|---|---|
| 支付 SDK | 官方 alipaysdk（`PayTask`/`AuthTask`/`APayEntranceActivity` 全在） | 待取证 |
| 支付入口收敛 | 仅 `trade/create → pay/unify/prePay → PayTask` 一条链 | 待取证 |
| 自建收银台 | **无** | 待取证 |
| 免密/代扣 | SDK 组件齐全，`trade_token` 处理完整 | 待取证 |
| 其他支付渠道（微信/银联） | **无**（queries 只有支付宝） | 待取证 |
| 支付结果解析 | Gson → `PayResult(resultStatus, result, memo)` | 待取证 |

**可用于两侧对齐的强锚点**：社区版签名头 `Version: 1.60.3`、`appSecret` 常量形态、
`IElecBillNetworkRepo` / `ElecBillModule` 的原始类名（保留在 Kotlin 空断言文案里）。
官方版若出现同名类/同版本号，即可确认同源。

---

## 6. 安全与合规注记

- **不做**：伪造 `prepayParam`、复用他人 `trade_token`、绕过 `resultStatus` 判定的"假成功"。
- **必须做**：支付结果以**服务端订单状态**为准（`order/detail` 的 `orderStatus`），
  客户端 `resultStatus` 只用于即时提示——社区版这一点从 `支付结果确认中` 文案可反证（它承认存在"结果待确认"态）。
- 客户端硬编码 `appSecret` 属真实缺陷：任何人可提取并伪造 API 签名（详见 01 §3.3）。
  新客户端若要复用该 API，**必须**把签名下沉到自己的服务端（或申请独立密钥），**不得**把同一密钥再打进入新包。

# 官方版 APK 逆向总览（胖乖生活 / com.qiekj.user）

> 写域：`docs/reverse/official/**`、`.work/re/official/**`。本文所有结论均来自**只读**静态分析：原始 APK 未被修改、未被安装运行；未执行任何真实支付；密钥/令牌/手机号/订单号等一律打码。
> 目标 APK：`E:\ProjectData\Deepseek-Harness\PangGuai\胖乖生活 - 官方版.apk`
> SHA-256：`c08e572c14c8d9c93a4313305d2b9a2899db2943c1058e8b9b5eba081855ee03`（实测复核一致）

---

## 1. 目标身份（静态观察）

| 项 | 值 | 证据 |
| --- | --- | --- |
| 包名 | `com.qiekj.user` | `inspect_android_package`（REA，ev_fdc34f4e…4d4a3） |
| versionName / Code | `1.152.0` / `403` | 同上；`BuildConfig.VERSION_NAME/VERSION_CODE` |
| minSdk / targetSdk | 24 / 30 | manifest |
| JADX 顶层类数 | 62 954；DEX 方法条目 647 439（13 个 `classes*.dex`） | `inspect_android_package`；本地 DEX 解析 `.work/re/official/classes.tsv`、`methods.tsv` |
| 资源数 | 7 661 | 同上 |
| 加固/壳迹象 | 未见整体加固；代码为 R8 混淆后的正常 DEX，业务包名 `com.qiekj.user.*` 完整保留 | 本地类清单 |

---

## 2. 网络层骨架（先看这里，后面所有接口都依赖它）

```
UI(Activity/Fragment) → ViewModel(async) → NetworkApiKt.getUserService()/getQeService()
   → Retrofit(ApiService) → OkHttp(HeadInterceptor → BusinessErrorReportInterceptor
      → FliggyCouponInterceptor → LogInterceptor) → https://userapi.qiekj.com/
```

- 客户端框架为定制版 `me.qiekj.jetpackmvvm`；`com.qiekj.user.http.NetworkApi` 继承 `BaseNetworkApi`，用 Kotlin Serialization 作 Converter（`KotlinSerializationConverterFactory`，`ignoreUnknownKeys/lenient` 全开）。
- 全部业务接口集中在 `com.qiekj.user.http.ApiService`（309 个注解方法）、`StarsApi`（本地生活/社区，base `https://stars.qiekj.com/`）、`DisApiService`（4 个方法，实际未被调用）。
- Base URL（`com.qiekj.user.BuildConfig`）：
  - `HOST_URL = https://userapi.qiekj.com/`（主业务）
  - `LOCAL_LIFE_HOST = https://stars.qiekj.com/`
  - `MALL_HOST_URL = https://qemyapi.qiekj.com/`
  - `H5_HOST = https://h5.qiekj.com/`、`H5_USER_HOST = https://h5user.qiekj.com/`
  - `AI_API_HOST = https://ai-api.qiekj.com/`、`IM_SERVER_HOST = imserver.qiekj.com`
  - 调试残留：`http://yapi.qiekj.com/mock/11/`（`NetworkApiKt.getYApiService`）、`APP_SERVER_ADDRESS = http://192.168.10.25:8888`
- 请求统一为 `application/x-www-form-urlencoded`，`@FieldMap Map<String,String>` + `token` 由拦截器追加进 body；GET 接口显式带 `@Query("token")`。

详见 [01-identity-auth.md](01-identity-auth.md)。

---

## 3. 关键结论速览

| 主题 | 结论（一句话） | 证据 |
| --- | --- | --- |
| 令牌 | 登陆 token 存 MMKV 键 `token`，请求头 `Authorization` 与 body `token` 双通道下发；**没有 refresh 接口**（309 个接口中无 refresh/refreshToken），失效由业务 code+msg 回落登录 | `CacheUtil`、`HeadInterceptor`、`api_endpoints.tsv` |
| 签名 | `sign = SHA-256("appSecret=<K>&channel=android_app&timestamp=<ms>&token=<T>&version=<ver>&<encodedPath>")`；对 `/goods/shower/unlock`、`/goods/water/unlock`、`/trade/create` 额外追加 `orderRiskSign`（另一密钥 + categoryCode/imei/lat/lng） | `HeadInterceptor.intercept` |
| 二维码 | 二维码/条码内容先按 `?` 后 query 解析：`NQT` / `IMEI` / `SN` / `qeykid`；裸 8 位或 `qeykid` 走「每 2 字符倒序」得到卡号；其余按前缀路由（H5、`lease/shared`、`baiduAdx/promotion`、`tokenCoin/refundApply`） | `HomeScanCodeAct.scanCodeResult`、`ComUtils.URLRequest` |
| 四类设备 | 由 `categoryCode` 判定：`00` 洗衣机、`02` 烘干机、`03` 吹风机、`04` 饮水机、`08` 淋浴；另有 `01` 洗鞋机、`05` 充电桩、`09` 投放器、`11` 空调、`1001/1002/1003` 耗材 | `GoodsTypeEnum` |
| 洗烘区分/组合 | 洗衣与烘干是**两个独立 categoryCode 与独立商品**；「洗+烘」通过 `trade/combine/*` + `goods/attachList/v3`（附加订单）组合，订单侧字段 `combineNo`、`tradeOrderItem[]`（组合方式为推断，medium） | `ApiService`、`AttachItem`/`OrderItemBean` |
| 设备可用性 | 设备详情 `goods/normal/details` 返回 `deviceErrorCode`：空=可用、`2` 工作中、`7` 已预约、`4204` 离线、`4107` 故障、`4111` 停用、`4000` 未绑定、`5023` 非营业时间、`-100` 连接超时 | `LockingAct.createObserver$lambda$3` |
| 剩余时间 | 来源是**服务端订单时间**（`OrderDetailsBean.completeTime` / `tradeOrderItem[0].compleTime`，`yyyy-MM-dd HH:mm:ss`），客户端只做本地倒计时（`mm:ss`）；运行期用水/淋浴靠 `goods/water|shower/sync` 轮询 | `DeviceStartupAct.startSuccess`、`DeviceStartupVm.waterSync` |
| 轮询 | 出水/淋浴 1.5 s 轮询 `goods/water|shower/sync`；启动命令 1 s 轮询 `machine/msg/sync`；`machine/device_is_start` 为一次性查询 | `DeviceStartupAct` |
| 订单状态 | `orderStatus`：0 未支付/待支付（5 分钟超时→已失效）、1 已失效、2 已支付（使用中）、3 已完成、4 退款中、5 已退款；退款单另有 1..10 的 `RefundDisplayState` | `OrderMyAdapter`、`OrderDetailsAct`、`RefundDisplayState` |
| 支付宝普通支付 | `trade/create` → `pay/unify/prePay`(返回 `prepayParam`) → `AliSdkExtKt.alipay()` → `new PayTask(activity).payV2(orderInfo,true)` → `resultStatus=9000` → 客户端再查 `order/pay_status`/`order/sync` 确认 | `AfterPayUseAct`/`PayModeVm`/`AliSdkExtKt`/`PayStateVm` |
| 支付宝免密/代扣 | `alipay/isSign` 查签约 → `alipay/signUrl`(+`/pinpoint`、`/periodicDeductSignUrl`) 取签约串 → `OpenAuthTask(BizType.Deduct, {"sign_params": …})` → 支付时 `payType=15`（支付宝免密）走同一 `prePay` 链路 | `ScanCodeVm.signUrl`、`AliSdkExtKt.jumpBypassPassword`、`PayTypeEnum` |
| 结果确认方 | **服务端最终确认**：客户端仅据 `PayTask` 返回码提示，随后 `order/pay_status`（`orderNo`+`payType`）或 `order/sync` 拉取服务端状态；不存在纯客户端改单路径 | `PayStateVm.queryPayStatus`、`OrderSync` |

---

## 4. 报告索引

| 文件 | 内容 |
| --- | --- |
| [01-identity-auth.md](01-identity-auth.md) | 网络层、请求头、签名、令牌生命周期、登录/注册/三方绑定、H5 与原生边界 |
| [02-qr-device-types.md](02-qr-device-types.md) | 二维码格式与解析、`goods/scan/v2`、`categoryCode` 全表、四类设备路由、洗烘组合 |
| [03-device-detail-status-invoke.md](03-device-detail-status-invoke.md) | 设备详情/调用页接口与字段、状态码映射、剩余时间、轮询、BLE 下发 |
| [04-orders.md](04-orders.md) | 订单列表/详情/分页、金额与退款字段、状态映射、旧接口与不可依赖项 |
| [05-alipay-payment.md](05-alipay-payment.md) | 普通支付与免密/代扣完整客户端调用链、参数角色、结果确认、Alipay SDK 类/方法 |
| [06-evidence-index.md](06-evidence-index.md) | 证据索引、复现命令、脱敏清单、覆盖与未知 |
| [findings.yaml](findings.yaml) | 机器可读：类型码/状态码/endpoint/字段/confidence/evidence |
| `fixtures/` | 脱敏 JSON/文本夹具（接口、类型码、状态码、二维码样例） |

---

## 5. 证据与置信度约定

- **静态观察（observed）**：直接来自反编译源码、字符串常量、DEX 注解（Retrofit 路径）、实体字段；可复现命令见 06。
- **推断（inferred）**：由调用顺序/UI 文案/字段组合推出，未在运行期验证（本任务不做运行期）。文中标注「推断」。
- **未验证/未知（unknown）**：需要运行期或服务端交互才能确认（例如服务端对 `NQT` 的具体校验规则、`categoryCode=1001` 耗材的下单路径）。
- 置信度：`high`＝源码直读；`medium`＝跨类交叉一致；`low`＝仅字符串/命名推断。

---

## 6. 已知未知（保留）

1. 服务端 `appSecret` / `LOCATION_SECRET` 明文与 `_appid`、`ALI_APP_ID`、云验证 SDK 凭据：**本报告一律打码**，不复制。
2. `goods/normal/details` 的 `remainTime`（int）语义未在 UI 中找到消费点（仅见优惠券 `remainTime`），可能面向饮水/淋浴之外的机型；标记 unknown。
3. `categoryCode=1001/1002/1003`（洗衣液/除菌液/柔顺剂）与 `09` 投放器的下单入口未在本次抽样代码中闭合（实体存在，调用点未定位）。
4. 支付渠道码 `1400/2103` 等以第三方常量引用（`AMapException`/`ReportUtil`）出现，未取到数值；见 05 表。
5. 未做运行期抓包，故 TLS 层、服务端返回样例、风控策略均为静态推断。

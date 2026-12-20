# 06 · 证据索引、复现方式、脱敏清单与覆盖

---

## 1. 目标物与工具身份

| 项 | 值 |
| --- | --- |
| APK | `E:\ProjectData\Deepseek-Harness\PangGuai\胖乖生活 - 官方版.apk` |
| SHA-256（实测复核） | `c08e572c14c8d9c93a4313305d2b9a2899db2943c1058e8b9b5eba081855ee03` |
| 包 / 版本 | `com.qiekj.user` / 1.152.0 (403) |
| REA Android Provider | `jadx-headless-mcp 0.8.0`（jar sha256 `4b9a01c23845c123c217840182d2b5f2c26a7ca20dec3d08810b310fc80a2372`），artifact sha256 见每次调用 |
| 本地反编译器 | 同一 jar 内 `jadx-core`，通过自建 `JadxDump` 驱动，输出到 `.work/re/official/src` |
| 本地 DEX 解析 | 自写 Python 解析器（见 §4） |

> 说明：REA 的 Android 工具每次调用都会重新装载 APK（约 25-50 s），因此**批量取证**改用本地 jadx-core 驱动；两者同一引擎/同一 APK 哈希，结论可交叉。REA 调用保留在下方 Evidence ID 里用于抽样校验。

---

## 2. REA 会话证据（可直接在 REA 会话内引用）

| 操作 | Evidence ID（view / parent） | 用途 |
| --- | --- | --- |
| `inspect_android_package` | `ev_fdc34f4eb1fd5e91c2284319cb333272023ccb63e69cf02e2183701aabf4d4a3`（parent `ev_0da5e66904d6265e4d87d5c0b13e3a5af51f1d06b347b80e79543e4cb1e325e3`） | 包名/版本/权限/组件/类数 62 954 |
| `inspect_android_class` `NetworkApi` | `ev_b745ee14d6e006f4c19676db9868920a35dc6751df5f999319407a10d7f88330`（parent `ev_ddfe02e63c1cf33ed3b44c86d1530a15168cd035e8a72f067512983f6f62deb8`） | 12 方法/4 字段 |
| `inspect_android_class` `SignInterceptor` | `ev_e9adba70cc8bf928c073e428c3c379776c07340ba6a6dada0cfa8baacc778563` | 3 方法（`getSign`/`intercept`） |
| `inspect_android_method` `NetworkApi.setRetrofitBuilder` | `ev_b79b3521b96bb57a9c046d48d461327fc30fb0a67f00b4e004e784e27cfadfd0`（parent `ev_d2e6ba38feb31fec1dc5bc1a8ede916c8d0e94bd1cddd2becafda73429f9332b`） | KotlinSerialization Converter |
| `inspect_android_method` `HeadInterceptor.intercept` | `ev_022d50c8b2764843133b61a5088934bd2f839109c6774af964e1d797273a2152`（parent `ev_1136639419fd61b704e6af2627211deaa43e03278934fd2e95dc4c29bf84c0c6`） | 请求头 + 签名 + orderRiskSign |
| `inspect_android_method` `SignInterceptor.getSign` | `ev_cf4a766a0c9236882f7653be3a4d9ca4872732278e33fab4d3da51fdb9c69574`（parent `ev_0a7c6d99a99f25c9074b1e59d57c6ce65c83ac9426b2c8e7bd0408a226c10828`） | `_appid` + 排序 SHA-1 死代码 |
| `inspect_android_method` `ApiService.checkLogin` | `ev_b45388153643770648c1f3a4947a587999feee4ff1e480be5bdd32f44a468f1b`（parent `ev_d18c4b2e56e6ef99f25d1dd5f826e4ebdbd84b70f19a6c433e72fc9e8be4cf0a`） | 抽象方法（注解在 JADX 中不展示，改由本地 dump 取） |
| `search_android_classes` `qiekj` / `Api` | `ev_5327993a…de847c4`、`ev_ec9be970…a6ac380d` | 类清单导航 |
| `search_android_classes` 无匹配（有界否定） | `ev_0b3e19b9…13b2666b1`、`ev_70e85fc3…d4c16b888f33` | `com.qiekj.user.api` / `qiekj.user.net` 不存在 |

---

## 3. 本地产物（`.work/re/official/`）

| 文件 | 规模 | 内容 |
| --- | --- | --- |
| `dex/classes*.dex` | 13 个，125 MB | APK 内 DEX 的只读副本 |
| `javap` 无关 | — | — |
| `dex_strings.txt` | 736 967 行 | 全部 DEX 字符串池（`dex<TAB>string`） |
| `classes.tsv` | 112 530 行 | 每个 class_def：类名、修饰符、父类、方法数/字段数 |
| `methods.tsv` | 647 439 行 | 每方法：类、名、原型、修饰符 |
| `fields.tsv` | （骨架，未填充） | 预留 |
| `api_endpoints.tsv` | 309 行 | `ApiService` 的 `HTTP 方法 / 路径 / 方法名 / 签名` |
| `annotations.tsv` | 61 837 行 | DEX 注解解码（含 `Signature` 等） |
| `string_refs.tsv` | 1 815 行 | 业务字符串 → 所属类/方法（const-string 引用） |
| `xrefs_api.tsv` | 738 行 | 反向调用：`ApiService/StarsApi/DisApiService` 方法 → 调用方 |
| `xrefs_interceptors.tsv` | 75 行 | 反向调用：`HeadInterceptor/SignInterceptor`（证明 SignInterceptor 无外部调用） |
| `string_hits.tsv` | 37 行 | 订单状态中文文案的 owner（`OrderMyAdapter` 等） |
| `src/**/*.java` | 418 个文件，9.8 MB | jadx-core 反编译源码（业务相关包） |
| `AndroidManifest.xml` | 237 KB | 二进制 manifest 原始副本 |

关键源码（引用位置都在此）：

```
src/com/qiekj/user/BuildConfig.java                     Base URL / 版本
src/com/qiekj/user/http/{ApiService,NetworkApi,NetworkApiKt,StarsApi}.java
src/com/qiekj/user/http/interceptor/{HeadInterceptor,SignInterceptor,BusinessErrorReportInterceptor}.java
src/com/qiekj/user/manager/{CacheUtil,C}.java            token/MMKV、H5 常量、BLE UUID
src/com/qiekj/user/viewmodel/{LoginViewModel,ScanCodeVm,DeviceStartupVm,PayModeVm,PayStateVm,AfterPayVm,OrderPayPreviewVm,CouponPackViewModel}.java
src/com/qiekj/user/viewmodel/home/{ScanCodeViewModel,ShopDetailsViewModel}.java
src/com/qiekj/user/viewmodel/my/{MyViewModel,OrderDetailsViewModel}.java
src/com/qiekj/user/ui/activity/scan/{HomeScanCodeAct,LockingAct,DeviceStartupAct,WashSkuAct,DryerSkuNewAct,HairGoodsSkuNewAct,OrderPayPreviewAct,AfterPayUseAct,StartStatusAct,PayStateAct}.java
src/com/qiekj/user/ui/activity/web/{WebViewFragment,WebViewAct,WebViewModel}.java
src/com/qiekj/user/ui/activity/order/{OrderDetailsAct,AttachOrderDetailAct}.java
src/com/qiekj/user/ui/fragment/MainOrderFragment.java
src/com/qiekj/user/adapter/OrderMyAdapter.java
src/com/qiekj/user/extensions/{AliSdkExtKt,AnXinPayExtKt,DialogExtKt}.java
src/com/qiekj/user/p003enum/{GoodsTypeEnum,PayTypeEnum}.java
src/com/qiekj/user/entity/**（scan/my/home + AttachItem 等）
```

---

## 4. 复现方式（逐条可执行）

前置：`cd E:\ProjectData\Deepseek-Harness\PangGuai\PangGuaiShengHuo-Community\.work\re\official`

```bash
# 0) 校验 APK 未被改动
sha256sum "E:\ProjectData\Deepseek-Harness\PangGuai\胖乖生活 - 官方版.apk"
#   → c08e572c14c8d9c93a4313305d2b9a2899db2943c1058e8b9b5eba081855ee03

# 1) 抽取 DEX + 字符串池（只读 APK）
python extract_dex_strings.py

# 2) 类/方法索引（112 530 类定义、647 439 方法）
python dex_index.py

# 3) ApiService 注解 → 端点点表（309 条）
#    注解解码调试用：python dex_annotations.py；端点表由 JADX dump 后解析：
#    见 §4.1 的 JadxDump 流程，然后
python - <<'PY'
# 解析 src/com/qiekj/user/http/ApiService.java → api_endpoints.tsv
PY

# 4) 业务字符串 → 所属方法
python dex_string_refs.py            # → string_refs.tsv

# 5) 反向调用（谁调了 ApiService 某方法）
python dex_xrefs.py '^com\.qiekj\.user\.http\.(ApiService|StarsApi|DisApiService)$' xrefs_api.tsv
python dex_xrefs.py '^(com\.qiekj\.user\.http\.interceptor\.(SignInterceptor|HeadInterceptor))$' xrefs_interceptors.tsv

# 6) 中文文案定位（订单状态等）
printf '%s\n' 待支付 已取消 已退款 待使用 已完成 进行中 退款中 > status_strings.txt
python dex_find_strings.py status_strings.txt string_hits.tsv
```

### 4.1 本地反编译（jadx-core 驱动）

```bash
JAR='E:\Bin\tools\REA\jadx\jadx-headless-mcp-0.8.0-all.jar'
javac -cp "$JAR" -d tools/classes tools/JadxDump.java
java -Xmx8g -cp "$JAR;tools/classes" JadxDump \
  "E:\ProjectData\Deepseek-Harness\PangGuai\胖乖生活 - 官方版.apk" \
  src '^com\.qiekj\.user\.(http|manager|other|base|extensions)\.'
```

`JadxDump` 源码：`.work/re/official/tools/JadxDump.java`（按类名正则导出 `.java`，不修改 APK）。

### 4.2 常用定点检索

```bash
grep -n 'deviceErrorCode' src/com/qiekj/user/ui/activity/scan/LockingAct.java
grep -n 'workStatus'      src/com/qiekj/user/ui/activity/scan/LockingAct.java
grep -n 'payV2'           src/com/qiekj/user/extensions/AliSdkExtKt.java
grep -n 'sign_params'     src/com/qiekj/user/extensions/AliSdkExtKt.java
grep -n 'TuplesKt.to'     src/com/qiekj/user/viewmodel/PayModeVm.java | sed -n '1,30p'
awk -F'\t' '$1=="com.qiekj.user.http.ApiService"' xrefs_api.tsv | sort -u
```

---

## 5. 脱敏清单（本报告**未复制**的敏感值）

| 项 | 出现位置 | 处理 |
| --- | --- | --- |
| `appSecret`（签名密钥） | `HeadInterceptor.secret`（Base64 常量）；`WebViewFragment.getAppSign` | 全文打码 `<SECRET>`，未复制 |
| `LOCATION_SECRET`（位置风控密钥） | `HeadInterceptor.LOCATION_SECRET` | 打码 `<LOCATION_SECRET>` |
| `_appid`（签名 appid） | `SignInterceptor.getSign` | 打码 `<REDACTED_APPID>` |
| `ALI_APP_ID`（支付宝开放平台 appId） | `AliSdkExtKt.ALI_APP_ID`、`openAuthScheme` URL | 打码 `<REDACTED_APP_ID>` |
| `ALIYUN_AUTH_SDK_INFO`（云验证 SDK 凭据） | `com.qiekj.user.manager.C` | 未复制 |
| 运行期 token / 手机号 / 订单号 / OAID | 一切示例 | 夹具中统一占位（`TOKEN_REDACTED`、`PHONE_REDACTED`、`ORDER_NO_REDACTED`、`OAID_REDACTED`） |
| 用户定位 | `CacheUtil.getUserLocation()` | 夹具用 `LAT_PLACEHOLDER/LNG_PLACEHOLDER` |

自检：`grep -rn 'appSecret=' docs/reverse/official` 只应命中**结构描述**（带 `<SECRET>` 占位），不得命中明文密钥。

---

## 6. 覆盖与未覆盖

| 区域 | 覆盖 |
| --- | --- |
| 网络层/拦截器/签名 | 全量（3 个拦截器 + NetworkApi + NetworkApiKt） |
| ApiService | 309/309 端点（注解级全量） |
| 登录/绑定 | 主路径全覆盖（`LoginViewModel` 全类） |
| 扫码/设备类型 | `HomeScanCodeAct` + `GoodsTypeEnum` + `LockingAct` 全类 |
| 设备详情/状态/轮询 | `DeviceStartupVm`/`DeviceStartupAct`/`StartStatusAct` 关键分支 |
| 订单 | 列表/详情/状态/退款映射全覆盖（`OrderMyAdapter`/`OrderDetailsAct`/`RefundDisplayState`） |
| 支付宝 | 普通支付、免密签约、周期扣款入口全覆盖；结果确认链路 |
| 未覆盖（有界） | `StarsApi`（社区）业务、`AiBridge`、广告 SDK、IM、门店 H5 内部实现；`categoryCode=09/1001-1003` 下单入口；`showerEnd` 完整参数；`jumpAlipayMp` 请求体 |

> 「未覆盖」不代表不存在，只表示本轮未定位到调用点；报告中凡涉及处均标 `unknown`。

---

## 7. 报告与夹具清单

```
docs/reverse/official/
├── 00-summary.md
├── 01-identity-auth.md
├── 02-qr-device-types.md
├── 03-device-detail-status-invoke.md
├── 04-orders.md
├── 05-alipay-payment.md
├── 06-evidence-index.md
├── findings.yaml
└── fixtures/
    ├── api-endpoints.json
    ├── device-category-codes.json
    ├── device-status-codes.json
    ├── order-status-codes.json
    ├── pay-types.json
    ├── scan-v2.sample.json
    ├── qr-samples.txt
    └── request-headers.txt
```

### 校验记录

- `fixtures/*.json`：全部通过 `json.load` 解析（6/6）。
- `findings.yaml`：无 Tab、flow 括号收支平衡（最终深度 0）、引号成对、14 个顶层键（`meta/request_envelope/token/qr/device_category_codes/device_status/order_status/refund_states/pay_types/endpoints/alipay/ble/legacy_or_undependable/unknowns`）。本机无 PyYAML/js-yaml，未做解析器级校验。
- 敏感值自检：对 `44efec05…`、`20190412…`、两段 Base64 密钥、云验证 SDK 凭据做全目录 `grep`，命中 **0**。

# 胖乖生活 · 社区版（仅洗衣机）逆向总结

- 样本：`胖乖生活 - 社区版（仅洗衣机）.apk`
- SHA-256：`0cc6c1bf262f92f8a071b3e56ddcb68da49e6638441482e1028134b9d7c39082`（2,573,615 B ≈ 2.45 MiB）
- 包名 / 版本：`com.srap.wash`，versionName `1.2`，versionCode `3`，minSdk 26，targetSdk 35
- 分析方式：REA（JADX headless 0.8.0）静态反编译 + 自建 DEX/注解解析（只读解包，未运行 APK，未联网，未做任何真实支付）
- 写域：`PangGuaiShengHuo-Community/docs/reverse/community/**`、`PangGuaiShengHuo-Community/.work/re/community/**`

> 标注约定：**【观察】**= 直接从字节/字节码/注解读出；**【推断】**= 由观察组合推理，可有其他解释；**【未知】**= 证据不足。

---

## 1. 一句话结论

社区版是一支**原生 Kotlin + Jetpack Compose** 的精简客户端（不是 Flutter、不是 uni-app、不是 WebView 壳），
它把官方 App 的模块整体 R8 混淆并**重打包到 `com.srap.wash.obf.*`**（类名被替换成 `ᛱᛱᛴᛱᛴ` 这类非 ASCII 记号），
对外只保留 **1 个 Retrofit 接口、12 个 REST 端点**，业务上**只做了洗衣机**（界面文案全部写死"洗衣机"，无饮水/淋浴/吹风分支），
支付宝只保留**官方 SDK 的 H5/免密两条通道**，没有任何自研支付协议。

---

## 2. 技术栈判定（回答"原生 / Flutter / uni-app / WebView 壳"）

**【观察】** APK 共 152 个 zip 条目，按顶层分布：

| 顶层 | 条数 | 说明 |
|---|---|---|
| `META-INF/` | 83 | 依赖版本戳（`androidx.*` / `dagger` / `kotlinx`）+ 4 个 `services/` |
| `res/` | 58 | 全部被资源压缩改名（`res/0w.xml`、`res/2K.9.png`…） |
| `lib/` | 4 | 仅 `libandroidx.graphics.path.so`（arm64-v8a / armeabi-v7a / x86 / x86_64） |
| `assets/` | 2 | 仅 `dexopt/baseline.prof(m)` |
| `okhttp3/` | 2 | publicsuffix 数据 |
| 其他 | 3 | `classes.dex`（4,076,760 B）、`resources.arsc`（439,228 B）、`AndroidManifest.xml` |

| 判据 | 结果 |
|---|---|
| `libflutter.so` / `libapp.so` / `flutter_assets` | **不存在** → 非 Flutter |
| `assets/app-service.js` / `manifest.json` / `__uniappview.html` | **不存在** → 非 uni-app / HBuilder |
| `assets/www/`、`file://` 应用入口、Cordova/Capacitor 配置 | **不存在** → 非 WebView 壳 |
| `META-INF/androidx.compose.*` 版本文件 30+ 个 | 存在 → **Compose** UI |
| `META-INF/androidx.room_*`、`androidx.work_*`、`com.google.dagger_*` | 存在 → **Room + WorkManager + Hilt** |
| `com.journeyapps.barcodescanner.CaptureActivity`（Manifest 声明） | 存在 → **ZXing(JourneyApps) 扫码** |
| `com.alipay.sdk.app.*` 6 个 Activity（Manifest） | 存在 → **支付宝官方 SDK** |

**【观察】** Manifest：`android:name="com.srap.wash.MyApplication"`，启动 Activity `com.srap.wash.MainActivity`（父类为 `Lcom/srap/wash/obf/ᛱᛱᛵᛴᛶ;`，即被混淆的 `ComponentActivity` 子类），并实现接口 `Lcom/srap/wash/obf/ᛱᛱᤝᛲᲈ;` —— 典型 **Compose + Navigation** 结构。

**结论（观察级）：原生 Android（Kotlin/Compose）。**

---

## 3. 关键结论速览

### 3.1 网络层
- **Base URL**：`https://userapi.qiekj.com`（全包唯一业务域名）
- **客户端**：Retrofit（被重打包，见 `ᛱᛱᛶᛴᲀ` 类里的 `"retrofit"`、`"baseUrl must end in /: "`、`"API declarations must be interfaces."`）+ OkHttp `okhttp/3.14.9` + Gson 2.10.1
- **统一签名拦截器**：`SigningInterceptor`（混淆名 `com.srap.wash.obf.ᛱᛱᛴᛱᛴ` = JADX `C0619`）
- **12 个端点**（完整表见 `01-architecture-auth.md`）：`order/list`、`order/detail`、`goods/scan/v2`、`goods/normal/details`、`goods/normal/skus`、`goods/latestUsed`、`trade/create`、`pay/unify/prePay`、`user/reg`、`user/info`、`common/sms/sendCode`、`message/index/list`

### 3.2 扫码与设备
- 扫码页面路由是 `scan/code`；扫码失败 `Toast("无效设备")` 后跳 `home`
- 二维码内容只作为字符串交给 `goods/scan/v2`，**客户端不解析二维码字段**（【观察】：扫码回调只判空/异常）
- **不存在四类设备分类逻辑**：全包 CJK 字符串中没有任何"饮水/淋浴/吹风"字样，只有"洗衣机列表/洗衣机详细/该洗衣机正在使用中/剩余洗衣时间/洗衣倒计时"
- 设备分类字段**服务端有**：`goods/scan/v2` 返回 `categoryCode`、`categoryName`、`type`、`shopType`、`mpPositionType`、`jumpToAlipayFlag`
- **相册扫码不存在**（`相册/图库/album/gallery/MediaStore/ACTION_PICK/GET_CONTENT` 命中全 0）

### 3.3 设备状态与剩余时间
- 状态字段：`LatestUsedResponse.data.workStatus`；`workStatus == 10 → "空闲"`，其它 → `"忙碌"`【观察，来自 `C4075.mo35` 的三元表达式】
- 剩余时间：**本地倒计时**，`CountdownService` 前台服务每 **1000 ms** 发一次 `com.srap.wash.UPDATE_TIME` 广播（extra：`residualTime:Long`、`id:Int`），并把 `residualTime` 每秒 `-1`，通知栏显示 `剩余洗衣时间：mm:ss`
- **启动/停止命令：客户端没有独立的 start/stop 端点**【观察：12 个端点中无控制类路径】；启停由"下单+支付"驱动

### 3.4 历史
- `goods/latestUsed` 返回 `LatestUsedResponse.data`（**单对象**：`goodsId/goodsName/orgId/orgName/workStatus`），无 `total`/`items`/分页参数 → 这就是"只显示最近几个设备"的根因
- 订单接口存在且字段完整：`order/list`（分页）、`order/detail`（含 `lineItems`）、`message/index/list`（消息里嵌订单摘要）

### 3.5 支付宝
- 走**官方 alipaysdk**：`PayTask`（`去支付宝付款`）+ `AuthTask`（`去支付宝授权`）
- 服务端下发预支付串：`pay/unify/prePay` → `PrePayResponse.data.prepayParam`（另有 `gateway`/`exist`/`messageId`）
- 含**免密/代扣**通道痕迹：`trade_token`、`pref_trade_token`、`APayEntranceActivity`、`H5OpenAuthActivity`
- 与官方版差异：社区版把支付收敛为"扫码→详情→trade/create→prePay→PayTask"一条链，无自建收银台、无第三方支付渠道

---

## 4. 与官方版的可比证据（本次仅社区版取证）

可用于两侧对齐的**版本锚点**：
- 社区版 `SigningInterceptor` 里硬编码 `Version: 1.60.3` 与 `version=1.60.3` 查询参数 → **API 版本 1.60.3**
- 社区版 `AndroidManifest` versionName 为 `1.2`（重打包者改写的市场版本号）
- 社区版 `queries` 仅声明 4 个支付宝包名 + `tbopen` scheme，无其他支付 SDK
- 原始类名残留：`com.srap.elecbill.module.ElecBillModule`、`com.srap.wash.module.IElecBillNetworkRepo.Provider`（Kotlin 空断言文案未随混淆更新）→ 官方版若同名即可确认同源

---

## 5. 安全与合规处理

- 客户端硬编码了**共享签名密钥** `appSecret`（32 字节 base64）与**支付宝 SDK 内部 AES 常量**。
  本报告与 fixtures 一律以 `<REDACTED_APP_SECRET>` / `<REDACTED_AES_KEY>` 占位，**不复制真实值**。
- 未采集任何真实账号、手机号、订单号、支付结果；示例字段均为占位符。
- 未执行 APK、未发起任何真实支付或授权。

---

## 6. 未覆盖 / 未知

| 项 | 状态 | 说明 |
|---|---|---|
| 二维码载荷的具体格式（URL / 短码 / JSON） | **未知** | 客户端不解析，原样 POST 给 `goods/scan/v2`；需真实扫码抓包 |
| Retrofit 参数级注解（@Query/@Path/@Field）的具体绑定 | **部分未知** | 注解存在但被 R8 改名；已还原"参数个数+类型"，逐个绑定未还原 |
| HTTP 方法（GET / POST） | **推断** | 12 个方法均带"零元素标记注解 + 带 value 的路径注解"，形态同 `@FormUrlEncoded + @POST`；包内存在 `application/x-www-form-urlencoded` |
| `workStatus` / `orderStatus` / `soldState` 的全枚举 | **部分未知** | 仅确认 `workStatus==10` 语义；订单只有 4 个中文文案 |
| `resultStatus` → 文案的整数映射 | **推断** | 按支付宝标准语义对齐，需沙箱回调验证 |
| 官方版差异细节 | **待官方版报告** | 本报告只给社区版一侧证据 |
| 服务端实际响应体 | **未知** | 无抓包；仅按模型类字段推断 |

---

## 7. 证据与复现

- 全部结论的证据索引见 `06-evidence-index.md`（REA evidence_id + 可复现 python/grep 检索式）
- 机器可读汇总：`findings.yaml`
- 脱敏夹具：`fixtures/`（endpoints / status-codes / models / qr-fixture / signing）
- 中间产物（只读解包 + 自建解析结果）在 `.work/re/community/`：
  `dexmeta.json`（19,926 条字符串）、`dex_classes.json`（4,559 个 class_def）、
  `method_strings.json`（5,595 个方法的 const-string 归属）、`strings_cjk.txt`（58 条 CJK 常量）、
  `ann_static.json`、`string_usage.json`、`unpacked/`（152 个原始条目）

> 计数口径说明：自建解析器按 `class_def` 数得 **4,559**，JADX 报表 `class_count` 为 **4,488**（口径不同，JADX 不含部分合成/不可打印名类）。引用时以 `class_def` 为准并注明口径。

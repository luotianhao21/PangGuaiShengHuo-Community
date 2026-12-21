# Android 架构说明（PangGuaiShengHuo-Community）

> 写域：本文件、`app/build.gradle.kts`、`app/src/main/AndroidManifest.xml`、`app/src/main/res`、`app/src/test`、`app/src/androidTest`，以及 Kotlin 根包 `io.github.luotianhao21.pangguai.community` 下的 `core/**`、`data/**`、`domain/**`、`app/**`。
> `ui/**`、`feature/**` 由 UI 负责人维护；`server/**`、`docs/contracts/**`、`docs/reverse/**` 由后端/逆向/发布负责人维护。

## 1. 工程与技术栈

| 项 | 值 |
| --- | --- |
| 构建 | Gradle 9.9.4 wrapper + AGP 9.5.3（**内置 Kotlin**，不再应用 `org.jetbrains.kotlin.android`） |
| Kotlin / 注解处理 | Kotlin 2.5.0（由 `plugin.compose` / `plugin.serialization` 对齐）+ KSP 2.3.16 |
| SDK | `compileSdk = 37`、`compileSdkMinor = 2`（Miuix 0.9.5-rc06 的 AAR 元数据要求 `minCompileSdk=37`/`minCompileMinorSdk=2`）、`minSdk = 26`、`targetSdk = 37` |
| 包名 / 版本 | `io.github.luotianhao21.pangguai.community`、`versionName 0.1.0`、`versionCode 1` |
| UI | Jetpack Compose（BOM 2026.12.00）+ Miuix 0.9.5-rc06 |
| 数据 | Room 2.8.5、DataStore Preferences 1.3.0、kotlinx.serialization 1.13.0、OkHttp 4.12.0、coroutines 1.11.0 |
| 测试 | JUnit4 + `kotlin.test` + `kotlinx-coroutines-test`（纯逻辑层不依赖 Android） |

签名与上游密钥都不入库：

```bash
./gradlew assembleRelease \
  -PPANGGUAI_KEYSTORE_FILE=/abs/release.jks \
  -PPANGGUAI_KEYSTORE_PASSWORD=*** \
  -PPANGGUAI_KEY_ALIAS=*** \
  -PPANGGUAI_KEY_PASSWORD=*** \
  -PPANGGUAI_UPSTREAM_APP_SECRET=*** \
  -PPANGGUAI_UPSTREAM_LOCATION_SECRET=***
```

同名的环境变量也生效。未提供 release 密钥时 `assembleRelease` 回落到 debug 签名，`BuildConfig.SIGNING_MODE` 记录实际模式。未提供上游密钥时官方网关 `isConfigured = false`，所有上游调用返回明确的“未配置/不可用”，**不会伪造联网成功**。

## 2. 分层

```
domain/   纯 Kotlin：设备/状态/币值/订单/支付状态机/首页布局/二维码/HLC
core/     HLC、Money、Outcome/AppError、SecretBox(AES-GCM)、日志脱敏、时间与 ID
data/
  local/db        Room：accounts / folders / placements / history / orders /
                  device_snapshots / sync_outbox / field_hlc / sync_state
  local/prefs     DataStore：服务器地址、同步开关、主题、installId、TTL
  local/secure    Android Keystore 封装会话（AES-256-GCM，备份与迁移均排除）
  remote/dto      契约 DTO（与 docs/contracts/openapi.yaml 逐键对齐）
  remote/http     OkHttp + kotlinx.serialization，可取消、错误归一
  remote/api      社区服务器 API（含离线 fixture 实现）
  remote/official 官方网关：真实 HTTP + 签名，取不到密钥时用 fixture 适配器
  repository      Session / Library(首页+历史) / Device / Order / Payment
  sync            HLC 字段级 push/pull、outbox、游标、冲突策略
app/      AppContainer（手写 DI）+ Application + 后台同步 Service
```

依赖方向单向：`app → data → domain → core`；`domain` 与 `core` 不引用 Android（`core/log` 与 Keystore 除外，它们必须在 Android 侧）。

## 3. 与冻结契约的对齐

- 认证：`POST /api/v1/auth/exchange`（上游短期证明换本服务令牌）、`/auth/refresh`（**单次使用**，串行化）、`/auth/logout`、`DELETE /auth/devices/{deviceKey}`、`GET /me`。
- 同步：只有 `folder` / `placement` / `history` 三类实体，**文件夹单层**；push 是**字段级** `{entity, uuid, hlc, deleted?, fields?}`，pull 是整数 revision 游标。
  - 本地每行每字段记录 HLC（`field_hlc` 表），用户每次操作只入队**变化字段**。
  - push 响应中的 `entities` 是权威值，直接覆盖本地（墓碑同样覆盖）。
  - pull 只有在整页应用完成后才推进游标；本地有未同步字段的行先保留（`KEEP_LOCAL_PENDING`），下一轮 push 由服务端字段级合并裁决。
  - `normalized` 纠偏计数进入同步报告，文件夹删除的 placement 归一由服务端完成，客户端只在界面上先把孤儿卡片显示到根目录。
- 更新：`GET /api/v1/app/update?platform&channel&version_code`。
- 错误包封：`{"error":{"code","message"},"requestId"}` → `AppError`（网络/超时/401/403/404/409/429/5xx/解析），日志只记录 `kind`。

## 4. HLC 与幂等

- 时间戳 `(wall, counter, deviceId)`，比较按字典序；同一毫秒内 `counter+1`，系统时间回拨不会产生更小值。
- `deviceId` = `installId`（DataStore 持久化，形如 `android-xxxxxxxxxxxx`），是 HLC 平局裁决的一部分。
- 进程启动时，HLC 以 `max(now, 该账号已存最大字段 HLC)` 播种，重启不会回退。
- outbox 的 `changeId` 只生成一次，重试复用，配合服务端 `(entity, uuid, field, hlc)` 幂等键。

## 5. 状态仓库（TTL / 并发 / 生命周期）

`DeviceStateCache`：
- TTL 默认 30 s，过期即视为不可信；
- 全局并发上限 3（`Semaphore`），避免整屏卡片同时打上游；
- 同一设备 single-flight，重复刷新共享同一个 in-flight 请求；
- 应用进入后台（`ProcessLifecycleOwner.onStop`）清空缓存。

设备状态来源与映射见 `docs/reverse/official/03`：`deviceErrorCode` 空=空闲、`2`=占用、`7`=预约、`4204`=离线、`4107/4111/4000/5023`=维护、`-100`=未知；饮水/淋浴另按 `status`/`workStatus` 判定会话。剩余时间不由设备详情给出，只能由订单 `completeTime` 推导。

## 6. 支付

- 普通支付：`trade/create` → `pay/unify/prePay(orderNo=tradeNo, payType=13)` → `prepayParam` → `AlipaySdkBridge` 在工作线程交官方 SDK `PayTask.payV2`。
- 免密：`payType=15` 走同一 `prePay`；签约走 `alipay/isSign` → `alipay/signUrl` → `OpenAuthTask(BizType.Deduct, {"sign_params": <query>})`。客户端不自动操作支付宝，只做交接。
- **结果确认方是服务端**：`PayTask` 回调仅把状态机推进到 `VERIFYING`，`order/pay_status` 返回已支付才进入 `SUCCEEDED`。重复/迟到的回调不会复活终态。

## 7. 安全与隐私

- 会话（access/refresh token、账号显示名）用 Android Keystore 的 AES-256-GCM 加密后存私有 SharedPreferences，文件被 `backup_rules.xml` / `data_extraction_rules.xml` 排除。
- 数据库只存 `accountKey = SHA-256(upstreamUid)` 前缀，不存原始账号 id、手机号明文（仅 `138****8000` 掩码）。
- 上游 token 经 Android Keystore 的不可导出密钥以 AES-GCM 封存在独立私有存储中，不进日志与系统备份；验证码不落盘。
- `PgLogger.redact` 统一掩码手机号、Bearer token 与长 base64/hex 串；HTTP 日志只记 method/path/status/耗时。
- `network_security_config` 全局禁止明文，仅为自有过渡服务器 `124.221.150.117` 放行 HTTP；debug 源集另放行 `10.0.2.2`/`localhost` 便于联调。该明文例外是已披露的过渡风险（见根 README），TLS 就绪后应移除；胖乖上游与支付宝均使用 HTTPS。

## 8. 测试

```bash
./gradlew :app:testDebugUnitTest            # 纯 JVM 单测
./gradlew :app:assembleDebug               # 出包
```

覆盖（见 `app/src/test/kotlin/...`）：

| 主题 | 用例 |
| --- | --- |
| HLC | 同毫秒递增、物理时钟推进、merge 严格大于远端、设备 ID 平局、线格式往返 |
| 同步 | 批量确认、duplicate/stale 计数、传输失败保留同 id 重试、push 回填墓碑、pull 逐页推进游标、失败不推进、冲突策略 |
| 备注 | 备注优先显示、原名保留展示、控制字符清理、按 code point 截断 |
| 金额/月份 | 分整数格式化与解析、Asia/Shanghai 月初边界、退款净额、最近月份桶 |
| 二维码 | `NQT/IMEI/SN`、`qeykid` 与裸 8 位的两字符块倒序、`PG:`/JSON、扫码状态机去重 |
| 支付 | SDK 成功仍需服务端确认、不可用原因、终态幂等、超时转确认、重试上限 |
| 布局 | 文件夹在前/顺序稳定、孤儿归位根目录、分形排序精度耗尽信号、移动追加 |
| 官方契约 | 签名串逐字符、风控签名顺序、categoryCode/orderStatus 映射、夹具网关不伪造支付 |

## 9. 已知缺口（待集成）

1. `ui.PangGuaiApp()` 由 UI 负责人提供；本层只负责 `MainActivity` 调用它。
2. 上游**登录**（短信验证码 / 一键登录）未实现：需要真实交互与凭据，`UpstreamTokenStore` 留出注入点。
3. 上游普通支付需要真实 Alipay SDK 与已授权账户；本层只产出 `PaymentRequest` 并校验服务端结果。
4. 蓝牙离线通道（`goods/ble/*` + GATT）未实现，需设备实测。
5. `goods/normal/skus`、预约、洗烘组合单等扩展路径尚未落库。
6. 生产签名与上游 `appSecret` 依赖环境注入；仓库内不含真实密钥。

## 10. 生产集成（真实入口）

入口链路：`MainActivity` → `PangGuaiViewModel`（实现 `ui.PangGuaiActions`）→ 仓库/网关，
`ui.PangGuaiApp(state, actions, cameraPreview)` 只读状态。**Demo 路径不在生产入口链路上**；
未绑定账号时首页/历史/订单为空，界面给扫码与登录引导。

| 能力 | 实现 | 说明 |
| --- | --- | --- |
| 短信登录 | `user/smsCode` → `user/reg`（channel=android_app） | 成功后上游 token 经 Keystore AES-GCM 封存，再 `POST /api/v1/auth/exchange` 换我方令牌；验证码/密码不落盘 |
| 扫码 | `goods/scan/v2`（NQT/IMEI/SN） | CameraX 取景 + ZXing 解码 Y 平面（无 GMS 依赖），相册走 `GetContent` 同一 reader；相机不可用降级为相册并如实提示 |
| 设备详情/程序 | `goods/normal/details`、`goods/normal/skus` | 价格/时长/项目名来自 sku，缺失才回落详情字段；`CallAction.priceLabel/durationLabel` 同步填充 |
| 订单 | `order/list` 分页 | 落 Room 后按月聚合；月统计与列表用**同一批订单**计算，金额全程整数分 |
| 同步 | `/sync/push`、`/sync/pull` | 启动、登录、手动同步；失败保留 outbox 待重试，游标整页应用后推进 |
| 更新检查 | `GET /app/update` | 只报告是否有新版本；下载/校验/安装未接（缺发布清单校验与系统安装确认） |
| 支付宝 | 未启用 | `startCall()` 明确返回“支付链路未启用：需要上游 trade/create 与支付宝 SDK 交接”，不做假成功 |

幂等与一致性：

- 添加设备以 `deviceKey` upsert，已在首页则直接返回（不新增、不重排），`CallSession.addedToHome`
  由真实首页成员关系回写；
- 历史 `onHome` 由 placements 实时推导，`HomeState.containsDevice` 与之一致；
- 同一 `deviceKey` 的 placement 唯一，重复扫码/重连不会产生第二张卡片。

尚未实测（无真机/无上游密钥）：真机相机对焦与权限弹窗、上游真实登录与设备数据、支付宝 SDK
交接、安装包更新流程。

## 11. 第二轮：支付宝与更新（已接真实实现）

### 支付宝

- 依赖固定 `com.alipay.sdk:alipaysdk-android:15.8.43`（Maven Central）。API 以 AAR 实测为准：
  `PayTask.payV2(String, boolean): Map<String,String>`、`PayTask.getVersion()`、
  `OpenAuthTask.execute(String, BizType, Map<String,String>, Callback, boolean)`、`BizType.Deduct`；
  产物里已确认 `com/alipay/sdk/app/PayTask` 进入 dex。
- `AlipayBridge` 为可注入接口：`pay(orderInfo)` / `signDeduct(signParams)`；真实实现 `AlipaySdkBridge`
  在 IO 线程调用 `payV2`，签约在主线程以 `OpenAuthTask` 回调转挂起（5 分钟超时）；测试用
  `FakeAlipayBridge`。
- Activity 只经 `AndroidHost`（MainActivity attach/detach，WeakReference）提供，ViewModel 不持
  Activity；`OpenAuthTask`/安装器/外部浏览器都从这里发起。
- v0.1.8 链路：`trade/create` 是官方 `@FormUrlEncoded`，token 随表单提交；`items` 是六字段全字符串
  `OrderPreviewQuest` 数组的 JSON 字符串，`promotions="[]"`；`imei/categoryCode/lat/lng` 与
  `orderRiskSign/orderRiskTimestamp` 共同加签。响应 `tradeNo` 即后续 `orderNo`。
- `pay/unify/prePay` 必发 `orderNo/payType/againFlag=0`；本客户端选择普通支付宝渠道 `13`，
  `alipay/isSign=true` 只表示已有代扣协议，不把普通渠道改成 `15`。`prepayParam` 是服务端签发原串：
  官方 `AliPay` 或 `alipay_sdk=` 以及实际遇到的裸订单串都原样交给 `PayTask.payV2`；显式 `http…`
  才走浏览器；独立签约才用 `OpenAuthTask(Deduct)` 和 `alipay/signUrl` 的 query，绝不把支付串当签约参数。
- **`resultStatus=9000` 不等于已支付**：`PaymentHandoffPolicy` 将 `6001` 取消、`4000/4001/5000`
  明确未完成、其余不确定分别映射；只有 `order/pay_status` 权威布尔 `true` 才进入“已确认”，
  查询失败/超时记“未知”，不会伪造成成功。首次确认与重试共用 `onAuthoritativePaid`。
- 确认已付后才进入饮水机启动：`goods/water/unlock(skuId,promotions)` 带订单风控签名；随后有界轮询
  `machine/msg/sync(msgId)`，仅 `state=OK`（忽略大小写）或 `code=05` 算命令被接受，界面不把回执当作出水。
- 签约入口：`requestAgreementSign()` 走 `alipay/isSign` → `alipay/signUrl`，取 URL query 作
  `sign_params` → `OpenAuthTask(Deduct)`；缺密钥时直接给出未配置原因。

### 应用更新

- `UpdateRepository.check()` 读 `GET /api/v1/app/update`，`release` 带 `sha256`/`size`/`downloadUrl`。
- `download()` 流式写入 `cacheDir/updates`，进度回写 `profile.updateLabel`；下载完依次校验
  **体积 → SHA-256 → 包名 → versionCode 不降级 → 签名证书与已安装应用一致**
  （`PackageManager.getPackageArchiveInfo` + `GET_SIGNING_CERTIFICATES`）；任一步失败删除临时文件、
  保留旧版本。
- 校验通过后经 `FileProvider`（`res/xml/file_paths.xml`，仅 `updates/`）+ `ACTION_VIEW` 交给系统
  安装器，用户确认才安装；未授权“未知来源”时先跳系统设置页，不静默安装。
- 清单：`REQUEST_INSTALL_PACKAGES` 已声明（合并清单实测存在）。

### 仍未实测

授权账号已在 AVD 实走真实上游登录、设备详情、`trade/create` 与 `prePay`，SDK 打开显示商户与金额的
H5 收银台后取消；**未付款，未真实验证到账/退款、签约、饮水机 unlock/出水或独立支付宝 App 拉起**。
`order/pay_status` 真实形状按官方逆向为布尔并兼容数值 `1`，到账窗口未实测；详见 `ACCEPTANCE-v0.1.8.md`。

## 12. 代码审计 NO-GO 整改（第三轮）

### 12.1 签名与构建闸门

- `release` **不再回落到 debug 签名**：未提供完整签名配置时 `:app:verifyReleaseSigning` 直接失败，
  `preReleaseBuild` 依赖该任务，构建中止。需要四个键（Gradle property 或同名环境变量）：
  `PANGGUAI_KEYSTORE_FILE`、`PANGGUAI_KEYSTORE_PASSWORD`、`PANGGUAI_KEY_ALIAS`、
  `PANGGUAI_KEY_PASSWORD`。
- 新增 `staging` 变体：debug 签名 + `applicationIdSuffix ".debugfallback"`（实测 package 为
  `io.github.luotianhao21.pangguai.community.debugfallback`），供 QA 安装，永不与 release 同 id。
- `UPSTREAM_APP_SECRET` / `UPSTREAM_LOCATION_SECRET` 只在 `debug` 变体注入，`staging` 与 `release`
  恒为空字符串；发布包不可能携带上游共享密钥。

### 12.2 Keystore 会话（P0）

`AesGcmSecretBox` 现在接收 `SecretKey` 并直接交给 `Cipher`，IV 取自 `cipher.iv` 存入密文包
（`v1:` + base64(iv ‖ ciphertext)），**不再调用 `getEncoded()`**——Android Keystore 的不可导出密钥
返回 null，旧写法会退化成空密钥。JVM 侧保留 `withRawKey` 供单测。
仪器测试 `KeystoreSecretBoxTest`（emulator-5580 / Android 15）3/3 通过：写入→重建 vault 解密一致、
清除后为空、篡改密文开箱失败。

### 12.3 时钟偏差（422 clock_skew）

- `JsonHttpClient` 识别 `422 + error.code=clock_skew`，从 `error.details` 读
  `serverTimeMs`/`maxFutureOffsetMs`，映射为 `AppError.ClockSkew`。
- 推送命中后：`HybridLogicalClock.applyServerTime()` 一次性校正（偏移按服务端允许窗口钳制），
  同时把 outbox/field_hlc 中超出窗口的 HLC 重打戳（`rebaseFutureHlc`），再重试同一批；最多 2 次。
- 仍被拒则隔离**队头**（记录 `clock_skew` 失败、保留在 outbox），后续条目继续推送；
  拉取命中则校正一次后重放同页。数据不丢、队头不堵。
- 纯 JVM 测试（`ClockSkewTest`）：25h 未来时间戳校正后送达；持续被拒时两条都保留且都有失败记录；
  顽固队头只隔离自己、其后条目照常同步。

### 12.4 本地优先与未绑定

- 未绑定账号时首页/文件夹/排序/备注/加设备走 **guest 作用域**
  （`AccountScope`：`local-<installId>`），不再被 `requireAccount` 拦住；登录成功后
  `LibraryRepository.migrateAccount` 在一个事务里把 folders/placements/history/outbox/field_hlc
  迁到真实账号，随后同步推送。
- 未绑定时 `syncQuietly` 直接置 `Idle`（界面“未同步”），不再显示“同步失败”；订单页未绑定为空态。
- 对话框内保存失败写到 `folder.error` / `deviceNote.error`，不会被弹窗遮住。

### 12.5 其他审计项

- `maskPhone`：≥8 位保留 3+4；5–7 位保留 2+2 中间打码；<5 位不显示。
- 更新包摘要改为**流式** SHA-256（不再 `readBytes()` 整包入内存）；`channel` 默认 `stable`。
- `FakeAlipayBridge` 移出 `src/main` 到 `src/test`，默认返回不可用，不会把取消/失败伪装成 9000。
- 安装 Intent 增加 `ClipData` + `FLAG_GRANT_READ_URI_PERMISSION`。
- `PaymentStateMachine.isExpired` 覆盖 `VERIFYING`，避免“验证中”永不过期。
- 相机：torch 只作用于已绑定且 `hasFlashUnit()` 的 camera，初始化异常一律降级相册，无相机设备不再崩溃。
- 第三方许可说明：`app/src/main/assets/THIRD_PARTY_NOTICES.md`（含支付宝 SDK 闭源许可声明）。

## 13. 发布候选 0.1.1 的验收记录（QA 独立复验）

### 13.1 产物身份（本机回读）

| 产物 | 大小 | SHA-256 |
| --- | --- | --- |
| `app-debug.apk`（`versionCode=2` / `0.1.1-debug`） | 23,684,911 B | `440b7fc5658e25ef23b7d65c77a2ffef80b9b68c202872e02165aeab6fe59727` |
| `app-staging.apk`（`…debugfallback` / `0.1.1-staging`） | 17,109,155 B | `dafbd60057c178c7fc6318b096b3a3f26e0cd9de660e357348167e8bee88abd1` |
| `app-debug-androidTest.apk` | 1,115,526 B | `68670f77806e31118e7f7268ff998673d426a2ea1bf6dafb9a6bcb85166701b6` |

### 13.2 文件夹导航（P1，已闭合）

QA 在 `emulator-5580`（`pangguai-qa(AVD) - 15`）实测：首页轻点文件夹卡进入 FolderScreen（返回键、
标题、副标题、编辑/删除、空态齐全）；系统返回键回首页根视图（未退出 App、无空白页）；长按仍弹编辑；
未绑定可新建文件夹，覆盖安装后数据保留。证据：`qa/evidence/screens/27~31-v011-*.png`、`qa/report.md §5.1`。

### 13.3 仪器测试 flaky（P2，已修复并复验）

- 现象：整套跑时 `tamperedCiphertextIsRejected` 偶发失败，单跑/复跑通过。
- 根因：旧用例改写**未填充 base64 的最后一个字符**。56 B 载荷 → 75 字符，末字符只承载末尾
  2 字节组的部分位；遍历 64 种取值有 **4 种解码结果与原文完全相同**（同一 12 bit 组的别名），
  即约 **6.25%** 概率"篡改"为空操作，随后正常解密导致 `assertNull` 失败。
- 修复：改为翻转**解码后密文中间字节**并断言字节确实改变、编码后字符串确实不同；每个用例独立
  key alias（recreate/clear/tamper），`@Before`/`@After` 清空 `pangguai_session` 并 `deleteEntry`。
  仅改 `androidTest`，产品源码与版本号未动。
- 复验：QA 连续三轮整套 `:app:connectedDebugAndroidTest` 全部 **3/3**（0 failure / 0 error / 0 skip），
  时间戳 14:21:33 / 14:21:52 / 14:22:10 UTC，用例名三例一致；
  证据 `qa/evidence/logs/instrumented-440-final-run{1,2,3}.xml` 与 `.work/qa/logs/instrumented-3x.txt`；
  修复前失败样本保留在 `instrumented-keystore-440.xml`。

### 13.4 仍未覆盖

release 签名真值（由 release-deploy 注入 keystore 后重建）、真实上游凭据下的登录/下单/支付、
真机支付宝交互、真机 APK 安装确认、更新下载的真实 `downloadUrl` 全链路。

## 14. 0.1.2 构建开关（内嵌上游凭据）

- 版本：`versionCode = 3`、`versionName = "0.1.2"`（debug 为 `0.1.2-debug`，staging 为 `0.1.2-staging`）。
- 默认行为不变：`release` 的 `BuildConfig.UPSTREAM_APP_SECRET` / `UPSTREAM_LOCATION_SECRET` 为空字符串，
  运行期一律 `NOT_CONFIGURED`（fail closed）。
- 唯一的内嵌入口是显式开关（两者等价，属性优先）：
  - Gradle 属性：`-Ppangguai.embeddedUpstream=true`
  - 环境变量：`PANGGUAI_EMBEDDED_UPSTREAM=true`
- 开关开启时，两个凭据必须同时提供（Gradle 属性或同名环境变量
  `PANGGUAI_UPSTREAM_APP_SECRET` / `PANGGUAI_UPSTREAM_LOCATION_SECRET`），并逐项校验：非空、
  单行（不含 `\n`/`\r` 与控制字符）、首尾无空白、长度 8..256。任一条不满足即在**配置阶段**失败，
  错误信息只描述违规类型与长度，不回显值或摘要。
- 非敏感标记：`BuildConfig.UPSTREAM_CREDENTIAL_MODE`，取值 `"embedded"` 或 `"unavailable"`，
  由 `app/src/test/.../BuildConfigContractTest.kt` 断言其与「两个 secret 是否同时非空」一致。
- `release` 仍强制 `PANGGUAI_KEYSTORE_*`：缺任一键时 `verifyReleaseSigning` 直接失败，不产出未签名包。
- 未生成任何内嵌真实凭据的发布包；开关开启路径只用合成值验证到「生成 BuildConfig」这一步，
  校验通过后立即删除生成物，全程未打包、未接触真实密钥。

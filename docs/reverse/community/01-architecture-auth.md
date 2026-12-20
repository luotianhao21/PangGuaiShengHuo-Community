# 01 · 架构与网络/鉴权层

## 1. 应用骨架

**【观察】** Manifest 关键声明：

```
android:name="com.srap.wash.MyApplication"
activity com.srap.wash.MainActivity (LAUNCHER, exported=true, theme=@style/Theme.Wash)
activity com.journeyapps.barcodescanner.CaptureActivity (fullSensor)
service com.srap.wash.ui.washlist.CountdownService (foregroundServiceType=dataSync)
activity com.alipay.sdk.app.H5PayActivity / H5AuthActivity / PayResultActivity
        / AlipayResultActivity / H5OpenAuthActivity / APayEntranceActivity
provider androidx.startup.InitializationProvider
receiver ×9 (WorkManager / ProfileInstaller)
service androidx.room.MultiInstanceInvalidationService
uses-library org.apache.http.legacy
queries: package com.eg.android.AlipayGphone, .AlipayGphoneRC, hk.alipay.wallet(.RC); intent scheme tbopen
permissions: INTERNET, ACCESS_NETWORK_STATE, ACCESS_WIFI_STATE, CAMERA,
             FOREGROUND_SERVICE(+DATA_SYNC), POST_NOTIFICATIONS, WAKE_LOCK,
             RECEIVE_BOOT_COMPLETED, BROADCAST_STICKY
```

**【观察】** 依赖（由 `META-INF/*.version` 与字符串证据）：

- Compose（`androidx.compose.material3`、`material3.adaptive.navigation.suite`、`material-icons-extended`）
- Navigation-Compose、Lifecycle-Compose、Hilt（`dagger_*` 版本条目 + `Provider` 模式 + `@Provides` 错误文案）
- Room（`androidx.room.MultiInstanceInvalidationService` + `SELECT * FROM workspec...` 等 SQL 常量）
- WorkManager、OkHttp `okhttp/3.14.9`、Retrofit（重打包）、Gson（`AssertionError (GSON 2.10.1)`）
- ZXing JourneyApps、支付宝 SDK（`com.alipay.sdk.*` 未混淆）

### 混淆形态（重要）

**【观察】** 业务/依赖类被 R8 **重打包**到 `com.srap.wash.obf.*`，且类名被替换为非 ASCII 记号
（例：`com.srap.wash.obf.ᛱᛱᛴᛱᛴ`），字段名 `ᛱᛱᛱᛱᤝ`，方法名 `ᛱᛱᛱᛱᛱ`；
JADX 会把这些名字别名成 `C0619 / f2222 / m1610 / mo1446`。
**未被重命名**的只有：`MainActivity`、`MyApplication`、`R`、`logic.model.*`（数据模型）、
`ui.washlist.CountdownService`（Manifest 引用）、`com.alipay.**`（SDK 白名单）。

> 复现：`python dexfull.py` → `dex_classes.json`，键为 `Lcom/srap/...;` 描述符，含非 ASCII 类名。

---

## 2. 导航路由（Compose Navigation）

**【观察】** 路由字符串出现在 `com.srap.wash.obf.ᛱᛱᛴᲇᛶ`（JADX `C0789`，NavDirections 持有类）：

| 路由 | 参数 | 证据 |
|---|---|---|
| `home` | — | `C0789#ᛱᛱᛱᛱᲈ` 内 `"home"`；`C3325#mo180` 调用 `navigate(nav, "home", args, 4)` |
| `scan/code` | — | 同上，`navigate(nav, "scan/code", null, 6)` |
| `detail/{goodsId}` | `goodsId` | `C0789` 内 `"detail/"`、`"detail/{goodsId}"`、`"goodsId"` |
| `login/code/{phone}` | `phone` | `C0789` 内 `"login"`、`"login/code/{phone}"`、`"phone"`；另有 `"login/code/"` 前缀拼接 |

**【观察】** `C0789` 的 `mo178(Object): Object` 是 `switch (index)` 的 NavDirections 构造器（R8 把多个 NavDirections 合成一个类），
其字符串中同时出现 `"Token"`、`"登录成功"` —— 登录成功后写 Token 并跳转。

> 复现：`grep -F "detail/{goodsId}" method_strings.json`、`grep -F 'navigate'`（见 06 的检索式）

---

## 3. 网络层

### 3.1 Base URL 与 Retrofit 装配

**【观察】** 类 `com.srap.wash.obf.ᛱᛱᛶᛴᲀ`（Hilt `@Provides`）方法 `get()` 的常量：

```
networkRepo
Cannot return null from a non-@Nullable @Provides method
com.srap.elecbill.module.ElecBillModule
null cannot be cast to non-null type com.srap.wash.module.IElecBillNetworkRepo.Provider
Provider class not found
okHttpClient
https://userapi.qiekj.com
baseUrl must end in /:
retrofit
Type parameters are unsupported on
API declarations must be interfaces.
create(...)
```

**【推断】** 这里用 `Retrofit.Builder().baseUrl("https://userapi.qiekj.com/").client(okHttpClient).build().create(IElecBillNetworkRepo::class.java)`。
模块名 `com.srap.elecbill.module.ElecBillModule`、仓库接口 `com.srap.wash.module.IElecBillNetworkRepo`（源名保留在 Kotlin 空断言文案里，类本身已被改名）。

### 3.2 12 个端点（完整契约）

**【观察】** 由 DEX 注解目录逐字节还原。接口类 `com.srap.wash.obf.ᛱᛱᛲᲈᛷ`（Retrofit interface），
12 个方法各带 2 个注解：零元素标记注解 `ᛱᛱᛸᲁᛶ`（形态同 `@FormUrlEncoded`）+
带 `value` 的路径注解 `ᛱᛱᲈᲈᛵ`（形态同 `@POST/@GET`）。

| # | 方法签名（DEX 原型） | 路径 | 返回 |
|---|---|---|---|
| 1 | `(I, I, String, String)` | `order/list` | `ᛱᛱᛴᛱᤝ`（Call/挂起返回） |
| 2 | `(I, String)` | `message/index/list` | 同上 |
| 3 | `(String, String, String)` | `trade/create` | 同上 |
| 4 | `(String, String)` | `order/detail` | 同上 |
| 5 | `(String, String)` | `goods/scan/v2` | 同上 |
| 6 | `(String, String, String)` | `user/reg` | 同上 |
| 7 | `(String, I, String)` | `pay/unify/prePay` | 同上 |
| 8 | `(I, String)` | `goods/normal/skus` | 同上 |
| 9 | `(String, String)` | `goods/latestUsed` | 同上 |
| 10 | `(String)` | `user/info` | 同上 |
| 11 | `(String, String)` | `common/sms/sendCode` | 同上 |
| 12 | `(I, String)` | `goods/normal/details` | 同上 |

**【推断】** 末位 `String` 参数在所有 12 个方法上都存在（个别方法只有 1 个 String）→ 很可能是 `token`；
`(I, String)` 形态的 `goods/normal/details` / `goods/normal/skus` 首参为 `goodsId`（Int），
`order/list` 的 `(I, I, String, String)` 为 `(page, pageSize, status, token)`。

**【未知】** 参数级注解（`@Query/@Path/@Field/@Body`）存在但被 R8 改名为单字符类，逐个绑定未还原。

### 3.3 统一签名拦截器 `SigningInterceptor`

**【观察】** 类 `com.srap.wash.obf.ᛱᛱᛴᛱᛴ`（JADX `C0619`）方法 `mo1446` 的常量：

```
SigningInterceptor
intercept: 
signedRequest: 
appSecret=<REDACTED_APP_SECRET>&channel=android_app&timestamp=
&token=
&version=1.60.3&
input
SHA-256
getBytes(...)
%02x
toString(...)
Authorization
Version
1.60.3
channel
android_app
timestamp
sign
GET
```

**【推断】** 签名流程：

1. 取 `token`（`washPrefs` 中的 `Token`）；
2. 拼接待签串：`appSecret=<32B base64>&channel=android_app&timestamp=<毫秒时间戳>&token=<token>&version=1.60.3&`
   （`&` 结尾，字段顺序由常量字面量决定）；
3. `MessageDigest("SHA-256")` → 每字节 `%02x` 拼成 **小写 hex**；
4. 注入请求头：`Authorization: <sign>`、`Version: 1.60.3`、`channel: android_app`、`timestamp: <ts>`；
5. 若原请求是 `GET` 则走无 body 分支（拦截器内出现 `"GET"` 常量与 OkHttp 的 `Expect: 100-continue` 等）。

**【观察】** `appSecret` 是**硬编码在客户端的共享密钥**（同一常量出现在签名串字面量里）。
→ **安全缺陷**：任意第三方可从 APK 提取该密钥并伪造签名。本报告不复述其值。

**【未知】** 是否还有第二个 `timestamp` 单点时效校验、是否对 body 参与摘要（`intercept` 里的 `input` 字样无法单独定性）。

### 3.4 其他网络相关

**【观察】** 包内另有两类与本 App 无关的流量实现（属于被一起打包的第三方 SDK，勿混用）：
- `com.alipay.android.phone.mrpc.core.*` + `mobilegw.alipay.com`（支付宝 SDK 自用通道）
- `com.srap.wash.obf.*` 内的 protobuf-lite（`CodedInputStream`/`Protocol message ...`，来自 alipay apmobilesecuritysdk）

---

## 4. 登录 / 账号流程

**【观察】** 相关常量与类：

| 位置 | 证据 |
|---|---|
| `com.srap.wash.obf.ᛱᛲᛵᛴᲀ#<clinit>` | `washPrefs`、`getSharedPreferences(...)`、`Token`、`""` |
| 路由 `login/code/{phone}`、前缀 `login/code/` | `C0789`、`com.srap.wash.obf.ᛱᛱᲁᲀᛶ#ᛱᛱᛱᛱᛵ` |
| 端点 `common/sms/sendCode` | 接口方法 11 |
| 端点 `user/reg` | 接口方法 6 |
| 端点 `user/info` | 接口方法 10 |
| 模型 `UserRegResponse$Data(token)`、`UserInfoResponse$Data(autoId,id,userName,sex,birthday,phone,headImageId,balance,unCompleteOrders,hasVip,registerTime,newBirthday,gender,vocation,vocationId,hasCertificate)`、`SendSmsCodeResponse(code,msg,data)` | `toString` 常量 |
| UI 文案 | `请输入手机号`、`手机号异常`、`60秒`、`登录`、`登录成功`、`参数错误` |

**【推断】** 登录链路：

```
输入手机号 → common/sms/sendCode(phone, ...)   // 发短信（UI 侧 60 秒倒计时）
           → user/reg(phone, smsCode, ...)     // 首次即注册；返回 data.token
           → 写 SharedPreferences("washPrefs").putString("Token", token)
           → user/info(token)                  // 拉账号信息（余额 balance / 未完成订单 unCompleteOrders / 是否有 VIP）
```

**【观察】** 没有任何"账号密码"登录、第三方 OAuth、或自建会话 Cookie 的痕迹；
鉴权唯一凭据就是 `washPrefs.Token` + 每请求的 `Authorization` 签名。

**【未知】** `user/reg` 的第 3 个 String 参数语义（可能是 `channel` 或设备指纹）。

---

## 5. 数据与本地存储

**【观察】**
- `SharedPreferences` 名 `washPrefs`，键 `Token`（`ᛱᛲᛵᛴᲀ#<clinit>`）
- Room 存在但仅见 WorkManager 自身表（`workspec`、`worktag`、`workprogress`）—— **未发现业务实体表**；
  `CountdownService` 的剩余时间来自 **Intent extras**（`residualTime`、`total`/`id`），不落库
- `UpdateTime` 相关：`com.srap.wash.UPDATE_TIME` 是**自定义广播 action**（见 03）

**【推断】** 社区版是"无本地设备库"的极简实现：首页/历史都靠 `goods/latestUsed` 一次拉取 + 内存态，
这也是它对"设备数量少"无解的原因（对照官方版需另行取证）。

---

## 6. 复现命令

```bash
# 1) 只读解包（不修改原 APK）
python .work/re/community/extract.py          # 152 条目 → unpacked/
# 2) 重建 DEX 元数据与常量归属
python .work/re/community/dexfull.py          # dex_classes.json / string_usage.json
python .work/re/community/dexscan3.py         # method_strings.json
# 3) 还原 Retrofit 契约（注解解析，固定宽度 LE）
python .work/re/community/p18.py
# 4) JADX 侧复核（REA）
#    inspect_android_class("com.srap.wash.obf.ᛱᛱᛴᛱᛴ")
#    inspect_android_method("...ᛱᛱᛴᛱᛴ", "mo1446")
```

# 01 · 身份、鉴权、签名与 H5/原生边界

> APK：`胖乖生活 - 官方版.apk`，SHA-256 `c08e572c14c8d9c93a4313305d2b9a2899db2943c1058e8b9b5eba081855ee03`
> 所有密钥/令牌/手机号/订单号已打码（见 06 的脱敏清单）。

---

## 1. 网络栈与服务端地址

### 1.1 组成（静态观察，high）

| 层 | 类 | 说明 |
| --- | --- | --- |
| Service 定义 | `com.qiekj.user.http.ApiService` | 309 个 `@POST/@GET` 注解方法，`@FieldMap Map<String,String>` + `Continuation` |
| 本地生活/社区 | `com.qiekj.user.http.StarsApi` | base `BuildConfig.LOCAL_LIFE_HOST`（`https://stars.qiekj.com/`） |
| 未使用 | `com.qiekj.user.http.DisApiService` | 4 方法，无外部调用点（`xrefs.tsv`） |
| 客户端构建 | `com.qiekj.user.http.NetworkApi`（继承 `me.qiekj.jetpackmvvm.network.BaseNetworkApi`） | 注册拦截器与 Converter |
| Service 获取 | `com.qiekj.user.http.NetworkApiKt` | `getApiService/getUserService`（HOST_URL）、`getQeService`（MALL_HOST_URL）、`getStarsService`、调试 `getYApiService`（yapi mock） |

> 边界细节（high）：`getUploadService`/`getStarsUploadService` 是**裸 Retrofit**（`new OkHttpClient()`，不挂任何拦截器）→ 上传请求**不带** `Authorization/sign/timestamp` 头；对应接口为 `uploadFile2`、`uploadFileMuch`、`v1/upload/image`。社区版若实现上传需自行处理鉴权。

`NetworkApi.setHttpClientBuilder` 注册顺序（决定请求头/签名由谁生效）：

```
HeadInterceptor → BusinessErrorReportInterceptor → FliggyCouponInterceptor → LogInterceptor(NONE)
超时 connect/read/write = 5s；缓存 qekj_cache
特殊：路径含 /icbcWallet/ 超时 10s、含 /tapRedPacket/ 超时 8s
```
（证据：`NetworkApi.java:83-109`，REA ev_b79b3521…fd0）

### 1.2 Base URL 全表（`com.qiekj.user.BuildConfig`）

| 常量 | 值 |
| --- | --- |
| `HOST_URL` | `https://userapi.qiekj.com/` |
| `LOCAL_LIFE_HOST` | `https://stars.qiekj.com/` |
| `MALL_HOST_URL` | `https://qemyapi.qiekj.com/` |
| `H5_HOST` | `https://h5.qiekj.com/` |
| `H5_USER_HOST` | `https://h5user.qiekj.com/` |
| `AI_API_HOST` | `https://ai-api.qiekj.com/` |
| `IM_SERVER_HOST` | `imserver.qiekj.com` |
| 调试残留 | `http://yapi.qiekj.com/mock/11/`、`APP_SERVER_ADDRESS=http://192.168.10.25:8888` |

其他出现在代码/字符串中的域名：`clean-gateway.qiekj.com/api/gray/check`（灰度）、`redirect-app.qiekj.com/app/`（外跳）、`static.qiekj.com`（图片/静态页 `static/page/bridge/index.html`）。

---

## 2. 请求头与签名

### 2.1 `HeadInterceptor.intercept`（源码直读，high）

```java
token = CacheUtil.getToken();          // MMKV "token"，空串兜底
ts    = String.valueOf(System.currentTimeMillis());
sign  = SHA256("appSecret=" + <SECRET> + "&channel=android_app&timestamp=" + ts
             + "&token=" + token + "&version=" + versionName + "&" + request.url().encodedPath());
headers:
  Authorization        : token
  Version              : <versionName>         // 头名来自 com.alipay.sdk.m.s.e.g == "Version"
  channel              : PgAdSdk.APP_CHANNEL   // == "android_app"
  phoneBrand           : BrandUtils.getDeviceBrand()
  deviceId             : CacheUtil.getOaid()   // OAID
  timestamp            : ts
  sign                 : sign                  // 头名来自 com.anythink.core.common.l.f.ac == "sign"
  User-Agent           : userAgent()
body: 原 form body 原样保留，非空 token 追加 "&token=" + token
```

- `<SECRET>`：`HeadInterceptor.secret` 为 `Base64.decode("<REDACTED>")` 的静态字段，**本报告不复制**。
- `User-Agent` 由 `buildUserAgent()` 生成（品牌/型号/系统/版本拼接，`toHeaderSafe` 清洗）。

### 2.2 位置风控签名 `orderRiskSign`（high）

仅对以下三个路径附加（源码写死）：

```
/goods/shower/unlock      /goods/water/unlock      /trade/create
```

```java
orderRiskSign = SHA256("appSecret=" + <LOCATION_SECRET> + "&categoryCode=" + hdr("categoryCode")
                    + "&channel=android_app&imei=" + hdr("imei") + "&lat=" + hdr("lat")
                    + "&lng=" + hdr("lng") + "&timestamp=" + ts + "&token=" + token
                    + "&version=" + versionName + "&" + encodedPath);
orderRiskTimestamp = ts
```

`<LOCATION_SECRET>` 同样打码。注意：`lat/lng` 来自 `CacheUtil.getUserLocation()`，`imei` 为设备 IMEI（有权限时）或占位。

### 2.3 另一套签名 `SignInterceptor`（**未被使用**，high）

`com.qiekj.user.http.interceptor.SignInterceptor` 对 FormBody 做：非空参数 `k=v` 列表 + `_timestamp=<ms>` + `_appid=<REDACTED_APPID>`，`Collections.sort` 后 `&` 连接，`Sha1Utils.encode`（SHA-1）得到 `_sign`，写回 body。

- 该类在 `NetworkApi` 中**没有注册**；全 DEX 扫描（13 个 dex）未发现 `new SignInterceptor()` 的调用点（`xrefs.tsv` 中仅自身内部引用）。
- 判定：**本版本该拦截器为死代码**；合同端的 `_sign/_timestamp` 体系不参与现网请求。（若后续版本重新注册，需重新评估。）

### 2.4 统一响应与错误上报

- 响应 `ApiResponse<T>`：`{code,msg,data}`（`com.qiekj.user.base.ApiResponse`，Kotlin Serialization）。
- `BusinessErrorReportInterceptor`：`code != 0` 时把 url、参数、`msg`、原始 body 上报到阿里云日志（`AliLogUtil.exceptionLog`，业务 `BusinessError`/`51`）。**它不做 token 刷新或重登录**。

---

## 3. 令牌生命周期（high，含一处有界否定）

| 环节 | 事实 |
| --- | --- |
| 存储 | `com.qiekj.user.manager.CacheUtil`：`MMKV.defaultMMKV().encode("token", token)`；读取 `decodeString("token","")` |
| 下发 | 请求头 `Authorization` + body `token`（GET 用 `@Query("token")`） |
| 用户资料 | `MMKV "userInfo"`（Parcelable `UserInfoBean`）、`MMKV "oaid"`、`MMKV "encodeUserId"` 等 |
| 清空 | `CacheUtil.clear()`：清 token、getui gtcId、学校、encodeUserId、商城缓存等（登出路径） |
| 刷新 | **不存在**：`ApiService` 309 个接口中无 `refresh`/`refreshToken` 类方法；代码中没有 401 自动续期逻辑 |
| 失效处理 | 依赖服务端 `code/msg`，由各 `BaseViewModel` 的异常回调 toast；页面级判断用 `CacheUtil.getToken()` 是否为空 |

> 该「无刷新」结论为有界否定：范围＝本 APK 的 `ApiService`/`StarsApi`/`DisApiService` 全量注解与 DEX 字符串检索（`refresh|renew|refreshToken` 仅命中无关业务名），不代表服务端没有续期能力。

---

## 4. 登录 / 注册 / 三方绑定

入口：`com.qiekj.user.viewmodel.LoginViewModel`（1741 行），全部走 `getUserService()`（HOST_URL）。

| 接口 | ApiService 方法 | 客户端参数（字面键） | 返回 | 说明 |
| --- | --- | --- | --- | --- |
| `user/reg` | `login(phone, authCode)` | `channel=android_app`、`phone`、`verify`=<短信码> | `LoginBean` | 手机号+验证码登录/注册合一 |
| `user/regWithoutVerify` | `verify(...)` | 同上（`verify`） | `LoginBean` | 免验证码分支（服务端判定） |
| `user/reg/oneClick` | `oneClickLogin(phoneToken)` | `channel`、`phoneToken`、`authorizationClientType="401"` | `LoginBean` | 阿里云一键登录（`AliyunOneClickLoginManager`） |
| `user/smsCode` | `sendCode` | `phone`、`template`（`ClickCommon.CLICK_SCENE_TEMPLATE=="template"`） | Boolean | 发码 |
| `user/smsCode/captcha` | `sendCodeWithCaptcha` | `phone`、`businessType`(来自 `SmsScene`)、`authorizationClientType="401"` | Boolean | 带图形/行为验证的发码 |
| `captcha/checkCaptcha` | `checkCaptcha` | `suitScene="3"`、`userPhone`、`validate`（`com.alipay.sdk.m.n.c.j=="validate"`） | Boolean | 验证码校验 |
| `captcha/checkCaptchaValid` | `checkCaptchaValid` | `captchaParams(phone,scene)` + `captchaVerifyParam` | `CaptchaValidBean` | 阿里云验证码 SDK 回执 |
| `user/checkLogin` | `checkLogin(Map)` | 由调用方组装（`TestViewModel.miaoYanCheck`） | `LoginBean` | 登录态校验（非主流路径） |
| `user/info` | `userInfo(Map)` | `token` 由拦截器注入 | `UserInfoBean` | 8 处调用（我的/首页/设置/订单等） |
| `user/userHome` | `userHome(Map)` | — | `LoginBean` | 个人主页聚合 |
| `user/info/edit` | `infoEdit` | `sex`、`birthday` 等（`MyViewModel.editInfo`） | String | 资料编辑 |
| `user/headImage/edit` | `updateHeadImg` | 头像 id/url | String | 头像 |
| `user/encrypt/phone` | `encryptPhone` | 手机号密文 | — | 手机号加密传输 |
| `user/replacePhone` / `/oneClick` | `replacePhone*` | `phone`、`code`、`replaceMode`、`forceMode` / `phoneToken`+`replaceMode="0|1"` | `ReplacePhoneBean` | 换绑手机 |
| `alipay/openId/login` | `aliLogin` | `authCode` | `LoginBean` | 支付宝授权登录（`AuthTask.authV2`） |
| `alipay/openId/bind` `/forced` `/oneClick` `/justBind` `/unbind` | `aliBind*`/`zfbBind`/`zfbUnbind` | `authCode`/`openId` + `bindMode`/`forcedBindToken` | `LoginBean`/`ReplacePhoneBean` | 支付宝绑定/强制绑定/解绑 |
| `wechat/unionId/login` `/bind` `/forced` `/oneClick` `/justBind` `/unbind` | `wechatLogin` 等 | `unionId`/`code`、`phone`、`skipCode`、`avatar`、`nickname`、`gender` | `LoginBean` | 微信登录/绑定 |
| `user/getuiBindUser` | `getuiBindUser` | `clientId` 等 | — | 个推绑定 |
| `user/getEncodeUserId` | `getEncodeUserId` | — | String | 对外脱敏用户号（写入 MMKV） |
| `user/balance` | `userBalance` | — | `UserBalance` | 钱包余额 |
| `user/qiyukf?token=` | H5 | — | — | 七鱼客服（H5，token 作为 query） |

### 4.1 登录态时序（推断，medium）

1. 启动 → `CacheUtil.getToken()` 为空 → 进入登录页（`LoginViewModel`）。
2. 发码 `user/smsCode`（可带阿里云验证码）→ `user/reg`（`verify`）→ 返回 `LoginBean`（含 token 与用户信息）。
3. `LoginBean.token` 写入 MMKV；随后 `user/info`、`user/userHome` 拉资料。
4. 三方：支付宝 `AuthTask.authV2(authInfo)` 得 `auth_code` → `alipay/openId/login`；微信 `unionId` → `wechat/unionId/login`。
5. 一键登录：`AliyunOneClickLoginManager` 取 `phoneToken` → `user/reg/oneClick`（`authorizationClientType=401`）。

> `authorizationClientType=401`、`channel=android_app` 是客户端固定常量；服务端是否强校验未验证。

---

## 5. H5 与原生边界

### 5.1 H5 宿主

| 宿主类 | 用途 |
| --- | --- |
| `com.qiekj.user.ui.activity.web.WebViewAct` | 通用 H5 容器（AgentWeb） |
| `WebViewFragment` | 实际 WebView + JS 桥（`JsInterface`/`jsPromptMethod`） |
| `TransparentWebViewAct` / `TransparentNoDimWebViewAct` | 透明弹层 H5（营销/分享） |
| `BottomWebViewAct`、`OtherWebViewAct`、`ZYWebViewAct`、`WebViewActivity` | 变体容器 |
| `XiaoanJsBridgeModule`、`YouzanH5Bridge` | 小安/有赞专用桥 |

H5 基址与页面常量集中在 `com.qiekj.user.manager.C`（64 个 `getXXX_H5()` 访问器），例如：`HZ_H5`（合作商）、`CHARGE_H5`/`CHARGE_H5_PULSE`/`CHARGE_FOUR_WHEEL_H5*`（充电）、`WALLET`、`INTEGRAL_H5`、`MALL_ORDER_H5`、`VIP_RECHARGE`、`WATER_QUOTA_BUY/LIST`、`LEASE_AIRCON_H5`、`HELP_GUIDE`、`REG_AGREEMENT` 等。

### 5.2 JS → 原生（`webView.evaluateJavascript` / prompt 通道）

`WebViewFragment.jsPromptMethod` 按 `message` 分派，全部字符串（静态观察）：

```
getUserInfo            getAppSign             getLocationInfo
getAppStateBarAndNavBarHeight                 initQuekeLoginOptions
scan                   commonUploadPictures   savePictureToAlbum
jumpNativePage         toShopDetailPage       openCommonWebViewAlert
aliyunFaceAuth
```

另有一组直接方法供 H5 回调：`paySuccess(int payType)`、`payCancel(int payType)`、`zfbBind(String authCode)`、`chargeWxPaySuccess()`。

**安全相关（重要，仅记录不利用）**：`getAppSign` 允许 H5 传入 `urlStr`，原生用与 §2.1 相同的 `appSecret` 计算 `sign` 并回传（`WebViewFragment.java:1569-1594`）。即：H5 页面可间接获得任意路径的请求签名。密钥同样打码。

### 5.3 原生 → H5（注入）

- WebView 设置 `addJavascriptInterface`（`JsInterface`）+ 自定义 UA；H5 支付页回调原生 `paySuccess/payCancel`。
- 有赞链路：`YouzanH5Bridge` + `YouzanPayReturnWatcher`（`getYouzanShopUrl` 存于 MMKV）。

---

## 6. 与社区版对比要点（供 task-2 交叉）

- 官方版主接口全部在 `userapi.qiekj.com`，H5 域 `h5.qiekj.com / h5user.qiekj.com`；社区版若只实现扫码调用，仅需 `goods/scan/v2`、`goods/normal/details`、`goods/attachList/v3`、`trade/create`、`pay/unify/prePay`、`order/pay_status` 一组。
- 签名头 `sign`/`orderRiskSign` 与 `appSecret` 绑定 **1.152.0**；换版本号会改变签名输入（`version` 参与计算），因此复刻端必须固定 `version` 或使用服务端下发的等价凭证（未验证是否存在此类通道）。

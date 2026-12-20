# 第三方组件与许可（PangGuai 社区版 Android 客户端）

本应用在二进制中静态包含以下第三方库。此处仅作许可告知，未修改任何第三方源码。

| 组件 | 版本 | 许可 |
| --- | --- | --- |
| AndroidX Core / Activity / Lifecycle / Compose / Room / DataStore / CameraX | 由 Compose BOM 2026.12.00 与各显式版本锁定 | Apache License 2.0 |
| Kotlin 标准库 / kotlinx.coroutines / kotlinx.serialization | 2.5.0 / 1.11.0 / 1.13.0 | Apache License 2.0 |
| OkHttp | 4.12.0 | Apache License 2.0 |
| Miuix（`top.yukonga.miuix.kmp`） | 0.9.5-rc06 | Apache License 2.0 |
| ZXing core（二维码解码） | 3.6.0 | Apache License 2.0 |
| 支付宝开放平台 SDK（`com.alipay.sdk:alipaysdk-android`） | 15.8.43 | 支付宝开放平台开发者协议（闭源，随 AAR 分发） |

说明：

- 支付宝 SDK 仅用于把已签名的支付串交给支付宝客户端，以及免密代扣签约；应用自身不发起扣款，
  支付结果以服务端 `order/pay_status` 为准。
- 应用不包含 Google Play Services 依赖；相机取景使用 CameraX，二维码解码使用 ZXing。
- 发布包中不包含上游（胖乖官方）签名密钥；真实上游访问需自有授权凭据，见 README 与
  `docs/architecture-android.md`。

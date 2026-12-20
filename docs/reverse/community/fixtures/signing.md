# fixtures/signing.md — 签名与鉴权夹具（全脱敏）

> **重要**：本文件**不包含**任何真实密钥。所有 secret 均为 `<REDACTED_*>` 占位。
> 复现签名时请使用你自己的测试密钥或由自有服务端下发，**不要**从 APK 提取生产密钥后再用。

## 1. 请求形态（观察）

```
POST https://userapi.qiekj.com/<path>
Authorization: <sign>
Version: 1.60.3
channel: android_app
timestamp: <epoch-millis>
Content-Type: application/x-www-form-urlencoded   (推断)
```

查询/表单参数中同时带：

```
appSecret=<REDACTED_APP_SECRET>
channel=android_app
timestamp=<epoch-millis>
token=<washPrefs.Token>
version=1.60.3
```

## 2. 待签串模板（推断，字段顺序来自常量字面量）

```
appSecret=<REDACTED_APP_SECRET>&channel=android_app&timestamp={ts}&token={token}&version=1.60.3&
```

- 前缀常量：`appSecret=...&channel=android_app&timestamp=`
- 中段常量：`&token=`
- 后缀常量：`&version=1.60.3&`
- ⇒ 拼接顺序被这三段字面量**硬编码**，不可重排

## 3. 摘要算法（推断）

```
sign = hex_lower( SHA-256( canonical_string_bytes ) )
```

证据：`"SHA-256"`、`"getBytes(...)"`、`"%02x"`、`"toString(...)"` 四个常量出现在同一方法
（`com.srap.wash.obf.ᛱᛱᛴᛱᛴ#mo1446`，JADX `C0619`）。

## 4. 伪代码（用于自查，不含真实值）

```kotlin
fun sign(token: String, ts: Long, secret: String): String {
    val canonical = "appSecret=$secret" +
                    "&channel=android_app" +
                    "&timestamp=$ts" +
                    "&token=$token" +
                    "&version=1.60.3&"
    val d = MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray())
    return d.joinToString("") { "%02x".format(it) }
}
```

## 5. 本地自检向量（用假密钥，仅验证拼接与摘要逻辑）

```yaml
selftest:
  secret: "TEST_ONLY_SECRET_NOT_REAL_0000000000000000="
  token:  "TEST_TOKEN_0000"
  ts:     1700000000000
  canonical: "appSecret=TEST_ONLY_SECRET_NOT_REAL_0000000000000000=&channel=android_app&timestamp=1700000000000&token=TEST_TOKEN_0000&version=1.60.3&"
  expected_sign: "<用上一行字节跑 SHA-256 后取小写 hex —— 本地自行计算，勿信手写值>"
```

校验命令：

```bash
printf '%s' 'appSecret=TEST_ONLY_SECRET_NOT_REAL_0000000000000000=&channel=android_app&timestamp=1700000000000&token=TEST_TOKEN_0000&version=1.60.3&' \
  | sha256sum
# 与 APK 行为比对时，只需确认"拼接一致 + 小写 hex"；数值本身无意义
```

## 6. Token 存储

```yaml
storage:
  type: SharedPreferences
  name: washPrefs
  key: Token
  default: ""        # 空串表示未登录
```

## 7. 风险与建议

| 风险 | 说明 | 建议 |
|---|---|---|
| 共享密钥硬编码 | `appSecret` 在同一 APK 内的所有用户共用；提取后可任意伪造签名 | 新客户端**不得**复用；签名下沉到自有服务端，或申请独立 appId/secret |
| 无防重放 | 待签串含 `timestamp`，但客户端未见与服务端的时间窗校验逻辑（服务端行为未知） | 服务端加时间窗 + nonce |
| 明文 http 关闭 | OkHttp 常量有 `CLEARTEXT communication not enabled for client` → 已禁明文 | 保持 https |
| Token 明文存 prefs | `washPrefs` 无加密（未见 EncryptedSharedPreferences） | 新客户端用 EncryptedSharedPreferences / Keystore |

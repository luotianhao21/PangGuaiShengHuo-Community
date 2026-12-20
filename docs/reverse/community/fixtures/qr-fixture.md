# fixtures/qr-fixture.md — 二维码夹具与判定方法

## 1. 已知事实（观察）

| 项 | 事实 |
|---|---|
| 引擎 | ZXing JourneyApps（`com.journeyapps.barcodescanner.CaptureActivity`） |
| 结果处理 | 扫码结果字符串**原样**作为 `goods/scan/v2` 的第 1 个参数提交 |
| 客户端解析 | **无**（无 Uri.parse / JSONObject / 前缀校验 / 长度校验的常量） |
| 失败提示 | `无效设备`（Toast）→ `navigate("home")` |
| 相册扫码 | **不支持**（`相册/图库/album/gallery/MediaStore/ACTION_PICK/GET_CONTENT` 命中 0） |
| 支持的码制 | 由 ZXing `SCAN_FORMATS` 决定，**未在字节码里看到显式设置** → 推断为 JourneyApps 默认（QR_CODE + 一维码全集） |

## 2. 载荷格式：未知（3 个候选）

客户端不解析 ⇒ 无法从静态代码推出格式。以下三种形态**都能通过当前实现**，
必须用真实扫码抓包来判定（见 §3 判定法）。

### 候选 A：URL（含 query）
```
https://<pangguai-domain>/<path>?goodsId=<ID>&sign=<SIG>
```

### 候选 B：短码 / 纯数字
```
<20 位以内数字或 base62 短码>
```

### 候选 C：自定义 scheme / JSON
```
pangguai://device?code=<CODE>
{"g":"<GOODS_ID>","s":"<SIG>"}
```

> 任一形态下，**新客户端都应把原文当不透明字符串**提交 `goods/scan/v2`，
> 不要自行拆字段——否则服务端改格式即失效。

## 3. 判定方法（一次实验即可锁定）

1. 在**官方/社区原版 App** 上扫一台真实设备码，用 mitmproxy 抓 `POST https://userapi.qiekj.com/goods/scan/v2`；
2. 看请求体第 1 个参数（`qr`）的**原文**；
3. 对同一二维码再用任意扫码工具（如 ZXing 测试页）读一次，比对是否一致；
4. 把该原文写进下表 `observedPayload`，格式即锁定。

```yaml
qr_probe:
  device_serial: "<本机序列号脱敏>"
  observed_payload: "<待填：扫码原文>"
  payload_kind: "<url|shortcode|scheme|json>"
  raw_scan_tool: "<zxing|other>"
  request:
    url: "https://userapi.qiekj.com/goods/scan/v2"
    body_param0: "<同上 observed_payload>"
  response_summary:
    code: "<int>"
    data.id: "<GOODS_ID>"
    data.categoryCode: "<关键：四类设备分类依据>"
```

## 4. 四类设备分类：需要采集的最小样本集

为把"洗烘 / 饮水 / 淋浴 / 吹风"映射到 `categoryCode`（或 `type`/`shopType`），
每种设备各扫 1 台，记录：

```yaml
category_probe:
  - { kind: "洗烘",   categoryCode: "<>", categoryName: "<>", type: "<>", shopType: "<>", mpPositionType: "<>" }
  - { kind: "饮水",   categoryCode: "<>", categoryName: "<>", type: "<>", shopType: "<>", mpPositionType: "<>" }
  - { kind: "淋浴",   categoryCode: "<>", categoryName: "<>", type: "<>", shopType: "<>", mpPositionType: "<>" }
  - { kind: "吹风",   categoryCode: "<>", categoryName: "<>", type: "<>", shopType: "<>", mpPositionType: "<>" }
```

拿到 4 行后：`categoryCode`（或 `categoryName`）即可作为**唯一分类真源**，
`machineType` / `parentTypeId`（订单侧）用作交叉校验。

## 5. 反面提醒（避免误学社区版）

| 社区版的做法 | 新客户端应改为 |
|---|---|
| 扫码失败统一 `无效设备` | 区分"码不是胖乖的" / "设备不存在" / "设备已下线" |
| 扫码结果零解析 | 允许附加**保守**校验（前缀/长度）以防误扫，但**必须仍把原文上传** |
| 无相册扫码 | 需要支持（用户明确要求） |
| 扫码→详情无中间态 | 增加"加载中/失败重试"三态，避免 Toast 后直接踢回首页 |

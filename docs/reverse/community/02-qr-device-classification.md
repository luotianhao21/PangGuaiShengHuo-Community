# 02 · 扫一扫 / 二维码 / 四类设备分类

## 1. 扫一扫的实现

**【观察】**

| 项 | 证据 |
|---|---|
| 扫码页面路由 | `scan/code`（`C3325#mo180` 中 `navigate(nav, "scan/code", null, 6)`） |
| 二维码识别引擎 | ZXing JourneyApps：Manifest 声明 `com.journeyapps.barcodescanner.CaptureActivity`（`screenOrientation=fullSensor`）+ `com.google.zxing.client.android.SCAN` intent 常量 |
| ZXing 参数常量 | `SCAN_TYPE`、`SCAN_FORMATS`、`PROMPT_MESSAGE`、`BEEP_ENABLED`、`ORIENTATION`、`BARCODE_IMAGE_ENABLED`、`SCAN_ORIENTATION_LOCKED` |
| 取景提示文案 | `扫描二维码`、`请将二维码移入取景框` |
| ViewModel | 类 `com.srap.wash.obf.ᛱᛲᛳᲁᛸ`，tag `[ScanCodeViewModel] `、异常分支 `[ScanCodeViewModel] 异常` |
| 失败路径 | `Toast("无效设备")` + `navigate("home")`（`C3325#mo180` case 0） |
| 成功路径 | `navigate("scan/code")`（case default）/ `detail/{goodsId}`（`C0789` 的 `detail/` + `goodsId` 构造） |

### 相册扫码：**社区版没有**

**【观察】** 全包字符串中**不存在** `相册`、`图库`、`album`、`gallery`、`MediaStore`、
`ACTION_PICK`、`GET_CONTENT`、`ACTION_IMAGE_CAPTURE` 任何一个（逐项 grep 命中数均为 0）。
→ **社区版只支持相机实时扫码，不支持从相册挑图**。
（这是新客户端需要额外实现的能力，不能"学习社区版"——社区版没有这条链路。）

---

## 2. 二维码内容的解析方式

**【观察】** 扫码结果字符串被**原样**作为参数送给 `goods/scan/v2`：

- 接口方法 5：`(String, String)` → `goods/scan/v2`
- 客户端侧**没有任何二维码结构解析**：`ScanCodeViewModel` 只做 `msg` 空判 + 异常捕获，
  既无 `Uri.parse`、无 `JSONObject`、无固定前缀/长度校验的常量
- 唯一"校验"是服务端失败后弹 `无效设备`

**【推断】** 二维码载荷 = 服务端自有的设备串（可能是短码或 URL），
客户端把它当作**不透明 token** 提交，由 `goods/scan/v2` 反查设备；解析责任全在服务端。

**【未知】** 二维码字面格式（URL / JSON / 纯数字 / 带签名串）——需要真实二维码或服务端契约验证。
`fixtures/qr-fixture.md` 给出了可用于对齐的三种候选形态与判定方法。

---

## 3. 四类设备（洗烘 / 饮水 / 淋浴 / 吹风）分类

### 结论：**社区版完全没有四类分类逻辑，只有洗衣机**

**【观察 1｜文案层】全包 58 条中文常量里与设备品类相关的只有"洗衣机"：**

```
洗衣机列表        洗衣机详细        该洗衣机正在使用中...
洗衣倒计时        剩余洗衣时间：    洗衣倒计时(通知标题)
```

**没有**"洗烘/烘干/饮水/淋浴/吹风/热水/吹风机"等任何字样（逐词 grep 命中 0）。

**【观察 2｜UI 层】唯一一处"品类相关"的取值来自服务端字段，且没有任何 switch 分支：**
`GoodsScanResponse.data` 携带 `categoryCode`、`categoryName`、`type`、`shopType`、`mpPositionType`、`shopWhitelist`，
但客户端未见按 `categoryCode/categoryName` 分流的代码路径（`method_strings.json` 中这些字段只出现在 `toString`）。

**【观察 3｜订单模型】** `OrderListResponse$Item` / `OrderDetailResponse$Data` 同时有
`machineType`、`parentTypeId`、`machineFunctionName` —— 说明**服务端**是有设备类型体系的，
社区版只是把它当展示字符串打印，不参与逻辑。

### 若要做四类分类：可用的服务端字段（建议的判定依据）

| 字段 | 出现位置 | 语义（推断） |
|---|---|---|
| `categoryCode` / `categoryName` | `goods/scan/v2` → `data` | 设备品类编码/名称（主判据） |
| `type` | 同上 | 设备子类型 |
| `shopType` | 同上 | 门店/场景类型 |
| `mpPositionType` | 同上 | 小程序位置类型 |
| `machineType` / `parentTypeId` / `machineFunctionName` | `order/list`、`order/detail` | 订单侧设备类型（可与扫码结果互校） |

**【未知】** `categoryCode` 的实际取值与"洗烘/饮水/淋浴/吹风"的映射关系——需要真实响应样本；
本报告不给猜测映射，以免把推断当契约。

---

## 4. 从二维码进入"设备调用页"的完整链路

```
[扫码页 scan/code]
   CaptureActivity → 字符串 qr
        │
        ▼
ScanCodeViewModel  ──►  POST goods/scan/v2  (qr, token)
        │                     │
        │  code!=0 / 异常      │ code==0 → data{ id, shopId, categoryCode, categoryName,
        │                     │            type, shopCanReserve, shopWhitelist,
        ▼                     │            mpPositionType, shopType,
   Toast("无效设备")          │            jumpToAlipayFlag, jumpToAlipayFlag2 }
   navigate("home")           ▼
                        navigate("detail/" + goodsId)
                              │
                              ▼
                    [设备详情页 detail/{goodsId}]
                        ├─ POST goods/normal/details (goodsId:Int, token)
                        │     → data{ goodsId, name, categoryCode, subCategoryId,
                        │              orgId, orgName, orgAttribute, positionId,
                        │              soldState, stockType, payTypes, createTime,
                        │              deviceId, communication, brandName, brandLogo,
                        │              brandExposure, serviceTelephone }
                        ├─ POST goods/normal/skus (goodsId:Int, token)
                        │     → data{ skuId, name, feature, price, vipDiscountPrice,
                        │              discountPrice, vipDiscount, discount, unit, stockState }
                        └─ （下单/支付见 05）
```

**【观察】** `goods/scan/v2` 返回里 `jumpToAlipayFlag` / `jumpToAlipayFlag2` 两个 flag
直接决定"是否跳支付宝"分支（字符串仅出现在模型 `toString`，未见客户端消费点）→ 是否为服务端灰度开关，**未知**。

**【观察】** `GoodsDetailsResponse.data` 有 `communication`、`deviceId`、`positionId`、`serviceTelephone`：
`communication`（通信方式，如 4G/蓝牙）与订单模型里的 `isBluetooth` 呼应，说明**社区版存在蓝牙设备形态**的字段，
但 UI 里没有蓝牙相关文案或权限（无 `BLUETOOTH_*` 权限）→ **推断**：服务端有该形态，社区版未实现。

---

## 5. 关键结论（供新客户端决策）

1. 扫码只负责"拿到一个字符串"，**格式解析必须放在服务端或由新客户端兼容多种形态**。
2. 社区版**不能**作为"四类设备分类"的参考实现——它只有洗衣机；分类能力需要新设计。
3. 相册扫码**必须自研**（社区版无此功能）。
4. 从扫码到调用页只有 3 步：`goods/scan/v2` → `goods/normal/details` → `goods/normal/skus`，
   价格/时长都在 `skus` 里（`price`/`discountPrice`/`vipDiscountPrice`/`unit`/`stockState`）。

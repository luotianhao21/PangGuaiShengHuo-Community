# 03 · 设备调用页：状态、剩余时间、刷新与启停

## 1. 状态字段与取值映射

**【观察】** `com.srap.wash.logic.model.LatestUsedResponse$Data` 的字段（由 `toString` 常量还原，顺序即声明序）：

```
Data(goodsId=, goodsName=, orgId=, orgName=, workStatus=)
```

**【观察，关键】** `com.srap.wash.obf.ᛱᛲᛷᤝᲈ`（JADX `C4075`）的 `mo35` 是"最近使用设备卡片"的 Compose 渲染 lambda，
其中状态判定写死为三元表达式：

```java
// 文本
str = (residual != null)
        ? DateTimeFormatter.ofPattern("mm:ss").withZone(ZoneId.systemDefault())
                        .format(Instant.ofEpochSecond(c2805.m4703()))
        : (data.getWorkStatus() == 10 ? "空闲" : "忙碌");

// 图标（同一次调用里的另一处三元）
AbstractC0483.m1352(null,
        data.getWorkStatus() == 10 ? C0806.f2692 : C0806.f2691, 0L, c0903, 0);
```

→ **设备状态码：`workStatus == 10` = 空闲（idle）；其余值 = 忙碌（busy）**。
→ 有剩余时间时**优先显示 `mm:ss`**，无则显示 `空闲/忙碌`。

**【观察】** 文案常量只有 `空闲`、`忙碌` 两个（`strings_cjk.txt`），没有"故障/离线/维护"等第三态文字。

**【未知】** `workStatus` 的完整枚举（是否还有其他值如 0/1/20/30）。当前只能确定 `10` 的语义。

### 扫码/详情侧的状态字段（不同字段，勿混用）

| 模型 | 字段 | 推断语义 |
|---|---|---|
| `LatestUsedResponse.data` | `workStatus` | **运行状态**（10=空闲） |
| `GoodsDetailsResponse.data` | `soldState` | 售卖状态（是否可下单） |
| `GoodsSkusResponse.data` | `stockState` | 库存/可售状态 |
| `OrderListResponse.item` | `orderStatus`、`orderType`、`isBluetooth` | 订单状态/类型、是否蓝牙机 |

**【推断】** `soldState`/`stockState` 才是决定"能否点开始"的闸门，`workStatus` 只决定"显示空闲/忙碌"。

---

## 2. 剩余时间：本地倒计时（前台服务）

**【观察】** `com.srap.wash.ui.washlist.CountdownService`（Manifest: `foregroundServiceType="dataSync"`）

字段（JADX 类型）：

| 混淆名 | 类型 | 推断语义 |
|---|---|---|
| `ᛱᛱᛱᛱᤝ` (f14390) | `String` | 通知渠道 id |
| `ᛱᛱᛱᛱᤞ` (f14391) | `long` | **剩余秒数 residual**（每秒 −1，`>0` 才继续） |
| `ᛱᛱᛱᛱᲀ` (f14392) | `long` | **总秒数 total**（用于进度百分比） |
| `ᛱᛱᛱᛱᲁ` (f14393) | `int` | 设备/订单 id（随广播下发） |
| `ᛱᛱᛱᛱᲇ` (f14394) | `ᛱᛲᛵᛱᲇ` | 协程/伴生持有者 |

**【观察】** `m7022`（suspend 循环，smali 证据）：

```
:goto_34
  v4 = this.residual            // f14391
  if (v4 <= 0) → stopForeground(2) / return
  Intent("com.srap.wash.UPDATE_TIME")
        .putExtra("residualTime", v4)      // Long
        .putExtra("id", this.id)           // Int
  sendBroadcast(intent)
  delay(1000)                              // const-wide/16 0x3e8
  this.residual = this.residual - 1
  NotificationManager.notify(1, m7023(residual, total))
  goto :goto_34
```

→ **刷新方式 = 客户端本地每秒递减 + 广播 + 通知栏更新，服务端不参与倒计时**。

**【观察】** `m7023(long residual, long total)`：

```
标题  : "洗衣倒计时"
正文  : "剩余洗衣时间：" + DateTimeFormatter.ofPattern("mm:ss")
                          .format(Instant.ofEpochSecond(residual))
进度  : setProgress(100, (int)((residual/total)*100), false)
图标  : R.drawable.ic_dialog_info
flags : FLAG_ONGOING_EVENT(2)
```

**【推断】** 起点（residual/total）由 `onStartCommand` 的 Intent extras 注入，
即"下单/启动成功后，上一个页面把服务端给的时长传进来"，随后本地自走。

### 广播契约（新客户端可直接复用）

| 项 | 值 |
|---|---|
| action | `com.srap.wash.UPDATE_TIME` |
| extra | `residualTime` : `long`（剩余秒） |
| extra | `id` : `int`（设备/订单标识） |
| 频率 | 1000 ms |
| 终止 | `residual <= 0` → `stopForeground(2)`，服务退出 |

**【未知】** `onStartCommand` 从哪个 key 读 `total`（`m7022` 未引用；需 `onStartCommand` 反编译确认 key 名）。

---

## 3. 设备状态如何被"刷新"

**【观察】** 前台服务里**没有任何网络调用**（`m7022` 只有 broadcast/delay/notify）。
**【推断】** 三条刷新路径并存：

1. **进入页面时**：`goods/normal/details` + `goods/normal/skus`（详情/价格）+ `goods/latestUsed`（卡片状态）；
2. **倒计时期间**：本地每秒 tick，不请求服务端；
3. **回到列表**：再次 `goods/latestUsed` 拿最新 `workStatus`。

→ 也就是说**社区版从不主动轮询设备状态**：没有"每 N 秒查一次是否空闲"的实现。
新客户端若要准实时状态，需要自己加轮询（服务端是否有更细的状态接口，**未知**）。

---

## 4. 启动 / 停止命令：**客户端没有控制端点**

**【观察】** 12 个端点全表（见 01）中没有任何 `start/stop/control/cmd/open/close/device/*` 形态的路径；
`method_strings.json` 里也没有 `启动`、`停止`、`开机`、`关机` 等中文常量。

**【观察】** 与"下机/启动"最接近的是：

| 模型 | 字段 | 说明 |
|---|---|---|
| `ReserveResponse` | `remainPower`（唯一字段） | **预留/预约成功后的剩余可用时长**（推断） |
| `CreateTradeResponse$Data` | `tradeType, tradeNo, orderId` | 下单结果 |
| `PrePayResponse$Data` | `exist, messageId, gateway, prepayParam` | 预支付参数 |

**【推断】** 社区版把"启动设备"完全交给服务端：**下单 + 支付成功后，由服务端向设备下发指令**；
客户端只负责 `trade/create` → `pay/unify/prePay` → 支付宝 → 回到倒计时页。
`ReserveResponse.remainPower` 说明还存在"预约/预留"语义的响应，但**未在 12 个端点里找到与之匹配的路径**
→ 可能是服务端在 `trade/create` 的另一种 code 分支返回，或该模型已随端点一起被裁掉。

**【未知】** 是否存在走 `goods/scan/v2` 之外的启动通道（如蓝牙直连、MQTT）；无证据。

---

## 5. "洗衣机之外"的支持证据审查

| 判据 | 结果 |
|---|---|
| 中文文案出现饮水/淋浴/吹风 | **无** |
| 端点里出现 drink/shower/hair/dry 等路径 | **无** |
| UI 图标资源里有对应设备类型 | 资源被高度裁剪（152 个 res，全部单/双字母命名），无法从名字判定；`Filled.QrCodeScanner`、`Filled.Home`、`AutoMirrored.Filled.ListAlt` 三个 Material 图标可确认 |
| 数据模型含 machineType/parentTypeId | **有**（服务端体系存在） |
| 权限含蓝牙 | **无** → 蓝牙机形态未实现 |

**结论**：社区版**没有任何洗衣机之外的业务实现**；文件名"（仅洗衣机）"是准确的自我描述。

---

## 6. 状态/结果文案常量全表（可直接复用做映射）

**【观察】** `strings_cjk.txt` 全 58 条，其中状态相关：

| 分组 | 常量 | 出处 |
|---|---|---|
| 设备状态 | `空闲`、`忙碌`、`该洗衣机正在使用中...` | `C4075`、`ᛱᛱᲁᲀᛶ` |
| 订单状态 | `待支付`、`已支付`、`已完成`、`订单超时` | `com.srap.wash.obf.ᛱᛱᲈᲁᛵ#ᛱᛱᛱᛱᲁ` |
| 支付结果 | `支付成功`、`支付失败`、`支付未完成`、`支付结果确认中`、`用户取消`、`重复请求`、`参数错误`、`网络连接异常`、`系统繁忙，请稍后再试`、`处理成功` | `ᛱᛱᛴᲁ`? 见下 |
| 扫码 | `扫描二维码`、`请将二维码移入取景框`、`无效二维码`、`无效设备`、`商品ID异常` | 扫码链路 |
| 登录 | `请输入手机号`、`手机号异常`、`登录`、`登录成功`、`60秒`、`秒` | 登录链路 |
| 其他 | `主页`、`订单`、`订单列表`、`洗衣机列表`、`洗衣机详细`、`取消`、`确定`、`去设置`、`应用需要通知权限…`、`已经到底了...`、`正在加载`、`数据异常`、`异常`、`华为`、`小米`、`低于 Android 13，不需要请求通知权限` | — |

**精确出处（可复现）**：

```bash
grep -n "支付结果确认中" method_strings.json   # → ᛱᛱᲀᛷᲁ#ᛱᛱᛱᛱᛴ
grep -n "待支付"         method_strings.json   # → ᛱᛱᲈᲁᛵ#ᛱᛱᛱᛱᲁ
grep -n "空闲"           method_strings.json   # → ᛱᛲᛷᤝᲈ#ᛱᛱᛱᛱᲁ
grep -n "剩余洗衣时间"    method_strings.json   # → CountdownService#ᛱᛱᛱᛱᛲ (m7023)
```

**【未知】** 上述文案对应的**数值码**（`orderStatus` / `resultStatus` 的整数取值）未在字节码里找到显式映射表，
UI 侧看起来是"服务端直接返回文案或按字符串比较"→ 需要真实响应样本才能锁定。

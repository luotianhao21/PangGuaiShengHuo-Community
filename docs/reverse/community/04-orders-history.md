# 04 · 历史设备与订单

## 1. 为什么"旧的历史设备接口"只显示最近几个设备

### 结论：接口本身**只返回单条（或极少）数据**，不是客户端截断

**【观察 1｜模型形态是"单对象"而不是"数组"】**

```java
LatestUsedResponse(code, data, msg)
LatestUsedResponse$Data(goodsId, goodsName, orgId, orgName, workStatus)
```

对比同包内的列表型模型 `OrderListResponse$Data(total, items)`、`OrderDetailResponse$Data(... lineItems)`：
`LatestUsedResponse$Data` **没有 `total`、没有 `items`、没有分页字段**。
→ 该响应的 `data` 语义只能是"最近使用的那一个设备"，充其量靠服务端自行拼接。

**【观察 2｜接口签名无分页参数】**

```text
#9  (String, String)  →  goods/latestUsed
```

两个 String（推断为某个标识 + `token`），**没有 page/pageSize/offset**。
对照 `order/list` 的 `(I, I, String, String)`（明显的分页）与 `message/index/list` 的 `(I, String)`。

**【观察 3｜客户端没有本地设备库】**

- 无业务 Room 实体（Room 仅承载 WorkManager 自身的 `workspec/worktag/workprogress` 表）
- 无设备列表的 SharedPreferences 键（`washPrefs` 只存 `Token`）
- 无"历史设备"专用缓存/文件

→ **每次进入都只能重新拉 `goods/latestUsed`**，服务端给多少就只能显示多少。

**【推断】** 官方/社区版的"历史"就是"服务端记住的最近一次使用设备"，因此天然只显示 1（或极少）条。
新客户端要"显示全部历史"，必须在**进入设备调用页时本地落库 + 上报服务端**（这正是任务书里的设计），
**不能依赖 `goods/latestUsed`**。

### 附：与"洗衣机列表"页相关的实现痕迹

**【观察】** 类 `com.srap.wash.obf.ᛱᛲᛷᤞᛶ` 的协程方法含常量：

```
fetchWashList: 
TAG
msg
finishTimeStr
createTimeStr
yyyy-MM-dd HH:mm:ss
```

**【推断】** 该 ViewModel 拉取"洗衣机列表"（很可能是对 `goods/latestUsed` 或订单的封装），
并把 `finishTime`/`createTime` 格式化为 `yyyy-MM-dd HH:mm:ss` 供卡片显示。
`fetchWashList: ` 是日志前缀 → 排查线上问题时可在 logcat 过滤该 tag。

**【未知】** `fetchWashList` 到底调用哪个端点（同方法内未见路径常量，因为路径在注解里）。

---

## 2. 订单相关接口：**存在，且字段相当完整**

### 2.1 `order/list`（分页列表）

```text
#1  (I, I, String, String) → order/list
```

**【推断】** `(page, pageSize, statusFilter, token)`；返回：

```java
OrderListResponse(code, data, msg)
OrderListResponse$Data(total, items)
OrderListResponse$Item(
    id, orderNo, orderType, orderStatus, createTime,
    markPrice, payPrice, machineType, machineName,
    shopAutoId, shopId, shopName, isBluetooth,
    markMinutes, machineFunctionName, parentTypeId
)
```

字段语义：

| 字段 | 推断语义 |
|---|---|
| `id` / `orderNo` | 内部 id / 业务订单号 |
| `orderType` | 订单类型（普通/预约…） |
| `orderStatus` | 订单状态（见第 3 节文案） |
| `createTime` | 下单时间（毫秒时间戳或字符串，**未知**） |
| `markPrice` / `payPrice` | 标价 / 实付（单位：分，**推断**） |
| `machineType` / `machineName` / `machineFunctionName` / `parentTypeId` | 设备类型/名称/功能名/父类型 |
| `shopAutoId` / `shopId` / `shopName` | 门店 |
| `isBluetooth` | 是否蓝牙机 |
| `markMinutes` | 标称时长（分钟） |

→ **"本月订单统计（订单数、总金额）"可直接由 `total` + 遍历 `items.payPrice` 得出**，
但注意 `total` 是**筛选条件下的总数**，月度统计需要客户端按月筛选（接口是否支持时间区间参数：**未知**，签名里只有 4 个参数）。

### 2.2 `order/detail`（详情）

```text
#4  (String, String) → order/detail
```

返回 `OrderDetailResponse$Data`，比列表多出：

```
completeTime, finishTime, lineItems[]
OrderDetailResponse$LineItem(goodsId, skuId, skuName, originPrice, discountPrice, realPrice)
```

**【推断】** 首参为 `orderNo`（或 `id`），次参 `token`；`lineItems` 是订单项明细（可含多台设备/多个 SKU）。

### 2.3 `message/index/list`（消息，内嵌订单摘要）

```text
#2  (I, String) → message/index/list
```

```java
MessageListResponse$Data(message, order)
MessageListResponse$Message(id, userId, content, subtypeId, msgKey, read, createTime, readTime)
MessageListResponse$Order(orderNo, goodsCategory, shopName, skuName, goodsName, finishTime)
```

**【观察】** 这里的 `order.goodsCategory` 是全包**唯一**出现 `goodsCategory` 字样的地方（且仅在 `toString`）。
→ 说明服务端消息体里带设备品类，但社区版未消费。

### 2.4 `trade/create`（下单）

```text
#3  (String, String, String) → trade/create
```

```java
CreateTradeResponse$Data(tradeType, tradeNo, orderId)
```

**【推断】** 三参为 `(goodsId, skuId, token)` 或 `(skuId, couponId, token)`；返回 `orderId` 供后续 `order/detail`。

---

## 3. 订单状态文案与 UI 映射

**【观察】** 类 `com.srap.wash.obf.ᛱᛱᲈᲁᛵ#ᛱᛱᛱᛱᲁ` 是订单卡片 Compose lambda，常量：

```
待支付   已支付   已完成   订单超时
￥ 
/
$this$Card
```

**【推断】** 订单卡片显示 `￥ payPrice / markPrice`（用 `/` 分隔，斜杠常量就来自这里），
状态文案 4 种，服务端 `orderStatus` 应能落到这 4 类之一。

**【未知】** `orderStatus` 的整数枚举值（0/1/2/3?）与这 4 个文案的对应关系；
字节码里没有可见的 `when(orderStatus)` 常量表（大概率是服务端返回文案或映射在未还原的类里）。

---

## 4. 对新客户端的直接可复用结论

1. **历史列表不能靠 `goods/latestUsed`**：它是单对象、无分页、无本地缓存。必须自建"进入即记录"。
2. **订单统计可用 `order/list.total` + `items[].payPrice`**，但**没有时间区间参数**→ 月度统计要么客户端翻页汇总，要么服务端新开接口。
3. `order/detail.lineItems` 是唯一能拿到"这单买了哪个 sku、多少钱"的地方（`realPrice`/`discountPrice`）。
4. `message/index/list` 可作"消息中心"数据源，且内含订单摘要（`orderNo/goodsName/skuName/finishTime`），可省一次 `order/detail`。
5. 分页只认 `total`（没有 `next_url`/`cursor` 痕迹）→ 客户端需自行实现 page 递增直至累计 ≥ total。

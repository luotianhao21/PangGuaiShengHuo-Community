# 04 · 订单历史、金额/退款/状态字段与旧接口

> 主要类：`com.qiekj.user.viewmodel.my.MyViewModel`、`viewmodel.my.OrderDetailsViewModel`、`ui.activity.order.{OrderDetailsAct,AttachOrderDetailAct}`、`ui.fragment.MainOrderFragment`、`adapter.OrderMyAdapter`、`entity.my.{OrderItemBean,OrderDetailsBean}`、`entity.RefundDisplayState`。

---

## 1. 订单列表（历史）与分页

### 1.1 接口

| 接口 | 方法 | 请求 | 参数 | 返回 |
| --- | --- | --- | --- | --- |
| `order/list` | `orderMy` | POST form | `page`、`pageSize`、`orderStatus`（订单详情页筛选）或 `page`、`pageSize`、`displayTag`（我的页聚合） | `ItemsList<OrderItemBean>` |
| `order/count` | `orderCount` | **GET** | `token`、`orderStatus` | `Integer` |
| `order/detail` | `orderDetails` | POST | `orderId` 或 `orderNo`（两条调用路径） | `OrderDetailsBean` |
| `order/pay_status` | `orderPayStatus` | POST | `orderNo`、`payType` | `Boolean` |
| `order/sync` | `orderSync` | POST | `orderNo`（推断，见调用点） | `OrderSync{code,messageId}` |
| `order/cancel` | `orderCancel` | POST | `orderId` | — |
| `order/hidden` | `orderHidden` | POST | `orderId` | — |
| `order/afterPay/creating` | `afterPayCreate` | POST | `orderNo` | `AfterPay` |
| `trade/order/start` | `orderStart` | POST | `orderNo` | — |
| `order/detail` 分页包装 | — | — | `ItemsList{ items: List<T>, total: int }` | |

- **分页约定**：`page` 与 `pageSize` 均为**字符串**（`Map<String,String>`），从 1 起（`getOrderList$default` 的默认值）；总数字段 `total`。没有 `next_url`/游标。
- 列表筛选：`orderStatus` 直接透传（`""` 表示全部，由调用方决定）；`displayTag` 是首页聚合用标签（取值未在客户端枚举，unknown）。
- 旧版「合作商订单」另有：`distributorOrder/list|detail|delete`（`HzOrderBean`/`ItemsList`）、`getHzOrderList(beginTime,endTime,page,pageSize)`。

### 1.2 `OrderItemBean` 字段（列表项，源码直读）

```
id, orderNo, userId, shopId, shopName, shopAddress, machineId, machineName, imei,
machineFunctionId, machineFunctionName, orderStatus, orderType, payType, payTime,
createTime, activeTime, markPrice, payPrice, paymentDiscountPrice, markMinutes,
addMinutes, markUnit, alipayOrderNo, combineNo, tradeOrderItem[], waterChannels[],
isBluetooth, isHidden, drink, showBcm, parentTypeId, provinceId, cityId, districtId
```

### 1.3 `OrderDetailsBean` 字段（详情，节选关键项）

```
orderId(id), orderNo?（以 id/orderNo 查询）, orderStatus, orderType, payType, payTypeName,
createTime, beginTime, completeTime, finishTime, refundTime, payTime,
markPrice, payPrice, discountPrice, discountType, paymentDiscountPrice, voucherPrice,
markMinutes, addMinutes, markUnit, actualWaterUseTime, waterUse{...},
alipayOrderNo, combineNo, tradeOrderItem[], skus[], lineItems[], promotionList[],
payInfo(OrderPayInfo), valueCouponPack(OrderCouponPack), orderCommissionVO, tradeStartDTO,
appointmentOrder, consumerServiceVOs[], machineType, machineCollected,
machineCommunicationType, isBluetooth, support, showStart, showBcm, commissionTrade, drink
```

金额语义（推断，medium）：
- `markPrice` 标价、`payPrice` 实付、`paymentDiscountPrice` 支付渠道优惠、`discountPrice` 折扣、`voucherPrice` 券抵扣（float）。
- 列表页展示逻辑：`实付 = payPrice`；有渠道优惠时 `实付 = markPrice - paymentDiscountPrice`（`OrderMyAdapter` 分支）。

---

## 2. 状态字段与映射（源码直读，high）

### 2.1 `orderStatus`

| 值 | 列表文案（`OrderMyAdapter`） | 详情文案（`OrderDetailsAct`） | 备注 |
| --- | --- | --- | --- |
| 0 | 未支付 / 支付超时（`btnCancel=取消订单`） | 待支付；`createTime` 超过 **5 分钟** → 已失效；`orderType==3`（后付费）→ 「未支付·使用完成，请尽快支付」 | 本地 5 分钟倒计时（300 000 ms） |
| 1 | 支付超时 | 已失效（订单支付超时关闭） | — |
| 2 | 已支付（`PayModeVm.ALREADY_PAID_MSG=="已支付"`） | 已完成（`orderType==3` 分支）/ 设备异常已暂停（`deviceFaultData` 有解） | 使用中/已支付 |
| 3 | 已完成 | 已完成 | — |
| 4 | 退款中 | 退款中（订单退款中，请稍等） | — |
| 5 | 已退款 | 已退款（商家发起退款） | — |
| 其它 | 未支付兜底 | 未支付 | 未在枚举内 |

### 2.2 退款单状态（`RefundDisplayState`）

| code | 记录页标题 | 详情页标题 | 可取消 |
| --- | --- | --- | --- |
| 1,2 | 待审核 | 待审核 | 是 |
| 3 | 已拒绝 | 运营商未同意退款 | — |
| 4 | 已拒绝 | 已拒绝 | — |
| 5 | 取消退款 | 已取消 | — |
| 6 | 退款中 | 退款中 | — |
| 7 | 退款中 | 平台处理中 | — |
| 8 | 退款中 | 等待运营商补款 | — |
| 9 | 已退款 | 已退款 | — |
| 10 | 退款失败 | 退款失败 | — |

退款相关接口：`tokenCoin/refund/apply|detail|list|cancel|platform/apply`（币/券退款）、`tokenCoin/refund/list`（`RefundRecordsBean`）。

### 2.3 其它订单相关业务码

| code | 含义 | 证据 |
| --- | --- | --- |
| `2128` | 有未支付订单（弹窗 → `NotPayOrderNewAct(incompleteOrderId)`） | `LockingAct` |
| `"0"` | 业务成功（`ApiResponse.code`） | 全局 |

---

## 3. 与订单相关的其它接口族（供社区版取舍）

| 族 | 接口 | 版本状态 |
| --- | --- | --- |
| 下单 | `trade/preview/v4`（预览）、`trade/create`（创建，需 `imei/categoryCode/lat/lng` 头）、`trade/orderpre/create` | **当前** |
| 支付 | `pay/unify/prePay`、`pay/unify/pay`（钱包）、`pay/preBalance`、`pay/withBalance`、`pay/payment/paySuccess/paySuccess?orderId=`（H5） | 当前 |
| 组合/附加 | `trade/combine/{detail,cancel,hidden}`、`goods/attachList/v3`、`goods/attachList/v2` | v3 当前，v2 旧 |
| 虚拟/券包 | `virtual/order/create`、`order/createVirtualOrder`、`trade/valueCouponPack/create`、`trade/suishoubu/create` | 当前（券包/随手布） |
| 会员 | `user/vip/{create,info,list,renew}`、`order/vip/detail`、`penguinvip/*` | 当前 |
| 预约 | `shower/appoint/*`、`appointNew/*`、`appoint/sync/{orderId}` | 当前 |
| 合作商/分销 | `distributorOrder/*`、`order/detail` 的 `HzOrderBean` 变体 | 当前但属 B 端 |
| 充值/卡 | `cloud/card/*`、`user/recharge/operatorInfo` | 当前 |

### 3.1 社区版「不可依赖」的旧接口（明确列出）

| 接口 | 判断依据 | 建议 |
| --- | --- | --- |
| `goods/attachList/v2` | 同时存在 v3，且 v3 为扫码/下单主路径（`LockingAct` 走 v3） | 新实现只用 v3 |
| `goods/scan`（v1） | **本版不存在**，只有 `goods/scan/v2` | 不存在可依赖的 v1 |
| `SignInterceptor`（`_sign`/`_timestamp`/`_appid`） | 未在 `NetworkApi` 注册，无调用点（死代码） | 不要实现该签名体系 |
| `alipay/tap/adStatus`、`alipay/admedia/finishFlag`、`tapRedPacket/*` | 广告/媒体归因，非交易主链 | 可选 |
| `machine/jumpAlipayMp` | 跳支付宝小程序的辅助入口，非接口能力 | 可选 |
| `douyin/*`、`unionpay/*`、`cmb` 系 | 第三方支付渠道，客户端强依赖各家 SDK | 社区版可不实现 |

---

## 4. 订单与设备的关联点

- `order/detail` 的 `completeTime` 是设备运行倒计时的唯一来源（03 §4）。
- `order/afterPay/creating` 在淋浴/饮水会话结束后生成待支付单（`status ∈ {3,5}` 且 `amount>0`）。
- 未支付订单会阻塞同设备再次下单（`2128`）。
- `combineNo` 把「洗+烘」等附加订单串在一起；`trade/combine/detail` 取 `AttachOrder`。

---

## 5. 证据

| 结论 | 证据 |
| --- | --- |
| 列表参数 `page/pageSize/orderStatus|displayTag` | `MyViewModel.getOrderList`、`OrderDetailsViewModel.getOrderList` |
| 详情参数 `orderId` / `orderNo` | `OrderDetailsViewModel.getOrderDetails*` |
| 状态映射 | `OrderMyAdapter.convert`、`OrderDetailsAct.loadDetails` |
| 退款状态 | `RefundDisplayState`（`recordTitle`/`detailTitle`/`allowsCancel`） |
| 字段集合 | `OrderItemBean`、`OrderDetailsBean`（`private final` 字段清单） |
| 5 分钟支付超时 | `OrderDetailsAct.loadDetails`（`300000` 毫秒） |

## 6. 未验证 / 未知

1. `displayTag` 的取值集合（客户端未定义枚举）。
2. `orderType` 全量取值（仅见 `3` = 后付费/使用完成后付）。
3. `OrderDetailsBean.waterUse`/`actualWaterUseTime` 的单位（秒或分钟）未在 UI 找到换算点。
4. `distributorOrder/*` 与 `HzOrderBean` 是否对 C 端可见（代码存在，入口未在本次抽样中确认）。

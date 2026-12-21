# 验收增量 · v0.1.8（versionCode 9）

> 基线：`ACCEPTANCE-v0.1.7.md`。本版修复饮水机“开始使用”的支付交接；v0.1.7 的扫码解码修复保留。**真实扣款、支付后服务端确认窗口和饮水机实际启动仍未完成端到端验收**，详见第 6 节。

## 1. 真实复现与根因

用户在实体手机点“开始使用”后看到支付宝交接失败。通过用户明确授权的一次短信登录，在 AVD 的正式签名诊断包上选择同一张已提供的设备码照片，上游真实返回了饮水机详情、项目价格 1.00 元，未使用夹具或伪造登录。手机号、验证码、token、订单号、真实设备码和付款二维码均未写入仓库或本文。

v0.1.7 在真正创建订单时显示 `创建订单失败：未登录`。逐层对齐官方 1.152.0 字节码后确认，修复并非只改一句错误文案：

| 层 | v0.1.7 / 首个诊断结果 | 官方实现 | 修复 |
| --- | --- | --- | --- |
| `trade/create` | JSON body，内部放 `token`；真实上游返回 `code=2, msg=未登录` | `@FormUrlEncoded`，token 随表单提交；`items`、`promotions` 是值为 JSON 字符串的表单字段 | 表单提交 `promotions="[]"`、六字段全为字符串的 `items`，token 在表单及 Authorization 中 |
| 订单项目 | 只有 `goodsId/skuId/num` | `OrderPreviewQuest{goodsId,skuId,amount,soldType,num,price}` | 从真实 `goods/normal/skus` 映射 `amount=1`、`price=1.00`，`soldType="1"`、`num="1"` |
| 风控头 | `/trade/create` 和 `/goods/water/unlock` 需普通签名加 `orderRiskSign/orderRiskTimestamp` | 两套签名共四个头 | 保留并使用独立 location secret 的官方拼接顺序；AVD 诊断中表单修正后真实 `trade/create code=0` |
| `pay/unify/prePay` | 缺必填 `againFlag`；且把 `isSign=true` 当成必须选免密 `15`；真实返回 `code=2011, msg=不支持该请求` | `againFlag` 默认 `"0"`；`13` 是普通支付宝，已签约不把渠道改成 `15`；请求只带服务端渠道值 | 发送 `orderNo,payType=13,againFlag=0`；实际上游 `code=0` |
| 交给 SDK | 把 `payType==15` 的支付串当 `sign_params` 交给签约 `OpenAuthTask`；又裁掉 `alipay_sdk=` 前缀 | `13/15` 的 `prepayParam` 都是支付串；`PayTask.payV2(orderInfo,true)` 原串直传；`OpenAuthTask(Deduct)` 只用于独立签约 URL 的 query | `prePay` 只产出待支付请求，完整原串交 `PayTask`；不再从支付响应推导签约 |

真实诊断序列：修 `trade/create` 后上游 `code=0`、返回 `tradeNo/orderId`；随后 `alipay/isSign code=0`，但旧口径 `prePay` 返回 `2011`；改为 `againFlag=0 + 普通13 + 原串 PayTask` 后，`prePay code=0`，支付宝 SDK 在本应用进程内打开 `com.alipay.sdk.app.H5PayActivity`，页面显示 **支付宝付款 / 企鹅共享 / ¥1.00**。AVD 未安装独立支付宝 App，SDK 走内置 H5 收银台；未输入任何支付凭据。

## 2. 客户端修正

- `OfficialHttpGateway`：`trade/create` 改为官方表单和六字段字符串项目；`prePay` 补必填项；`verifyOrder` 接受文档声明的布尔响应，并兼容数值 `1`，不把缺失/非法值猜成其它订单状态。
- `PangGuaiViewModel`：启动使用只选普通支付宝渠道 `13`；SDK 回执由 `PaymentHandoffPolicy` 分类：`9000` 只触发服务端核对，`6001` 用户取消，`4000/4001/5000` 明确拒绝，`8000/6000/6004/6002/未知` 为不确定并查询服务端。
- 查询失败或超时记 `Unknown`，不写成支付失败；只有权威 `order/pay_status=true` 才进入 `Confirmed` 和后续启动。确认入口统一为 `onAuthoritativePaid`，首次轮询、显式重试和超时后的核对不会出现“确认已付但不启动”的分支；`waterStartInFlight` 对同一订单单飞。
- 取消后界面实读：`失败`、`已取消支付宝付款（resultStatus=6001），未发起设备启动`，保留“重试支付”。失败卡不再声称“未产生扣款或已退款”。
- 首轮审查后补齐：查询失败不称支付失败；`retryPayment` 查到已付也进入同一启动入口；删除无法由布尔端点判断的 closed/refund 死分支；最后一次付款轮询不再空等；UI 不再把内部归一状态字面量当上游原文展示。

## 3. 支付确认后的饮水机启动

- 新增 `OfficialGateway.waterUnlock`：仅在服务端确认已付后调用 `goods/water/unlock`，表单 `skuId/promotions/token`；普通支付宝不发送空的 `payType/iotBOrderNo`；带普通签名与订单风控签名头。`categoryCode` 优先用扫码得到值，缺省 `04`。
- 默认 `promotions` 逐条来自官方 `AfterPayUseAct.unLock()` 的空促销且积分开关未勾选路径：`-6/-7/-8` 三个 `OrderPromotion`，字段名和顺序为 `promotionId/promotionType/assetId/oldPromotionId/orgId`。这是静态逆向对齐，**没有真机启动验证**。
- 新增 `machineReceipt`：`machine/msg/sync` 表单只带 `msgId` 和 token；只有 `state` 忽略大小写等于 `OK` 或 `code=="05"` 才算命令被接受。最多 16 次、间隔 1 秒，约 15 秒；失败/超时不自动重发 unlock、不提示再次付款。
- 收到启动命令回执后，界面写“**饮水机已响应启动，请留意实际出水与用量**”，不把回执 ack 写成已经出水。启动请求失败或回执超时时，支付仍保持“服务端已确认”，同时明确“启动未确认，请核对现场设备与订单，勿重复付款”。

## 4. 测试与审查

- **JVM 单测：20 suites / 177 tests / failures=0 / errors=0 / skipped=0**，按 `qa/evidence/test-results-v0.1.8/TEST-*.xml` 逐文件回读。包含开启 `PANG_GUAI_QR_PHOTO` 的真实照片 harness，本次未跳过；其余是 JVM 契约/状态机/解码测试，不是端到端实付测试。
- 新增/加强：表单编码与六字段 items、普通签名及 orderRisk 独立公式、`prePay` 的 `againFlag=0` 和 `13/15` 原串保留、`pay_status` 布尔/数值/未付、SDK 状态分级、`paid` 唯一进入确认与启动的决策、默认促销载荷、回执 `OK/code05`、以及相册 `Analyzing+albumBusy` 放行、失败退出、重选清理。
- 独立代码审查首轮 NO-GO，指出“重试查到已付却不启动”“查询失败被写成支付失败”“不可达关单分支”等；整改后对最终源文件哈希复核给 **GO**。最终制品五项（大小/hash、签名身份、测试计数、dex 探针、文档口径）由独立审查复核。

## 5. 制品与正式包实跑

| 项 | 值 |
| --- | --- |
| 文件 | `dist/PangGuaiShengHuo-Community-v0.1.8.apk` |
| 字节数 | **3,271,447** |
| SHA-256 | `e83653f9ff64e5a79094161cb0fabdcba141fddbf4cbf30e2944f6ed40085190` |
| applicationId | `io.github.luotianhao21.pangguai.community` |
| 版本 | versionCode **9** / versionName **0.1.8** |
| 签名 | v2 + v3，RSA 4096；证书 SHA-256 `52:F5:BE:44:DB:09:85:0F:64:3C:5E:BB:FF:88:89:92:C3:2D:8F:AB:0E:E7:1F:B1:B3:1A:A7:F5:B9:B5:EA:DA`（同一把正式证书） |
| 内嵌上游配置 | 有；与旧版同一已知公开暴露边界，不新增凭据种类 |

最终冻结包 `adb install -r` 覆盖诊断包后保留授权会话，`dumpsys package` 回读 `versionCode=9 / versionName=0.1.8`，冷启动 `Status: ok`、`TotalTime=1750 ms`。相册选真实照片后识别为饮水机并进入真实上游详情（空闲、1.00 元）；点“开始使用”一次，本进程拉起 `com.alipay.sdk.app.H5PayActivity`，UI 树实读 `支付宝付款 / 企鹅共享 / ¥1.00`。随后按返回键取消，回到本应用实读第 2 节所列的 `resultStatus=6001` 取消文案，未显示“待服务端确认”，`logcat -b crash` 无 FATAL。原始页面截图含付款二维码、XML 含真实标识，只保存在 ignored 的 `.work/evidence-v0.1.8/`，不入库、不在交付消息中展示。

另外修复调查中暴露的相册竞态：旧 `onQrDecoded` 在 `phase==Analyzing` 时直接丢弃结果，而相册选图正是先设该状态并置 `albumBusy=true`。旧版曾能成功，但诊断复现中多次出现一直“读取中…”。现由 `ScanResultGate` 允许唯一相册结果进入、继续丢弃重复相机帧；取消/解码失败/重试均清 `albumBusy` 并回到可重试状态，不再卡住。该扫描改动保留 v0.1.7 的 stride 与多策略解码，不改码制。

## 6. 未验证与已知边界（不得省略）

1. **从未完成一次真实扣款**。两次到达收银台后均由 Android 返回键取消，SDK 回执 `6001`；没有输入支付密码、没有付款成功。`9000` 和真实退款只由纯策略/网关契约测试覆盖。
2. **支付后启动饮水机未真实验证**。`goods/water/unlock`、默认促销 `-6/-7/-8`、普通渠道不传 `payType/iotBOrderNo`、15 秒回执轮询与启动后的会话状态均由官方字节码/文档对齐和 JVM 测试验证；没有已付款账号样本，所以实际水机出水和计费尚未验收。若上游对特定账号的积分/VIP 促销有额外要求，可能需按实际回包继续对齐。
3. **`order/pay_status` 的真实响应形状与最终一致性窗口未在授权号验证**。授权号只到取消；实现依逆向声明为 `ApiResponse<Boolean>`，并兼容数值 `1`。实际到账可能晚于轮询窗口，本版会保留 `Unknown` 并允许再次查询同一订单，不把它当支付失败，也不会据此启动设备。
4. **未做真实 SDK `9000` 到账/退款验证**；未直接启动真实 unlock，避免在未付款情况下向真实设备发启动命令。实体手机装有独立支付宝 App 时的拉起路径未在本轮 AVD 观察，AVD 实际验证的是 SDK 内置 H5 收银台。
5. 相册真实照片在最终包首次重开后选图曾出现一次通用“没有识别到设备”，重新选择同一张后识别并完成上述全部链路；该次偶发原因未定位，不宣称所有实拍的识别率为 100%。实体手机实时相机帧仍未由团队采集。
6. 诊断过程使用授权账号真实创建了 3 笔待支付订单：1 笔在旧 `prePay` 参数错误处停止，2 笔打开收银台后取消。均未支付；可能短暂影响同设备/同账号再次下单的未支付校验，可在官方订单页查看或等待关单。诊断包、原始日志、手机号、OTP、token、真实订单号与设备码均未进入仓库。
7. 与旧版相同：自有发布通道仍为明文 HTTP，依赖 CVE/SBOM 未评估；不把本轮支付修复解释为对真实资金安全或所有设备型号的保证。

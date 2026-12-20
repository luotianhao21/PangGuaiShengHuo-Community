# 胖乖生活社区版 · UI/UX 复验报告（第二轮）

| 项 | 值 |
|---|---|
| 审计员 | ui-auditor（独立只读；首轮审计人复验，同一把尺） |
| 复验对象 | `ui/**`、`feature/**`、`design/**`（12 张重渲染截图、UI_GUIDE、SELF_CHECK、40 条测试）、`MainActivity.kt`、`app/PangGuaiViewModel.kt`、`app/CameraScanner.kt`、`app/PangGuaiUiMapper.kt`、Manifest、Gradle 依赖 |
| 对照基线 | 首轮 `audit/ui/round1-report.md`（快照 2026-12-20T21:31）+ `checklist.md` R1–R24 |
| **复验快照** | **2026-12-20T21:41 +08:00**（哈希见 §2） |
| **结论** | **UI 层：PASS**（首轮 5 条 P1 全部闭合，0 条 P0/P1 未闭合；残留 6 条 P2）<br>**产品级：不由本审计背书**，见 §8 运行期验证清单 |

> 口径不变：P0 崩溃/安全/核心不可用；P1 明确功能或显著体验缺陷；P2 可改进。纯审美与局部打磨一律 P2。
> 复验只看"当前磁盘代码 + 重渲染截图 + 可复现命令"，不采信任何自述。

---

## 0. 结论摘要

**首轮 5 条 P1 全部闭合，且闭合方式经过代码/截图/测试三重核对，不是"文档说改了"：**

| 首轮 P1 | 现状 | 关键证据 |
|---|---|---|
| P1-1 系统返回键未接 | ✅ 闭合 | `ui/PangGuaiApp.kt:100-110` `BackHandler(enabled = route !is Root)` 按 route 分发 |
| P1-2 "刷新状态"被当成可启动动作 | ✅ 闭合 | `app/PangGuaiViewModel.kt:788-802` `buildActions` 只返回 `start`；`CallScreen.kt:186-201` 用选中项摘要 |
| P1-3 亮色对比度不达 AA（含禁用按钮 1.36） | ✅ 主体闭合 | 令牌改写：`PangGuaiTheme.kt:76-77,84,90`；复算禁用按钮 **4.87**、卡片次要文字 **5.37**、状态四色 4.79–5.42；仅余订单统计卡 6 处副标签与扫码页 2 行说明（§6 P2-R1/R2） |
| P1-4 UI 测试无执行记录、双份漂移 | ✅ 闭合 | `app/build/test-results/testDebugUnitTest`（21:40:58）8 个类 **85 例 0 失败**，含 `UiAuditRound2Test` 8 例；桌面工程 21:39 也 40/40 |
| P1-5 动作级价格字段缺失 | ✅ 闭合 | `StateModels.kt:321-332`（`CallAction.priceLabel/durationLabel`）、`:354-373`（`effectiveProject/Price/Duration`）；截图 06 显示"常温一杯 ¥0.30 · 即时出水" |

**首轮 3 条 P0 保持闭合**：去重兜底（`HomeGrid.kt:132,449-465`）、真实相机（`app/CameraScanner.kt` + `MainActivity` 注入）、生产入口（`MainActivity` → `PangGuaiViewModel`）。

**残留 6 条 P2（不阻断 PASS，但应记录）**：① 订单统计卡 6 处副标签（alpha 0.68–0.86 → 3.11/3.60/4.24）；② 扫码页 2 行 11sp 说明（alpha 0.42 → 4.09）；③ 轻提示动作按钮 36dp；④ 归属选择仍无层级连线；⑤ UI 无 `rememberSaveable`（切 Tab 回主页滚动位置归零）；⑥ `CellBodyFill` 死代码 + `design/tests` 与 `app/src/test` 仍双份。

**为什么给 PASS 而不是 CONDITIONAL**：首轮 P1 全部有可复现证据闭合；剩余问题均为局部、非阻断、不影响主流程与状态诚实；按 lead 设定"UI 层 P0/P1 清零即 PASS"。

**边界（不背书）**：构建/真机/端到端不在本轮可证范围。`android-compile-round2.log` 只证明 21:35 那次 `compileDebugKotlin` 成功；21:39 的 round2b 日志实际是 `UP-TO-DATE` 空跑（不构成新证据）。相机权限、解码率、返回键与弹窗交互、拖拽手感、TalkBack、fontScale、同步与下单阻断仍须 QA 在设备上反证。

---

## 1. 复验方法

1. 用首轮 `checklist.md` 的 R1–R24 逐条重跑，不新增标准、不降低门槛。
2. 每条整改做"三看"：看代码现状（行号 + 哈希）、看截图现状（重渲染 12 张，逐张比 hash）、看可复现命令（测试 XML / 编译日志 / 对比度复算）。
3. 无法在本轮证明的，写进 §8"运行期验证清单"，不写成已验证。
4. 发现的新问题单列 §7，不与首轮条目混号。

---

## 2. 复验快照（`sha256[0:16]`，2026-12-20T21:40–21:41）

**UI 源码**

```
264a5bbcde4f9612  ui/PangGuaiApp.kt                  764394bad3c076d4  ui/components/CommonComponents.kt
39e8c5bd94147023  ui/components/PgOverlays.kt        9e996d010d48e501  ui/components/CellBodies.kt
75977a554e9dc27c  ui/screens/home/HomeGrid.kt        c97de7e50a10831b  ui/screens/home/HomeScreen.kt
f06fd0a9e7afc6f7  ui/screens/call/CallScreen.kt      ccc3c3d5dc6a7216  ui/screens/scan/ScanScreen.kt
5a0760c96464947c  ui/screens/orders/OrdersScreen.kt  0a0fbb12e99f40e8  ui/screens/history/HistoryScreen.kt
09a3fcc46a9a5657  ui/screens/profile/ProfileScreen.kt ef91a0136682c5d6 ui/screens/profile/SettingsScreen.kt
cdf5c0c9aac68905  ui/demo/DemoState.kt                9b054bc24e291505  ui/theme/PangGuaiTheme.kt
c0e184cd74a3673b  ui/theme/PangGuaiColors.kt          e38d9fd95ca262c1  ui/theme/PangGuaiTokens.kt
51f2c26a67614860  ui/model/StateModels.kt             3dba98a51a741202  ui/model/DeviceModels.kt
```

**截图（12 张，全部重渲染，21:39）**

```
c7bb16f723d97674 01  a9d6f4fe6296e33c 02  98665ef5b5d61b52 03  4dc1b47600510a42 04
3342517faaa3aaab 05  3c8d4454947c1f70 06  78ef86daf218f84f 07  c85afd0a69bb251c 08
3b232bf75125a8f6 09  f6b316588748c5c3 10  949b8fb6b69bb109 11  ea8dfd5d17466a8a 12
```

**文档/测试**

```
006b18c7bf1c6562 design/UI_GUIDE.md   c83ad573432ab251 design/SELF_CHECK.md
design/tests：DragReorder 10 + DemoState 22 + UiAuditRound2 8 = 40
app/src/test/kotlin/design/sync：同 40（与 design/tests 同哈希，仍双份）
```

**运行证据**

- 编译：`.work/ui-implementer/android-compile-round2.log`（21:35）→ `> Task :app:compileDebugKotlin` **实际执行**，`BUILD SUCCESSFUL in 22s`，`e:` 0、`w:` 0。
  - 注意：`android-compile-round2b.log`（21:39）尾部为 `compileDebugKotlin UP-TO-DATE` / `8 actionable tasks: 8 up-to-date`，属空跑，不作新证据。
- 测试（Android 单测，21:40:58）：AlipayAndUpdate 6 + CoreLogic 12 + DomainRules 13 + StatsAndOfficial 7 + SyncEngine 7 + DragReorder 10 + DemoState 22 + UiAuditRound2 8 = **85 例，0 失败**。
- 测试（桌面工程，21:39）：10 + 22 + 8 = **40 例，0 失败**（与 SELF_CHECK 的 40/40 一致）。

---

## 3. P1 逐条复验

### P1-1 系统返回键 → ✅ 闭合

- **代码**：`ui/PangGuaiApp.kt:99-110`：
  ```kotlin
  BackHandler(enabled = state.route !is PangGuaiRoute.Root) {
      when (state.route) {
          is PangGuaiRoute.Folder -> actions.closeFolder()
          PangGuaiRoute.Scan -> actions.closeScan()
          is PangGuaiRoute.Call -> actions.closeCall()
          PangGuaiRoute.Settings -> actions.closeSettings()
          PangGuaiRoute.Login -> actions.closeLogin()
          PangGuaiRoute.Root -> Unit
      }
  }
  ```
- **判定**：五个二级页全覆盖；Root 不拦截（保留系统默认退出）。弹窗层由 Miuix Popup 自行处理返回，未被 shell 抢走（`OverlayDialog` 为独立 Popup）。
- **运行期待证**：真机返回手势与"弹窗打开时按返回"的优先顺序（§8-V2）。

### P1-2 "刷新状态"伪动作 → ✅ 闭合

- **代码**：`app/PangGuaiViewModel.kt:788-802` `buildActions(state, priceLabel, durationLabel)` 只产出 `CallAction(id="start", label="开始使用", priceLabel=…, durationLabel=…)`；`refresh` 已移除。
- **UI**：`CallScreen.kt:186-201` 项目/价格/时长改读 `effectiveProjectLabel/effectivePriceLabel/effectiveDurationLabel`；CTA 文案只可能对真实服务项生效；页面底部保留唯一的"刷新状态"按钮。
- **回归测试**：`UiAuditRound2Test`「selected action drives the displayed price and duration」通过。

### P1-3 亮色对比度 → ✅ 主体闭合（3 处局部残留转 P2）

- **令牌改动**：`PangGuaiTheme.kt:76-77`（禁用按钮 `#E3E8E5` + 文字 `#5C6469`）、`:84`（`onBackgroundVariant #5C6469`）、`:90`（`onSurfaceContainerVariant #626C72`）；`PangGuaiColors.kt:57`（brand `#12735F`）、`:68`（shower `#A34F12`）、状态四色改深。
- **独立复算（WCAG，亮色）**：卡片次要文字 **5.37**、页面次要文字 **5.62**、brand/brandSoft **5.08**、白字/brand **5.76**、空闲 **5.42**、使用中 **4.93**、预约 **5.13**、离线 **5.32**、故障 **4.79**、金额 **5.37**、shower 图标 **4.97**、**禁用按钮文字 4.87**（首轮 1.36）、暗色组 ≥5.79。全部达标。
- **截图核对**：11 号图禁用主按钮已变为"浅灰底 + 深灰字"，可读；06 号图"进行中"同。
- **残留**：见 §6（订单统计卡 3 处、扫码页 2 行）。

### P1-4 测试证据链 → ✅ 闭合

- `app/src/test` 现有 40 条 UI 用例（`design/sync` 目录、包名对齐），Android 单测任务 **85 例 0 失败**；桌面工程 40/40。
- 新增 `UiAuditRound2Test` 8 条正好覆盖首轮 P0-1/P1-4/P1-5：幂等添加、`onHome` 派生、选中价格、汇总口径、网格去重、扫码只加一次。
- **残留（P2）**：`design/tests` 与 `app/src/test/kotlin/design/sync` 内容同哈希双份存在；目录名 `design/sync` 与包名不一致，建议后续收敛为单一真源（不影响本轮判定）。

### P1-5 动作级计价 → ✅ 闭合

- `StateModels.kt:321-332` 给 `CallAction` 增加 `priceLabel/durationLabel`；`:354-373` 三个 `effective*` getter 保证"选中项优先、否则回落会话默认"。
- `CallScreen.kt:186-201` 项目/价格/时长全部走 `effective*`；动作行内也显示各自价格（截图 06："常温一杯 ¥0.30 · 即时出水"、"开水 500ml ¥0.60 · 即时出水"）。
- 演示夹具同步修正（`DemoState.kt` 各动作带价格），截图 05/06 与代码一致。

---

## 4. P0 复核（保持闭合）

| 首轮 P0 | 复核证据 | 状态 |
|---|---|---|
| 重复添加 → 重复 key 崩溃 | `HomeGrid.kt:132` 归一化 + `:449-465` 双重去重；`HomeScreen` 侧 `confirmAddDevice` 幂等（`UiAuditRound2Test`「requesting add for a device already on home opens no sheet」「confirming a sheet for an already present device changes nothing」「normalizeHomeCells drops duplicate ids…」3 条通过） | ✅ |
| 扫一扫无相机/解码 | `app/CameraScanner.kt`（CameraX + ZXing + 权限/相册 launcher）、`MainActivity.kt:41-52` 注入 `ScannerCameraPreview` | ✅ 代码级；运行期待证（V1） |
| 生产入口仍是演示数据 | `MainActivity` → `PangGuaiViewModel`（`StateFlow` + `collectAsStateWithLifecycle`），零参 demo 入口仅预览/截图使用 | ✅ 代码级；构建/运行待证 |

---

## 5. P2 复验（首轮 18 条）

| 首轮 | 问题 | 现状 | 依据 |
|---|---|---|---|
| P2-1 | 7 处 <48dp | ⚠️ 6/7 已改，**轻提示动作仍 36dp** | `CommonComponents.kt:361,391,509,568,659,706,723`、`PgOverlays.kt:130,136,257,263,341,527,532`、`CallScreen.kt:104,233,277`、`HistoryScreen.kt:165,178` 均为 `touchTarget`；残留 `PgOverlays.kt:634 minHeight = 36.dp` |
| P2-2 | 首页"使用中"含已预约 | ✅ 已拆成两个 chip | `HomeScreen.kt:228,233`；截图 01："3 台空闲 / 2 台使用中 / 1 台已预约" |
| P2-3 | 设置页未绑定仍可点同步 | ✅ 未绑定时 `onClick = null` 且显示"需绑定" | `SettingsScreen.kt:105-118` |
| P2-4 | 文件夹页"长按可改名" | ✅ 可接受（备注即显示名），文案改为"长按设备改名 · 拖动排序" | `HomeScreen.kt:365` |
| P2-5 | 展示内部设备 id | ✅ 已脱敏末 4 位 | `CallScreen.kt:200-201` `maskDeviceId()`；截图 06 "****0201" |
| P2-6 | 扫码页固定取景、不滚动 | ✅ 已可滚动 + `weight` | `ScanScreen.kt:109-111`；截图 04 布局上移 |
| P2-7 | 树形无层级连线 | ❌ 仍只有缩进（未闭合） | `PgOverlays.kt:415-443` |
| P2-8 | 成功提示用 cloud 图标 | ✅ 改为对勾 | `CommonComponents.kt:643` |
| P2-9 | `KeepLast` 组合期写 state | ✅ 改 `SideEffect` | `PgOverlays.kt:651-658` |
| P2-10 | 无 `rememberSaveable` | ❌ 仍 0 命中（生产态由 ViewModel 持有，切 Tab 滚动位置仍归零） | `grep rememberSaveable ui` = 0 |
| P2-11 | 页面切换恒左滑 | ✅ 按 `forward` 决定方向 | `PangGuaiApp.kt:137-141` |
| P2-12 | 同步胶囊旋转一次即停 | ✅ 改 `infiniteRepeatable` | `HomeScreen.kt:279-312` |
| P2-13 | 死代码/陈旧注释 | ✅ 大部分清理（`DropTarget` 删除、`DeviceModels` 注释修正）；`CellBodyFill` 仍在 | `DeviceModels.kt` 已无 `DropTarget/FolderGlyphs`；`CellBodies.kt:100` |
| P2-14 | 文档漂移 | ✅ 已校正：登录改为手机号+验证码、截图 12 张、Preview 数、40/40、48dp 口径 | `UI_GUIDE.md`（`006b18c7…`）、`SELF_CHECK.md`（`c83ad573…`） |
| P2-15 | 320dp 三列名称截断 | ❌ 仍存在（需求硬约束） | `HomeGrid.kt` 固定 3 列；未渲染验证 |
| P2-16 | shower 图标 <3:1 | ✅ `#A34F12`/柔底 4.97 | `PangGuaiColors.kt:68` |
| P2-17 | `PgSegmented` 无 selected 语义 | ✅ 已补 `Role.RadioButton` + `selected` | `CommonComponents.kt:709-710` |
| P2-18 | 演示夹具 onHome/订单数不自洽 | ✅ 已修：`onHome` 派生（`DemoState.kt:1042`）、汇总按全量订单聚合（`:1377-1391,1421`）；截图 08 为 "7 笔 / ¥16.20 / 成功 3 笔"，与 7 条订单一致 | 截图 08；`UiAuditRound2Test`「demo order summary aggregates…」「history onHome is derived…」 |

**合计**：14 条闭合 / 1 条部分（P2-1）/ 3 条未闭合（P2-7、P2-10、P2-15）。

---

## 6. 残留（转本轮 P2-R，不阻断 PASS）

| 编号 | 问题 | 位置 | 复算/说明 | 建议 |
|---|---|---|---|---|
| P2-R1 | 订单统计卡副标签对比不足 | `OrdersScreen.kt:198,212,219,227,233,247` | 白字 alpha 0.68→**3.11**、0.78→**3.60**、0.86→**4.24**（背景 brand `#12735F`），均 <4.5 | 提到 ≥0.9 或改 `onPrimary` 全白；这是"若按 WCAG AA 硬门槛则唯一需再改一轮"的点 |
| P2-R2 | 扫码页说明文字对比不足 | `ScanScreen.kt:154,160` | 白 0.42 叠 `#101318` → **4.09**，11sp 正文 | 提到 0.6（7.18）即可 |
| P2-R3 | 轻提示动作按钮 36dp | `PgOverlays.kt:634` | <48dp | 改 `PangGuaiSizes.touchTarget`，或右下角轻提示整体改行高 |
| P2-R4 | 归属树无层级连线 | `PgOverlays.kt:415-443` | 只有 `indented` 缩进 | 加 1dp 竖线或改文档措辞 |
| P2-R5 | 无 `rememberSaveable` | 全 `ui/` 0 命中 | 切 Tab 后网格滚动位置归零；生产态数据不丢（ViewModel） | 网格/列表 `rememberSaveable` 滚动状态 |
| P2-R6 | 死代码 + 测试双份 | `CellBodies.kt:100`；`design/tests` 与 `app/src/test/kotlin/design/sync` 同哈希 | 不影响力 | 删 `CellBodyFill`；测试收敛为单一真源（可让 `design/tests` 变成生成/校验物） |

> 定级说明：P2-R1/R2 客观上是 WCAG AA 未达项。按本报告"P1=显著体验缺陷"的口径，它们在彩色卡片/暗场里属局部小字，且首轮最严重的禁用按钮 1.36 已修到 4.87，故列 P2。**若产品要求 WCAG AA 全量合规，这两条应升为 P1 并再改一轮**——本报告不替产品做这个取舍，只把事实与数值摆出来。

---

## 7. 本轮新发现 / 回归检查

1. **无功能性回归**：首页三 chip 拆分后布局正常（截图 01）；调用页价格随选中项联动（截图 06）；订单汇总与列表自洽（截图 08）；登录禁用态可读（截图 11）；扫码页由固定布局改为可滚动，元素未重叠（截图 04）。
2. **证据质量问题（非产品缺陷）**：`android-compile-round2b.log` 是 `UP-TO-DATE` 空跑，不能作为"编译通过"的新证据；有效证据是 21:35 的 `round2.log`（实际执行 `compileDebugKotlin`，0 error）与 21:40 的 85 例单测。
3. **文档与实现已对齐**：`UI_GUIDE`/`SELF_CHECK` 已更新登录协议、截图数量、48dp 口径、40/40 测试与 P2 整改表；本轮抽查 6 条与代码一致。
4. **测试仍双份**：`design/tests` 与 `app/src/test/kotlin/design/sync` 内容相同（40 条），短期无害，长期有漂移风险（首轮就发生过一次 18 vs 22 的漂移）。

---

## 8. 必须由运行期/真机反证的清单（本审计不背书）

| 编号 | 待证项 | 为什么本轮证不了 | 建议验收方式 |
|---|---|---|---|
| V1 | 相机权限弹窗、拒绝后降级相册、弱光解码率、相册大图采样 | 无设备；离屏渲染无相机 | 真机：允许/拒绝/永久拒绝三路径 + 3 张不同光照二维码 |
| V2 | 返回键与弹窗/预测性返回的优先级 | 需真机手势 | 打开备注弹窗/底部面板后按返回，应只关弹窗 |
| V3 | 长按 500ms→编辑 / 12px→拖拽、跨屏自动滚动、落位回弹、触感 | 手感只能在设备上判 | 真机录屏 + 20 张卡片的跨屏拖拽 |
| V4 | TalkBack 语义与焦点顺序 | 无设备 | 6 条主路径读屏走查（首页卡/文件夹/历史 Popconfirm/调用 CTA/设置开关/登录） |
| V5 | fontScale 1.3 / 2.0、320dp、横屏/平板 | 未渲染矩阵 | 320/360/411dp × 1.0/1.3/2.0 截图矩阵 |
| V6 | 真机像素对比度（渐变、阴影、alpha 叠层） | 令牌计算 + 抽样，非探测器 | 截图取色复核 P2-R1/R2 |
| V7 | 同步、扫码→调用→添加→订单、支付阻断端到端 | 属 QA/集成，不在 UI 审计范围 | 集成环境端到端用例 |
| V8 | 构建可发布性（release 变体、混淆、签名） | 本轮只看到 debug 编译证据 | 发布代理的构建与回读哈希 |

---

## 9. 检查表 R1–R24 复验结果

| 编号 | 检查项 | 首轮 | 二轮 | 依据 |
|---|---|---|---|---|
| R1 | 四 Tab 与导航 | ✅ | ✅ | 未改动，截图 01/07/08/09 |
| R2 | 返回与状态保存 | ✗ | ✅（返回）/ ⚠️（滚动保存 P2-R5） | `PangGuaiApp.kt:99-110` |
| R3 | 固定 3 列 | ✅ | ✅ | `HomeGrid.kt` 未改 |
| R4 | 文件夹/设备可区分 | ✅ | ✅ | 截图 01/03 |
| R5 | 右下双按钮 | ✅ | ✅ | 148dp 内边距保持 |
| R6 | 长按编辑/拖拽 | ✅ | ✅ 逻辑 | `DragGesture`/controller 未改 |
| R7 | 四类落点/删夹归一 | ✅ | ✅ | 单测未退化 |
| R8 | 跨屏自动滚动 | ✅ 代码 | ✅ 代码 | `HomeGrid.kt:181-196` |
| R9 | 原名只读/备注优先 | ✅ | ✅ | 截图 05/06 |
| R10 | 树形选择 | ⚠️ | ⚠️（P2-R4） | 无连线 |
| R11 | 空/错态 | ✅ | ✅ | 未改动 |
| R12 | 扫码五态 | ✅ | ✅ | 截图 04 |
| R13 | 扫码真实能力 | ✅ 代码 | ✅ 代码（V1 待证） | `CameraScanner.kt` |
| R14 | 调用页添加幂等 | ⚠️ | ✅ | 去重 + 3 条回归测试 |
| R15 | 调用页四态 | ✅ | ✅ | 截图 05/06 |
| R16 | 价格随动作 | ✗ | ✅ | `effective*` + 截图 06 |
| R17 | 历史 Popconfirm | ✅ | ✅ | `onHome` 派生 + 测试 |
| R18 | 订单口径 | ⚠️ | ✅ | 截图 08：7 笔/¥16.20/成功 3 |
| R19 | 我的/设置/登录 | ✅ | ✅ | 截图 09/10/11/12；设置同步禁用 |
| R20 | 字体/小屏/明暗/减动效 | ⚠️ | ⚠️（V5 未证；P2-R1/R2 对比度） | 令牌已改，矩阵未跑 |
| R21 | 真实 Miuix/令牌 | ✅ | ✅ | 依赖未变，零 material3 |
| R22 | 动效与触感 | ✅ | ✅ | 方向/旋转已修；触感未改 |
| R23 | 性能 | ✅ | ✅ | 去重 + `rememberUpdatedState` + `SideEffect` |
| R24 | 可访问性 | ⚠️ | ⚠️（触控 1 处、对比度 3 处残留） | §6 |

**P0 = 0，P1 = 0，P2 = 6（残留）+ 3（历史未闭合）→ UI 层 PASS。**

---

## 10. 建议的下一步

1. 若产品要求 WCAG AA 全量合规：只改 P2-R1/R2（两处 alpha），改动量 <10 行，改完即可把 P1 口径彻底清零。
2. 其余 P2（R3–R6）可与发布并行，不阻断。
3. 把 §8 的 V1–V8 交给 QA/集成；在它们闭环前，UI 层的 PASS **不能**被引用为"产品可发布"。
4. 第三轮（若需要）只需复验：P2-R1/R2 的对比度、V1/V2 的真机证据、测试单一真源。

---

## 附录 · 复算命令与关键输出

```powershell
# 1) 令牌定义（对比度输入）
Select-String -Path app\src\main\kotlin\...\ui\theme\PangGuaiTheme.kt -Pattern "onSurfaceContainerVariant|onBackgroundVariant|disabledPrimaryButton|disabledOnPrimaryButton"
Select-String -Path app\src\main\kotlin\...\ui\theme\PangGuaiColors.kt -Pattern "statusIdle|statusReserved|statusOffline|shower|brand ="

# 2) WCAG 复算（Python，输出摘要）
#   L card secondary 5.37 / page secondary 5.62 / brand-on-soft 5.08 / disabled btn 4.87
#   idle 5.42 / busy 4.93 / reserved 5.13 / offline 5.32 / fault 4.79 / shower 4.97
#   订单副标签 3.11 / 3.60 / 4.24（alpha 0.68/0.78/0.86）；扫码说明 4.09（alpha 0.42）

# 3) 返回键 / 伪动作 / 计价
Select-String -Path app\src\main\kotlin\**\*.kt -Pattern "BackHandler"
Select-String -Path app\src\main\kotlin\...\app\PangGuaiViewModel.kt -Pattern "buildActions|refresh"
Select-String -Path app\src\main\kotlin\...\ui\model\StateModels.kt -Pattern "effectivePriceLabel"

# 4) 测试与编译证据
Get-Content .work\ui-implementer\android-compile-round2.log   # BUILD SUCCESSFUL, e: 0（21:35）
Get-ChildItem app\build\test-results\testDebugUnitTest\*.xml  # 85 例 0 失败（21:40:58）

# 5) 截图哈希
Get-FileHash design\screenshots\*.png -Algorithm SHA256
```

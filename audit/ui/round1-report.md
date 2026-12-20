# 胖乖生活社区版 · 独立 UI/UX 审计报告（第一轮）

| 项 | 值 |
|---|---|
| 审计员 | ui-auditor（独立只读审计，不参与实现） |
| 审计对象 | `app/src/main/kotlin/io/github/luotianhao21/pangguai/community/ui/**`、`.../feature/**`、`design/**`（12 张截图、UI_GUIDE、SELF_CHECK、SVG 母版与测试）、`MainActivity.kt`、`app/PangGuaiViewModel.kt`、`app/CameraScanner.kt`、`app/PangGuaiUiMapper.kt`、Manifest、Gradle 依赖 |
| 需求基线 | `E:\ProjectData\Deepseek-Harness\PangGuai\START.MD`（第 12/14/15/16/18/19/20/22/24 行） |
| **快照时刻** | **2026-12-20T21:31 +08:00**（哈希见 §2；此后改动由二轮复验收敛） |
| 结论 | **UI 层：CONDITIONAL（有条件通过）**；**整体产品：CONDITIONAL — 代码已接线，待构建与端到端验证** |

> 审计立场：不采信 `design/SELF_CHECK.md` 的自称；所有"已验证"项均由本次独立命令或原始文件重新取证。

---

## 0. 结论摘要

**没有未闭合的 P0。** 首轮审计窗口内，实现方并行修掉了 3 条原本会被判 P0 的问题（重复添加崩溃、扫码无相机、生产入口仍是演示数据），审计逐条复核确认：

- 重复添加不再崩溃：`HomeGrid.kt:132,449-465` 新增 `normalizeHomeCells`（cell id + device id 双重去重），网格渲染前归一化。
- 扫码已接真实相机：`app/CameraScanner.kt` 使用 CameraX `Preview` + `ImageAnalysis` + ZXing `MultiFormatReader` + `rememberLauncherForActivityResult` 权限/相册，`MainActivity` 注入 `cameraPreview`。
- 生产入口已接线：`MainActivity` → `PangGuaiViewModel`（`StateFlow<PangGuaiUiState>`）+ `collectAsStateWithLifecycle()`，演示入口不再是启动路径。

**仍开 5 条 P1**：系统返回键未接、把"刷新状态"当成可启动动作（CTA 会变成"开始「刷新状态」"）、亮色对比度不达 AA（含禁用主按钮白字 1.36:1）、UI 测试并入却无执行记录且双份副本、动作级计价字段缺失（演示截图已出现价格与所选动作错配）。

**判定理由**：START.MD 要求的页面/状态/交互分支齐全；Miuix 0.9.5-rc06 为真实依赖（`ui/`、`feature/` 零 Material3 引用）；图标母版可复现（`--check` 通过）；明暗令牌与截图抽样一致；诚实状态（未绑定/未配置/支付未确认）确实落到界面。剩余问题集中在"导航返回、个别交互语义、可读性、证据链"，不影响骨架，故 CONDITIONAL。

**放行建议**：UI 层按 CONDITIONAL 进入二轮（修 5 条 P1 + P2 抽检 + 补弹窗/真机证据）；产品级需在设备上完成"相机权限与解码、扫码→调用→添加、同步、下单阻断"端到端验证后再谈发版。注：`startCall` 立即返回"支付链路未启用"属于既定产品边界（不实际扣款、不伪造成功），不计缺陷。

---

## 1. 审计范围、方法与判定口径

### 1.1 范围

- 一级页：主页（含文件夹视图）、历史、订单、我的；二级页：扫一扫、调用页、设置、登录。
- 组件：`components/`（卡片体、状态徽标、弹层、手势、通用件）、`theme/`、`icons/`、`model/`、`demo/`。
- 证据：`design/screenshots/*.png`（12 张）、`design/UI_GUIDE.md`、`design/SELF_CHECK.md`、`design/tests/*.kt`、`design/svg/*.svg`、`design/tools/gen_icon_assets.py`。
- 入口与集成：`MainActivity.kt`、`app/PangGuaiViewModel.kt`、`app/CameraScanner.kt`、`app/PangGuaiUiMapper.kt`、`AndroidManifest.xml`、`app/build.gradle.kts`、`gradle/libs.versions.toml`。

### 1.2 判定口径

| 级别 | 定义 | 本轮 |
|---|---|---|
| P0 | 崩溃、安全/隐私、核心流程不可用、对外承诺与实现相反且无法自纠正 | **0 条未闭合**（3 条在窗口内闭合，见 §3） |
| P1 | 明确功能缺陷或显著体验缺陷（含可达性硬指标失败、证据链失真） | 5 条 |
| P2 | 可改进：触控尺寸、文案、图标语义、死代码、文档漂移、布局余量、设计品味 | 18 条 |

- 纯审美判断一律 P2；无证据的推测不进 P0/P1，必须标注"静态分析推断"。
- 演示夹具（`ui/demo/DemoState.kt`）已不是启动路径，其缺陷按 P2 计，但**截图 08/05/06 仍是交付证据**，夹具不自洽会污染证据，故要求修夹具并重生成截图。

### 1.3 环境

Windows 10/11、JDK21、Gradle 9.9.4、AGP 9.5.3、Kotlin 2.5.0、Compose BOM 2026.12.00、Miuix 0.9.5-rc06、CameraX 1.7.0、ZXing 3.6.0（`gradle/libs.versions.toml:2,3,12,17,18,19`）。无模拟器/真机；截图来自 Skia 离屏渲染（780×1688），不是 Android 运行时像素。仓库无 commit，以"文件 + 哈希 + 时间"作稳定快照。

---

## 2. 快照与审计窗口内的变化

审计期间目标高速变化，必须记录，否则复验对不上号：

| 时刻 | 变化 | 对结论的影响 |
|---|---|---|
| 21:19 | 首次盘点：11 张截图，`11-login.png` 为密码版 | — |
| 21:21 | 12 张全部重生成，新增 `12-login-code-sent.png`；登录页改为手机号+验证码 | 旧截图证据作废，按新图重审 |
| ~21:25 | `06`/`09`/`11`/`12` 再次重生成 | 重看 06/11，结论不变（价格错配、禁用按钮不可读仍存在） |
| 21:26–21:28 | 生产接线落地：`MainActivity`→`PangGuaiViewModel`、`app/CameraScanner.kt`、CameraX/ZXing 依赖 | P0-2、P0-3 闭合 |
| 21:28 | `HomeGrid.kt` 修：`normalizeHomeCells` 去重、`rememberUpdatedState(visualEntries)`、`LaunchedEffect` 自动滚动、`contentPadding` 112→148dp | P0-1（崩溃）、P1-2（自动滚动）、P1-8（过期捕获）、P2-3（遮挡）闭合 |
| 21:20 / 21:30 | `design/tests` 增到 32 用例；随后复制到 `app/src/test/kotlin/design/sync/`（哈希与 design/tests 一致） | 测试归位，但仍无执行记录 |
| 21:30 | `app/src/test/kotlin/designmirror/` 被删除（避免双份漂移） | 证据链改善 |

**本报告采用的哈希（`sha256[0:16]`，采集于 2026-12-20T21:30–21:31）**

```
6a0d60b440e6f876  01-home-unbound.png     9b322024f705c8a2  02-home-dark.png
49dd27f6781193e0  03-folder.png            0e8c6ab18d46660c  04-scan.png
fd1397a0d9a8a55f  05-call-blocked.png      2affdb70f2c17b89  06-call-running.png
42e4b68a05f261c4  07-history.png           bac4c9fefc5669b6  08-orders.png
0a6ee80e01f81ea9  09-profile.png           43ec771a2468aaff  10-settings.png
31db3266f40ff1db  11-login.png             6484680d4f7f8bd2  12-login-code-sent.png

e147b707368dfffb  design/UI_GUIDE.md       f882523d005025ec  design/SELF_CHECK.md
e4381ed8146912c1  design/tools/gen_icon_assets.py
25e45f0859ee4dad  design/tests/DragReorderControllerTest.kt（10 用例）
9f133f619511d9e3  design/tests/PangGuaiDemoStateTest.kt（22 用例）
25e45f0859ee4dad  app/src/test/kotlin/design/sync/DragReorderControllerTest.kt
9f133f619511d9e3  app/src/test/kotlin/design/sync/PangGuaiDemoStateTest.kt

ece97b17f5fd6dfe  ui/PangGuaiApp.kt                 4b956c0c81d66037  ui/components/CommonComponents.kt
0867e86dbd5579cd  ui/components/PgOverlays.kt       9e996d010d48e501  ui/components/CellBodies.kt
0cdbce56e1ddbb3c  ui/components/DragGesture.kt      75977a554e9dc27c  ui/screens/home/HomeGrid.kt
80e0d201cdec2b8e  ui/screens/home/HomeScreen.kt     0c43116273e3e376  ui/screens/scan/ScanScreen.kt
9e0013aa36cc9cdb  ui/screens/call/CallScreen.kt     4dd7882a56720985  ui/screens/history/HistoryScreen.kt
ec35c4cdd1131be3  ui/screens/orders/OrdersScreen.kt 09a3fcc46a9a5657  ui/screens/profile/ProfileScreen.kt
96a5e548827f9eec  ui/screens/profile/SettingsScreen.kt 3fc85af8a7c2b315  ui/demo/DemoState.kt
4f6ad31c5374ee6b  ui/theme/PangGuaiTheme.kt          c863fb869bce402a  ui/theme/PangGuaiColors.kt
e38d9fd95ca262c1  ui/theme/PangGuaiTokens.kt         b3e0d0e89fefe57c  ui/icons/PgIcons.kt
0d74a6ab91a731c8  ui/icons/GeneratedIconPaths.kt     306d99644aca5fff  feature/home/drag/DragReorderController.kt
86998f0c25c696ab  ui/model/StateModels.kt            0872b3fca8a07b03  ui/model/DeviceModels.kt
878a9e6595b128d8  MainActivity.kt
```

> 复验约定：行号以本表哈希为准；哈希一变先重定位行号再对结论。

---

## 3. P0：本轮窗口内已闭合的 3 条（保留记录，供复验核对）

### P0-A（原 P0-1）重复添加设备 → 重复 key 崩溃 —— 已闭合

- **归因**：`DemoState.confirmAddDevice` 无去重、`call.addedToHome` 不回写；网格以 `cell.id` 作 key。
- **闭合证据**：`HomeGrid.kt:132`（`normalizedCells = remember(cells) { normalizeHomeCells(cells) }`）、`:449-465`（`seenCellIds` + `seenDeviceIds` 双重去重，文件夹内设备同样过滤）。
- **残留（P2）**：状态层仍可能存两份同 id 设备（同步/统计会受影响）；核心层仍应做 idempotent upsert。
- **验证状态**：代码级已读证；未跑演示复现。

### P0-B（原 P0-2）扫一扫无相机/解码 —— 已闭合（待设备验证）

- **闭合证据**：`app/CameraScanner.kt:8-11,25`（CameraX `ImageAnalysis`、ZXing `MultiFormatReader`）、`:56,67-79`（权限与相册 launcher）、`:99-155`（`ProcessCameraProvider` 绑定生命周期）、`:169`（`decodeImageProxy`）；`MainActivity.kt:38-52` 注入 `ScannerCameraPreview(scan, actions, onDecoded)`；`app/build.gradle.kts:175-177` 与 `gradle/libs.versions.toml:18,19,54-58` 依赖到位。
- **残留**：真机权限拒绝路径、弱光下解码率、相册图片大于内存时的采样策略未验证（二轮）。
- **验证状态**：代码级已读证；未构建、未跑设备。

### P0-C（原 P0-3）生产入口仍是演示数据 —— 已闭合（待构建验证）

- **闭合证据**：`MainActivity.kt:27-52`（`PangGuaiViewModel` 工厂 + `collectAsStateWithLifecycle` + 两参 `PangGuaiApp`）；`app/PangGuaiViewModel.kt:73-94`（`MutableStateFlow` → `StateFlow`，实现 `PangGuaiActions`）；`app/PangGuaiUiMapper.kt`（域模型 → UI 模型）；`HomeGrid.kt:449` 等。
- **残留**：编译状态以 architect 最终构建为准（lead 已说明并行期编译失败不算缺陷）；本轮不做构建判定。

---

## 4. P1（未闭合 · 5 条）

### P1-1 系统返回键仍未接入

- **位置**：`ui/PangGuaiApp.kt:86-149`（Shell 无 `BackHandler`）；`grep -rn "BackHandler" app/src/main/kotlin` = **0 命中**；`MainActivity` 也无返回分发。
- **证据**：E01
- **影响**：文件夹、扫一扫、调用页、设置、登录五个二级页按系统返回/手势返回直接退 App；扫码/填备注中途误触即丢流程。
- **修复**：Shell 内按 `state.route` 加 `BackHandler`（Folder→closeFolder、Scan→closeScan、Call→closeCall、Settings→closeSettings、Login→closeLogin）；弹窗打开时优先关弹窗。二轮可升级为 `PredictiveBackHandler`。

### P1-2 把"刷新状态"建模成可启动动作，主按钮文案失真

- **位置**：`app/PangGuaiViewModel.kt:752-761`（`buildActions` 返回 `start` + `refresh` 两个 `CallAction`，`refresh` 默认 `enabled=true`）；`ui/screens/call/CallScreen.kt:204-246`（选中项参与 CTA 文案与可用性判断）、`:240`（`"开始「${selected.label}」"`）、`:263-273`（页面底部另有"刷新状态"按钮）。
- **证据**：E20
- **影响**：用户点"刷新状态"这一行 → 主按钮变成"开始「刷新状态」"且可点 → 点击走 `startCall`（生产路径）；同时页面底部已有独立"刷新状态"，同一动作两个入口、其中一个还挂着下单语义。
- **修复**：`CallAction` 只承载"可启动的服务项"；刷新从 `actions` 移出。或在 `CallAction` 上加 `kind: Start|Refresh`，`CallScreen` 只让 `Start` 参与选中与 CTA。

### P1-3 亮色主题多处小字低于 WCAG AA，禁用主按钮文字 1.36:1 几乎不可读

- **位置**：`ui/theme/PangGuaiTheme.kt:76-77`（`disabledPrimaryButton=#C3E4DC` + `disabledOnPrimaryButton=#FFFFFF`）、`:84`、`:90`、`:79-80`；`ui/theme/PangGuaiColors.kt:68-81`；`ui/screens/orders/OrdersScreen.kt:198,219,247`；`ui/screens/scan/ScanScreen.kt:141-152`；`ui/screens/call/CallScreen.kt:231`（`buttonColorsPrimary()` → 禁用态吃上面那对色）
- **证据**：E06（计算表见附录 A）、E07（像素抽样：12 号图按钮实为 `#14806C`，11 号图禁用态 `#C3E4DC`）
- **实测（亮色）**：`#7C848A`/白 **3.80**；`#6E767C`/`#F6F7F6` **4.30**；`#14806C`/`#E4F4F0` **4.27**；空闲 **4.38**、预约 **4.25**、离线 **4.24**；订单卡副标签 **3.60 / 3.11**；扫码说明 **4.09**；**白字/`#C3E4DC` = 1.36**；shower 图标 **2.78**（<3:1）。暗色全部 ≥6.0。
- **影响**：卡片副标题、状态徽标、订单统计副标签在户外/低亮度难读；登录页"上游未配置，暂不可登录"、调用页"进行中"这类**解释性文案**几乎看不见。
- **修复**：`onSurfaceContainerVariant`→~`#6B7378`、`onBackgroundVariant`→~`#5F676D`；状态色加深 10–15%；`disabledOnPrimaryButton` 改深色（如 `#3F5B54`）；订单副标签 alpha ≥0.9；shower 图标加深到 ≥3:1。
- **说明**：按令牌十六进制用 WCAG 公式计算，不是渲染探测器实测（局限见 §8）。

### P1-4 UI 测试已并入仓库，但没有任何执行记录，且仍存双份副本

- **事实**：`design/tests` 与 `app/src/test/kotlin/design/sync` 内容**逐字节相同**（10+22=32 用例，哈希 `25e45f08…` / `9f133f61…`）；最近一次 `:app:testDebugUnitTest`（`app/build/test-results/testDebugUnitTest`，21:11）只编译执行了 4 个核心类 **39 例**，**不含 UI 用例**；唯一 UI 用例执行记录是 `.work/ui-implementer` 的桌面工程 XML（10+18=28，2026-12-20T13:16:46Z），早于 22 用例版本。
- **证据**：E08、E09、E10
- **影响**：`SELF_CHECK.md:13` 的"28/28 通过"仍不覆盖当前 32 个用例，也不证明它们能在 Android 单测任务里编译通过；双份副本迟早再次漂移。
- **修复**：只保留 `app/src/test` 一份（`design/tests` 删除或改成生成物校验）；跑一次 `:app:testDebugUnitTest` 把 XML 作为证据；`design/sync` 目录名与包名不一致，建议直接放 `app/src/test/kotlin/io/github/.../`。

### P1-5 动作级计价字段缺失，价格/项目可能与所选动作错配

- **位置**：`ui/model/StateModels.kt:309-338`（`CallAction` 无价格/项目字段；`CallSession` 只有单一 `projectLabel/priceLabel/durationLabel`）；`ui/screens/call/CallScreen.kt:184-196`；演示表现见 `ui/demo/DemoState.kt:1065-1082`、`:649-654`
- **证据**：截图 05（选中"快洗 20 分钟"，项目为"标准洗（含脱水）"）、截图 06（选中"常温一杯"，项目"开水 500ml / ¥0.60"）
- **影响**：演示入口与任何"多档服务"场景下，确认支付前的项目/金额与所选动作不对应；生产当前只取第一个 SKU（`ViewModel.kt:705-741`）暂时不暴露，但契约缺位，一旦上游多档就会重现。
- **修复**：`CallAction` 内嵌 `projectLabel/priceLabel/durationLabel`，选中即切换；或 `CallSession` 增加 `selected*` 三字段由核心层回填。演示夹具同步修正并重生成 05/06。

---

## 5. P2（未闭合 · 18 条）

| 编号 | 问题 | 位置 | 建议 |
|---|---|---|---|
| P2-1 | 7 处交互元素 <48dp（文档自称 ≥48dp） | `CommonComponents.kt:656`(32)、`:724`(40)；`PgOverlays.kt:334`(40)；`HistoryScreen.kt:162,175`(40)；`CallScreen.kt:468`(40)；snackbar 动作 36 | 统一 48dp 或改文档口径 |
| P2-2 | 首页"使用中"把"已预约"算进去 | `HomeScreen.kt:72` | 文案改"忙碌"或分开显示 |
| P2-3 | 设置页"立即同步"未绑定仍可点 | `SettingsScreen.kt:104-111` | 与"我的"页一致禁用并显示"需绑定"（`ProfileScreen.kt:311-320`） |
| P2-4 | 文件夹页副标题"长按可改名" | `HomeScreen.kt:346` | 设备长按是"备注"，改文案 |
| P2-5 | "设备编号"展示内部 id | `CallScreen.kt:196` | 改短码或脱敏 |
| P2-6 | 扫码页固定 264dp 取景、整页不滚动 | `ScanScreen.kt:92-242,315` | 取景区 `weight` 或整页可滚，适配 320dp/大字号 |
| P2-7 | "树形"选择只有缩进无连线 | `PgOverlays.kt:429-485` | 补层级线或改文档 |
| P2-8 | 成功提示用 cloud 图标；爱心预设易读成"收藏" | `CommonComponents.kt:640`、`folder-heart` | 换勾选/铃铛类图标 |
| P2-9 | `KeepLast` 组合期写 state | `PgOverlays.kt:637-639` | `SideEffect`/`derivedStateOf` |
| P2-10 | 无 `rememberSaveable`，滚动位置丢失 | `HomeGrid.kt:135`、`DemoState.kt:968-971` | 滚动状态 saveable，生产靠 ViewModel |
| P2-11 | 页面切换方向恒为左滑 | `PangGuaiApp.kt:107-123` | 按 Tab 顺序决定方向 |
| P2-12 | 同步胶囊旋转一次即停 | `HomeScreen.kt:258-266` | 改无限旋转 |
| P2-13 | 死代码/陈旧注释 | `DeviceModels.kt:115 DropTarget`、`:75`（指向不存在的 `FolderGlyphs.kt`）、`CellBodies.kt:100-105`、`CommonComponents.kt:664 PgCaption` | 删除或修正 |
| P2-14 | 文档与实现漂移 | `UI_GUIDE.md:196-197`（仍写账号/密码+显隐，实现是手机号+验证码）、`:232`（11 张截图，实为 12）、`SELF_CHECK.md:26`（17 个 Preview，实为 21）、`SELF_CHECK.md:13`（28/28，现为 32 用例） | 二轮统一校正；文档不得作为验收依据 |
| P2-15 | 320dp 固定三列名称大量省略 | `HomeGrid.kt:339` | 净宽 ~89dp；需求硬约束，记录供产品取舍 |
| P2-16 | shower 图标 2.78:1（非文字 <3:1） | `PangGuaiColors.kt:68-69` | 加深 |
| P2-17 | `PgSegmented` 无 `selected` 语义位 | `CommonComponents.kt:712-746` | 补 `Role.RadioButton` + `selected` |
| P2-18 | 演示夹具残留：`recordHistory` 恒 `onHome=true`、订单统计与列表不一致 | `DemoState.kt:1021`、`:1319`（统计 6 笔/¥42.50/成功 4 vs 列表 7 笔/¥16.20/成功 1–3） | 生产已改为派生（`ViewModel.kt:1098-1104`、`Mapper.kt:134`），但截图 08 是交付证据，必须修夹具并重生成 |

---

## 6. 需求逐条对照（START.MD）

| 需求 | 实现位置 | 判定 | 备注 |
|---|---|---|---|
| 底部四 Tab | `PangGuaiApp.kt:196-247`、`model/PangGuaiUiState.kt:6-11` | ✅ | 返回键见 P1-1 |
| 四类设备 + 卡片类型图标 | `DeviceModels.kt:8-13`、`PgIcons.kt:108-113`、`CellBodies.kt:38` | ✅ | 母版校验通过 |
| 每行 3 卡 | `HomeGrid.kt:339` | ✅ | 320dp 见 P2-15 |
| 右下两个按钮 | `HomeScreen.kt:139-177`、`CommonComponents.kt:411-450` | ✅ | 遮挡已在窗口内修（148dp） |
| 长按编辑 / 拖动排序 | `DragGesture.kt` + `DragReorderController.kt` | ✅ | 自动滚动已在窗口内接线（`HomeGrid.kt:181-196`） |
| 拖入文件夹/回根/删夹归一 | `HomeGrid.kt:192-211,291-323`、`DemoState.kt:155-213,383-403` | ✅ | 单测覆盖 |
| 备注优先、原名只读 | `DeviceModels.kt:64-71`、`PgOverlays.kt:273-307` | ✅ | 截图 05 可见"原名" |
| 新建文件夹 + 预设 SVG | `design/svg/folder-*.svg`、`PgOverlays.kt:151-191` | ✅ | `--check` 通过 |
| 扫一扫（相机/相册/权限/错误） | `ScanScreen.kt:70-244` + `app/CameraScanner.kt` | ✅ | 真实相机已接，待设备验证 |
| 调用页右上"添加" | `CallScreen.kt:97-104`、`PgOverlays.kt:313-392` | ✅ | 去重兜底已加（`HomeGrid.kt:449`） |
| 调用页状态/剩余/项目/订单/支付 | `CallScreen.kt:277-572` | ⚠️ | 计价见 P1-5；伪动作见 P1-2 |
| 历史长按 Popconfirm 加/删 | `HistoryScreen.kt:114-197` | ✅ | 生产 `onHome` 已改为派生 |
| 订单本月数/总金额 | `OrdersScreen.kt:163-252` | ⚠️ | 生产派生正确；截图 08 夹具不自洽（P2-18） |
| 我的：账号/设置/登录 | `ProfileScreen.kt`、`SettingsScreen.kt:46-296` | ✅ | 已改手机号+验证码（截图 11/12） |
| 不照搬官方 UI、原创素材 | `design/svg/*`、`gen_icon_assets.py`、`res/drawable/ic_launcher_foreground.xml` | ✅ | 未发现取自 APK 的位图 |
| 使用真实 Miuix | `libs.versions.toml:17,51-52`；`.work/miuix` 签名存在；UI 零 material3 | ✅ | 见 E18 |
| 动画过渡/美观 | `PangGuaiTokens.kt:72-115`、`LocalReduceMotion` 全链路 | ✅ | P2-11/12 为打磨项 |

---

## 7. 已验证 / 静态推断 / 未验证

**已验证（命令或原始文件）**
- Miuix 真实依赖、组件签名、零 Material3（E18）。
- 图标母版→生成物一致，11 图形，exit 0（E19）。
- 12 张截图与当前登录实现一致；`12-login-code-sent.png` 存在。
- `BackHandler` 0 命中（E01）；`normalizeHomeCells`、自动滚动、`rememberUpdatedState` 已落地（E02）。
- 生产入口/相机接线代码在位（E15、E20）。
- 对比度数值（E06）、像素抽样（E07）、测试三源计数（E08-E10）、订单算术（E17）。

**静态分析推断（未运行期复现）**
- P2-6 小屏溢出；P1-2 伪动作在真机上的点击后果（代码路径确定，未实点）。

**未验证**
- 构建状态（architect 并行中，按 lead 要求不判）；真机相机权限/解码；同步与下单端到端；Popup 层（弹窗/底部面板/Popconfirm）渲染；TalkBack；fontScale 1.3–2.0；横屏/平板；Skia 离屏与运行时差异；对比度为令牌计算 + 抽样，不是探测器。

---

## 8. 未覆盖与限制

| 未覆盖 | 原因 | 风险 | 二轮补法 |
|---|---|---|---|
| 弹窗/底部面板/Popconfirm 渲染 | 离屏不合成 Popup | 中 | 真机截图或 Popup 兼容渲染 |
| 触屏拖拽全链路 | 无设备 | 中 | 真机录屏 + 命中日志 |
| TalkBack | 无设备 | 中 | 6 条主路径走查 |
| fontScale/横屏/平板 | 未渲染 | 中 | 320/360/411dp × 1.0/1.3/2.0 矩阵 |
| 相机/同步/下单端到端 | 未构建 | 高 | 集成后回归 |
| 对比度实测 | 无探测器 | 低 | 截图取色复核渐变处 |

---

## 9. UI 层结论与产品级结论的边界

- **UI 层**：页面/状态机、Miuix 使用、令牌一致性、动效、可访问性、截图与测试证据——修完 5 条 P1 可转 PASS。
- **产品级**：P0-2/P0-3 已在代码层闭合，但"能不能装、能不能扫、能不能同步"必须构建 + 真机验证后才成立；本轮只判"代码接线到位，待验证"。
- **既定边界**：`startCall` 立即返回"支付链路未启用"是产品约束（不实际扣款、不伪造成功），不计缺陷。

---

## 10. 第二轮复验清单

1. P1-1：五个二级页系统返回回上一级；预测性返回手势不闪退。
2. P1-2：动作列表不再含"刷新状态"；CTA 只对真实服务项生效。
3. P1-3：复算 12 组亮色对比度全部 ≥4.5（非文字 ≥3.0）；禁用按钮文字 ≥4.5。
4. P1-4：`app/src/test` 单一真源；`:app:testDebugUnitTest` 报告含 32 用例且全绿。
5. P1-5：多档动作切换后项目/价格/时长同步；05/06 截图重生成。
6. P2 抽检：48dp、设置页同步禁用、文案、图标、文档四处漂移、05/06/08 夹具。
7. 证据补全：弹窗/Popconfirm 截图、320dp/1.3× 矩阵、TalkBack 记录、真机扫码录屏。
8. 快照对照：复验前重算 §2 哈希，行号漂移先重定位。

---

## 附录 A · 对比度（WCAG 2.x，sRGB）

| 前景/背景 | 比值 | 结论 |
|---|---|---|
| `#7C848A` / `#FFFFFF`（卡片次要文字 11–12sp） | 3.80 | ✗ |
| `#6E767C` / `#F6F7F6` | 4.30 | ✗ |
| `#14806C` / `#E4F4F0`（能力 chip） | 4.27 | ✗ |
| `#9C5B00` / `#FFFFFF`（价格） | 5.37 | ✓ |
| `#17804C` / `#E3F5EA`（空闲） | 4.38 | ✗（临界） |
| `#1F62C9` / `#E6EEFB`（使用中） | 4.93 | ✓ |
| `#9A6A00` / `#FDF2D8`（预约） | 4.25 | ✗ |
| `#6B7280` / `#EFF0F2`（离线） | 4.24 | ✗ |
| `#C0342B` / `#FCEAE7`（故障） | 4.79 | ✓ |
| `#D9762F` / `#FBEDE1`（图标，非文字） | 2.78 | ✗（<3） |
| `#3F6FE0` / `#E7EEFD` | 3.96 | ✓ |
| `#118AA0` / `#E1F3F6` | 3.55 | ✓ |
| `#FFFFFF` / `#14806C`（主按钮） | 4.85 | ✓ |
| `#FFFFFF` / `#C3E4DC`（禁用主按钮） | **1.36** | ✗ 不可读 |
| 订单卡白字 0.78 / `#14806C` | 3.60 | ✗ |
| 订单卡白字 0.68 / `#14806C` | 3.11 | ✗ |
| 扫码说明白 0.42 / `#101318` | 4.09 | ✗ |
| 暗色 `#F1F3F2` / `#171B1E` | 15.55 | ✓ |
| 暗色 `#9AA1A6` / `#171B1E` | 6.62 | ✓ |
| 暗色 `#6FD79B` / `#13291D` | 8.71 | ✓ |

## 附录 B · 复现命令

```powershell
cd PangGuaiShengHuo-Community
python design/tools/gen_icon_assets.py --check
Select-String -Path app\src\main\kotlin\**\*.kt -Pattern BackHandler
Select-String -Path app\src\main\kotlin\**\*.kt -Pattern "buildActions|开始「"
Select-String -Path design\tests\*.kt,app\src\test\kotlin\design\sync\*.kt -Pattern "@Test" | Group-Object Path
.\.tools\gradle-9.9.4\bin\gradle.bat --no-daemon :app:testDebugUnitTest
Get-FileHash design\screenshots\*.png -Algorithm SHA256
```

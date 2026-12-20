# 证据索引（第一轮 · E01–E22）

> 配套 `round1-report.md` / `checklist.md`。每条给出：类型、路径、哈希或时间、采集命令、原始摘录、关联问题。
> **快照时刻**：2026-12-20T21:30–21:31 +08:00（`sha256[0:16]`）。哈希一变，行号需重定位。
> 采集环境：Windows + flash-sh（bash 兼容）+ Python 3（Pillow 可用）+ JDK21/Gradle 9.9.4。

---

## E01 导航返回键缺失（P1-1）

- **类型**：代码检索
- **命令**：`grep -rn "BackHandler" app/src/main/kotlin`
- **原始输出**：`（空，0 命中）`（21:27:02 与 21:30 两次复核一致）
- **对照**：`ui/PangGuaiApp.kt`（hash `ece97b17f5fd6dfe`）`PangGuaiShell` 内只有 `Scaffold`/`AnimatedContent`/弹窗宿主，无返回处理；`MainActivity.kt`（`878a9e6595b128d8`）只做 edge-to-edge + setContent。
- **关联**：P1-1

## E02 主页网格的三处修复（原 P1-2 / P1-8 / P2-3 闭合证据）

- **类型**：代码 + 哈希
- **路径/哈希**：`ui/screens/home/HomeGrid.kt` → `75977a554e9dc27c`（21:28 前为 `6fb01de1211d0289`）
- **摘录**：
  - `:124` `bottom = 148.dp,`（原 112dp）
  - `:132` `val normalizedCells = remember(cells) { normalizeHomeCells(cells) }`
  - `:174-175` `// pointerInput(Unit) 的闭包只创建一次，必须读最新列表` / `val currentEntries by rememberUpdatedState(visualEntries)`
  - `:181-196` `LaunchedEffect(isDragging) { … controller.autoScrollDelta(…) … gridState.scrollBy(delta) }`
  - `:449-465` `internal fun normalizeHomeCells(...)`（`seenCellIds` + `seenDeviceIds` 双重去重，含文件夹内设备）
- **关联**：原 P1-2、原 P1-8、原 P2-3、P0-A 残留、P2-10（`rememberLazyGridState`）

## E03 拖拽控制器与自动滚动算法

- **类型**：代码
- **路径/哈希**：`feature/home/drag/DragReorderController.kt` → `306d99644aca5fff`
- **摘录**：`:199-213 autoScrollDelta(pointerY, viewportHeightPx, edgePx, maxDeltaPx)`；`:141-146 release()` 三态；`:216-225 moveItem()`
- **说明**：21:27 之前该函数全仓 0 调用（P1-2 的依据）；21:28 起由 `HomeGrid.kt:187` 调用。首轮已复核对齐。
- **关联**：原 P1-2（已闭合）

## E04 演示夹具的三处残留（P2-18）

- **类型**：代码
- **路径/哈希**：`ui/demo/DemoState.kt` → `3fc85af8a7c2b315`
- **摘录**：
  - `:497-530` `confirmAddDevice()`：`cells.add(HomeCell.DeviceCell(device))`（`:504`、`:515`）无去重；未回写 `call.addedToHome`
  - `:1015-1024` `recordHistory()`：`:1021 onHome = true,`（无条件）
  - `:1319` `summary = MonthlySummary(monthLabel = "本月", orderCount = 6, totalAmountYuan = "42.50", successCount = 4)`
- **关联**：P2-18、P0-A 残留

## E05 手势闭包的历史证据（已闭合，仅存档）

- **类型**：代码（21:19 版本）
- **摘录（旧版 `HomeGrid.kt`）**：`:217 .pointerInput(Unit)` 内 `:223`、`:230-231`、`:331` 读取组合期 `visualEntries`
- **现状**：21:28 起 `:175 currentEntries by rememberUpdatedState(visualEntries)`，闭包读 `currentEntries`
- **关联**：原 P1-8（已闭合）

## E06 对比度计算（P1-3）

- **类型**：计算
- **命令**：内联 Python（见 `round1-report.md 附录 A`）；按 WCAG 2.x 相对亮度公式，输入为 `PangGuaiTheme.kt` / `PangGuaiColors.kt` 的十六进制令牌
- **关键结果**：`#7C848A`/白 3.80；`#6E767C`/`#F6F7F6` 4.30；`#14806C`/`#E4F4F0` 4.27；空闲 4.38；预约 4.25；离线 4.24；`#D9762F`/`#FBEDE1` 2.78；白字/`#C3E4DC` **1.36**；订单副标签 3.60 / 3.11；扫码说明 4.09；暗色组全部 ≥6.0
- **路径/哈希**：`ui/theme/PangGuaiTheme.kt` `4f6ad31c5374ee6b`、`ui/theme/PangGuaiColors.kt` `c863fb869bce402a`
- **局限**：令牌级计算，不是渲染探测器；渐变/alpha 处为近似
- **关联**：P1-3、P2-16

## E07 截图关键色像素抽样（用于验证"截图确实来自该令牌"）

- **类型**：像素
- **命令**：Pillow `Image.getpixel`
- **结果**：01 页面底 `#F6F7F6`、扫一扫按钮 `#14806C`、文件夹图形底 `#E1F3F6`；11 禁用按钮 `#C3E4DC`；12 登录主按钮 `#14806C`（整条按钮带 55,174 px 同色）
- **用途**：证明截图与主题令牌一致，可作证据；也用来纠正"目视误判"（12 号按钮其实是启用态绿色）
- **关联**：P1-3

## E08 测试执行记录（P1-4）

- **类型**：JUnit XML
- **路径**：`.work/ui-implementer/check/build/test-results/test/TEST-*.xml`（2026-12-20T13:16:46Z）；`app/build/test-results/testDebugUnitTest/TEST-*.xml`（21:11）
- **原始计数**：
  - 桌面工程：`DragReorderControllerTest tests="10"`、`PangGuaiDemoStateTest tests="18"`，failures/errors = 0 → 28
  - Android 单测：CoreLogic 12、DomainRules 13、StatsAndOfficial 7、SyncEngine 7 → 39，**无 UI 测试类**
- **关联**：P1-4

## E09 用例计数三源对照（P1-4）

- **类型**：命令
- **命令**：`grep -c "@Test" <file>`
- **结果（21:30）**：`design/tests/DragReorderControllerTest` 10；`design/tests/PangGuaiDemoStateTest` 22；`app/src/test/kotlin/design/sync/*` 10 + 22（同哈希）
- **关联**：P1-4

## E10 双份副本哈希一致（P1-4）

- **类型**：哈希
- **结果**：`design/tests/DragReorderControllerTest.kt` = `25e45f0859ee4dad` = `app/src/test/kotlin/design/sync/DragReorderControllerTest.kt`；`design/tests/PangGuaiDemoStateTest.kt` = `9f133f619511d9e3` = `app/src/test/kotlin/design/sync/PangGuaiDemoStateTest.kt`
- **历史**：21:19 时 `app/src/test/kotlin/designmirror/` 为 18 用例旧版（哈希 `e2456b108e7007b0`），21:30 已删除
- **关联**：P1-4

## E11 扫码页取景与降级文案（原 P0-2 依据 + 现状）

- **类型**：代码 + 截图
- **路径/哈希**：`ui/screens/scan/ScanScreen.kt` `0c43116273e3e376`；截图 04 `0e8c6ab18d46660c`
- **摘录**：`:86-90` `if (cameraPreview != null) cameraPreview() else ScannerBackdrop()`；`:248-260` 暗场渐变；`:315 .size(264.dp)`；`:123-131` `cameraUnavailableReason` 展示位
- **关联**：原 P0-2（已闭合，改为设备验证项）、P2-6

## E12 网格 key 与"添加"按钮（原 P0-1 依据）

- **类型**：代码
- **摘录**：`HomeGrid.kt:351 key = { it.key }`；`CallScreen.kt:97-104` 右上"添加"（`enabled = !session.addedToHome`）
- **现状**：`HomeGrid.kt:449-465` 已加去重兜底
- **关联**：原 P0-1（崩溃已闭合）、P0-A 残留

## E13 相机/条码依赖（原 P0-2 闭合证据）

- **类型**：构建配置
- **路径**：`gradle/libs.versions.toml:18,19,54-58`（camerax 1.7.0、zxing 3.6.0）；`app/build.gradle.kts:175-177`（camera-core/camera2/lifecycle，另有 camera-view）
- **关联**：原 P0-2

## E14 演示态"请求权限"的旧行为（仅存档）

- **类型**：代码
- **摘录**：`DemoState.kt:537-547 requestScanPermission()` 直接写 `hint = "已获得相机权限…"`、`phase = Scanning`
- **现状**：`MainActivity` 已改走 `CameraScanner` 的真实权限 launcher，演示入口不再是启动路径
- **关联**：原 P0-2（已闭合）

## E15 生产入口接线（原 P0-3 闭合证据）

- **类型**：代码
- **路径/哈希**：`MainActivity.kt` `878a9e6595b128d8`
- **摘录**：`:27-40` `PangGuaiViewModel` + `collectAsStateWithLifecycle()`；`:41-52` `PangGuaiApp(state, actions, cameraPreview = { ScannerCameraPreview(...) })`
- **关联**：原 P0-3（已闭合）

## E16 ViewModel / Mapper 契约（P1-5、P2-18 依据）

- **类型**：代码
- **路径**：`app/PangGuaiViewModel.kt`（1130 行）、`app/PangGuaiUiMapper.kt`（180 行）
- **摘录**：
  - `:73-94` `class PangGuaiViewModel(...) : PangGuaiActions`（`MutableStateFlow` → `StateFlow`）
  - `:1098-1104` `onHome` 由 `lastPlacements` 派生（历史）
  - `PangGuaiUiMapper.kt:134 summaryOf(stats: MonthlyOrderStats)`
  - `ViewModel.kt:705-741` 调用页只取第一个 SKU（`projectLabel = skuName`、`priceLabel = skuPrice`）
- **关联**：P1-5、P2-18、原 P1-4/P1-5（生产侧闭合）

## E17 订单算术核对（P2-18 依据）

- **类型**：计算
- **数据**：`DemoState.kt:1217-1274`（5 条：4.00+0.60+2.00+1.00+4.00=11.60）、`:1276-1299`（+4.00+0.60=16.20，共 7 条）
- **对照**：`:1319` 统计卡 6 笔 / ¥42.50 / 成功 4；列表 Success 1 条（加载后 3 条）
- **关联**：P2-18

## E18 Miuix 真实性与"零 Material3"（R21）

- **类型**：依赖 + 库源码 + 检索
- **证据**：
  - `gradle/libs.versions.toml:17 miuix = "0.9.5-rc06"`、`:51-52 miuix-ui / miuix-icons-symbol`
  - `.work/miuix/miuix-ui/.../TopAppBar.kt:187 fun SmallTopAppBar(...)`、`Tooltip.kt:281 fun TooltipBox(...)`、`Scaffold.kt:90 contentWindowInsets = systemBars ∪ displayCutout`
  - `grep -rn "androidx.compose.material3" ui feature` → 0 命中
- **关联**：R21

## E19 图标母版一致性（原创性与生成链）

- **类型**：命令
- **命令**：`python design/tools/gen_icon_assets.py --check`
- **输出**：`图标生成物与母版一致（11 个图形）。`，exit 0
- **路径/哈希**：`design/tools/gen_icon_assets.py` `e4381ed8146912c1`；`ui/icons/GeneratedIconPaths.kt` `0d74a6ab91a731c8`；11 个 `design/svg/*.svg`（24×24，`fill=none`，`stroke=currentColor`，`stroke-width=1.8`；app-mark 48×48/2.6）
- **关联**：R21、原创性专项

## E20 伪动作"刷新状态"（P1-2）

- **类型**：代码
- **路径/哈希**：`app/PangGuaiViewModel.kt`；`ui/screens/call/CallScreen.kt` `9e0013aa36cc9cdb`
- **摘录**：
  - `ViewModel.kt:752-761` `buildActions()` 返回 `CallAction(id="start", …)` 与 `CallAction(id="refresh", label="刷新状态")`
  - `ViewModel.kt:763-765 selectCallAction()` 只写 `selectedActionId`
  - `CallScreen.kt:240 else -> "开始「${selected.label}」"`；`:231 colors = ButtonDefaults.buttonColorsPrimary()`；`:263-273` 底部另有"刷新状态"
- **关联**：P1-2

## E21 截图哈希表（12 张，780×1688）

- **类型**：哈希
- **命令**：`sha256sum design/screenshots/*.png`
- **结果**：
  `01 6a0d60b440e6f876`、`02 9b322024f705c8a2`、`03 49dd27f6781193e0`、`04 0e8c6ab18d46660c`、`05 fd1397a0d9a8a55f`、`06 2affdb70f2c17b89`、`07 42e4b68a05f261c4`、`08 bac4c9fefc5669b6`、`09 0a6ee80e01f81ea9`、`10 43ec771a2468aaff`、`11 31db3266f40ff1db`、`12 6484680d4f7f8bd2`
- **历史**：21:19 为 11 张、11 号密码版 `37eee01c…`；21:21、21:25 两次重生成
- **关联**：§2、P1-5、P1-3、P2-18

## E22 仓库基线（非稳定提交）

- **类型**：命令
- **命令**：`git log --oneline` / `git status --porcelain | wc -l`
- **输出**：`fatal: your current branch 'main' does not have any commits yet`；未跟踪项 15
- **说明**：因此本报告以"文件 + 哈希 + 时间"作快照，不用 git 版本作基线

---

## 证据与问题对照

| 问题 | 证据 |
|---|---|
| P1-1 返回键 | E01 |
| P1-2 伪动作 | E20 |
| P1-3 对比度 | E06、E07 |
| P1-4 测试证据 | E08、E09、E10 |
| P1-5 动作级计价 | E16、E21（截图 05/06） |
| P2-18 夹具残留 | E04、E17 |
| 原 P0-1（闭合） | E12、E02、E03 |
| 原 P0-2（闭合） | E11、E13、E14、E15 |
| 原 P0-3（闭合） | E15、E16 |
| 原 P1-2/P1-8/P2-3（闭合） | E02、E03、E05 |
| R21 真实 Miuix/原创 | E18、E19 |
| 快照基线 | E21、E22 |

---

# 第二轮补充证据（快照 2026-12-20T21:41）

## E23 第二轮 UI 源码哈希

- **类型**：哈希
- **命令**：`sha256sum app/src/main/kotlin/.../ui/**/*.kt`
- **结果**：`PangGuaiApp 264a5bbc`、`CommonComponents 764394ba`、`PgOverlays 39e8c5bd`、`HomeGrid 75977a55`、`HomeScreen c97de7e5`、`CallScreen f06fd0a9`、`ScanScreen ccc3c3d5`、`OrdersScreen 5a0760c9`、`HistoryScreen 0a0fbb12`、`SettingsScreen ef91a013`、`DemoState cdf5c0c9`、`PangGuaiTheme 9b054bc2`、`PangGuaiColors c0e184cd`、`StateModels 51f2c26a`、`DeviceModels 3dba98a5`
- **关联**：§3 全部闭合项

## E24 返回键分发

- **类型**：代码
- **摘录**：`ui/PangGuaiApp.kt:99-110` `BackHandler(enabled = state.route !is PangGuaiRoute.Root) { when(route) … closeFolder/closeScan/closeCall/closeSettings/closeLogin }`
- **关联**：P1-1（闭合）

## E25 伪动作移除 + 动作级价格

- **类型**：代码
- **摘录**：`app/PangGuaiViewModel.kt:788-802` `buildActions` 仅 `start`（带 `priceLabel/durationLabel`）；`ui/model/StateModels.kt:321-332`（`CallAction` 新增字段）、`:354-373`（`effectiveProjectLabel/PriceLabel/DurationLabel`）；`ui/screens/call/CallScreen.kt:186-201`、`:240`
- **关联**：P1-2、P1-5（闭合）

## E26 对比度令牌改写 + 复算

- **类型**：代码 + 计算
- **摘录**：`PangGuaiTheme.kt:76-77`（禁用 `#E3E8E5`/`#5C6469`）、`:84`（`#5C6469`）、`:90`（`#626C72`）；`PangGuaiColors.kt:57` brand `#12735F`、`:68` shower `#A34F12`、状态四色改深
- **复算**：卡片次要 5.37、页面次要 5.62、brand-on-soft 5.08、白/brand 5.76、空闲 5.42、使用中 4.93、预约 5.13、离线 5.32、故障 4.79、金额 5.37、shower 4.97、**禁用按钮 4.87**（首轮 1.36）
- **残留**：订单副标签 3.11/3.60/4.24（alpha 0.68/0.78/0.86）；扫码说明 4.09（alpha 0.42）
- **关联**：P1-3（主体闭合）、P2-R1、P2-R2

## E27 第二轮测试执行（Android）

- **类型**：JUnit XML
- **路径/时间**：`app/build/test-results/testDebugUnitTest/*.xml`，2026-12-20 21:40:58
- **计数**：AlipayAndUpdate 6、CoreLogic 12、DomainRules 13、StatsAndOfficial 7、SyncEngine 7、DragReorder 10、DemoState 22、UiAuditRound2 8 = **85，0 失败**
- **关联**：P1-4（闭合）

## E28 第二轮测试执行（桌面工程）

- **类型**：JUnit XML
- **路径/时间**：`.work/ui-implementer/check/build/test-results/test/*.xml`，21:39
- **计数**：10 + 22 + 8 = **40，0 失败**（与 SELF_CHECK 的 40/40 一致）
- **关联**：P1-4

## E29 编译证据（注意取舍）

- **有效**：`.work/ui-implementer/android-compile-round2.log`（21:35）→ `> Task :app:compileDebugKotlin` **执行**，`BUILD SUCCESSFUL in 22s`，`e: 0`、`w: 0`
- **无效**：`android-compile-round2b.log`（21:39）→ `compileDebugKotlin UP-TO-DATE` / `8 actionable tasks: 8 up-to-date`，空跑，不作新证据
- **历史**：`android-compile-login2.log`（21:24）`BUILD FAILED`，已被后续成功构建覆盖
- **关联**：§2、§9

## E30 第二轮截图哈希（12 张，21:39）

- `01 c7bb16f7`、`02 a9d6f4fe`、`03 98665ef5`、`04 4dc1b476`、`05 3342517f`、`06 3c8d4454`、`07 78ef86da`、`08 c85afd0a`、`09 3b232bf7`、`10 f6b31658`、`11 949b8fb6`、`12 ea8dfd5d`
- **看图结论**：01 三 chip（3 空闲/2 使用中/1 已预约）；04 扫码页说明上移、底部动作未重叠；06 项目"常温一杯 ¥0.30"、动作行带价、编号 `****0201`、右上"已添加"；08 统计 7 笔/¥16.20/成功 3；11 禁用按钮深灰字可读
- **关联**：§3、§5

## E31 第二轮文档与测试源

- `design/UI_GUIDE.md 006b18c7`、`design/SELF_CHECK.md c83ad573`（已更新登录协议、12 张截图、48dp 口径、40/40、P2 整改表）
- `design/tests` 与 `app/src/test/kotlin/design/sync` 各 40 条、同哈希（仍双份）
- **关联**：P1-4 残留、P2-R6

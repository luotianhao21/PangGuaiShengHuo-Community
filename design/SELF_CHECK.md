# UI 层自检（SELF_CHECK）

> 自检对象：`ui/**`、`feature/**`、`design/**`（不含核心层与 res/resources）。
> 结论分级：**已验证**（有可复现命令与输出）、**待集成验证**（代码就绪，依赖核心层/设备）、**未验证**（本轮无法执行）。

## 1. 构建与测试证据

| 项目 | 命令 | 结果 |
|---|---|---|
| Android 真实编译（JDK21 / SDK37.2 / Gradle 9.9.4 / AGP 9.5.3 / Kotlin 2.5.0） | `. .\deploy\scripts\android-env.ps1; .\.tools\gradle-9.9.4\bin\gradle.bat --no-daemon :app:compileDebugKotlin` | UI 首轮交付：**BUILD SUCCESSFUL / 0 error / 0 ui 警告**（`android-compile-final.log`）。登录改为手机号+验证码后：`community/ui`、`community/feature` 仍 **0 error**；整模块当前停在 `app/` 层 1 条在写中的错误（`android-compile-login2.log`，见 §5） |
| 含 `@Preview` 的 UI 编译 | 同上（`DemoPreviews.kt` 在 `app/src/main` 内） | 通过，0 error |
| 桌面类型检查（Miuix 0.9.5-rc06 + Compose 1.13.0 桌面产物，同一份源码） | `gradle compileKotlin`（`.work/ui-implementer/check`） | 通过 |
| 单元测试（纯 JVM，不依赖设备） | `gradle test` | **42/42 通过**：`DragReorderControllerTest` 10 + `PangGuaiDemoStateTest` 22 + `UiAuditRound2Test` 10（含：演示文案无“登录并绑定/需绑定胖乖”循环、一次登录即进入可用已登录态）。Android 侧同源测试已由架构代理同步到 `app/src/test`，**全量 112 项通过、`assembleDebug` 成功**（架构代理实测，非本次渲染范围） |
| 图标母版一致性 | `python design/tools/gen_icon_assets.py --check` | `图标生成物与母版一致（11 个图形）` |
| 离屏截图 | `gradle renderShots`（ImageComposeScene，双帧，390×844@2x） | 12 张 PNG → `design/screenshots/`；2026-12-21 07:58 全部重渲染（生产屏幕新文案落地后），含登录/我的/调用未登录提示三张重点核对 |

> 说明：Android 编译早期失败点全部位于 `core/`、`data/`（架构代理写域，`Outcome.kt` 的 inline 虚函数、
> `JsonHttpClient.kt` 的 lambda 作用域等），`community/ui` 与 `community/feature` 命中 **0** 条；
> 架构代理修复后整模块编译通过，本轮 UI 代码未因此改动。

## 2. 需求逐条对照

| # | 需求 | 实现位置 | 证据 | 状态 |
|---|---|---|---|---|
| 1 | 入口 `ui.PangGuaiApp()`，接受可注入状态/事件 | `ui/PangGuaiApp.kt`、`ui/PangGuaiActions.kt`、`ui/model/**` | `MainActivity` 已调用；编译通过 | 已验证 |
| 2 | 丰富本地预览/demo 状态 | `ui/demo/DemoState.kt`（reducer 全实现 + 两套夹具）、`ui/demo/DemoPreviews.kt`（21 个 `@Preview`） | 编译通过；截图 01–12 全部由夹具渲染 | 已验证 |
| 3 | 主色/明暗主题、圆角、字体层级、间距、动效令牌统一 | `ui/theme/PangGuaiTokens.kt`、`PangGuaiColors.kt`、`PangGuaiTheme.kt` | 截图 01（亮）/02（暗）；`UI_GUIDE §3` | 已验证 |
| 4 | 底部导航四页 + 保留状态 + 轻过渡 + 减少动效 | `PangGuaiApp.kt#BottomNav`、`AnimatedContent` | 截图底部导航；`PangGuaiMotion.duration()` 归零策略 | 已验证（过渡本身为代码审查） |
| 5 | 主页固定三列（文件夹+设备），窄屏不溢出 | `screens/home/HomeGrid.kt`（`GridCells.Fixed(3)`，卡片 118dp，名称单行省略） | 截图 01（390dp）/预览 `PreviewHomeNarrow`（320dp，待 Studio 渲染） | 部分验证（320dp 仅预览入口） |
| 6 | 右下两个清晰图标/标签按钮：扫码、新建文件夹 | `HomeScreen.kt#HomeDock` + `PgDockAction` | 截图 01 底部右侧两个带文字按钮 | 已验证 |
| 7 | 原创 SVG 母版 ≥4 类设备 + 文件夹图形（爱心/星星/水滴/闪电…），转 Compose painter | `design/svg/*.svg`（11 个）、`design/tools/gen_icon_assets.py`、`ui/icons/GeneratedIconPaths.kt`、`PgIcons.kt` | `--check` 一致；截图里四类设备图形与爱心/水滴文件夹图形 | 已验证 |
| 8 | 设备卡类型图标、备注优先/原名回退、状态徽标与剩余时间 | `components/CellBodies.kt#DeviceCellBody`、`StatusBadge`、`Device.displayName` | 截图 01（"三楼靠窗"=备注、"吹风机 3F-02"=原名、"使用中 · 6分"） | 已验证 |
| 9 | 长按不动=编辑；超阈值=拖动（可单测控制器） | `feature/home/drag/DragReorderController.kt`、`ui/components/DragGesture.kt` | `DragReorderControllerTest` 10 项通过 | 逻辑已验证；触屏手感待真机 |
| 10 | 自适应滚动、排序占位、高亮、拖入文件夹、拖回根、回弹 | `HomeGrid.kt`（auto-scroll/占位/高亮/`OutOfFolderBand`）、controller | 单测覆盖落点与滚动；截图不含拖拽中间态（交互态） | 逻辑已验证；视觉中间态待真机 |
| 11 | 单层文件夹、点开文件夹视图、删除文件夹设备回根 | `FolderScreen`、`MoveDeviceToRoot`、`ConfirmAction.DeleteFolder` | 截图 03；单测 `deleting a folder returns its devices to the root grid` | 已验证 |
| 12 | 长按编辑文件夹名/图标、设备备注（只读原名）、移出首页、删除文件夹 | `PgOverlays.kt`（四类弹窗）、`DemoState` 分支 | 单测 4 项（备注空回退/只读原名/文件夹校验/删除回根）；预览 15、18 | 已验证（弹窗渲染见限制 4） |
| 13 | 创建文件夹 Modal 使用预设 SVG | `FolderDraftDialog` + `GlyphPicker`（6 个预设） | 预览 `PreviewCreateFolderDialog` | 已验证（编译） |
| 14 | 添加设备 Modal：可空备注 + "首页根/各文件夹" 树形单选 | `AddDeviceSheet` + `DestinationTree` + `RadioButton` | 预览 `PreviewAddDeviceSheet`；单测 `add device sheet places the device into the chosen folder` | 已验证 |
| 15 | 弹窗/底部面板不透明、Miuix 风格、避免遮挡/键位 | `OverlayDialog`/`OverlayBottomSheet` + `imePadding()` + `surfaceContainer` | 代码审查 + 预览 | 部分验证 |
| 16 | 扫一扫：取景/相册/权限拒绝/无结果/错误/手电 | `screens/scan/ScanScreen.kt`（五态 + `cameraPreview` 注入槽） | 截图 04；预览两态 | 已验证（视觉）；相机绑定待集成 |
| 17 | 调用页：右上添加、原始资料/类型/状态/剩余时间、项目价格、订单/支付宝交接五态、错误与禁用 | `screens/call/CallScreen.kt` | 截图 05（未绑定拦截）/06（进行中 + 待服务端确认） | 已验证 |
| 18 | 历史：同风格卡片、长按锚定 Popconfirm（添加至首页/删除）、添加打开同一 Modal | `screens/history/HistoryScreen.kt`（`TooltipBox`+`RichTooltip`） | 截图 07；单测 `history delete…`、`add device sheet…` | 已验证（气泡展开态未截屏） |
| 19 | 订单：本月订单数/总金额、列表空/错误/加载/离线 | `screens/orders/OrdersScreen.kt` | 截图 08；预览四态 | 已验证 |
| 20 | 我的：账号、同步状态、设置入口、主题动效更新/退出 | `screens/profile/ProfileScreen.kt`、`SettingsScreen.kt`、`LoginScreen.kt` | 截图 09/10 | 已验证 |
| 20b | 登录=手机号+短信验证码（`user/smsCode`→`user/reg`）：发码按钮/冷却倒计时/重发、手机号与验证码校验、无密码字段、上游未配置与需图形验证两类提示 | `model/StateModels.kt#LoginState`、`SettingsScreen.kt#LoginScreen`、`PangGuaiActions`（`updateLoginPhone/updateLoginCode/requestLoginCode/submitLogin`，旧方法 `@Deprecated`）、`demo/DemoState.kt` | 截图 11（未配置）/12（已发码、42s 重发、主色提交）；单测 5 条：未配置阻断、手机号校验、发码冷却+提示、短验证码拒绝、成功登录掩码手机号且清空验证码 | 已验证（视觉 + 逻辑）；真实发码/图形验证待上游联调 |
| 21 | 动效克制、尊重 reduced motion | `PangGuaiMotion`、`LocalReduceMotion`（骨架/扫描线/进度/页面过渡全部受控） | 单测 `theme and reduce motion…` | 逻辑已验证 |
| 22 | 无障碍 contentDescription、≥48dp、对比度、明暗 | 语义合并 + `onClick/onLongClick` 动作 + 触控令牌 | 代码审查（`UI_GUIDE §8`） | 未验证（未做像素级对比度测量，交独立 UI 审计） |
| 23 | 状态诚实：未登录/未配置上游明确引导、不伪造成功 | `UpstreamConfig`、`AccountBinding`、`PaymentStage`、调用页/登录页阻断 | 单测 3 项（默认未绑定、登录被阻断、支付停在待确认）；截图 05/09/11 | 已验证 |

## 2b. 第二轮独立审计整改对照

| 编号 | 审计问题 | 整改 | 证据 / 状态 |
|---|---|---|---|
| P0-1 | 重复添加设备 | `HomeState.containsDevice()` 统一判定；`confirmAddDevice` 幂等（已在首页只关弹窗 + 提示）；成功后回写 `call.addedToHome`；添加弹窗在已存在时禁用并说明；`normalizeHomeCells()` 去重 + 稳定 key | `UiAuditRound2Test` 3 条（重复请求不开弹窗 / 重复确认不改集合 / 添加后回写并只出现一次） |
| P1-1 | 二级页返回键直接退 App | `PangGuaiApp` 集中 `BackHandler`：Folder/Scan/Call/Settings/Login → 对应 `closeX()`，根视图不拦截 | Android 编译通过（真实 `androidx.activity.compose.BackHandler`）；**未做真机返回键验证** |
| P1-2 | 自动滚动空声明 | `LaunchedEffect(isDragging)` 帧循环调用 `controller.autoScrollDelta()` + `gridState.scrollBy()`，随拖动开始、松手/取消即取消 | 参数与曲线有单测；**触屏滚动效果未验证** |
| P1-3 | 选中项与显示价格不一致 | `CallAction` 新增 `priceLabel/durationLabel`；`CallSession.effectiveProject/Price/DurationLabel` 以选中项为准；动作行各自显示价格；调用页摘要改用 effective 值 | `selected action drives the displayed price and duration`；截图 `06-call-running`（项目=常温一杯 / ¥0.30 / 即时出水）；已通知架构代理映射字段名 |
| P1-4 | 历史 `onHome` 恒真 | 界面不再读 `entry.onHome`，改 `state.home.containsDevice(id)`；演示 reducer 的 `recordHistory` 也不再把新记录硬写成 true | `history onHome is derived from home membership…` |
| P1-5 | 演示订单汇总与明细不符 | 新增 `demoAllOrders()` / `demoMonthlySummary()`：汇总由订单集合按“分”累加派生，夹具改用它 | `demo order summary aggregates the same order set`；截图 `08-orders` 变为 7 笔 / ¥16.20 / 成功 3 笔 |
| P1-6 | 亮色次要/状态文字对比度不足 | 加深 8 个亮色令牌与主题两个 variant 文字位；禁用主按钮从“白字浅绿(1.24:1)”改为中性底+次要文字(4.87:1) | 见下方对比度实测表；截图全部重渲染 |
| P1-8 | pointerInput 闭包旧索引 | `visualEntries` / 回调全部改 `rememberUpdatedState`，闭包内读最新值 | 代码审查 + 类型编译；**手势时序未做设备验证** |
| P2-1 | 网格底部留白不足 | `contentPadding.bottom` 112dp → **148dp**（两行按钮 132dp + 16dp 余量） | 截图 `01-home-unbound` 最后一行不被遮挡 |
| P2-2 | “使用中”把预约算进去 | 拆成 `空闲 / 使用中 / 已预约` 三枚胶囊，预约单独琥珀色 | 截图 `01-home-unbound`（3 空闲 / 2 使用中 / 1 已预约） |
| P2-3 | 同步图标不转 | 一次性 0→360 补间改为 `rememberInfiniteTransition` 无限旋转；减少动效时静止 | 代码；离屏单帧无法证明转动，**未截取动图** |
| P2-4 | 文件夹副标题不准确 | 改为“N 台设备 · 长按设备改名 · 拖动排序” | 截图 `03-folder` |
| P2-5 | 未绑定时设置页可点同步 | 设置页同步行 `onClick = if (bound) … else null`，副标题说明“需先绑定” | 截图 `10-settings` |
| P2-6 | 32/40dp 触控点 | 通知动作按钮、分段控件、Popconfirm、动作选择、加载更多统一到 48dp | 代码检索 `minHeight = 40.dp` 命中 0 |
| P2 补充 | 设备编号暴露内部 id / 成功提示用云图标 / `KeepLast` 组合期写状态 / 分段控件无单选语义 / 页面过渡方向恒定 / 死代码与陈旧注释 | 编号改为 `****`+末 4 位；成功图标换勾选；`KeepLast` 写回移入 `SideEffect`；`PgSegmented` 补 `Role.RadioButton + selected`；过渡按 Tab 顺序定方向；删除 `DropTarget`、`PgCaption` 与失效注释 | 代码 + 编译；`06-call-running` 可见脱敏编号 |
| P2-7 | 扫码页小屏溢出 | 视区/提示/结果卡放进 `weight(1f) + verticalScroll` 中段，底部动作固定 | 截图 `04-scan`；**未在 320dp/大字号设备上实测** |

**亮色对比度实测（WCAG 2.1，前景/底色）**

| 令牌 | 底色 | 比值 |
|---|---|---|
| `onBackgroundVariant` #5C6469 | 页面底 #F6F7F6 | 5.62 |
| `onSurfaceContainerVariant` #626C72 | 卡片 #FFFFFF | 5.08 |
| `brand` #12735F | brandSoft #E4F4F0 | 5.08 |
| `statusIdle` #11703F | idleSoft #E3F5EA | 5.42 |
| `statusReserved` #8A5E00 | reservedSoft #FDF2D8 | 5.13 |
| `statusOffline` #5C636E | offlineSoft #EFF0F2 | 5.32 |
| `shower`（设备类型） | showerSoft #FBEDE1 | 4.97 |
| `money` #9C5B00 | moneySoft #FBEFD9 | 4.72 |
| 禁用主按钮文字 #5C6469 | #E3E8E5 | 4.87 |

> 暗色色板实测均 ≥6.0（`statusIdle` 8.71、`onSurfaceContainerVariant` 6.62 等），本轮未改。
> 以上为静态色值计算，**不等于**运行时像素采样；未做真机截图取色。

| 登录闭环 | 移除“先绑定才能登录”的循环 | 演示文案改为“请先登录胖乖账号 / 登录胖乖账号 / 登录 / 登录中…”；新增 `demoLoginReadyState()`（上游已配置、未登录、停在登录页）；登录成功为 `AccountBinding.Bound` 且可立即发起调用；社区同步在登录后自动进行 | `UiAuditRound2Test` 2 条回归（文案无循环关键词 + 一次登录即可用）；**登录页生产屏幕文案由架构代理同步**，截图待其落地后重渲染 |

## 3. 未验证项与原因

1. **真机/模拟器截图**：本机 Android SDK 未安装 `emulator` 与系统镜像，`adb devices` 无设备，MuMu 未运行。
   截图来自 Skia 离屏渲染同一份 Compose 代码，不是 Android 运行时像素。
2. **触屏拖拽手感**（长按 500ms 与阈值 12px、自动滚动速率 14dp/帧、落位回弹）：逻辑有单测，手指体验需真机。
3. **TalkBack 实测**：语义已按合并节点 + 自定义动作编写，未做读屏走查。
4. **弹窗实际渲染**：`OverlayDialog/OverlayBottomSheet` 是 Popup，离屏渲染不合成 Popup 层，故截图不含弹窗；
   仅有 `@Preview` 入口与编译证据。
5. **字体缩放/横屏/平板**：未做 `fontScale` 1.3+ 与横屏/大屏验证；网格固定 3 列按需求实现，大屏下会有较多留白。
6. **对比度数值**：未用工具测量 WCAG 比值；状态色均配文字，未只靠颜色区分。

## 5. app/ 层在写中错误的归属（只上报，未修改）

登录协议修正后连续两次重跑 `:app:compileDebugKotlin`，`ui/`、`feature/` 命中 **0 条**：

| 轮次 | 结果 | 说明 |
|---|---|---|
| 第 1 次（`android-compile-login.log`） | 9 条 `e:`，全在 `app/` | 含 `PangGuaiViewModel.kt:966` `requestLoginCode` 缺 `override`、`DeviceFolder.iconKey` 解析失败，以及 `Flow.first()` receiver 混用、suspend 调用、`officialGateway` 未初始化 |
| 第 2 次（`android-compile-login2.log`） | 1 条 `e:`，仍在 `app/` | 架构代理已自行修掉前 8 条（`override fun requestLoginCode()`、`glyph` 映射等已就位）；剩余 `app/AppContainer.kt:102 Variable 'officialGateway' must be initialized` |

> 结论：**UI 契约变更没有在 ui/feature 引入编译问题**；最后一次失败点是 `app/AppContainer.kt` 的委托初始化顺序，
> 属架构代理写域，按纪律未改动。日志编码 UTF-16LE，路径 `.work/ui-implementer/`。

## 4. 复现步骤

```powershell
# 1) Android 编译（真实工具链）
cd PangGuaiShengHuo-Community
. .\deploy\scripts\android-env.ps1
.\.tools\gradle-9.9.4\bin\gradle.bat --no-daemon :app:compileDebugKotlin

# 2) 图标母版一致性
python design/tools/gen_icon_assets.py --check

# 3) 单元测试 + 离屏截图（桌面 Miuix 产物，工程在 .work 内，不进库）
cd ..\.work\ui-implementer\check
$env:JAVA_HOME='E:\ProjectData\Deepseek-Harness\PangGuai\.work\ui-implementer\jdk\jdk-21.0.13.1+2'
E:\ProjectData\Deepseek-Harness\PangGuai\.work\ui-implementer\gradle\gradle-8.14.3\bin\gradle.bat test renderShots
# 产出：.work/ui-implementer/check/shots/*.png（已复制到 design/screenshots/）

# 4) 把单测并入仓库测试源集（需架构代理执行，写域属 app/src/test）
#    copy design\tests\*.kt → app\src\test\kotlin\io\github\luotianhao21\pangguai\community\
```

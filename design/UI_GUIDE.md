# 胖乖生活社区版 · UI/UX 设计说明（UI_GUIDE）

> 范围：`app/src/main/kotlin/io/github/luotianhao21/pangguai/community/ui/**`、`.../feature/**`、`design/**`。
> 本文件是**实现契约 + 设计令牌 + 交互规格**的唯一说明；数值与代码一一对应，改代码请同步改这里。

---

## 1. 入口与两种用法

```kotlin
// 生产：状态由核心层注入，交互全部经 PangGuaiActions 回传
@Composable fun PangGuaiApp(
    state: PangGuaiUiState,
    actions: PangGuaiActions,
    modifier: Modifier = Modifier,
    cameraPreview: (@Composable BoxScope.() -> Unit)? = null,
)

// 演示：本地 reducer + 丰富夹具，无需上游密钥即可走查全部页面/弹窗/拖拽
@Composable fun PangGuaiApp(modifier: Modifier = Modifier)
```

- `MainActivity` 目前调用 `PangGuaiApp()`（演示入口）——已与架构代理的 `MainActivity.kt` 对齐。
- 接真实 ViewModel 时只需换成两参重载，把 `StateFlow<PangGuaiUiState>` 用 `collectAsStateWithLifecycle()`
  收进 `state`，再实现一个 `PangGuaiActions` 实现类转发给 ViewModel 的方法。
- `cameraPreview` 是 CameraX 取景的注入槽：集成层传 `AndroidView` 即可；不传时渲染原创取景视觉，
  **绝不伪造"已打开相机"**。

## 2. 状态契约（`ui/model/`）

### 2.1 顶层 `PangGuaiUiState`

| 字段 | 类型 | 说明 |
|---|---|---|
| `tab` | `PangGuaiTab` | 主页 / 历史 / 订单 / 我的 |
| `route` | `PangGuaiRoute` | `Root` / `Folder(id)` / `Scan` / `Call(id)` / `Settings` / `Login` |
| `themeMode` / `dark` | `ThemeMode` / `Boolean` | 主题模式与最终是否深色（核心层解析 `System` 后回填 `dark`） |
| `reduceMotion` | `Boolean` | 生效的减少动效（用户开关 ∨ 系统无障碍） |
| `home` | `HomeState` | 根网格 `cells`、打开中的文件夹、同步/错误/提示 |
| `history` | `HistoryState` | 历史条目（含 `onHome` 标记） |
| `orders` | `OrdersState` | 本月统计 + 订单列表 + 加载/刷新/错误/离线/可加载更多 |
| `profile` | `ProfileState` | 账号绑定、同步状态、外观、上游配置、版本 |
| `login` | `LoginState` | 登录草稿（手机号、短信验证码、发码/提交中、重发冷却、提示、错误、上游阻断、需图形验证） |
| `scan` | `ScanState` | 扫码阶段、手电、相册忙碌、识别结果、相机不可用原因 |
| `call` | `CallSession?` | 调用页会话 |
| `dialogs` | `DialogState` | 四类弹窗草稿（文件夹/备注/添加到首页/确认） |
| `snackbar` | `SnackbarMessage?` | 底部轻提示（含动作） |
| `globalOfflineHint` | `String?` | 全局离线提示 |

### 2.2 关键子模型

- `Device(kind, originalName, note, status, locationLabel, online)`：`displayName = note 优先 ?: originalName`；
  `originalName` 只读，备注弹窗里以只读行展示。
- `DeviceStatus(state, remainingSeconds, progress, updatedLabel)`：六态 `Idle/InUse/Reserved/Offline/Fault/Unknown`。
  `remainingSeconds == null` 时界面只显示状态，**不猜时长**。
- `DeviceFolder(id, name, glyph, devices)`：单层文件夹，设备列表内嵌。
- `HomeCell.Folder` / `HomeCell.DeviceCell`：根网格的两种格子，`id` 前缀 `folder:` / `device:`。
- `OrderStatus`：`Pending/Processing/Success/Failed/Unknown` → 待确认/处理中/成功/失败/未知。
- `PaymentStage`：`AwaitingConfirmation/Confirmed/Failed/Unknown` → 待服务端确认/已确认/失败/未知。
  **支付宝交接只允许这四态**，客户端不得本地宣布成功。
- `AccountBinding`：`Unbound/Bound/Expired`；`UpstreamConfig(configured, message)`：当前构建是否配置上游访问。
- `CallSession(device, phase, capabilities, projectLabel, priceLabel, durationLabel, remainingSeconds,
  progress, actions, selectedActionId, error, payment, addedToHome, refreshing)`。
- `CallPhase`：`Loading/Ready/Starting/Running/Finished/Error`。

### 2.3 事件契约（`ui/PangGuaiActions`）

| 分组 | 方法 | 触发点 |
|---|---|---|
| 导航 | `selectTab` `openFolder` `closeFolder` `openScan` `closeScan` `openCall` `closeCall` `openSettings` `closeSettings` `openLogin` `closeLogin` | 底栏、卡片点击、返回、右上入口 |
| 拖拽落点 | `moveHomeCell(cellId, toIndex)` `moveDeviceIntoFolder(deviceId, folderId)` `moveDeviceToRoot(deviceId, toIndex?)` `moveFolderDevice(folderId, deviceId, toIndex)` | 松手后一次性提交（不是过程帧） |
| 文件夹 | `requestCreateFolder` `requestEditFolder` `updateFolderDraftName` `updateFolderDraftGlyph` `confirmFolderDraft` `dismissFolderDraft` | 双 FAB / 文件夹页编辑 |
| 设备 | `requestEditDeviceNote` `updateDeviceNoteDraft` `confirmDeviceNote` `dismissDeviceNote` `requestRemoveDeviceFromHome` `requestDeleteFolder` | 长按编辑 / 确认删除 |
| 确认 | `confirmDialog` `dismissConfirm` | 通用确认弹窗 |
| 历史 | `refreshHistory` `requestAddHistoryToHome` `requestDeleteHistoryEntry` | 长按 Popconfirm |
| 添加到首页 | `updateAddDeviceNote` `selectAddDestination` `confirmAddDevice` `dismissAddDevice` | 调用页右上"添加" |
| 扫码 | `requestScanPermission` `startScan` `toggleTorch` `pickScanImage(sourceLabel)` `retryScan` `reportCameraUnavailable(reason)` `confirmScanResult` | 扫码页 |
| 调用 | `refreshCall` `selectCallAction` `startCall` `retryPayment` `requestAddDeviceToHome` `acknowledgePayment` | 调用页 |
| 订单 | `refreshOrders` `loadMoreOrders` | 订单页 |
| 我的/设置 | `setThemeMode` `setReduceMotion` `syncNow` `requestUnbindAccount` `checkForUpdate` `signOut` | 我的、设置 |
| 登录 | `updateLoginPhone` `updateLoginCode` `requestLoginCode` `submitLogin` | 登录页（手机号 + 短信验证码） |
| 全局 | `dismissSnackbar` `onSnackbarAction` | 轻提示 |

所有方法都有空实现，核心层可以按页面分批接线。旧签名的 `updateLoginIdentifier/updateLoginPassword/
togglePasswordVisible` 已标 `@Deprecated` 且只做转发或空实现，仅为兼容早期调用点，新代码一律用手机号 + 验证码。

### 2.4 登录胖乖账号（一次登录即可）与凭据边界

> 交互原则：用户只需**登录一次胖乖账号**，社区侧的同步由后台在登录后自动进行；不存在“先绑定社区账号才能登录”之类的循环前置。界面文案统一说“登录”，不说“绑定”。

- 协议依据 `docs/reverse/official/01-identity-auth.md` §4：`user/smsCode`（`phone`、`template`）下发短信码，
  `user/reg`（`channel=android_app`、`phone`、`verify`）完成登录/注册合一；**没有密码字段**。
- `LoginState` 自带校验：`phoneValid`（`^1[3-9]\d{9}$`）、`codeValid`（4–8 位数字）、`canRequestCode`、`canSubmit`；
  UI 只渲染这两个布尔，不再各自散写规则。
- 重发冷却：核心层在发码成功后把 `resendCooldownSeconds` 写成服务端冷却（例如 60）；UI 以它为初值逐秒递减，
  取 `min(本地倒计时, 状态值)`，核心层即使自己也在递减也不会跳秒。
- `requiresCaptcha` 表示上游要求先完成图形/行为验证（`user/smsCode/captcha` 分支）：界面明确提示并给"重新获取"，
  不静默重试、不把验证失败伪装成"手机号错误"。
- 凭据边界：验证码只在本机内存里交给核心层直连官方网关，提交成功后由核心层清空；本项目 Flask 服务端不接收、
  不落盘（登录页有显式文案）。
- **不夸大**：真实短信下发与校验发生在胖乖官方网关（`user/smsCode` → `user/reg`）；本仓库没有模拟短信通道，
  上游未配置时发码与登录保持禁用并说明原因，界面不伪造“已登录”。

## 3. 设计令牌（`ui/theme/`）

### 3.1 颜色

- Miuix `Colors` 通过 `lightColorScheme(...)` / `darkColorScheme(...)` 改写品牌位：主色 **井青** `#14806C`（深色 `#57C8AF`）。
- `PangGuaiExtraColors` 补充 Miuix 没有的语义色：
  - 设备类型：洗烘 `#3F6FE0`、饮水 `#118AA0`、淋浴 `#D9762F`、吹风 `#8654C8`
  - 运行状态：空闲/使用中/已预约/离线/故障/未知，各带柔色底
  - 资金 `#9C5B00`、扫码取景（暗场 `#101318` + 光束 `#5BEBD4`）、骨架色
- 颜色只在 `PangGuaiColors.kt` 与 `deviceColor()/statusColor()` 两处决策，页面不写死颜色。
- **对比度基线**：亮色下所有“文字/图标 + 底色”组合 ≥ 4.5:1（次要文字 5.6、状态色 5.1–5.4、设备类型色 4.9–5.6、
  资金 4.7），禁用主按钮文字 4.87:1；暗色实测均 ≥ 6.0。实测表见 `SELF_CHECK.md §2b`。
  改令牌前先量一次，不要凭肉眼调浅。

### 3.2 字体层级（`defaultTextStyles` 覆写）

| 令牌 | 字号/行高 | 用途 |
|---|---|---|
| `title1` | 28 / 1.2 Bold | 主页大标题 |
| `title2` | 22 / 1.25 SemiBold | 统计数字 |
| `title3` | 19 / 1.3 SemiBold | 设备详情主名、头像字 |
| `title4` | 17 / 1.3 SemiBold | 模块标题、金额 |
| `subtitle` | 14 / 1.35 SemiBold | 分组小标题 |
| `main` | 15 / 1.45 | 正文默认 |
| `body1/body2` | 14·13 / 1.45·1.4 | 列表正文/次要 |
| `button` | 15 / 1.25 SemiBold | 按钮 |
| `footnote1/2` | 12·11 | 说明、徽标 |

### 3.3 间距/圆角/尺寸（`PangGuaiSpacing` / `PangGuaiRadius` / `PangGuaiSizes`）

- 间距：4/8/12/16/20/24/32；页面左右 16；三列网格列距 10、行距 12。
- 圆角：卡片 20、弹窗 26、底部面板 28、按钮 16、胶囊 1000。
- 触控：所有可点区域 ≥ 48dp（`PangGuaiSizes.touchTarget`）；图标 16/22/28；卡片最小高 118dp。

### 3.4 动效（`PangGuaiMotion`）

| 令牌 | 值 | 用途 |
|---|---|---|
| `fastMs/baseMs/slowMs/pageMs` | 160 / 220 / 320 / 280 | 状态切换、卡片、页面 |
| `enterEasing` | cubic-bezier(.2,.8,.2,1) | 标准进出 |
| `springEasing` | cubic-bezier(.34,1.45,.64,1) | 落位/弹出 |
| `liftedScale/liftedRotation` | 1.04 / 2.2° | 拖起卡片 |
| `pressedScale` | 0.96 | 按压回弹 |
| `snackbarMs` | 2600 | 轻提示驻留 |

**减少动效**：`LocalReduceMotion` 为真时，`duration()` 归零、弹簧退化为瞬时、扫描线固定在中间、
骨架不闪烁、`AnimatedContent` 用 0ms 补间——状态切换仍然完整，只是不做位移与缩放。
同步胶囊的旋转用 `rememberInfiniteTransition`（持续转圈，不是一次性补间）；减少动效时固定 0°。

## 4. Miuix 组件使用对照

| 场景 | 使用的真实 Miuix 组件 |
|---|---|
| 主题 | `MiuixTheme(colors, textStyles)` + `lightColorScheme/darkColorScheme` |
| 根容器 | `Scaffold`（含 popupHost：弹窗宿主） |
| 底部导航 | `NavigationBar` + `NavigationBarItem`（`NavigationBarDisplayMode.IconAndText`） |
| 顶部栏 | `SmallTopAppBar`（`defaultWindowInsetsPadding = false`，安全区统一由 Scaffold 提供） |
| 卡片 | `Card` + `CardDefaults.defaultColors()`；历史卡片用 `Card(onClick, onLongPress)` |
| 按钮 | `Button`（**主行动统一 `ButtonDefaults.buttonColorsPrimary()` 主色实心**，Miuix 默认是 tonal）、`TextButton`、`ButtonDefaults.*` |
| 表面/胶囊/FAB | `Surface(onClick, shape, border, shadowElevation)` |
| 输入 | `TextField`（state 版用于名称/备注；`value` 版仅用于需要 `visualTransformation` 的密码框） |
| 开关 | `Switch` |
| 单选 | `RadioButton`（树形单选） |
| 弹窗 | `OverlayDialog`（不透明 `backgroundColor`） |
| 底部面板 | `OverlayBottomSheet` + `imePadding()`（键盘不遮输入） |
| 锚定气泡 | `TooltipBox` + `RichTooltip` + `rememberTooltipState(isPersistent = true)`（历史 Popconfirm） |
| 进度 | `LinearProgressIndicator(progress = { … })` |
| 图标 | `Icon(imageVector, contentDescription, tint)` + `MiuixIcons.Symbol.*`（`toImageVector()`） |
| 分隔/骨架 | `HorizontalDivider`；骨架自研（`PgSkeleton`，遵循减少动效） |

**不使用 Material3**：本工程不需要第二套设计语言参与排版与配色；`material3` 仅在架构层的
dependency 里存在，UI 代码零引用。

## 5. 图标体系（原创 SVG 母版 → Compose）

```
design/svg/*.svg               原创母版（24×24，描边 1.8，currentColor）
      │  python design/tools/gen_icon_assets.py
      ▼
ui/icons/GeneratedIconPaths.kt 由母版生成，禁止手改（--check 校验一致性）
      │  PgIcons（PathParser → ImageVector，单色描边 + Icon tint 上色）
      ▼
四个设备图形 + 六个文件夹图形 + 应用标识
```

- 设备：`device-washer-dryer`（滚筒 + 水位波浪 + 投放盒/旋钮）、`device-water`（水桶 + 出水嘴 + 水滴）、
  `device-shower`（花洒 + 水线）、`device-hair-dryer`（机身 + 风嘴 + 手柄 + 气流）。
- 文件夹预设：爱心 / 星星 / 水滴 / 闪电 / 叶子 / 小屋（`FolderGlyph` 六值一一对应）。
- `app-mark.svg`：滚筒内嵌水滴的原创标识，仅应用内展示，**不复用官方/社区 APK 任何素材**。
- 通用操作图标（返回/添加/删除/扫码/相册/手电/云同步…）直接用 Miuix 可变字重符号，保持字形语言一致。

## 6. 页面规格

### 主页
大标题 + 账号行 + 同步胶囊（**文案跟随真实同步状态，未绑定显示"未同步"；同步中持续旋转**）+
空闲 / 使用中 / 已预约三枚独立统计胶囊（预约不计入使用中） →
提示/错误条 → 三列网格（固定 3 列，`GridCells.Fixed(3)`，卡片高 118dp，名称单行省略）→ 右下双动作
按钮（扫一扫=主色实心；新建文件夹=白底描边）。空态给"去扫一扫"。网格底部 **148dp** 内边距防遮挡（两行悬浮按钮 132dp + 16dp 余量）。

### 文件夹视图
顶部返回 + 名称 + "N 台设备" + 编辑/删除；网格内设备长按编辑、拖动排序；拖到底部虚线区"松手移出到首页"。
删除文件夹后设备回根（`ConfirmAction.DeleteFolder`）。

### 历史
三列卡片（与主页同风格）；长按弹**锚定该卡片的 Popconfirm**（`RichTooltip`：最近使用/次数 + 删除 + 添加至首页，
已在首页时按钮禁用并说明）。加载骨架 9 格、错误重试、空态。

### 订单
顶部品牌统计卡（本月订单数 / 总金额 / 成功数，数字 Crossfade 滚动，减少动效时瞬切）；离线提示条；
列表含五态徽标与失败原因；加载骨架 / 空 / 错误重试 / 加载更多。

### 我的 / 设置 / 登录
账号卡（头像字 + 昵称 + 掩码手机 + 登录状态徽标 + 登录/切换）、上游未配置警告条、同步卡（未登录时按钮禁用并
显示"需登录"，登录后社区同步后台自动进行）、设置分组（分隔线）、退出登录（危险色，需确认）。设置页：主题三分段、减少动效开关
（并显示系统无障碍请求提示）、同步与上游状态、版本。

登录页（手机号 + 短信验证码，标题"登录胖乖账号"、主按钮"登录"／"登录中…"）：常驻标签的"手机号"（数字键盘、最多 11 位）与"短信验证码"（4–8 位数字）+
右侧发码按钮（`获取验证码` → `发送中…` → `59s 后重发`）；提示/错误/上游阻断/需图形验证四类提示条；
"登录"仅在手机号与验证码都合法且上游可用时使用主色实心，否则禁用；说明文案写明"首次登录即注册"、
"登录后社区同步自动进行"与"验证码只在本机内存、服务端不接收"。

### 扫一扫
**中段可滚动**（`weight(1f) + verticalScroll`，底部动作固定）：小屏或大字号下结果卡不会把按钮顶出屏幕。
暗场取景 + 四角框 + 往复光束（减少动效时静态）+ 手电 + 相册 + 引导文案；五态出口：
权限被拒（去授权/相册）、识别中、无结果、错误、识别成功（设备卡 + 去调用）。相机不可用时显示原因并降级到相册。

### 调用页
设备卡（类型图形 + 备注名 + 原名提示 + 状态徽标/剩余时间 + 进度）→ 未登录/上游未配置提示（"请先登录胖乖账号"）→
设备能力 → 项目与价格（价格缺省显示"上游未返回"）→ 可用动作（选中对勾 + 禁用原因）→
支付宝交接卡（待服务端确认 / 已确认 / 失败 / 未知 + 订单号 + 重试/刷新结果）→ 刷新。
右上角"添加"打开添加到首页弹窗。

## 7. 长按 = 编辑 / 拖动规格

- 手势由 `ui/components/DragGesture.kt#detectLongPressThenDrag` 实现：
  长按计时用系统 `longPressTimeoutMillis`；长按期间位移超过 `touchSlop` 视为滚动并放弃；
  `onLongPress` 返回 false（空白处）时不消费事件，列表滚动不受影响。
- 长按后位移 ≥ `DragReorderController.moveThresholdPx = 12px` 才升级为拖拽；否则松手=编辑。
- 网格容器统一持有手势（卡片不挂 `clickable`，只用语义动作暴露"打开/编辑"），避免拖拽后误触发点击。
- 拖拽时：被拖项从视觉列表中移除，目标插入位放**虚线占位**（主色 6% 底）；浮起卡片 1.04 倍 + 2.2° 倾斜 + 18dp 阴影；
  落在文件夹格子上时设备可归入（文件夹描边高亮）。
- 边缘自动滚动**已接线**：拖动期间 `LaunchedEffect(isDragging)` 每帧按
  `DragReorderController.autoScrollDelta(pointerY, viewportHeight, 72dp, 14dp)` 计算增量并 `LazyGridState.scrollBy()`，
  松手或取消时随 effect 取消。手势闭包统一经 `rememberUpdatedState` 读最新列表与回调，重组后不会用旧索引命中。
- 重复添加防线：`normalizeHomeCells()` 在渲染前按 id 去重并保证同一设备只出现一次；核心层幂等才是根本。
- 单层约束：文件夹拖到文件夹上只重排、不嵌套（`draggingIsDevice=false` 时 `Release.Drop.folderId == null`）。
- 落点语义：`moveHomeCell(cellId, toIndex)` 的 `toIndex` 是"移除被拖项后的插入位"，与 `DragReorderController.insertIndexFor` 一致。

## 8. 无障碍与对比度

- 触控：所有交互元素 ≥ 48dp（含通知条内联动作、分段控件、Popconfirm 按钮、动作选择、加载更多）；导航项由 Miuix 保证。
- 语义：设备卡读"洗烘 三楼靠窗，使用中，剩余 12 分"；状态徽标 `contentDescription` 含剩余时间；
  文件夹卡读"文件夹 三楼洗衣房，2 台设备"；网格卡额外暴露 `onClick("打开")` / `onLongClick("编辑")` 自定义动作。
- 颜色：状态色 + 文案双通道（不只靠颜色）；明暗两套色板独立核对；正文/背景对比度按 Miuix 主题位保证，
  次要文字用 `onBackgroundVariant`/`onSurfaceContainerVariant` 而非降低主文字透明度。
- 键盘/读屏：弹窗由 Miuix 处理焦点与返回；Popconfirm `focusable = true`，外部点击关闭。

## 9. 截图与预览

- 离线渲染（无需模拟器）：`design/screenshots/01…12`（2026-12-21 07:58 重渲染），由 `ImageComposeScene` 渲染真实 `PangGuaiApp`
  的两个稳定帧（第二帧让入场动画落位）。生成脚本在 `.work`（不进库），入口与夹具见 `ui/demo/DemoState.kt`。
- Android Studio Preview：`ui/demo/DemoPreviews.kt` 内含 21 个 `@Preview`（主页明暗/窄屏、文件夹、扫码两态、
  调用两态、历史、订单四态、我的、设置、登录、两个弹窗、订单状态色板）。
- 设备/模拟器：本机 SDK 未安装 emulator 与系统镜像、adb 无设备，故未做真机截图（见 SELF_CHECK 未验证项）。

## 10. 参考的交互范式（Lucian UX/UI 中文版素材库）

按技能命令检索并只取所需组件，**只借鉴交互与动效时序，不搬网页代码**，落到 Compose 时改用本项目令牌：

- #255 拖动换列的看板卡片：拿起倾斜 3°/放大 1.04、虚线落点、落位缓动 280ms
  → `DragGesture` + `DragPlaceholder` + `PangGuaiMotion`。https://uxui.skyagentai.xyz/#255
- #358 长按预览的消息：按住下陷 0.95、弹簧 cubic-bezier(.3,1.3,.5,1)、操作逐条错峰 40ms
  → 长按阈值与按下缩放、`listStaggerMs`。https://uxui.skyagentai.xyz/#358
- #076 滑行跟随的气泡提示：锚定气泡 + 边缘内收
  → 历史页 `TooltipBox/RichTooltip` Popconfirm。https://uxui.skyagentai.xyz/#076
- #083 从排队到进度的进度条：状态胶囊颜色与文字同步切换
  → 订单/支付状态徽标与进度条。https://uxui.skyagentai.xyz/#083

## 11. 已知限制与集成缺口

1. **相机取景**：`cameraPreview` 槽未接 CameraX，扫码页当前是原创取景视觉；权限/手电/相册全部走契约，
   真实预览由集成层注入。
2. **真实数据接线**：核心层需把 `PangGuaiUiState` 填起来并实现 `PangGuaiActions`；当前默认入口是演示 reducer。
3. **单元测试位置**：`design/tests/*.kt` 是可直接运行的 JUnit4 测试，但仓库的 `app/src/test` 属架构代理写域，
   需要把两个文件复制到 `app/src/test/kotlin/io/github/luotianhao21/pangguai/community/` 下（包名已对齐）。
4. **登录控件**：`TextField` 全部使用新版 state/字符串重载，已不再需要 `visualTransformation`（无密码框）；
   核心层实现 `PangGuaiActions` 时务必加 `override fun requestLoginCode()`，否则会与接口成员冲突。
5. **真机截图**：本机无模拟器/设备，截图来自 Skia 离屏渲染（同一份 Compose 代码，非 Android 运行时）。
6. **返回键**：`PangGuaiApp` 用 `androidx.activity.compose.BackHandler` 集中处理二级页返回（Android 编译已验证 API 可用）；
   `.work` 的桌面校验工程另放了一个同签名空实现桩，仅用于 JVM 类型检查，不进仓库。
7. **自动滚动/触屏手感**：参数与取消逻辑有单测，真机滑动手感与滚动速率仍需设备验证。
8. **登录流程的边界**：登录页在实际构建里由生产屏幕实现；本仓库只维护演示状态与文案回归。
   真实短信能否收到取决于上游网关与构建注入的密钥，演示环境不模拟短信。

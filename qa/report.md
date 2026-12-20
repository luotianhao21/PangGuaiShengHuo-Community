# 胖乖生活社区版 · 独立 QA 报告

- 日期：2026-12-20（GMT+8）
- 执行者：qa-engineer（独立 QA，只读产品源码，写域仅 `qa/**`、`.work/qa/**`）
- 被测仓库：`E:\ProjectData\Deepseek-Harness\PangGuai\PangGuaiShengHuo-Community`
- 结论一句话：**后端 157 passed/1 skipped + ruff 全绿、真实 HTTP 安全烟测通过；Android 首页空态与四 Tab 正常；但“扫一扫”在无相机设备上必崩（P0，已复现三次），另有同步状态语义错误等 P2。**

> 三档标注：**【观察】**= 本轮命令/截图/日志直接可见；**【推断】**= 由代码或日志推出的原因，附置信度；**【未知】**= 未取得证据，不下结论。

---

## 1. 被测对象（对象本体，非自述）

| 项 | 值 | 取证方式 |
|---|---|---|
| 驱动验收的 APK | `qa/evidence/apk/app-debug-fbb30046.apk` | 从 `app/build/outputs/apk/debug/app-debug.apk` 复制，**回读哈希与源件一致** |
| SHA256 | `fbb30046aa45b532b33e84208d8dce1320d57aa0c612d36525eff833daf9d390` | `Get-FileHash` ×2（源/副本） |
| 大小 | 23,667,536 B（mtime 2026-12-20T21:40:48+08:00） | 同上 |
| applicationId | `io.github.luotianhao21.pangguai.community.debug` | `aapt2 dump badging` |
| versionCode / versionName | 1 / `0.1.0-debug` | 同上 |
| launchable-activity | `io.github.luotianhao21.pangguai.community.MainActivity` | 同上（**注意 activity 类名不带 `.debug` 后缀**） |
| compileSdk / targetSdk | 37 / 37 | badging + merged manifest |
| minSdk | 26（源码 `app/build.gradle.kts`） | 源码 |
| 后端版本 | pangguai-server 1.0.0；Python 3.15.2；Flask 3.1.3；SQLAlchemy 2.0.45；pytest 8.4.2；ruff 0.14.6 | `server/.venv` 实查 |

设备/环境：AVD `pangguai-qa`，`emulator-5580`，Android **SDK 35**（`sdk_gphone64_x86_64`），WHPX 加速可用；`dumpsys media.camera` = **Number of camera devices: 0**（虽然 PackageManager 声明了 `android.hardware.camera.any`）。

---

## 2. 后端：独立复跑（不是转述）

### 2.1 单元/契约测试
命令（`server/` 下，`PYTHONDONTWRITEBYTECODE=1`，`-p no:cacheprovider`，basetemp 指向 `.work/qa/tmp`）：

```
.venv\Scripts\python.exe -m pytest -q -p no:cacheprovider --basetemp=...\.work\qa\tmp\pytest2
```

**【观察】** `157 passed, 1 skipped in 31.24s`，退出码 0（21:46:08→21:46:40）。
- 唯一 skip：`tests/test_apk.py:81`（`PANGGUAI_REAL_APK` 未设置）。
- 补跑关闭该盲点：设置 `PANGGUAI_REAL_APK` 指向归档 APK 后 `tests/test_apk.py` → **9 passed**（含真实 APK 解析），等价于 `158 passed`。
- 口径修正：作者早期自述 “149 passed” 与实测不符（当时实测 `148 passed, 1 skipped`，149 是 **collected** 数）；21:46 复跑与最新自述 `157 passed, 1 skipped` 一致。

### 2.2 静态检查
- `ruff check .` → **All checks passed!**（exit 0）。
- `ruff format --check .` → **32 files would be reformatted**（exit 1）。仓库 `pyproject.toml` 无 `[tool.ruff]` 段，等于**没有格式门禁**（记 P2，非阻断）。

### 2.3 真实本地 HTTP 烟测（非 mock、非 Flask test client）
方式：`python .work/qa/serve.py <port>`（werkzeug threaded，跑 `create_app()` 真 WSGI），**临时 data dir + 临时 releases dir + `UPSTREAM_MODE=disabled` + 无任何真实密钥**；8080 无 admin，8081 注入一次性随机 admin token（仅存其 sha256）。

| 探针 | 期望 | 实测 | 证据 |
|---|---|---|---|
| `GET /api/v1/healthz` | 200 | **200** `status=ok, database=ok, schema=ok, version=1.0.0` | backend-smoke-8080.json |
| `GET /healthz?verbose=1` | 只暴露非秘密 | 200，`adminConfigured=false`、`upstreamConfigured=false`，无密钥字段 | 同上 |
| `POST /auth/exchange`（上游未配置） | 503 | **503** `upstream_unconfigured` | 同上 |
| `POST /auth/exchange` 带 `password` | 400 | **400** `password_not_accepted`（`field=password`） | 同上 |
| `GET /app/update`（无 version_code） | 拒绝（无版本语义默认值） | **422** `validation_failed` `version_code is required` | 同上 |
| `GET /app/update?version_code=1` | 200 | **200** `updateAvailable=false, latest=null` | 同上 |
| `GET /app/update?version_code=abc` / `-5` | 422 | **422** `validation_failed` / `invalid_parameter` | 同上 |
| `GET /admin/releases`（未配置 admin） | 拒绝 | **503** `admin_not_configured` | 8080 |
| `GET /admin/releases`（配置 admin、无 token） | 401 | **401** `missing_token` | 8081 |
| `GET /admin/releases`（配置 admin、错 token） | 401 | **401** `invalid_admin_token` | 8081 |
| `GET /me`、`GET /sync/pull`、`POST /sync/push`（无 token） | 401 | **401** `missing_token` ×3 | 8080 |
| `GET /api/v1/does-not-exist` | 404 | **404** `not_found` | 8080 |
| `GET /auth/exchange`（方法错） | 405 | **405** `method_not_allowed` | 8080 |

公共响应头【观察】：`X-Content-Type-Options=nosniff`、`Cache-Control=no-store`、`X-Request-Id` 存在；所有错误体含 `requestId`。

### 2.4 后端测试盲点（只记录，不改源码）
1. 真实 APK 解析默认 skip（本轮已手动补跑，但 CI 默认不覆盖）。
2. `ruff format` 无门禁、无 `[tool.ruff]` 配置：lint 规则集是 ruff 默认值，未锁定。
3. 本地烟测未覆盖：PostgreSQL URL 分支、`TRUST_PROXY` 真代理、并发 refresh 轮换竞态（单测可能覆盖，但**未在真实 HTTP 下验证**）。
4. `/healthz` 的 `schema` 字段是运行期新增（源码在我取证期间被改过），报告以 21:39 之后的行为为准；**推断**其来源是 `migrate.current()` 读取 alembic 版本，未看实现细节。

---

## 3. Android 单元测试

**【观察】基线（另一代理 21:40:58 产出，非我触发）**：8 个类、合计 **85** 用例、`failures=0 errors=0 skipped=0`：

| 测试类 | 用例 | 耗时(s) |
|---|---|---|
| AlipayAndUpdateTest | 6 | 0.15 |
| CoreLogicTest | 12 | 0.034 |
| DomainRulesTest | 13 | 0.056 |
| feature.home.drag.DragReorderControllerTest | 10 | 0.007 |
| StatsAndOfficialTest | 7 | 0.03 |
| SyncEngineTest | 7 | 0.03 |
| ui.demo.PangGuaiDemoStateTest | 22 | 2.237 |
| ui.demo.UiAuditRound2Test | 8 | 0.749 |

覆盖“设计/同步/核心”成立：`design/sync` 目录下的拖拽与演示状态测试、`SyncEngineTest`、`CoreLogicTest`/`DomainRulesTest` 均在列，**无 skipped、无 failure**。

**【未知/阻塞】我的独立复跑未完成**：21:53 执行 `gradle --no-daemon :app:testDebugUnitTest :app:assembleDebug`，在 `:app:compileDebugKotlin` 失败：
- `SyncEngine.kt:219:29 Unresolved reference 'serverTimeMs'`；`:220:73 'maxFutureOffsetMs'`（receiver `AppError`）
- `AndroidHost.kt:81 Unresolved reference 'addFlags'`（receiver `Unit`）

**【推断】** 这是并行开发中的中间态（architect 正在改 P0/Keystore 相关代码），不是产品缺陷；但**在该状态解除前，“85 用例由我独立复跑”不成立**，报告不将其写成已验证。解除后需补跑并回读 XML mtime > 我的构建开始时间。

“优化是否生效”的口径：本轮能证的是**测试覆盖类目齐全且真执行**（85 用例有逐条 XML）；`UP-TO-DATE`/增量跳过的具体任务比例、R8/资源压缩对 debug 包的影响，**未在本包上单独验证**（debug `isMinifyEnabled=false`，release 才有 minify/shrink）。

---

## 4. 真模拟器实测矩阵（emulator-5580，装 fbb30046 归档件）

安装：`adb install -r -t` → `Success`；`am start -W` → `Status: ok, LaunchState: COLD, TotalTime 2514ms`；`topResumedActivity` = MainActivity；`logcat -b crash` 启动阶段为空。

| # | 步骤（真实操作） | 观察 | 证据 |
|---|---|---|---|
| M1 | 冷启动 → 首页 | 标题“胖乖生活 / 社区版 · 未绑定账号”；空态“**还没有设备**”+说明；`暂无在线设备`；无任何演示设备/文件夹 → **生产空态成立** | 01-home-empty.png / .xml |
| M2 | 点“历史” | 页面切换成功，Tab 选中态变化 | 02-tab-history.png/.xml |
| M3 | 点“订单” | 同上 | 03-tab-orders.png/.xml |
| M4 | 点“我的” | “未登录 / 未绑定胖乖账号”、`未配置上游访问密钥（appSecret），登录与设备操作不可用`、设置行（外观与动效/检查更新 0.1.0-debug/上游访问 未配置）、页脚“胖乖生活社区版 0.1.0-debug · 非官方客户端” | 04-tab-profile.png/.xml |
| M5 | 首页点“新建文件夹”FAB | 弹窗打开：标题“新建文件夹”、字段“文件夹名称”、6 个图形、取消/创建 | 05-folder-dialog.png/.xml |
| M6 | 输入 `QA Folder`（adb input text） | 文本进入 EditText（实际落成 `QA Folder.`） | 06-folder-typed.png/.xml |
| M7 | 点“创建”（未绑定账号） | **弹窗不关闭、首页无文件夹**；a11y 树里出现 snackbar“请先绑定胖乖账号”，但截图与未点击时**字节完全相同**（`eb670d54…`）→ 提示被弹窗遮挡，用户看不到反馈 | 08/09-folder-blocked.png（同哈希） |
| M8 | 点“取消”→ 首页点“扫一扫”FAB | 首次弹系统相机权限框（英文系统 UI） | 10-scan-permission-prompt.png/.xml |
| M9 | 点“Don't allow” | 界面已回桌面：**进程已死**（详见 P0） | 11-scan-permission-denied.png |
| M10 | 清 crash buffer → 冷启动 → 点“扫一扫” | 约 3–5s 内 `FATAL EXCEPTION: main`，`pidof` 消失 | 13-scan-crash-launcher.png + crash 日志 |
| M11 | `pm grant CAMERA` 后冷启动 → 点“扫一扫” | **仍然崩**，同栈同行 → 与权限无关 | 14-scan-granted-still-crashes.png + crash-scan-camera-granted.txt |
| M12 | 我的 → 点“绑定账号” | 进入 `绑定胖乖账号` 二级页：手机号/验证码输入、“未配置上游访问密钥，无法登录胖乖账号”、“上游未配置，暂不可登录” | 15-login-route.png/.xml |
| M13 | 按返回键 | 回到“我的”Tab（二级路由正确出栈） | 16-back-to-profile.png/.xml |
| M14 | 回主页 → 按返回键 | 应用退到后台，`topResumedActivity` = `NexusLauncherActivity` | dumpsys 输出（见日志） |
| M15 | 我的 → 点同步行（未绑定） | 无跳转、无请求、无 snackbar（行不可点） | 17-sync-row-blocked.png/.xml |

**未覆盖**：扫码成功、真实账号登录、真实设备状态/计费、支付宝扣款、文件夹详情页（无账号无法创建文件夹）、深色模式实机走查、横屏/大字体、release 包运行期。

---

## 5. 静态分析（APK + merged manifest）

- `aapt2 dump badging`：package/version 见 §1；`native-code: arm64-v8a, armeabi-v7a, x86, x86_64`（x86_64 可用，模拟器可跑）。
- 权限（merged，debug）：
  - 源码显式：`INTERNET`、`ACCESS_NETWORK_STATE`、`CAMERA`、`REQUEST_INSTALL_PACKAGES`（更新安装）
  - 依赖带入：`ACCESS_WIFI_STATE` ← `com.alipay.sdk:alipaysdk-android:15.8.43`（manifest merger report 明确 ADDED from 该 AAR）
  - AndroidX 自动：`<applicationId>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
- 组件（debug）：
  - `MainActivity` exported=true（launcher + `pangguai://pangguai.invalid` 深链）
  - `FileProvider` authorities=`…community.debug.fileprovider`，exported=false
  - `BackgroundSyncService` exported=false；`MetadataHolderService`/`RoomInvalidation` exported=false
  - **`androidx.compose.ui.tooling.PreviewActivity` exported=true**（仅 debug 变体，来自 `debugImplementation ui-tooling`）
  - Alipay SDK 的 `PayResultActivity`/`AlipayResultActivity` exported=true（SDK 回跳必需，权限由 SDK 自身约束）→ 记 P3 观察，非本轮安全审计结论
- `usesCleartextTraffic=true`（debug 占位符；release 为 false）+ `networkSecurityConfig`。

---

## 6. 缺陷分级

### P0-1 扫一扫在相机不可用环境直接崩溃（阻断主流程）
- **现象**：进入“扫一扫”即 `FATAL EXCEPTION: main`，进程死亡，无“相册降级”界面。
- **证据**：`qa/evidence/logs/crash-scan-camera-20261220T2150.txt`、`crash-scan-camera-repro2.txt`、`crash-scan-camera-granted.txt`；截图 11/13/14；设备 `dumpsys media.camera` 0 设备。
- **栈**：`java.util.concurrent.ExecutionException: CameraUnavailableException … Available cameras: 0` at `CameraScannerKt$ScannerCameraPreview$4$1.invokeSuspend(CameraScanner.kt:155)`。
- **根因（观察代码 fbb30046 快照）**：`LaunchedEffect(scan.torchOn)` 内 `ProcessCameraProvider.getInstance(context).get()` 无 try/catch；同文件 DisposableEffect 的同名 future 有 `runCatching{}.getOrNull()` 兜底，故降级路径被 torch 初始化抢先打断。**【推断，高置信】**。
- **复现率**：3/3（含授权后）。
- **影响面**：模拟器、相机被占用/禁用、无后摄设备等任何 CameraX 初始化失败场景。
- **状态（21:53 观察）**：源码已改为 `boundCamera.value ?: return@LaunchedEffect` + `runCatching`（修复中），**尚未出包验证**。

### P2-1 未绑定账号时同步状态显示“同步失败”
- **观察**：首页胶囊与“我的”同步行均显示“同步失败”，而同一屏副标题是“尚未同步过 / 尚未绑定胖乖账号”；源码注释明确要求“未绑定与过期都必须显式区分，避免把‘没登录’显示成‘同步失败’”（`StateModels.kt:158`），`HomeScreen.kt:323` 注释要求显示“未同步”。
- **根因（观察代码）**：`PangGuaiViewModel.init` 无条件 `syncQuietly()`；`SyncCoordinator` 对无账号返回 `Failure(Unauthorized("尚未绑定胖乖账号"))`；`syncQuietly` 把所有失败映射为 `SyncState.Error` → `syncLabel` 输出“同步失败”。
- **实际无副作用**：无账号时 `syncNow()` 在发请求前返回（未产生网络请求），同步行不可点。
- **等级判断**：用户可见的状态语义错误，非数据/崩溃 → P2。

### P2-2 弹窗内确认被阻断时提示不可见
- **观察**：未绑定账号时点“创建”，`requireAccount()` 触发 snackbar，但 snackbar 在主窗口 Scaffold 底部、被 Dialog 窗口遮挡；截图与未点击时 **SHA256 完全相同**（`eb670d54…`），弹窗不关闭也不报错。
- **建议**：把前置条件做成弹窗内 disabled/提示，或在 Dialog 内显示错误。
- **等级**：P2（功能性反馈缺失，不丢数据）。

### P2-3 后端格式门禁缺失
- `ruff format --check` 32 文件待格式化且无 `[tool.ruff]` 配置；`ruff check` 仅默认规则集。P2（工程门禁，非运行缺陷）。

### P3（观察，不计缺陷）
- `AppContainer.kt` 含双重编码乱码注释（如“绯荤粺鏄惁澶勪簬娣辫壊妯″紡”），不影响运行。
- debug 变体导出 `androidx.compose.ui.tooling.PreviewActivity`（仅 debug）。
- Alipay SDK 带入 `ACCESS_WIFI_STATE`（依赖行为）。
- 验证名 `QA Folder` 被输入法落成 `QA Folder.`（adb IME 行为，非产品缺陷）。

---

## 7. 环境限制与阻塞

1. **Windows 无 gunicorn**（pyproject 标记非 Windows），本地 HTTP 用 werkzeug threaded server；生产 gunicorn 配置未在 Windows 复跑。
2. **并行构建争用**：21:40 左右我第一次 `:app:testDebugUnitTest` 因他人并发构建报 `NoSuchFileException …built_in_kotlinc/debugUnitTest`（环境问题，非缺陷）；已改为串行/等待。
3. **工作树在 21:53 不可编译**（§3），我的独立单测复跑与仪器测试因此阻塞，等待修复后重跑。
4. AVD **声明 camera feature 但 HAL 0 设备**：这正是 P0 的触发环境，也是“相机降级”必须处理的分支。
5. 未登录/无上游密钥：登录、设备状态、订单、支付相关路径无法正向验证（项目本身要求真实账号与官方网关）。

## 8. 复现脚本（可照做一遍）

- 后端单测/静态：见 §2.1 / §2.2 命令。
- 后端 HTTP：`python .work/qa/backend_smoke.py --port 8080 [--admin] [--keep-running]`（自建临时 data dir，输出 `backend-smoke-8080.json`）。
- 模拟器：`qa/scripts/start-emulator.ps1`（headless 5580，WHPX auto）。
- 截图/层级取证：`qa/scripts/capture.ps1 -Name <标签>` → `qa/evidence/screens|dumps` + `captures.csv`（含尺寸与 SHA256）。
- 层级断言：`.work/qa/dump.py <dump.xml> [--find 文案] [--clickable]`。

## 9. 证据索引

见 `qa/evidence-index.md`（逐文件类型/大小/哈希/对应结论）。

# 胖乖生活社区版 · 独立 QA 报告（终版）

- 日期：2026-12-20（GMT+8）
- 执行者：qa-engineer（独立 QA；只读产品源码，写域 `qa/**`、`.work/qa/**`）
- 仓库：`E:\ProjectData\Deepseek-Harness\PangGuai\PangGuaiShengHuo-Community`
- **结论**：后端 157 passed/1 skipped（+真 APK 补跑 = 158）+ ruff 全绿 + 真 HTTP/发布链路实测通过；Android **0.1.1（versionCode 2）独立复跑 97 单测 0 失败**；**P0（扫一扫无相机崩溃）、P2（未绑定显示"同步失败"）、P1（文件夹卡片轻点无响应）均已修复并由我复验闭合**；Keystore 仪器测试在测试用例改为"解码后中间字节篡改 + 每例独立 alias + 前后清理"后，**连续 3 次整套均为 3/3 通过**（此前 1 次 1 失败已定性为末位 base64 篡改可能空转的夹具缺陷）。

> 标注：**【观察】**= 本轮命令/截图/日志直接可见；**【推断】**= 由代码或日志推断（给置信度）；**【未知】**= 无证据不下结论。

---

## 1. 被测对象（对象本体，非自述）

| 用途 | 文件 | 大小 | SHA256 | 备注 |
|---|---|---|---|---|
| **主验收（debug 0.1.1）** | `qa/evidence/apk/app-debug-440b7fc5.apk` | 23,684,911 B | `440b7fc5658e25ef23b7d65c77a2ffef80b9b68c202872e02165aeab6fe59727` | versionCode **2** / 0.1.1-debug，mtime 22:11:17；哈希由我独立复算，与 lead/architect 一致 |
| 上一版（debug 0.1.0，P1 前） | `qa/evidence/apk/app-debug-7cc52f89.apk` | 23,875,436 B | `7cc52f89fbb121f44301886141d05d759fe9a2dd160a61f1246c94ff2610e233` | mtime 21:58:06；P0/P2 修复复验用 |
| 首轮缺陷证据件（debug，已修） | `qa/evidence/apk/app-debug-fbb30046.apk` | 23,667,536 B | `fbb30046aa45b532b33e84208d8dce1320d57aa0c612d36525eff833daf9d390` | P0/P2 初测包，保留以便追证 |
| 中间件（debug，已废弃） | 未保留文件（仅记录元数据） | 23,875,463 B | `5f65325aa9afd7e59c7f5071a73798b11c1cd67dff2a7b2302f23af14356b852` | architect 首次自述值，后被其本人更正 |
| **signed release（冷启动烟测）** | `qa/evidence/apk/app-release-e53cd024.apk` | 3,255,081 B | `e53cd024b5b7e19d41b1dd48cf7e8b601cf04301b3b302632b7bd86d51eb60bf` | package `…community`，versionName 0.1.0 |

- applicationId：debug = `io.github.luotianhao21.pangguai.community.debug`（versionCode **2** / versionName `0.1.1-debug`，aapt2 实读）；release = `io.github.luotianhao21.pangguai.community`（versionCode 1 / 0.1.0）
- launchable-activity：`io.github.luotianhao21.pangguai.community.MainActivity`（debug 包 activity 类名**不带** `.debug`）
- compileSdk/targetSdk 37，minSdk 26；native-code 含 x86_64
- 后端：pangguai-server 1.0.0 / Python 3.15.2 / Flask 3.1.3 / SQLAlchemy 2.0.45 / pytest 8.4.2 / ruff 0.14.6
- 设备：`emulator-5580`（AVD `pangguai-qa`，Android SDK 35，WHPX 可用，`dumpsys media.camera` = **0 台相机**）

---

## 2. 后端：独立复跑

### 2.1 测试
```
server> .venv\Scripts\python.exe -m pytest -q -p no:cacheprovider --basetemp=...\.work\qa\tmp\pytest2
```
**【观察】** `157 passed, 1 skipped in 31.24s`（退出码 0，21:46:08→21:46:40）。
- 唯一 skip 为 `tests/test_apk.py:81`（需 `PANGGUAI_REAL_APK`）；我用归档 APK 设置该变量补跑 → **9 passed**，等价 **158 passed**，关闭该盲点。
- 口径修正：作者早期自述"149 passed"与实测不符（当时实测 `148 passed, 1 skipped`；149 是 **collected** 数）。最新自述 `157 passed, 1 skipped` 与我复跑一致。

### 2.2 静态检查
- `ruff check .` → **All checks passed!**（exit 0）
- `ruff format --check .` → **32 files would be reformatted**（exit 1）。`pyproject.toml` 无 `[tool.ruff]`，等于无格式门禁 → P2（工程门禁，非运行缺陷）。

### 2.3 真实本地 HTTP 烟测（临时 data dir、无真实密钥、非 mock）
`python .work/qa/serve.py <port>` 起真 WSGI；8080 无 admin，8081 注入一次性随机 admin token（仅存 sha256）。

| 探针 | 实测 | 证据 |
|---|---|---|
| `GET /api/v1/healthz` | **200** `status=ok, database=ok, schema=ok, version=1.0.0` | backend-smoke-8080.json |
| `/healthz?verbose=1` | 200；`adminConfigured=false`、`upstreamConfigured=false`，无密钥字段 | 同上 |
| `POST /auth/exchange`（上游未配置） | **503** `upstream_unconfigured` | 同上 |
| exchange 带 `password` | **400** `password_not_accepted` | 同上 |
| `GET /app/update`（无 version_code） | **422** `validation_failed`（无版本语义默认） | 同上 |
| `?version_code=1` | **200** `updateAvailable=false, latest=null` | 同上 |
| `?version_code=abc` / `-5` | **422** `validation_failed` / `invalid_parameter` | 同上 |
| admin 未配置 | **503** `admin_not_configured` | 8080 |
| admin 已配置、无 token / 错 token | **401** `missing_token` / **401** `invalid_admin_token` | 8081 |
| `/me`、`/sync/pull`、`/sync/push` 无 token | **401** `missing_token` ×3 | 8080 |
| 未知路径 / 错误方法 | **404** `not_found` / **405** `method_not_allowed` | 8080 |

响应头【观察】：`X-Content-Type-Options=nosniff`、`Cache-Control=no-store`、`X-Request-Id`；所有错误体含 `requestId`。

### 2.4 发布链路往返（真实 multipart + 真实 APK）
`python .work/qa/release_roundtrip.py <apk>`（临时 data dir，admin token 为一次性夹具）：

| 步骤 | 结果 |
|---|---|
| 发布 **debug** APK | **422** `invalid_package`，`allowed=[io.github.luotianhao21.pangguai.community]`（debug 后缀被正确拒绝）|
| 发布 **release** APK（versionCode 1）| **201**，fileName `android-stable-1-0.1.0-e53cd024.apk` |
| `update?version_code=0` | 200，`updateAvailable=true`，返回 latest |
| `update?version_code=1` / `=2` | 200，`updateAvailable=false`（只提供更新版本）|
| `GET /releases/1/download` | **200**，3,255,081 B，下载 SHA256 `e53cd024…` **与上传一致** |

### 2.5 后端盲点（只记录，不改源码）
1. 真实 APK 解析默认 skip（本轮已补跑，CI 默认不覆盖）。
2. 无 ruff 配置/格式门禁。
3. 未在真实 HTTP 下验证：PostgreSQL 分支、`TRUST_PROXY` 真代理、并发 refresh 轮换竞态。
4. `/healthz` 新增 `schema` 字段是我取证期间源码变动带来的行为，本轮以 21:39 之后为准。

---

## 3. Android 单元测试（我自己跑出来的）

命令：`gradle --no-daemon --console=plain :app:testDebugUnitTest`（21:58 收尾，`BUILD SUCCESSFUL in 12s`，退出码 0）。

**【观察】** XML 全部重写于 **21:58:22**（晚于本次构建起点），10 个类、**91 用例、0 failure、0 error、0 skipped**：

| 类 | 用例 | 类 | 用例 |
|---|---:|---|---:|
| AlipayAndUpdateTest | 6 | ClockSkewTest（新增） | 3 |
| CoreLogicTest | 12 | SafetyRegressionTest（新增） | 3 |
| DomainRulesTest | 13 | StatsAndOfficialTest | 7 |
| DragReorderControllerTest | 10 | SyncEngineTest | 7 |
| PangGuaiDemoStateTest | 22 | UiAuditRound2Test | 8 |

- 覆盖"设计/同步/核心"成立：`design/sync` 的拖拽与演示状态、`SyncEngineTest`、`CoreLogicTest`/`DomainRulesTest` 全在列，无 skipped/failure。
- 基线对比：首轮（fbb30046，21:40:58）为 85 用例；本轮 91 = 85 + ClockSkew 3 + SafetyRegression 3，与 architect 自述一致且由我独立复跑。
- 环境争用记录（非缺陷）：21:40 与 21:53 两次我的构建分别被他人的并发 Gradle 构建打断（`NoSuchFileException …built_in_kotlinc/debugUnitTest`、`in-progress-results-generic.bin`），改为串行后成功。

### 3.1 终版 0.1.1（versionCode 2，440b7fc5）复跑
命令同上（`--no-daemon`，22:11 收尾，`BUILD SUCCESSFUL in 9s`，退出码 0）。**【观察】** XML 全部重写于 **22:11:22**：11 个类、**97 用例、0 failure、0 error、0 skipped**；新增 `FolderNavigationTest` **6 条**（含 route/openFolderId 一致性遍历断言）。逐类：AlipayAndUpdate 6、ClockSkew 3、CoreLogic 12、DomainRules 13、DragReorder 10、**FolderNavigation 6**、SafetyRegression 3、StatsAndOfficial 7、SyncEngine 7、PangGuaiDemoState 22、UiAuditRound2 8 = **97**。

## 4. Android 仪器测试（真 Keystore，我自己跑）

命令：`gradle --no-daemon :app:connectedDebugAndroidTest`（`ANDROID_SERIAL=emulator-5580`）→ **BUILD SUCCESSFUL in 21s**。
结果文件：`app/build/outputs/androidTest-results/connected/debug/TEST-pangguai-qa(AVD) - 15.xml`

**【观察】**
```
testsuite KeystoreSecretBoxTest: tests=3 failures=0 errors=0 skipped=0 (time 0.090)
 - sessionSurvivesVaultRecreation   0.043s   # 写→重建 vault→仍可解密
 - clearRemovesTheSealedSession     0.019s   # clear 后密文不可用
 - tamperedCiphertextIsRejected     0.028s   # 篡改被拒
device=emulator-5580
```
这条直接反证了 code-auditor 的 static P0（`SecretKey.getEncoded()` 为 null 导致持久化空 key）：设备上真实 Keystore 写→重建→解密链路通过。

### 4.1 终版 0.1.1（440b7fc5）+ 新 androidTest：连续 3 次整套 3/3

**最终状态【观察】**：测试 APK `app-debug-androidTest.apk` = **1,115,526 B / `68670f77806e31118e7f7268ff998673d426a2ea1bf6dafb9a6bcb85166701b6`**（mtime 22:16:06；测试源 mtime 22:15:59），`emulator-5580` 上**连续三次**整套 `:app:connectedDebugAndroidTest`：

| 轮次 | 退出码 | 用例 | failures | errors | skipped | 时间戳(UTC) | XML |
|---|---|---|---:|---:|---:|---|---|
| 1 | 0 | 3 | 0 | 0 | 0 | 2026-12-20T14:21:33 | `instrumented-440-final-run1.xml` |
| 2 | 0 | 3 | 0 | 0 | 0 | 2026-12-20T14:21:52 | `instrumented-440-final-run2.xml` |
| 3 | 0 | 3 | 0 | 0 | 0 | 2026-12-20T14:22:10 | `instrumented-440-final-run3.xml` |

测试内容（读源确认）：篡改点改为**解码后密文中间字节**（`bytes[size/2] ^= 0x01`）并 `assertFalse` 断言确实改变、`assertNotEquals` 断言 base64 变化；每个用例独立 key alias（recreate/clear/tamper），`@Before/@After` 删除三个 alias 并清 `pangguai_session` prefs。

### 4.2 历史：修复前的 flaky 证据（保留追证）
`gradle --no-daemon :app:connectedDebugAndroidTest`（22:13）→ **BUILD FAILED**：

```
KeystoreSecretBoxTest  tests=3 failures=1 errors=0 skipped=0
 - sessionSurvivesVaultRecreation  0.030s  PASS
 - clearRemovesTheSealedSession    0.014s  PASS
 - tamperedCiphertextIsRejected    0.026s  FAIL  (KeystoreSecretBoxTest.kt:94, assertNull)
```

随后我用 `adb shell am instrument -w -e class …KeystoreSecretBoxTest#tamperedCiphertextIsRejected …` **单独复跑 → `OK (1 test)` 通过**；再跑一次整套（22:15:11）→ **3/3 PASS**。
证据：`qa/evidence/logs/instrumented-keystore-440.xml`（失败那次）、`instrumented-keystore-440-run2.xml`（通过那次）、`app/build/outputs/androidTest-results/connected/debug/pangguai-qa(AVD) - 15/logcat-…-tamperedCiphertextIsRejected.txt`。

**【推断，中置信】** 该用例把 **最后一个 base64 字符**改一位（`sealed.dropLast(1) + if (last=='A') 'B' else 'A'`）。测试会话载荷长度 = 12(IV)+28(明文)+16(tag) = **56 字节**，`56 % 3 = 2` → 末组仅 2 字节，最后一个 base64 字符只有高 4 位有效，`'A'→'B'` 只改低位 **解码结果可能完全相同**，等于没篡改；`SecretBox.open()` 因此正常解密，`assertNull` 失败。整套与单跑、两次整套之间的差异说明它是**与顺序/时序相关的夹具不稳定**，而非确定性加密漏洞；`open()` 走 `runCatching`，真实篡改会 GCM tag 失败。
**【已闭环】** architect 按此推断改为“解码后中间字节 XOR + 断言字节确实改变”，我连续 3 次整套复跑均 3/3（§4.1），即“真实篡改必被拒”已在设备上得到验证。

---

## 5. 真模拟器实测（主验收包 7cc52f89，除注明外）

| # | 操作 | 观察 | 证据 |
|---|---|---|---|
| N1 | 冷启动（`am start -W`）| `Status: ok, COLD, TotalTime 2507ms`；crash buffer 空 | 19-home-sync-idle.png |
| N2 | 首页 | 生产空态"还没有设备"，无演示数据；同步胶囊 = **"未同步"**（desc "未绑定胖乖账号，无法同步"，不可点） | 19 / dump |
| N3 | 点"扫一扫"（未授权）| 系统权限框出现，**进程存活** | 20-scan-fallback.png |
| N4 | 点"Don't allow" | 停留扫码页：`相机不可用，可从相册选择二维码图片` / `相机初始化失败` / `需要相机权限` / 按钮 `从相册选择`·`去授权`；**无崩溃**（pid 不变，crash 空） | 21-scan-denied-fallback.png/.xml |
| N5 | `pm grant CAMERA` 后重进 | 仍**不崩**，显示同一降级与相册入口（这正是旧包崩溃的路径） | 22-scan-granted-fallback.png/.xml |
| N6 | 首页 → 新建文件夹 → 输入 `QA Guest` → 创建（**未绑定账号**）| **创建成功**：弹窗关闭，首页出现"QA Guest · 0 台设备" | 23-folder-created-guest.png/.xml |
| N7 | 长按文件夹 | 打开"编辑文件夹"弹窗（可改名/换图形/保存） | `.work/qa/tmp/e.xml`（见 §6 P1 候选） |
| N8 | **轻点文件夹卡片** | **无反应**，不进入文件夹详情（多次、含 120/300ms 按压） | 24-folder-detail.png（仍为首页） |
| N9 | 根视图按返回 | 退到桌面，`topResumedActivity` = `NexusLauncherActivity`（平台默认，正确） | dumpsys 输出 |
| N10 | 我的 → 绑定账号 → 返回 | 二级页正常，返回键回"我的" | 15/16（旧包）与本次一致 |
| N11 | 深色模式冷启动 | 深色主题正确（深底、薄荷强调色、文字可读） | 18-home-dark.png（旧包同版式） |
| N12 | **signed release** 冷启动 | `Status: ok, 918ms`，首页同版式、**无崩溃**，同步显示"未同步" | 26-release-cold-start.png/.xml |

### 5.1 终版 0.1.1（440b7fc5）：文件夹导航闭环复验

| # | 操作 | 观察 | 证据 |
|---|---|---|---|
| F1 | 覆盖安装 0.1.1 → 冷启动 | `Status: ok, COLD, 1726ms`；首页空态；上一次运行创建的文件夹在数据刷新后**仍在**（跨升级未丢） | 27-v011-home.png/.xml |
| F2 | 未绑定账号 → 新建文件夹 `QA Nav` | 创建成功，首页出现两张文件夹卡（QA Guest、QA Nav） | 28-v011-folder-created.png/.xml |
| F3 | **轻点 QA Guest 卡片** | **进入 FolderScreen**：左上"返回"、标题 `QA Guest`、副标题"0 台设备 · 长按设备改名 · 拖动排序"、右上"编辑文件夹/删除文件夹"、空态"**文件夹是空的**"+"回到主页长按拖动设备，就能把它放进这个文件夹。"+"返回主页" | 29-v011-folder-detail.png/.xml |
| F4 | 系统返回键 | **回到首页根视图**（两张文件夹卡都在，`topResumedActivity` 仍是 MainActivity，未退出 App、未空白） | 30-v011-back-home-root.png/.xml |
| F5 | 轻点第二张卡 QA Nav | 进入对应 FolderScreen（标题 `QA Nav`），说明路由按 folderId 正确分流 | 31-v011-folder-nav-detail.png/.xml |
| F6 | 长按文件夹 | 仍弹出"编辑文件夹"弹窗（改名/换图形/保存） | `.work/qa/tmp/i.xml`（find 编辑文件夹 = FOUND） |

**P0 复验结论**：旧包（fbb30046）在 N3/N4 路径 3/3 崩溃（`CameraScanner.kt:155` `CameraProvider.get()` 未捕获 `ExecutionException … Available cameras: 0`）；新包（7cc52f89）在授权/拒绝两种路径下均**不崩且给出相册降级**，与 architect 的修复说明一致。

**未覆盖**：扫码成功、真实账号登录、真实设备调用/计费、支付宝扣款、文件夹详情页内容（见 P1 候选）、绑定后本地数据迁移到账号的 push（需真实上游账号）、横屏/大字体。

---

## 6. 缺陷

### P0-1 扫一扫在相机不可用环境崩溃 —— 已修复并复验
- **首轮证据**：`qa/evidence/logs/crash-scan-camera-*.txt`（3 份全栈）、截图 11/13/14、`dumpsys media.camera` 0 设备。
- **栈**：`ExecutionException: CameraUnavailableException … Available cameras: 0` at `CameraScannerKt$ScannerCameraPreview$4$1.invokeSuspend(CameraScanner.kt:155)`。
- **根因【推断，高置信】**：旧包 `LaunchedEffect(scan.torchOn)` 内 `ProcessCameraProvider.getInstance(context).get()` 无 try/catch；同文件 DisposableEffect 的同 future 有 `runCatching` 兜底，故降级路径被 torch 初始化抢先打断。
- **修复复验**：7cc52f89 上 N4/N5 两条路径均不崩、有相册降级；`crash buffer` 全程为空。

### P1-1 主页文件夹卡片轻点无响应 —— 已修复并复验
- **首轮【观察】**（0.1.0，7cc52f89）：未绑定创建的空文件夹，轻点卡片不进入详情（`adb input tap`、120/300ms 按压均无效），长按编辑正常，Tab/FAB 轻点正常。
- **代码事实【观察】**：旧版 `openFolder` 只改 `home.openFolderId`，`route` 仍是 `Root`；`PangGuaiApp` 的 `ScreenContent` 按 `route` 分派，于是永远渲染 HomeScreen——与截图一致（**推断，高置信**）。
- **修复复验【观察】**（0.1.1，440b7fc5）：轻点两张不同文件夹卡分别进入对应 FolderScreen（F3/F5），标题/空态/操作按钮齐全；系统返回键回首页根视图（F4）；长按仍可编辑（F6）。
- **回归覆盖**：新增 `FolderNavigationTest` 6 条（含 route 与 openFolderId 一致性遍历），我独立复跑 97 用例全绿。

### P2-4 Keystore 篡改用例整套偶发失败 —— 已修复并复验
- **首轮【观察】**：0.1.1 早期测试 APK 整套跑时 `tamperedCiphertextIsRejected` 失败（assertNull 不成立），另 2 条通过；单跑通过；再跑整套 3/3 → 不稳定。
- **推断【中置信】**：用例只改末位 base64 字符，56 字节载荷下末组 2 字节、末字符高 4 位有效，`'A'→'B'` 可能解码为同一字节（未真正篡改）；因此是**测试夹具/顺序相关缺陷**，不构成"加密可被篡改"的结论。
- **未知**：未在设备侧证明"改中间字节必被拒"（androidTest 属他人写域，我未改）。
- **修复与复验【观察】**：architect 采纳建议改为"解码后中间字节 XOR + 断言字节确实改变 + 每例独立 alias + 前后清理"；我在 emulator-5580 连续三次整套复跑，**3/3、3/3、3/3，退出码全 0**（XML 见 §4.1）。该缺陷闭环。
- **影响（修复前）**：不阻塞功能；但安全回归门禁会随机报红，若被当作"通过"则丧失对篡改检测的覆盖。

### P2-1 未绑定账号显示"同步失败" —— 已修复并复验
- **首轮【观察】**：首页胶囊与"我的"同步行显示"同步失败"，同屏副标题却是"尚未同步过/尚未绑定胖乖账号"，且与 `StateModels.kt:158`、`HomeScreen.kt:323` 注释冲突；根因是 `init` 无条件 `syncQuietly()`，`Unauthorized` 被映射为 `SyncState.Error`。
- **复验【观察】**：7cc52f89 首页显示 **"未同步"**（N2），release 包同（N12）。

### P2-2 未绑定账号无法建文件夹 —— 已修复并复验
- **首轮【观察】**：点"创建"弹窗不关、首页无文件夹；snackbar 被弹窗遮挡，截图与未点击时**字节完全相同**（`eb670d54…`）。
- **复验【观察】**：7cc52f89 未绑定账号**成功创建**"QA Guest"（N6）。

### P2-3 后端格式门禁缺失
`ruff format --check` 32 文件待格式化、无 `[tool.ruff]`。非阻断。

### P3（观察，不计缺陷）
- `AppContainer.kt`、`PangGuaiApp.kt` 存在双重编码乱码注释（如"鏂囦欢澶瑰凡琚垹闄?…"），不影响运行；建议统一 UTF-8 修复，避免后续维护误读。
- debug 变体导出 `androidx.compose.ui.tooling.PreviewActivity`（仅 debug，来自 `debugImplementation ui-tooling`）。
- Alipay SDK 15.8.43 带入 `ACCESS_WIFI_STATE` 权限（merger report 明确来源）。
- `adb input text` 会把 `QA Folder` 落成 `QA Folder.`（输入法行为，非产品缺陷）。

---

## 7. 环境限制与阻塞

1. Windows 无 gunicorn（`pyproject` 仅非 Windows 安装），本地 HTTP 用 werkzeug threaded；生产 gunicorn 配置未在 Windows 复跑。
2. 并行 Gradle 构建争用两次打断我的任务（已记录为环境问题）；最终串行后全部通过。
3. AVD 声明 camera feature 但 HAL 0 台：既是 P0 的触发条件，也是"相机降级"分支的验证环境。
4. 无真实账号/上游密钥：登录、设备状态、订单、支付正向路径未覆盖；绑定后"本地数据迁移并 push"需真实上游，未验证。
5. 仪器测试早期偶发失败已定位为末位 base64 篡改空转（56 B 载荷下约 6.25% 概率"没改到"），修复后连续 3 次整套 3/3；不再作为风险项。
6. 未覆盖"绑定后本地数据迁移并 push 到服务端"：需真实上游账号与可用服务端，本轮只有只读本地实例。

## 8. 复现脚本

- 后端单测/静态：§2.1 / §2.2 命令。
- 后端 HTTP：`python .work/qa/backend_smoke.py --port 8080 [--admin] [--keep-running]`。
- 发布链路：`python .work/qa/release_roundtrip.py <apk>`。
- 模拟器：`qa/scripts/start-emulator.ps1`（headless 5580，WHPX auto）。
- 截图/层级：`qa/scripts/capture.ps1 -Name <tag>` → `qa/evidence/screens|dumps` + `captures.csv`。
- 层级断言：`.work/qa/dump.py <dump.xml> [--find 文案] [--clickable]`。

## 9. 证据索引
见 `qa/evidence-index.md`（逐文件类型/字节/尺寸/SHA256/对应结论）。

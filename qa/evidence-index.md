# 证据索引（qa/evidence）

本目录全部为本轮实测产物；SHA256 为全值，可用 `Get-FileHash` / `sha256sum` 复核。
截图统一 1080x2400（AVD 原生分辨率），均通过 `qa/scripts/capture.ps1` 从设备 `screencap -p` 拉取。

| 文件 | 字节 | 尺寸 | SHA256 | 对应结论 |
|---|---:|---|---|---|
| `apk/app-debug-fbb30046.apk` | 23667536 | - | `fbb30046aa45b532b33e84208d8dce1320d57aa0c612d36525eff833daf9d390` | 被测 APK（口径冻结件，与源件同哈希） |
| `captures.csv` | 3102 | - | `101b565af5722e848f0435c273968531688aaa216a1a4f536d4e517037eea1fe` | 截图清单（时间/尺寸/哈希） |
| `dumps/01-home-empty.xml` | 15904 | - | `c903fed7e7a427f43977df11b4a6bd37bf363cecd4a87aa66433199337d3279c` | M1 层级（含 还没有设备） |
| `dumps/02-tab-history.xml` | 12243 | - | `f09d3266bb769a3fa0c4c9edc20bf7843dd1c00448efb7e4100217e4b576b898` | M2 层级 |
| `dumps/03-tab-orders.xml` | 16886 | - | `dcf122c4470073ff6460530e97c72a8a5c3692cdfc0bcdbfc9388cc7b40f52b8` | M3 层级 |
| `dumps/04-tab-profile.xml` | 25950 | - | `a00a15c6336384e696999d81e18138f84555722b6760d8546a01d19c3239ea91` | M4 层级（同步失败/需绑定） |
| `dumps/05-folder-dialog.xml` | 9755 | - | `f31f034f7d961944bf086866f0a9c5f7a08eba0fb328b1f358b587a8fa19ff7a` | M5 层级（创建/取消） |
| `dumps/06-folder-typed.xml` | 17882 | - | `be5bd2691a9144abcd7fd60ab6633c3d5e02ce12ee5de496854a7c9204d9fefe` | M6 层级（EditText 文本） |
| `dumps/07-home-with-folder.xml` | 17883 | - | `d60277c780d253ae6eef5bb25531b85c50ef4d4969235f26ca229b0903a9f440` | M7 层级 |
| `dumps/08-home-folder-created.xml` | 17883 | - | `d60277c780d253ae6eef5bb25531b85c50ef4d4969235f26ca229b0903a9f440` | M7 二次点击层级 |
| `dumps/09-folder-blocked.xml` | 19314 | - | `6aad8fa354652b3b9f7ccfe324c710ade0024ef0cfe2830d231e3c7661746947` | P2-2 层级（snackbar 在树内、画面不可见） |
| `dumps/10-scan-permission-prompt.xml` | 5571 | - | `31eb2416f4c36f3a672b845218be813de26eb17d52b72b761ff2d2604d0d8585` | M8 权限框按钮 |
| `dumps/11-scan-permission-denied.xml` | 12307 | - | `07a7e33c2611ffc4cb391b4ab71577187481a7efcb6a7600e2f1ae3efbc85da7` | P0 崩后为 Launcher 层级 |
| `dumps/12-home-relaunch.xml` | 15904 | - | `c903fed7e7a427f43977df11b4a6bd37bf363cecd4a87aa66433199337d3279c` | P0 复现前首页层级 |
| `dumps/13-scan-crash-launcher.xml` | 4163 | - | `d3ed3d6aad10d1313dcc44924d49863ead75c960770ac64237c793e8f2a489a1` | P0 复现后 Launcher 层级 |
| `dumps/14-scan-granted-still-crashes.xml` | 9 | - | `d8f92b886ab2efd3f87c0f5575d3ee581932875a0e1a2b8df92d930376a46246` | P0 授权后（进程已死，dump 为空占位） |
| `dumps/15-login-route.xml` | 11510 | - | `3b73a039224631380f1658198279058483a19802012bad085edcaa488289a8c4` | M12 登录页文案 |
| `dumps/16-back-to-profile.xml` | 25950 | - | `a00a15c6336384e696999d81e18138f84555722b6760d8546a01d19c3239ea91` | M13 返回后层级 |
| `dumps/17-sync-row-blocked.xml` | 25950 | - | `a00a15c6336384e696999d81e18138f84555722b6760d8546a01d19c3239ea91` | M15 同步行层级 |
| `logs/crash-scan-camera-20261220T2150.txt` | 6014 | - | `72e55a68411dd8964acbb7e91e313a0ba1abddf3f906f76614622ef2c2a2056f` | P0 全栈（首次） |
| `logs/crash-scan-camera-granted.txt` | 6014 | - | `fe014dcc2a952b15d09cf79b921e7765e64482c95a0f52997fcfb312b8303378` | P0 全栈（已授权） |
| `logs/crash-scan-camera-repro2.txt` | 6013 | - | `2b926a13be20f15dbe6dc3c5d560df6bbb27ea609c8ed8042ee82e78627f9188` | P0 全栈（复现） |
| `logs/media-camera-0devices.txt` | 334 | - | `27726b2678d30308c6d6f461213fb0bb483b3e4559da3cfcc4927cf0589a3821` | AVD 相机设备数为 0 |
| `logs/merged-manifest-debug.xml` | 10111 | - | `96d93799d4786c4f1eff751f9d9017e80059110135f3b732751ad26931ca3d7a` | merged manifest（权限/组件/exported） |
| `screens/01-home-empty.png` | 143061 | 1080x2400 | `59c7d7ac1657c2dc94df2d3f9c9e5e4c5382c5158775251b8e5a4c6f225c9502` | M1 首页生产空态 |
| `screens/02-tab-history.png` | 92003 | 1080x2400 | `bc81262f5bb7f0bb67090b83aa4f39a613d422b0ad96230b663bb5fbc1bd63a5` | M2 历史 Tab |
| `screens/03-tab-orders.png` | 113797 | 1080x2400 | `866d94a0ef3e1154be03c8bfabe27f40de6856e7ea73cd21b0516a020932db0a` | M3 订单 Tab |
| `screens/04-tab-profile.png` | 248001 | 1080x2400 | `02e37668d0bd477b236a95bc6a66cc9b8ed6dd2a7ee13732b2a1a9a4722e45e2` | M4 我的 Tab（未登录/未配置上游/同步失败） |
| `screens/05-folder-dialog.png` | 153778 | 1080x2400 | `3da987f89c87c856e8e1cf5d7295aeed300901501c02ca26c2c71533f960aeb8` | M5 新建文件夹弹窗 |
| `screens/06-folder-typed.png` | 180923 | 1080x2400 | `28082be31ac4b21f00da680b578025d9e3f68319ac2aafba28ad267a1766b424` | M6 名称输入后 |
| `screens/07-home-with-folder.png` | 180458 | 1080x2400 | `e0cbc64dca42eca66dea9a4e0694c9dee87c6019b2872ed3026f09a5552612bc` | M7 点创建后弹窗仍在 |
| `screens/08-home-folder-created.png` | 180433 | 1080x2400 | `eb670d5457f39b21d8fe61309c37ae5794b99787f90e3368ba72c70b83d0de1b` | M7 二次点创建（无变化） |
| `screens/09-folder-blocked.png` | 180433 | 1080x2400 | `eb670d5457f39b21d8fe61309c37ae5794b99787f90e3368ba72c70b83d0de1b` | P2-2 提示不可见（与 08 同哈希） |
| `screens/10-scan-permission-prompt.png` | 110557 | 1080x2400 | `7cda4da74697e35115e843d2638fb15a8d2e2fbf8759d39a5916c590f2343857` | M8 相机权限弹窗 |
| `screens/11-scan-permission-denied.png` | 1378528 | 1080x2400 | `e0f4a63331fd91375a75a447378319538d16f0ab22851f03163e3109c22eb878` | P0 崩后回桌面（点拒绝时进程已死） |
| `screens/12-home-relaunch.png` | 143114 | 1080x2400 | `9be2dd922225ea2fcac0a334c6db6d4ba72f5e6500b518ab7bef4f10db060981` | P0 复现前冷启动首页 |
| `screens/13-scan-crash-launcher.png` | 111464 | 1080x2400 | `6b8059c7b34d6597c1372e530c8be117db12e8286e682add400467bdbfe02549` | P0 复现后桌面 |
| `screens/14-scan-granted-still-crashes.png` | 114690 | 1080x2400 | `1b2ed6821ca6af5a5a54bbe9900469b3e2fb76568eb5a99f75f21bf720a8532a` | P0 授权 CAMERA 后仍崩 |
| `screens/15-login-route.png` | 169993 | 1080x2400 | `61e0ed120b6f59a92c0231b6fc1a158d44b6ff5225c6791b476a92925e50506e` | M12 登录二级页（上游未配置） |
| `screens/16-back-to-profile.png` | 247613 | 1080x2400 | `433cee6c6b3d2581db108172b225dc482435d76a0d3db54257ed2ba57efd5cec` | M13 返回键回到我的 |
| `screens/17-sync-row-blocked.png` | 248015 | 1080x2400 | `41f97f9284268d84ac79462c99351040760391cc6959f4d3f399a5cf2a92cf59` | M15 未绑定点同步行无反应 |

## 中间产物（.work/qa，非交付证据）

| 文件 | 说明 |
|---|---|
| `.work/qa/logs/pytest.log` | 后端全量测试（修复前）148 passed, 1 skipped |
| `.work/qa/logs/pytest-r2.log` | 后端全量测试（最新源码）157 passed, 1 skipped |
| `.work/qa/logs/pytest-apk-real.log` | 真 APK 解析用例 9 passed |
| `.work/qa/logs/ruff-check.log / ruff-check-r2.log` | ruff check 两轮（全绿） |
| `.work/qa/logs/ruff-format.log / ruff-format-r2.log` | ruff format --check（30/32 文件待格式化） |
| `.work/qa/logs/backend-smoke-8080.json / -8081.json` | 15 条 HTTP 探针逐条状态/响应头/响应体 |
| `.work/qa/logs/server-8080.out.log / .err.log` | 本地服务 stdout/stderr |
| `.work/qa/logs/gradle-test-assemble.log` | 首次构建（并发争用失败，环境问题） |
| `.work/qa/logs/gradle-qa-r2.log` | 独立构建（21:53 编译失败，源码中间态） |
| `.work/qa/logs/aapt-badging.txt` | aapt2 badging 全文 |
| `.work/qa/logs/logcat-app-2150.txt` | 崩溃时应用相关 logcat |
| `.work/qa/serve.py / backend_smoke.py / dump.py` | 后端本地服务、探针、层级解析脚本 |

## 复跑脚本

- `qa/scripts/start-emulator.ps1`：headless AVD 5580（WHPX auto，no-snapshot）。
- `qa/scripts/capture.ps1 -Name <tag>`：截图 + uiautomator dump + `captures.csv`（含尺寸与哈希）。
- `.work/qa/backend_smoke.py --port 8080 [--admin] [--keep-running]`：临时 data dir 起真 HTTP 并跑探针。
- `.work/qa/dump.py <dump.xml> [--find 文案] [--clickable]`：层级断言。

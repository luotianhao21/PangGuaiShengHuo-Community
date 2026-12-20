# 证据索引（qa/evidence）

本目录全部为本轮实测产物；SHA256 为全值，可用 `Get-FileHash` / `sha256sum` 复核。
截图统一 1080x2400（AVD 原生分辨率），均通过 `qa/scripts/capture.ps1` 从设备 `screencap -p` 拉取。

| 文件 | 字节 | 尺寸 | SHA256 | 对应结论 |
|---|---:|---|---|---|
| `apk/app-debug-440b7fc5.apk` | 23684911 | - | `440b7fc5658e25ef23b7d65c77a2ffef80b9b68c202872e02165aeab6fe59727` | 主验收 debug 0.1.1（versionCode 2） |
| `apk/app-debug-7cc52f89.apk` | 23875436 | - | `7cc52f89fbb121f44301886141d05d759fe9a2dd160a61f1246c94ff2610e233` | 主验收 debug APK（终版，21:58:06） |
| `apk/app-debug-fbb30046.apk` | 23667536 | - | `fbb30046aa45b532b33e84208d8dce1320d57aa0c612d36525eff833daf9d390` | 被测 APK（口径冻结件，与源件同哈希） |
| `apk/app-release-e53cd024.apk` | 3255081 | - | `e53cd024b5b7e19d41b1dd48cf7e8b601cf04301b3b302632b7bd86d51eb60bf` | signed release（冷启动烟测件） |
| `captures.csv` | 5835 | - | `9d87193071294912f7d59b40052587b4518ee1e43056b045ad3ad0f405b647f6` | 截图清单（时间/尺寸/哈希） |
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
| `dumps/18-home-dark.xml` | 15904 | - | `c903fed7e7a427f43977df11b4a6bd37bf363cecd4a87aa66433199337d3279c` | - |
| `dumps/19-home-sync-idle.xml` | 15901 | - | `588756478a91ebaf34a746c98ae11e03c36caf71e368b69f0794d9c574eb3791` | N2 层级（未同步） |
| `dumps/20-scan-fallback.xml` | 5571 | - | `31eb2416f4c36f3a672b845218be813de26eb17d52b72b761ff2d2604d0d8585` | N3 权限框按钮 |
| `dumps/21-scan-denied-fallback.xml` | 12498 | - | `6d26cb71ef06ee40921c0b94af383292d3869ceae907fed260bab1fa413035e9` | N4 降级文案（相机不可用/初始化失败/从相册选择） |
| `dumps/22-scan-granted-fallback.xml` | 12498 | - | `6d26cb71ef06ee40921c0b94af383292d3869ceae907fed260bab1fa413035e9` | N5 授权后降级文案 |
| `dumps/23-folder-created-guest.xml` | 16851 | - | `2500f4ccb92709256013d8eb77252e6234da2e5f7497cbea9de8ef02f14193cd` | N6 文件夹 QA Guest / 0 台设备 |
| `dumps/24-folder-detail.xml` | 16851 | - | `2500f4ccb92709256013d8eb77252e6234da2e5f7497cbea9de8ef02f14193cd` | N8 点击后仍为首页 |
| `dumps/25-back-home-after-folder.xml` | 12339 | - | `11f6eaf770ead4735dbc3a60b656a87a7a47c1b6262f342bd31641e5b4eb4505` | - |
| `dumps/26-release-cold-start.xml` | 15637 | - | `6a7fc20c9b420abfaa31451b7bd71a862a6e6b5e1d2d4e46a1015838ad91678a` | N12 release 首页层级 |
| `dumps/27-v011-home.xml` | 15901 | - | `588756478a91ebaf34a746c98ae11e03c36caf71e368b69f0794d9c574eb3791` | F1 层级 |
| `dumps/28-v011-folder-created.xml` | 19695 | - | `9091a41af8e3a4718b87a862072d11c376169ffbb4f07dac1be2923e18f2c7c5` | F2 两张文件夹卡 |
| `dumps/29-v011-folder-detail.xml` | 9091 | - | `871a2b2a0b8f5d2acf6b83a6c2067f9cdec9d14b532676a994617e9b26eadd23` | F3 文件夹空态层级 |
| `dumps/30-v011-back-home-root.xml` | 19695 | - | `9091a41af8e3a4718b87a862072d11c376169ffbb4f07dac1be2923e18f2c7c5` | F4 返回后首页层级 |
| `dumps/31-v011-folder-nav-detail.xml` | 9089 | - | `436fdde459ae63c29fb73c23723fcab5f4c650e3104c1466b0250dc55a6b6f72` | F5 QA Nav 详情层级 |
| `logs/crash-scan-camera-20261220T2150.txt` | 6014 | - | `72e55a68411dd8964acbb7e91e313a0ba1abddf3f906f76614622ef2c2a2056f` | P0 全栈（首次） |
| `logs/crash-scan-camera-granted.txt` | 6014 | - | `fe014dcc2a952b15d09cf79b921e7765e64482c95a0f52997fcfb312b8303378` | P0 全栈（已授权） |
| `logs/crash-scan-camera-repro2.txt` | 6013 | - | `2b926a13be20f15dbe6dc3c5d560df6bbb27ea609c8ed8042ee82e78627f9188` | P0 全栈（复现） |
| `logs/instrumented-440-final-run1.xml` | 909 | - | `10d73e1aba584d4d84722f88e831eb95ed06a1e33a0cd47fd0b312db06b10c7d` | 修复后整套第1次：3/3 通过 |
| `logs/instrumented-440-final-run2.xml` | 909 | - | `f89dde1b46707e1fe9dc244295460b52c3fd332bd4cb6a46cca773ba281c4415` | 修复后整套第2次：3/3 通过 |
| `logs/instrumented-440-final-run3.xml` | 909 | - | `2ea5aa609c087a83ccee03a07f4244a3664e1361b703eac28a65133358054739` | 修复后整套第3次：3/3 通过 |
| `logs/instrumented-keystore-440-run2.xml` | 909 | - | `b63b12345bd104c34480dcb18d025ecabdd41c7ec43527e64809b6d58e2cd255` | 修复前 第2次整套（3/3 通过，证明当时为不稳定） |
| `logs/instrumented-keystore-440.xml` | 2437 | - | `ef00576939200a1473c486233e3fdaf0348cfaa4f4ad3f6db4f1775ae2510765` | 0.1.1 仪器测试 第1次（1 失败：tamperedCiphertextIsRejected） |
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
| `screens/18-home-dark.png` | 136918 | 1080x2400 | `25337c554e5a30b6fb24cf57dd8a46b9179ae234c04512e8b77746e293ffb224` | 深色模式首页 |
| `screens/19-home-sync-idle.png` | 141166 | 1080x2400 | `a1ef242304ba2cec1e1f7e69be3ec6bb54e16ae2cd3a1fbbb1d344e28a0a67ab` | N2 终版首页：未同步 + 空态 |
| `screens/20-scan-fallback.png` | 88018 | 1080x2400 | `70b17e1155afa9c601543f5736ba980e268ba1d9dc2b20e512e94f74150c7ae7` | N3 终版扫码页（权限框，未崩） |
| `screens/21-scan-denied-fallback.png` | 133078 | 1080x2400 | `101a10cc58303e5405d6039c49c947ff3155e42b94d537aaf842f863f9dbcd06` | N4 拒绝权限后的相册降级（未崩） |
| `screens/22-scan-granted-fallback.png` | 133213 | 1080x2400 | `db07608c684ba8d461643e28cb77ec3854c670e40031c5ffd91cf2dfffe99a3f` | N5 授权后仍降级（未崩，旧包此处崩） |
| `screens/23-folder-created-guest.png` | 104506 | 1080x2400 | `024e93f53c2013271e71beef463e0ef47db0959bd3b43f133cd91108dc7d0b07` | N6 未绑定账号创建本地文件夹成功 |
| `screens/24-folder-detail.png` | 103978 | 1080x2400 | `b37efd07a6aa225b6f390416e63d88e895176b9f84f09d14d2f9567829424eef` | N8 轻点文件夹无反应（仍首页） |
| `screens/25-back-home-after-folder.png` | 1380764 | 1080x2400 | `9bc4c1309fba0f324a13c1af917caafc5a5f2bca8196a43c2317f3eb36be0134` | N9 根视图返回键回桌面 |
| `screens/26-release-cold-start.png` | 141307 | 1080x2400 | `495a86185e2e124b6b39d3bb57744dbfdc123d60e034213296e260543d0a0cc9` | N12 signed release 冷启动 |
| `screens/27-v011-home.png` | 140360 | 1080x2400 | `e82086149967ff95613a023b18f1f360aeb361d00338a098ee7120997750acd0` | F1 0.1.1 冷启动首页 |
| `screens/28-v011-folder-created.png` | 110744 | 1080x2400 | `637d023ba3fd9285422361c3ebda5248d0dfff426c5bd65d652745ba0445b047` | F2 未绑定创建 QA Nav 成功 |
| `screens/29-v011-folder-detail.png` | 90115 | 1080x2400 | `f4297a03a443bea6a62b0ffa7ab2d852d1b6ad88107e0bfd0781ad1351389e10` | F3 轻点进入 FolderScreen（标题/空态/操作） |
| `screens/30-v011-back-home-root.png` | 110341 | 1080x2400 | `e845302264c736a923c104f82eaed4da25caef0bc7048c73066d8ed63ee62166` | F4 返回键回首页根视图 |
| `screens/31-v011-folder-nav-detail.png` | 88821 | 1080x2400 | `08f74999af728f34135d96e6edb3830e44cb5c9c91d49d4ab868cc91ae0e1aa9` | F5 第二张卡进入对应 FolderScreen |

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
| `.work/qa/logs/gradle-qa-final-unit.log` | 终版独立单测构建（91 用例） |
| `.work/qa/logs/gradle-connected-final.log` | 仪器测试 connectedDebugAndroidTest（3/3） |
| `.work/qa/logs/gradle-qa-r3.log / r4-unit.log` | 并发争用与重试记录 |
| `.work/qa/logs/release-roundtrip.json` | 发布→update→下载 往返证据 |
| `.work/qa/logs/gradle-unit-440-v2.log` | 0.1.1 独立单测（97 用例） |
| `.work/qa/logs/gradle-connected-440.log` | 0.1.1 仪器测试（修复前，1 失败） |
| `.work/qa/logs/gradle-connected-final-run1.log / -run2.log / -run3.log` | 修复后连续 3 次整套（均 BUILD SUCCESSFUL） |
| `.work/qa/logs/instrumented-3x.txt` | 连续 3 次 3/3 汇总行 |
| `.work/qa/logs/gradle-unit-858-new.log` | 858ded5d 单测（并发缓存错误，环境问题） |
| `.work/qa/../app/build/outputs/androidTest-results/connected/debug/TEST-*.xml` | 仪器测试原始 XML（仓库构建产物内） |
| `.work/qa/logs/aapt-badging.txt` | aapt2 badging 全文 |
| `.work/qa/logs/logcat-app-2150.txt` | 崩溃时应用相关 logcat |
| `.work/qa/serve.py / backend_smoke.py / dump.py` | 后端本地服务、探针、层级解析脚本 |

## 复跑脚本

- `qa/scripts/start-emulator.ps1`：headless AVD 5580（WHPX auto，no-snapshot）。
- `qa/scripts/capture.ps1 -Name <tag>`：截图 + uiautomator dump + `captures.csv`（含尺寸与哈希）。
- `.work/qa/backend_smoke.py --port 8080 [--admin] [--keep-running]`：临时 data dir 起真 HTTP 并跑探针。
- `.work/qa/dump.py <dump.xml> [--find 文案] [--clickable]`：层级断言。

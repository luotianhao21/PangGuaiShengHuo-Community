# 本地 Android 模拟器（AVD）可行性与运行期烟测报告

- 日期：2026-12-20 21:28–21:35 CST
- 范围：仅本机（`.work/build`、`.tools/android-sdk`）；**未部署服务器、未发布 GitHub、未改系统全局配置/驱动**
- 结论：**可用**。WHPX 硬件加速首试即通，AVD 头less 启动 → 截屏 → 安装产品 debug APK → 启动到前台 → 无 FATAL，全链路成功。

## 1. 结论摘要

| 项 | 结果 |
| --- | --- |
| 加速判据 | `emulator -accel-check` → `WHPX(10.0.26300) is installed and usable.`（exit 0） |
| 实际加速 | **hwaccel（WHPX）**，未触发 `-accel off` 软件回退 |
| 启动耗时 | 三次均成功：**68.5 s**（首启冷）、**43.8 s**、**48.6 s**（第三次为最新 APK 那轮） |
| ADB 序列 | `emulator-5580`（`sys.boot_completed=1`） |
| 截屏 | 成功，PNG 1080×2400；boot 836,138 B / app 142,082 B |
| APK 安装 | `adb install -r -t` → **Success** |
| 启动 | `am start -W` → **Status: ok / COLD / 9234 ms**；`topResumedActivity` 与 `mCurrentFocus` 均为目标 Activity |
| 崩溃 | `logcat -b crash` **无 FATAL EXCEPTION** |

## 2. 组件与磁盘

| 组件 | 版本 / 标识 | 路径 | 占用 |
| --- | --- | --- | --- |
| emulator | 37.3.10（Pkg.BuildId 16970787） | `.tools/android-sdk/emulator` | 1077.7 MB |
| 系统镜像 | `system-images;android-35;google_apis;x86_64` rev 9（API 35） | `.tools/android-sdk/system-images/android-35/google_apis/x86_64` | 3580.8 MB |
| AVD | `pangguai-qa`（pixel_6 profile） | `.work/build/avd/pangguai-qa.avd` + `pangguai-qa.ini` | 3533.9 MB |

合计约 **8.2 GB**，全部位于仓库内（`.tools/`、`.work/` 均被 `.gitignore` 覆盖）；`%USERPROFILE%\.android\avd` 未写入，未触碰任何既有 AVD。

AVD `config.ini` 覆盖项：`hw.gpu.mode=swiftshader_indirect`、`hw.gpu.enabled=yes`、`hw.audioInput=no`、`hw.audioOutput=no`、`hw.camera.back/front=none`、`hw.ramSize=2048`、`disk.dataPartition.size=4G`、`showDeviceFrame=no`、`hw.keyboard=yes`。

## 3. 运行矩阵（三次启动）

| # | 时间 | 加速 | 启动 | 安装 | 启动 App | 说明 |
| --- | --- | --- | --- | --- | --- | --- |
| 1 | 21:30:24 | hwaccel | 68.5 s | Success | **失败** `Error type 3 … does not exist` | 脚本用错组件：把 namespace 当 applicationId |
| 2 | 21:31:44 | hwaccel | 43.8 s | Success | **ok**（COLD 7461 ms） | 改为从 aapt2 badging 解析 `<applicationId>/<launchable-activity>` |
| 3 | 21:33:49 | hwaccel | 48.6 s | Success | **ok**（COLD 9234 ms） | 最新重建 APK（sha256 `e52ecbd7…4b90`） |

第 1 次失败是**测试脚本缺陷，不是产品崩溃**：debug 变体有 `applicationIdSuffix`，应用 id 为 `io.github.luotianhao21.pangguai.community.debug`，而 Activity 类仍是命名空间下的 `io.github.luotianhao21.pangguai.community.MainActivity`。正确命令：

```
adb -s emulator-5580 shell am start -W -n \
  io.github.luotianhao21.pangguai.community.debug/io.github.luotianhao21.pangguai.community.MainActivity
```

## 4. 第 3 轮（最终）证据

- APK：`app/build/outputs/apk/debug/app-debug.apk`，23,483,002 B，mtime `2026-12-20T21:32:41`，sha256 `e52ecbd7f5866ce44ce0aca67e60259f65f2d52c13fff344ee9179549fec4b90`
- `aapt2 dump badging`：`package=io.github.luotianhao21.pangguai.community.debug`，`launchable-activity=io.github.luotianhao21.pangguai.community.MainActivity`
- 安装：`Performing Streamed Install` → `Success`
- 启动：`Status: ok` / `LaunchState: COLD` / `TotalTime: 9234` / `WaitTime: 9281`
- 前台：`topResumedActivity=ActivityRecord{… io.github.luotianhao21.pangguai.community.debug/io.github.luotianhao21.pangguai.community.MainActivity t9}`
- 焦点：`mCurrentFocus=Window{… io.github.luotianhao21.pangguai.community.debug/io.github.luotianhao21.pangguai.community.MainActivity}`
- 崩溃：`logcat -d -b crash -t 120` 无 `FATAL EXCEPTION`
- 截图：`.work/build/emulator/screens/app-20261220-213349.png`（142,082 B，1080×2400）——画面为首页「胖乖生活 / 社区版·未绑定账号」、空态「还没有设备」、按钮「去扫一扫」「新建文件夹」、底部四 Tab
- 右上角「同步失败」为预期：debug 默认 `API_BASE_URL=http://10.0.2.2:8080/`，本机无该服务

原始数据：`.work/build/emulator/smoke-report.json`、`smoke-run*.log`、`emulator-hwaccel.{out,err}.log`。

## 5. 网络安全配置（事实记录，不评价）

- `app/src/main/res/xml/network_security_config.xml`：`base-config cleartextTrafficPermitted="false"`，另有**一条明文例外 `124.221.150.117`**（注释说明：社区 API 尚无 TLS 监听，仅 80/443 可达且域名受备案限制）
- `app/src/debug/res/xml/network_security_config.xml`：debug 覆盖，`base-config` 仍禁明文，但信任 `system`+`user` 证书，并对 `10.0.2.2`、`127.0.0.1`、`localhost`、`124.221.150.117` 开放明文
- `AndroidManifest.xml`：`android:networkSecurityConfig="@xml/network_security_config"` + `android:usesCleartextTraffic="${usesCleartextTraffic}"`（debug=true / release=false）；设置 NSC 后系统忽略该属性
- 结论：**当前 release 与 debug 均可对 `124.221.150.117` 走明文**；其余主机仍强制 TLS

## 6. 复用方式（AVD 已保留给 QA）

```powershell
$repo = 'E:\ProjectData\Deepseek-Harness\PangGuai\PangGuaiShengHuo-Community'
$env:JAVA_HOME        = "$repo\.tools\jdk\jdk-21.0.13.1+2"
$env:ANDROID_HOME     = "$repo\.tools\android-sdk"
$env:ANDROID_AVD_HOME = "$repo\.work\build\avd"
$env:ANDROID_USER_HOME= "$repo\.work\build\android-user"

# 启动（无窗口）
& "$repo\.tools\android-sdk\emulator\emulator.exe" -avd pangguai-qa -port 5580 `
    -no-window -no-audio -no-boot-anim -no-snapshot -gpu swiftshader_indirect -no-metrics

# 等待
& "$repo\.tools\android-sdk\platform-tools\adb.exe" -s emulator-5580 wait-for-device
& "$repo\.tools\android-sdk\platform-tools\adb.exe" -s emulator-5580 shell getprop sys.boot_completed

# 一键全流程（安装+启动+截屏+crash 扫描，含自动收尾）
powershell -NoProfile -ExecutionPolicy Bypass -File deploy\scripts\android-emulator-smoke.ps1
```

- 端口固定 5580，避免与其他模拟器（MuMu 等）冲突；无设备时 `adb devices` 为空属正常
- AVD 保留，未执行 `-wipe-data`；如需干净状态再手动加该参数

## 7. 已知坑与处理

1. **启动组件**：必须 `<applicationId>/<launchable-activity>`（debug 有 `.debug` 后缀，Activity 类无后缀）。脚本已改为从 `aapt2 dump badging` 自动解析。
2. **`Start-Process` 环境重复键**：宿主同时存在 `NO_PROXY` 与 `no_proxy` 时，.NET 构造进程环境块抛 `Item has already been added`。脚本仅在本进程内删除重复变体，不动机器/用户环境。
3. **sdkmanager 选版**：`emulator` 别名解析到 37.3.10（build 16970787），不是目录里的 37.4.4；以 `source.properties` 回读为准。
4. **截屏二进制**：PowerShell 管道会把 PNG 当文本，必须用 `cmd` 重定向落盘。
5. **APK 频繁重建**：本轮 APK 在 21:09/21:28/21:32 多次重建（18.1 MB → 23.6 MB → 23.5 MB），每次烟测都需重新确认 sha256。

## 8. 未覆盖 / 限制

- 软件加速（`-accel off`）路径**未执行**——WHPX 首试成功，按"严格限时一次"未做无意义回退
- 登录 / 同步 / 扫码 / 支付等业务链路未验证（需要已部署服务端与账号）
- 真机（arm64）表现未验证，本报告仅覆盖 x86_64 模拟器
- 服务器 `HypervisorPlatform` 等系统功能未改动；WHPX 本就可用，无需开启任何 Windows 可选功能

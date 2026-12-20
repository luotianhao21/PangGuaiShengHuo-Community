# 06 · 证据索引与复现

## 0. 样本身份（回读校验）

```
文件   : 胖乖生活 - 社区版（仅洗衣机）.apk
大小   : 2,573,615 B
SHA256 : 0cc6c1bf262f92f8a071b3e56ddcb68da49e6638441482e1028134b9d7c39082   ← 与任务给定值一致
包名   : com.srap.wash   versionName 1.2   versionCode 3   minSdk 26   targetSdk 35
dex    : classes.dex 4,076,760 B（单 dex）  类定义 4,559  字符串 19,926
res    : 152 个 res/* + resources.arsc 439,228 B
```

> 原始 APK 未被修改；分析副本为 `.work/re/community/community.apk`（同哈希，见下）。
> 复核命令：`Get-FileHash <apk> -Algorithm SHA256`。

---

## 1. REA 证据 ID（JADX 0.8.0 / rea-jadx-bridge 12）

| # | 结论 | evidence_id |
|---|---|---|
| E1 | 包身份 / 权限 / 组件统计（23 组件、8 activity、5 service、9 receiver、1 provider） | `ev_db84c7604efa1d55c84085cdcf70dda48eee2b2382ae4a5e435954b40703f6d1` |
| E2 | 反编译后的完整 `AndroidManifest.xml`（支付宝 6 个 Activity、CountdownService、queries、ZXing CaptureActivity） | `ev_dc147a172c4d73416e44a8e09704334034acb61b32a06fc74229e36449565173` |
| E3 | APK 成员清单（152 条目，无 libflutter/无 assets 前端） | `ev_adae6ba4e582ba2ede31bcd650713b315f774a80525dd587888be2d40cad050a` |
| E4 | 类清单（`com.srap` 前缀搜索，含 `logic.model.*` 与 `obf.*`） | `ev_c64538e99d812b12769bd160340e3dbbebbe1a2f31dd3cd45089d02742ef4ebd` |
| E5 | 签名拦截器类 `obf.ᛱᛱᛴᛱᛴ`（C0619）结构：1 int 字段 + `mo1446/m1610/m1611` | `ev_0b75b1d5036ad11f79aea84f869759dc9fa8e1ff1f7454936e9573b85fcd7e2c` |
| E6 | 导航枚举类 `obf.ᛱᛱᛱᛱᲇ`（C0040）：19 个枚举常量 + `<clinit>` | `ev_425404f5f217b5c3b4c8c6b2546b536032e2d72b3472e29b2639decab09f98df` |
| E7 | `CountdownService` 结构：7 方法 / 5 字段（String + 2×long + int） | `ev_5644e1815588fb9f331f972d131f29128c6795559bf70426782b07a27e244545` |
| E8 | `CountdownService#m7022`（倒计时主循环 smali：`com.srap.wash.UPDATE_TIME`、`residualTime`、`id`、delay 1000、每秒 −1、stopForeground(2)） | `ev_afdcc70f6dc7f71943a58119ff696d32d13af898d636a6a890e12dbb5ba84fa6` |
| E9 | `CountdownService#m7023`（通知文案 `洗衣倒计时` / `剩余洗衣时间：mm:ss` / `setProgress(100, residual/total*100, false)`） | `ev_ce02b0d474a0a9763d19fc32b15f12d771d525892f81b7d17903102d134afc14` |
| E10 | 扫码失败回调 `obf.ᛱᛲᛳᲁᛶ`（C3325）结构 | `ev_4735e492c7c9afc75bbb24f403131d7844acbaad4736e2e47a33551442a8b0d2` |
| E11 | `C3325#mo180`（`Toast("无效设备")` + `navigate("home")` / `navigate("scan/code")`） | `ev_49dc8d7e03f663084456cdce0c346e368971a00298324df498c8b8a228f40b2e` |
| E12 | 设备卡片 `obf.ᛱᛲᛷᤝᲈ`（C4075）结构（持有 `LatestUsedResponse$Data`） | `ev_12aebb0a46c1066a18200ffaeb5a93396f54e086340a3a806c29b8adba5c91a3` |
| E13 | `C4075#mo35`（**`workStatus == 10 → "空闲" : "忙碌"`**，`mm:ss` 剩余时间，双图标） | `ev_4a1076aba68bdf3413d570b107bb5469eb291a5e4d65e9b42c26cb971ed89f4e` |

> 复核：上述 ID 可在同一 REA 会话内 `inspect_analysis_view {kind:"retained-evidence", evidence_id:"<ID>"}` 重放；
> 或 `get_evidence_bundle {detail:"summary", filters:{evidence_id:"<ID>"}}` 读取记录元数据。

---

## 2. 自建 DEX 解析产物（在 `.work/re/community/`）

| 文件 | 内容 | 生成脚本 |
|---|---|---|
| `unpacked/` | 152 个原始条目（只读解包） | `extract.py` |
| `dexmeta.json` | 19,926 条字符串全文 + 5,737 type + 25,085 method + 4,559 class | `dexparse.py` |
| `dex_classes.json` | 每类的 super/interfaces/字段/方法/code_off | `dexfull.py` |
| `method_strings.json` | 5,595 个方法 → const-string 归属（10294 条不同常量） | `dexscan3.py` |
| `string_usage.json` | 常量 → 引用它的 类#方法 | `dexfull.py` |
| `strings_cjk.txt` | 58 条中文常量（状态/文案全表） | `p8.py` |
| `ann_static.json` | 静态值 + 类/字段/方法注解（含 retrofit 路径） | `annstatic.py` |

---

## 3. 可复现检索式

以下命令均在 `.work/re/community/` 目录执行（Windows PowerShell + Python 3.15）。

### 3.1 定位端点（关键：Retrofit 路径在**注解**里，不在 const-string 里）

```bash
# 反例（证明"扫描常量表找不到端点"）：
python p12.py     # 12 个端点 const-string 命中数全为 0 —— 只在字符串池，无指令引用
# 正解（解析注解目录，固定宽度 LE 取值）：
python p18.py     # → order/list, message/index/list, trade/create, order/detail,
                  #   goods/scan/v2, user/reg, pay/unify/prePay, goods/normal/skus,
                  #   goods/latestUsed, user/info, common/sms/sendCode, goods/normal/details
```

### 3.2 定位 Base URL / 签名常量

```python
# 一行版
import json;S=set(json.load(open('dexmeta.json',encoding='utf-8'))['strings'])
print([s for s in S if 'userapi' in s])          # ['https://userapi.qiekj.com']
print([s for s in S if 'appSecret' in s])        # 含 appSecret=<REDACTED>...&channel=android_app&timestamp=
print([s for s in S if s.startswith('SigningInterceptor') or 'signedRequest' in s])
```

### 3.3 状态映射（workStatus == 10）

```bash
grep -F '"空闲"' method_strings.json   # → Lcom.srap.wash.obf.ᛱᛲᛷᤝᲈ;#ᛱᛱᛱᛱᲁ
grep -F '"忙碌"' method_strings.json   # → 同上
# 再用 REA：inspect_android_method("com.srap.wash.obf.ᛱᛲᛷᤝᲈ","mo35")
```

### 3.4 倒计时契约

```bash
grep -F 'com.srap.wash.UPDATE_TIME' method_strings.json   # → CountdownService#ᛱᛱᛱᛱᛱ
grep -F '"residualTime"' method_strings.json              # 同上
grep -F '剩余洗衣时间' method_strings.json               # → CountdownService#ᛱᛱᛱᛱᛲ
```

### 3.5 路由表

```bash
grep -F '"detail/{goodsId}"' method_strings.json   # → Lcom.srap.wash.obf.ᛱᛱᛴᲇᛶ;#ᛱᛱᛱᛱᲈ
grep -F '"scan/code"' method_strings.json          # → 同上 + ᛱᛲᛳᲁᛶ
grep -F '"login/code/{phone}"' method_strings.json # → ᛱᛱᛴᲇᛶ
grep -F '"login/code/"' method_strings.json        # → ᛱᛱᲁᲀᛶ
```

### 3.6 四类设备缺失证明

```bash
for w in 洗烘 烘干 饮水 淋浴 吹风 热水 吹风机; do printf "%s : " "$w"; grep -c "$w" strings_cjk.txt; done
# 全部为 0（注意 grep -c 对 0 命中也返回 0，仅打印计数）
```

### 3.7 相册扫码缺失证明

```python
import json;S=set(json.load(open('dexmeta.json',encoding='utf-8'))['strings'])
for k in ['相册','图库','album','gallery','MediaStore','ACTION_PICK','GET_CONTENT','ACTION_IMAGE_CAPTURE']:
    print(k, sum(1 for s in S if k in s))     # 全部 0
```

### 3.8 支付宝组件

```bash
grep -n "com.alipay.sdk.app" docs/../... # 见 E2 manifest
python -c "import json;S=set(json.load(open('dexmeta.json',encoding='utf-8'))['strings']);print(sorted(s for s in S if 'alipay' in s and s.startswith('com.alipay.sdk')))"
```

---

## 4. 证据强度分级

| 等级 | 含义 | 本报告中的例子 |
|---|---|---|
| **A｜字节级观察** | 直接读 DEX 指令/注解/资源，可逐字节复现 | 12 端点表、路由字符串、`workStatus == 10`、UUID 广播 action |
| **B｜反编译观察** | JADX 输出的 Java/smali，语义清晰但有别名 | `CountdownService` 循环、`Toast("无效设备")`、`navigate(...)` |
| **C｜推断** | 由 A/B 组合推出的设计意图 | 签名算法顺序、参数语义（page/token）、`resultStatus` 码表映射 |
| **D｜未知** | 无证据 | 二维码格式、`workStatus` 全枚举、`orderStatus` 整数映射、服务端响应体 |

---

## 5. 未验证清单（交付前必须补齐的实验）

1. 用**真实设备+官方 App**扫一次码，抓 `goods/scan/v2` 的请求/响应 → 锁定二维码格式与 `categoryCode` 枚举。
2. 抓 `goods/latestUsed` 响应 → 确认它是否真的只返回 1 条、`data` 是对象还是数组。
3. 抓 `order/list` 响应 → 确认 `orderStatus` 整数枚举与时间字段格式。
4. 沙箱跑一次支付宝 → 确认 `resultStatus` 与 8 条文案的实际对应。
5. 确认 `pay/unify/prePay` 的 `gateway` 取值与免密分支条件。

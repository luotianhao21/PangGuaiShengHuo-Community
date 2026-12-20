#!/usr/bin/env python3
"""把 design/svg 下的原创图标母版转成 Compose 可用的路径数据。

单一真源：SVG 母版。此脚本只做“读 SVG → 写 Kotlin 常量”，不做任何几何改写，
因此 `ui/icons/GeneratedIconPaths.kt` 里的每个 d 字符串都能在母版里逐字找到。

用法：
    python design/tools/gen_icon_assets.py            # 生成
    python design/tools/gen_icon_assets.py --check    # 只校验是否与母版一致

设计约束：
- 只处理 fill="none" 的描边图标（本项目所有母版都是描边风格）；
- 一个 SVG 里的多个 <path> 按出现顺序用空格拼接成一条 d 字符串，
  PathParser 支持一条字符串里包含多个子路径；
- 路径数据不含换行，便于常量逐行对照。
"""

from __future__ import annotations

import argparse
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SVG_DIR = ROOT / "design" / "svg"
OUT_FILE = (
    ROOT
    / "app"
    / "src"
    / "main"
    / "kotlin"
    / "io"
    / "github"
    / "luotianhao21"
    / "pangguai"
    / "community"
    / "ui"
    / "icons"
    / "GeneratedIconPaths.kt"
)

# 母版文件名 → Kotlin 常量名。显式列出，避免改名时静默漂移。
NAME_MAP = {
    "device-washer-dryer": "DeviceWasherDryer",
    "device-water": "DeviceWater",
    "device-shower": "DeviceShower",
    "device-hair-dryer": "DeviceHairDryer",
    "folder-heart": "FolderHeart",
    "folder-star": "FolderStar",
    "folder-water": "FolderWater",
    "folder-bolt": "FolderBolt",
    "folder-leaf": "FolderLeaf",
    "folder-home": "FolderHome",
    "app-mark": "AppMark",
}

PATH_RE = re.compile(r"<path\b[^>]*?\bd=\"([^\"]+)\"", re.DOTALL)
HEADER = """// 该文件由 design/tools/gen_icon_assets.py 从 design/svg/*.svg 生成，请勿手改。
// 母版即真源：修改图形请改 SVG，然后运行 `python design/tools/gen_icon_assets.py`。
package io.github.luotianhao21.pangguai.community.ui.icons

internal object GeneratedIconPaths {
"""


def read_asset(svg: Path) -> str:
    text = svg.read_text(encoding="utf-8")
    parts = [m.group(1).strip() for m in PATH_RE.finditer(text)]
    if not parts:
        raise SystemExit(f"{svg.name}: 未找到 <path d=\"...\">，母版格式不符合约定")
    return " ".join(" ".join(p.split()) for p in parts)


def render() -> str:
    missing = [n for n in NAME_MAP if not (SVG_DIR / f"{n}.svg").exists()]
    if missing:
        raise SystemExit("母版缺失：" + ", ".join(missing))
    lines = [HEADER]
    for name, const in NAME_MAP.items():
        data = read_asset(SVG_DIR / f"{name}.svg")
        lines.append(f'    const val {const} = "{data}"\n')
    lines.append("}\n")
    return "".join(lines)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--check", action="store_true", help="只校验，不写文件")
    args = parser.parse_args()

    body = render()
    if args.check:
        current = OUT_FILE.read_text(encoding="utf-8") if OUT_FILE.exists() else ""
        if current != body:
            print("图标生成物与母版不一致，请重新运行生成脚本。", file=sys.stderr)
            return 1
        print(f"图标生成物与母版一致（{len(NAME_MAP)} 个图形）。")
        return 0

    OUT_FILE.parent.mkdir(parents=True, exist_ok=True)
    OUT_FILE.write_text(body, encoding="utf-8", newline="\n")
    print(f"已生成 {OUT_FILE.relative_to(ROOT)}（{len(NAME_MAP)} 个图形）。")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

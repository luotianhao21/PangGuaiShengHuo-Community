#!/usr/bin/env python3
"""Block-aware nginx include placement (no brace counting from the end of the file).

Locates the one ``server { ... }`` block whose body declares both

  * ``listen ... 80``   (a plain-HTTP listener, not 443)
  * ``server_name <NAME>;``

and inserts/removes the ``include`` line just before that block's closing brace.

Refuses to act when zero or more than one block matches, so a multi-site or
multi-listener configuration can never be silently mis-patched.

Usage:
    nginx_insert_include.py check  --file F --server-name N --include-line L [--port 80]
    nginx_insert_include.py insert --file F --server-name N --include-line L [--port 80]
    nginx_insert_include.py remove --file F --match TEXT        # remove lines containing TEXT
Exit codes: 0 ok, 1 no/ambiguous target, 2 usage/IO error.
"""

from __future__ import annotations

import argparse
import re
import sys


def _strip_comment(line: str) -> str:
    """Drop a trailing '# ...' comment (nginx comments start at '#' outside quotes)."""
    out = []
    quote = None
    for ch in line:
        if quote:
            if ch == quote:
                quote = None
            out.append(ch)
            continue
        if ch in "'\"":
            quote = ch
            out.append(ch)
            continue
        if ch == "#":
            break
        out.append(ch)
    return "".join(out)


def find_blocks(text: str) -> list[tuple[int, int, int]]:
    """Return [(line_of_open, line_of_close, char_offset_of_close)] for top-level server blocks."""
    lines = text.splitlines(keepends=True)
    blocks: list[tuple[int, int, int]] = []
    depth = 0
    in_server = False
    server_open_line = -1
    offset = 0
    offsets = []
    for line in lines:
        offsets.append(offset)
        offset += len(line)

    joined = "".join(lines)
    # Find "server {" tokens that are not commented out; brace-count from there.
    for m in re.finditer(r"(?m)^[ \t]*server[ \t\n]*\{", joined):
        open_idx = joined.index("{", m.start())
        d = 0
        end = -1
        for i in range(open_idx, len(joined)):
            ch = joined[i]
            if ch == "{":
                d += 1
            elif ch == "}":
                d -= 1
                if d == 0:
                    end = i
                    break
        if end < 0:
            continue
        # line numbers (1-based)
        open_line = joined.count("\n", 0, m.start()) + 1
        close_line = joined.count("\n", 0, end) + 1
        blocks.append((open_line, close_line, m.start(), end))
    # de-duplicate nested matches (server blocks are top level in sites-available)
    uniq = {}
    for b in blocks:
        uniq[(b[0], b[1])] = b
    return sorted(uniq.values())


def block_matches(block_text: str, server_name: str, port: int) -> bool:
    # server_name may be listed on one line with several names
    name_ok = False
    for m in re.finditer(r"(?m)^[ \t]*server_name\s+([^;]+);", block_text):
        names = _strip_comment(m.group(1)).split()
        if server_name in names:
            name_ok = True
            break
    if not name_ok:
        return False
    for m in re.finditer(r"(?m)^[ \t]*listen\s+([^;]+);", block_text):
        spec = _strip_comment(m.group(1)).split()
        if not spec:
            continue
        addr = spec[0]
        if addr.startswith("unix:"):
            continue
        if addr.endswith(f":{port}") or addr == str(port):
            return True
        # "listen 80 default_server" already covered; "[::]:80" ends with :80
    return False


def locate(text: str, server_name: str, port: int) -> dict:
    blocks = find_blocks(text)
    hits = []
    for open_line, close_line, start, end in blocks:
        body = text[start : end + 1]
        if block_matches(body, server_name, port):
            hits.append({"open_line": open_line, "close_line": close_line, "start": start, "end": end})
    return {"blocks": len(blocks), "hits": hits}


def main(argv: list[str]) -> int:
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)

    for name in ("check", "insert"):
        p = sub.add_parser(name)
        p.add_argument("--file", required=True)
        p.add_argument("--server-name", required=True)
        p.add_argument("--include-line", required=True)
        p.add_argument("--port", type=int, default=80)

    p = sub.add_parser("remove")
    p.add_argument("--file", required=True)
    p.add_argument("--match", required=True)

    args = ap.parse_args(argv)

    try:
        with open(args.file, encoding="utf-8") as fh:
            text = fh.read()
    except OSError as exc:
        print(f"cannot read {args.file}: {exc}", file=sys.stderr)
        return 2

    if args.cmd == "remove":
        lines = text.splitlines(keepends=True)
        kept = [l for l in lines if args.match not in l]
        if len(kept) == len(lines):
            print("match not found; nothing removed")
            return 0
        with open(args.file, "w", encoding="utf-8") as fh:
            fh.writelines(kept)
        print(f"removed {len(lines) - len(kept)} line(s) containing {args.match!r}")
        return 0

    info = locate(text, args.server_name, args.port)
    if len(info["hits"]) != 1:
        print(
            f"expected exactly one server block for server_name={args.server_name!r} listen {args.port}, "
            f"found {len(info['hits'])} (scanned {info['blocks']} server blocks)",
            file=sys.stderr,
        )
        for h in info["hits"]:
            print(f"  candidate: lines {h['open_line']}-{h['close_line']}", file=sys.stderr)
        return 1

    hit = info["hits"][0]
    if args.cmd == "check":
        print(
            f"ok: server block lines {hit['open_line']}-{hit['close_line']}; "
            f"include would be inserted before line {hit['close_line']}"
        )
        return 0

    lines = text.splitlines(keepends=True)
    close_idx = hit["close_line"] - 1
    if any(args.include_line.strip() in l for l in lines):
        print("include already present; no change")
        return 0
    lines.insert(close_idx, args.include_line.rstrip() + "\n")
    with open(args.file, "w", encoding="utf-8") as fh:
        fh.writelines(lines)
    print(f"inserted include before former line {hit['close_line']} (server block {hit['open_line']}-{hit['close_line']})")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))

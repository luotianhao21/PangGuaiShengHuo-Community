"""Dump the documented 200-response property names per operation from openapi.yaml."""
from __future__ import annotations

import json
import sys

import yaml

path = sys.argv[1]
doc = yaml.safe_load(open(path, encoding="utf-8"))
schemas = doc.get("components", {}).get("schemas", {})

METHODS = {"get", "post", "put", "patch", "delete", "head"}


def resolve(node, depth=0):
    if not isinstance(node, dict) or depth > 8:
        return node
    if "$ref" in node:
        ref = node["$ref"].split("/")[-1]
        return resolve(schemas.get(ref, {}), depth + 1)
    if "allOf" in node:
        merged = {}
        for part in node["allOf"]:
            r = resolve(part, depth + 1)
            if isinstance(r, dict):
                merged.update(r)
        return merged
    return node


def props(node):
    node = resolve(node)
    if not isinstance(node, dict):
        return None
    if "properties" in node:
        return sorted(node["properties"])
    if node.get("type") == "array":
        return {"<array of>": props(node.get("items", {}))}
    return None


out = {}
for p, ops in doc["paths"].items():
    for m, op in ops.items():
        if m not in METHODS:
            continue
        resp = (op.get("responses") or {}).get("200") or (op.get("responses") or {}).get("201")
        if not isinstance(resp, dict):
            out[f"{m.upper()} {p}"] = "no 200"
            continue
        content = resp.get("content") or {}
        node = None
        for mt, media in content.items():
            node = (media or {}).get("schema")
            break
        if node is None:
            out[f"{m.upper()} {p}"] = sorted(resp) if resp else "no schema"
            continue
        out[f"{m.upper()} {p}"] = props(node)

print(json.dumps(out, ensure_ascii=False, indent=2))

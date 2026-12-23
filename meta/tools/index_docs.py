#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""meta/catalog.json 与磁盘的一致性校验，以及 docs/DOCS-INDEX.md 的渲染。

用法：
    python meta/tools/index_docs.py              # 只校验。0=一致，1=漂移
    python meta/tools/index_docs.py --all        # 刷新 bytes/sha256 后重渲染索引
    python meta/tools/index_docs.py --refs       # 额外校验正文里的 [[D-001]] 交叉引用

设计约束：
  * catalog.json 是唯一事实源；DOCS-INDEX.md 是它的渲染产物，禁止手改。
  * 校验只看两件事：登记了但磁盘没有 / 磁盘有但没登记 / 登记的大小与 sha 对不上。
  * 索引自身与工具目录不在扫描范围内，避免自我指涉。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CATALOG = ROOT / "meta" / "catalog.json"
INDEX = ROOT / "docs" / "DOCS-INDEX.md"

ID_RE = re.compile(r"^[A-Z]-\d{3}$")
REF_RE = re.compile(r"\[\[([A-Z]-\d{3})\]\]")
SKIP_DIRS = {"__pycache__", ".gradle", "build", ".idea"}
SKIP_SUFFIX = {".pyc", ".pyo", ".tmp"}


def log(msg: str) -> None:
    print(msg)


def load_catalog() -> dict:
    if not CATALOG.is_file():
        sys.exit(f"缺少 {CATALOG.relative_to(ROOT)}")
    with CATALOG.open("r", encoding="utf-8") as fh:
        return json.load(fh)


def save_catalog(data: dict) -> None:
    with CATALOG.open("w", encoding="utf-8", newline="\n") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=2)
        fh.write("\n")


def scope_files(data: dict) -> list[Path]:
    """扫描范围内所有应被登记的文件（相对 ROOT 的 posix 路径）。"""
    include = data["scope"]["include"]
    exclude = [e.rstrip("/") for e in data["scope"]["exclude"]]
    found: list[Path] = []
    for rel in include:
        base = ROOT / rel
        if not base.exists():
            continue
        if base.is_file():
            candidates = [base]
        else:
            candidates = sorted(base.rglob("*"))
        for path in candidates:
            if not path.is_file():
                continue
            if any(part in SKIP_DIRS for part in path.parts):
                continue
            if path.suffix in SKIP_SUFFIX:
                continue
            relposix = path.relative_to(ROOT).as_posix()
            if any(relposix == e or relposix.startswith(e + "/") for e in exclude):
                continue
            found.append(path)
    return found


def fingerprint(path: Path) -> tuple[int, str]:
    blob = path.read_bytes()
    return len(blob), hashlib.sha256(blob).hexdigest()[:12]


def validate(data: dict) -> list[str]:
    problems: list[str] = []
    entries = data["entries"]

    seen_ids: set[str] = set()
    for e in entries:
        eid = e.get("id", "")
        if not ID_RE.match(eid):
            problems.append(f"ID 非法: {eid!r}（应为 X-000）")
        if eid in seen_ids:
            problems.append(f"ID 重复: {eid}")
        seen_ids.add(eid)
        if e.get("external"):
            # 外部标准：不归本项目维护，指纹漂移是正常的，只核对路径写没写。
            if not e["path"]:
                problems.append(f"外部条目缺 path: {eid}")
            continue
        path = ROOT / e["path"]
        if not path.is_file():
            problems.append(f"失联: {eid} -> {e['path']}（登记了但磁盘没有）")
            continue
        size, sha = fingerprint(path)
        if e.get("bytes") != size:
            problems.append(f"大小漂移: {eid} -> {e['path']}（登记 {e.get('bytes')}，实际 {size}）")
        if e.get("sha256_12") != sha:
            problems.append(f"摘要漂移: {eid} -> {e['path']}（登记 {e.get('sha256_12')}，实际 {sha}）")

    registered = {e["path"] for e in entries}
    for path in scope_files(data):
        rel = path.relative_to(ROOT).as_posix()
        if rel not in registered:
            problems.append(f"未登记: {rel}（磁盘有但 catalog 没有）")

    for e in entries:
        for field in ("superseded_by", "duplicate_of"):
            ref = e.get(field)
            if ref and ref not in seen_ids:
                problems.append(f"引用断裂: {e['id']}.{field} -> {ref} 不存在")

    return problems


def check_refs(data: dict) -> list[str]:
    problems: list[str] = []
    ids = {e["id"] for e in data["entries"]}
    for path in scope_files(data):
        text = path.read_text(encoding="utf-8", errors="replace")
        for match in REF_RE.finditer(text):
            if match.group(1) not in ids:
                line = text.count("\n", 0, match.start()) + 1
                problems.append(f"交叉引用断裂: {path.relative_to(ROOT).as_posix()}:{line} -> [[{match.group(1)}]]")
    return problems


def refresh(data: dict) -> int:
    """把磁盘的真实 bytes/sha 写回 catalog；内容变化时更新 updated。返回变更条数。"""
    changed = 0
    today = datetime.now().strftime("%Y-%m-%d")
    for e in data["entries"]:
        path = ROOT / e["path"]
        if e.get("external") or not path.is_file():
            continue
        size, sha = fingerprint(path)
        if e.get("bytes") != size or e.get("sha256_12") != sha:
            e["bytes"] = size
            e["sha256_12"] = sha
            e["updated"] = today
            changed += 1
    return changed


STATUS_LABEL = {
    "current": "现行",
    "draft": "草稿",
    "superseded": "被取代",
    "retired": "已清退",
}
AUTHORITY_LABEL = {
    "current": "权威",
    "supporting": "支撑",
    "historical": "历史参考",
    "reference": "外部标准",
    "duplicate": "重复件",
}


def render(data: dict) -> None:
    now = datetime.now().strftime("%Y-%m-%d %H:%M")
    lines: list[str] = []
    add = lines.append

    add("# 拾光 · 文档登记表")
    add("")
    add(f"> 自动生成，**禁止手改**。来源 `meta/catalog.json`，刷新命令 `python meta/tools/index_docs.py --all`。")
    add(f"> 最后刷新：{now}　条目数：{len(data['entries'])}")
    add("")
    add("## 1. 现行口径速查")
    add("")
    add("| 问题 | 唯一答案 | 依据 |")
    add("|---|---|---|")
    for q in data.get("quickref", []):
        add(f"| {q['q']} | {q['a']} | [[{q['ref']}]] |")
    add("")
    add("## 2. 登记表")
    add("")
    add("| ID | 文件 | 类型 | 权威 | 状态 | 字节 | sha256 | 一句话职责 |")
    add("|---|---|---|---|---|---|---|---|")
    for e in sorted(data["entries"], key=lambda x: (x["id"][0], x["id"])):
        status = STATUS_LABEL.get(e["status"], e["status"])
        if e.get("superseded_by"):
            status += f" → {e['superseded_by']}"
        if e.get("duplicate_of"):
            status += f" = {e['duplicate_of']}"
        authority = AUTHORITY_LABEL.get(e["authority"], e["authority"])
        size = "外部" if e.get("external") else e.get("bytes", 0)
        sha = "—" if e.get("external") else f"`{e.get('sha256_12', '')}`"
        add(
            f"| {e['id']} | `{e['path']}` | {e['kind']} | {authority} | {status} "
            f"| {size} | {sha} | {e['summary']} |"
        )
    add("")
    add("## 3. 阅读路线")
    add("")
    for i, route in enumerate(data.get("routes", []), 1):
        chain = " → ".join(f"[[{x}]]" for x in route["order"])
        add(f"{i}. **{route['name']}**：{chain}")
        add(f"   {route['note']}")
    add("")
    add("## 4. 四条硬规则")
    add("")
    add("见 [[D-002]]。校验入口：`python meta/tools/index_docs.py`（退出码 0 = 目录与磁盘一致）。")
    add("")
    INDEX.parent.mkdir(parents=True, exist_ok=True)
    INDEX.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    log(f"已渲染 {INDEX.relative_to(ROOT).as_posix()}（{len(lines)} 行）")


def main() -> int:
    parser = argparse.ArgumentParser(description="校验并渲染文档登记表")
    parser.add_argument("--all", action="store_true", help="刷新 bytes/sha256 并重渲染索引")
    parser.add_argument("--refs", action="store_true", help="额外校验 [[ID]] 交叉引用")
    args = parser.parse_args()

    data = load_catalog()

    if args.all:
        changed = refresh(data)
        save_catalog(data)
        log(f"catalog 已刷新：{changed} 条指纹变更")
        render(data)

    problems = validate(data)
    if args.refs:
        problems += check_refs(data)

    if problems:
        log(f"\n发现 {len(problems)} 处漂移：")
        for p in problems:
            log(f"  - {p}")
        log("\n修复方式：改完文件后跑 `python meta/tools/index_docs.py --all`；"
            "新增/清退文件用 `python meta/tools/add_entry.py`。")
        return 1

    log(f"OK：catalog 与磁盘一致（{len(data['entries'])} 条）")
    return 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.exit(main())

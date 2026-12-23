#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""登记 / 改字段 / 清退 / 删除文档条目。只改 meta/catalog.json。

用法：
    python meta/tools/add_entry.py new --path "docs/04-xxx.md" --kind report \\
        --summary "一句话职责" --authority supporting --status current
    python meta/tools/add_entry.py edit D-004 --summary "新的一句话"
    python meta/tools/add_entry.py retire D-004 --reason "被 D-005 取代" --by D-005
    python meta/tools/add_entry.py delete D-004 --reason "确认无用"
    python meta/tools/add_entry.py list

约定：
  * new 的 ID 按系列字母自增（D-001、D-002…），不手动指定。
  * retire 保留文件与摘要（供追溯）；delete 只把状态标成 retired，文件自行删除。
  * 任何操作之后都要跑 `python meta/tools/index_docs.py --all` 才能算完成。
"""

from __future__ import annotations

import argparse
import json
import re
import sys
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CATALOG = ROOT / "meta" / "catalog.json"
ID_RE = re.compile(r"^([A-Z])-(\d{3})$")


def load() -> dict:
    with CATALOG.open("r", encoding="utf-8") as fh:
        return json.load(fh)


def save(data: dict) -> None:
    with CATALOG.open("w", encoding="utf-8", newline="\n") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=2)
        fh.write("\n")


def next_id(data: dict, series: str) -> str:
    nums = []
    for e in data["entries"]:
        m = ID_RE.match(e["id"])
        if m and m.group(1) == series:
            nums.append(int(m.group(2)))
    return f"{series}-{(max(nums) + 1 if nums else 1):03d}"


def find(data: dict, eid: str) -> dict:
    for e in data["entries"]:
        if e["id"] == eid:
            return e
    sys.exit(f"找不到条目 {eid}")


def cmd_new(data: dict, a: argparse.Namespace) -> None:
    path = Path(a.path)
    if path.is_absolute():
        path = path.relative_to(ROOT)
    rel = path.as_posix()
    if any(e["path"] == rel for e in data["entries"]):
        sys.exit(f"已登记过同一路径：{rel}")
    if not (ROOT / rel).is_file():
        sys.exit(f"文件不存在：{rel}（先写文件再登记）")
    series = a.series or rel.split("/")[0][0].upper()
    eid = next_id(data, series)
    data["entries"].append(
        {
            "id": eid,
            "path": rel,
            "series": series,
            "kind": a.kind,
            "summary": a.summary,
            "authority": a.authority,
            "status": a.status,
            "superseded_by": None,
            "duplicate_of": None,
            "bytes": 0,
            "sha256_12": "",
            "updated": datetime.now().strftime("%Y-%m-%d"),
        }
    )
    save(data)
    print(f"已登记 {eid} -> {rel}")
    print("下一步：python meta/tools/index_docs.py --all")


def cmd_edit(data: dict, a: argparse.Namespace) -> None:
    e = find(data, a.id)
    for field in ("summary", "authority", "status", "kind", "path"):
        value = getattr(a, field, None)
        if value is not None:
            e[field] = value
    e["updated"] = datetime.now().strftime("%Y-%m-%d")
    save(data)
    print(f"已更新 {a.id}")
    print("下一步：python meta/tools/index_docs.py --all")


def cmd_retire(data: dict, a: argparse.Namespace) -> None:
    e = find(data, a.id)
    e["status"] = "superseded"
    e["superseded_by"] = a.by
    e["retire_reason"] = a.reason
    e["updated"] = datetime.now().strftime("%Y-%m-%d")
    save(data)
    print(f"已清退 {a.id}（保留文件与摘要，供追溯）：{a.reason}")
    print("下一步：python meta/tools/index_docs.py --all")


def cmd_delete(data: dict, a: argparse.Namespace) -> None:
    e = find(data, a.id)
    e["status"] = "retired"
    e["retire_reason"] = a.reason
    e["updated"] = datetime.now().strftime("%Y-%m-%d")
    save(data)
    print(f"已标记删除 {a.id}：{a.reason}（文件请自行删除）")
    print("下一步：python meta/tools/index_docs.py --all")


def cmd_list(data: dict, _a: argparse.Namespace) -> None:
    for e in sorted(data["entries"], key=lambda x: x["id"]):
        print(f"{e['id']}  {e['status']:<10} {e['path']:<52} {e['summary']}")


def main() -> int:
    p = argparse.ArgumentParser(description="维护 meta/catalog.json")
    sub = p.add_subparsers(dest="cmd", required=True)

    p_new = sub.add_parser("new")
    p_new.add_argument("--path", required=True)
    p_new.add_argument("--kind", default="report",
                       choices=["checkpoint", "design", "standard", "report", "reference", "external-standard"])
    p_new.add_argument("--summary", required=True)
    p_new.add_argument("--authority", default="supporting",
                       choices=["current", "supporting", "historical", "reference", "duplicate"])
    p_new.add_argument("--status", default="current", choices=["current", "draft", "superseded", "retired"])
    p_new.add_argument("--series", default=None, help="ID 系列字母，默认取路径首段首字母")
    p_new.set_defaults(func=cmd_new)

    p_edit = sub.add_parser("edit")
    p_edit.add_argument("id")
    p_edit.add_argument("--summary")
    p_edit.add_argument("--authority", choices=["current", "supporting", "historical", "reference", "duplicate"])
    p_edit.add_argument("--status", choices=["current", "draft", "superseded", "retired"])
    p_edit.add_argument("--kind")
    p_edit.add_argument("--path")
    p_edit.set_defaults(func=cmd_edit)

    p_retire = sub.add_parser("retire")
    p_retire.add_argument("id")
    p_retire.add_argument("--reason", required=True)
    p_retire.add_argument("--by", required=True)
    p_retire.set_defaults(func=cmd_retire)

    p_delete = sub.add_parser("delete")
    p_delete.add_argument("id")
    p_delete.add_argument("--reason", required=True)
    p_delete.set_defaults(func=cmd_delete)

    p_list = sub.add_parser("list")
    p_list.set_defaults(func=cmd_list)

    a = p.parse_args()
    data = load()
    a.func(data, a)
    return 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.exit(main())

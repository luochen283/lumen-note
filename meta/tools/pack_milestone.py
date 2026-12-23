#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""里程碑打包：字节可复现的 zip（docs/01-文档管理制度.md 规则 3）。

用法：
    python meta/tools/pack_milestone.py --milestone P5
    python meta/tools/pack_milestone.py --milestone P5 --out dist
    python meta/tools/pack_milestone.py --verify dist/shiguang-P5.zip

产物：dist/shiguang-<里程碑>.zip，包内结构：

    DELTA-NOTES.txt   人读的增删改。来源 meta/milestones/<里程碑>-DELTA-NOTES.txt
    MANIFEST.txt      包内除 MANIFEST.txt 与 SHA256SUMS 外每个文件的 sha256（含 DELTA-NOTES.txt，
                      按路径排序，一行一条）
    SHA256SUMS        只有两行：DELTA-NOTES.txt 与 MANIFEST.txt（**含 MANIFEST 自己那一行**）
    <源码树>          app/src、gradle wrapper、scripts、docs、meta、根目录构建文件、
                      dist/ 里的 APK 与 SHA256SUMS.txt

不进包：app/build、build、.gradle、.kotlin、__pycache__（构建产物与缓存）、
local.properties（本机 SDK 路径）、dist/*.zip（避免包套包）、meta/milestones（只以
DELTA-NOTES.txt 的形态出现一次）。

**为什么必须字节可复现**：同样内容打两次得到不同 sha256，「这份包就是那份代码」就无从
证明。`zipfile.write()` 默认把当前时间写进 date_time、把操作系统写进 create_system，
所以这里逐条构造 ZipInfo，固定：

* date_time = (1980, 1, 1, 0, 0, 0)（zip 格式能表示的最早时间，避免 1980 以下被夹紧）
* create_system = 3（Unix）与 external_attr = 0o100644 << 16（固定权限位）
* 文件名按 posix 路径排序；不写目录条目；ZIP_DEFLATED，compresslevel = 9

**不要退化成 `zip -r`**：它每跑一次都不同，且会把目录条目与宿主机权限带进去。
"""

from __future__ import annotations

import argparse
import hashlib
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
EXCLUDE_DIRS = {".gradle", ".kotlin", "build", ".idea", "__pycache__", ".git", "meta/milestones"}
EXCLUDE_FILES = {"local.properties"}
# dist 里只收「交付物」：APK 与摘要。收 zip 会变成包套包。
DIST_KEEP_SUFFIX = {".apk"}
DIST_KEEP_NAME = "SHA256SUMS.txt"

FIXED_DATE_TIME = (1980, 1, 1, 0, 0, 0)
FIXED_CREATE_SYSTEM = 3
FIXED_ATTR = 0o100644 << 16
COMPRESS_LEVEL = 9

DELTA_NAME = "DELTA-NOTES.txt"
MANIFEST_NAME = "MANIFEST.txt"
SUMS_NAME = "SHA256SUMS"


def sha256_of(blob: bytes) -> str:
    return hashlib.sha256(blob).hexdigest()


def collect() -> dict[str, bytes]:
    """收集要进包的文件：posix 相对路径 -> 字节内容。"""
    files: dict[str, bytes] = {}
    for path in sorted(ROOT.rglob("*")):
        if not path.is_file():
            continue
        rel = path.relative_to(ROOT).as_posix()
        parts = rel.split("/")
        if any(part in EXCLUDE_DIRS or "/".join(parts[:i + 1]) in EXCLUDE_DIRS for i, part in enumerate(parts)):
            continue
        if rel in EXCLUDE_FILES:
            continue
        if parts[0] == "dist":
            if path.suffix.lower() not in DIST_KEEP_SUFFIX and path.name != DIST_KEEP_NAME:
                continue
        files[rel] = path.read_bytes()
    return files


def build_manifest(files: dict[str, bytes]) -> bytes:
    lines = [f"{sha256_of(blob)}  {rel}" for rel, blob in sorted(files.items())]
    return ("\n".join(lines) + "\n").encode("utf-8")


def build_sums(delta: bytes, manifest: bytes) -> bytes:
    lines = [
        f"{sha256_of(delta)}  {DELTA_NAME}",
        f"{sha256_of(manifest)}  {MANIFEST_NAME}",
    ]
    return ("\n".join(lines) + "\n").encode("utf-8")


def zipinfo(name: str, size: int) -> zipfile.ZipInfo:
    info = zipfile.ZipInfo(filename=name, date_time=FIXED_DATE_TIME)
    info.compress_type = zipfile.ZIP_DEFLATED
    info.create_system = FIXED_CREATE_SYSTEM
    info.external_attr = FIXED_ATTR
    info.file_size = size
    return info


def write_package(out_path: Path, files: dict[str, bytes], delta: bytes) -> str:
    entries = dict(files)
    entries[DELTA_NAME] = delta
    # MANIFEST 覆盖「除 MANIFEST.txt 与 SHA256SUMS 之外的全部文件」——包括 DELTA-NOTES.txt。
    # verify() 用同一条判据，两边必须一致，否则自检会报「MANIFEST 缺 DELTA-NOTES.txt」。
    manifest = build_manifest(entries)
    sums = build_sums(delta, manifest)
    entries[MANIFEST_NAME] = manifest
    entries[SUMS_NAME] = sums

    out_path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(out_path, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=COMPRESS_LEVEL) as zf:
        for name in sorted(entries):
            blob = entries[name]
            zf.writestr(zipinfo(name, len(blob)), blob)
    return sha256_of(out_path.read_bytes())


def verify(zip_path: Path) -> list[str]:
    """校验包内三条链：SHA256SUMS 的两行、MANIFEST 覆盖其余全部文件。返回问题列表。"""
    problems: list[str] = []
    with zipfile.ZipFile(zip_path) as zf:
        names = zf.namelist()
        if names != sorted(names):
            problems.append("包内条目没有按路径排序")
        if len(names) != len(set(names)):
            problems.append("包内有重复条目")
        if SUMS_NAME not in names or MANIFEST_NAME not in names:
            return ["包里缺 SHA256SUMS 或 MANIFEST.txt"]

        def parse(blob: bytes) -> dict[str, str]:
            result: dict[str, str] = {}
            for line in blob.decode("utf-8").splitlines():
                if not line.strip():
                    continue
                digest, _, name = line.partition("  ")
                result[name] = digest
            return result

        sums = parse(zf.read(SUMS_NAME))
        if set(sums) != {DELTA_NAME, MANIFEST_NAME}:
            problems.append(f"SHA256SUMS 应恰含 {DELTA_NAME} 与 {MANIFEST_NAME}，实际 {sorted(sums)}")
        for name, digest in sums.items():
            if name not in names:
                problems.append(f"SHA256SUMS 引用了包里没有的文件：{name}")
            elif sha256_of(zf.read(name)) != digest:
                problems.append(f"SHA256SUMS 与内容不符：{name}")

        manifest = parse(zf.read(MANIFEST_NAME))
        others = [n for n in names if n not in (MANIFEST_NAME, SUMS_NAME)]
        if set(manifest) != set(others):
            missing = sorted(set(others) - set(manifest))
            extra = sorted(set(manifest) - set(others))
            problems.append(f"MANIFEST 覆盖不一致：缺 {missing[:5]}（{len(missing)} 个），多 {extra[:5]}（{len(extra)} 个）")
        for name in others:
            if sha256_of(zf.read(name)) != manifest.get(name):
                problems.append(f"MANIFEST 与内容不符：{name}")
    return problems


def main() -> int:
    parser = argparse.ArgumentParser(description="打一个字节可复现的里程碑包")
    parser.add_argument("--milestone", help="里程碑名，如 P5")
    parser.add_argument("--out", default="dist", help="输出目录（默认 dist）")
    parser.add_argument("--verify", metavar="ZIP", help="只校验已有的包，不打包")
    args = parser.parse_args()

    if args.verify:
        problems = verify(Path(args.verify))
        for p in problems:
            print(f"  - {p}")
        if problems:
            print(f"FAIL：{len(problems)} 处问题")
            return 1
        print(f"OK：{args.verify} 的三条链一致（排序、SHA256SUMS、MANIFEST）")
        return 0

    if not args.milestone:
        parser.error("需要 --milestone 或 --verify")

    notes = ROOT / "meta" / "milestones" / f"{args.milestone}-DELTA-NOTES.txt"
    if not notes.is_file():
        sys.exit(f"缺少增量说明：{notes.relative_to(ROOT)}（先写它再打包）")

    files = collect()
    out_path = Path(args.out)
    if not out_path.is_absolute():
        out_path = ROOT / out_path
    out_file = out_path / f"shiguang-{args.milestone}.zip"

    digest = write_package(out_file, files, notes.read_bytes())
    print(f"已打包 {out_file}")
    print(f"  文件数 {len(files)}（不含 DELTA-NOTES/MANIFEST/SHA256SUMS）")
    print(f"  字节数 {out_file.stat().st_size}")
    print(f"  sha256 {digest}")

    problems = verify(out_file)
    if problems:
        for p in problems:
            print(f"  - {p}")
        print("FAIL：打包自检未通过")
        return 1
    print("自检 OK：MANIFEST 与 SHA256SUMS 和包内内容一致")
    return 0


if __name__ == "__main__":
    sys.stdout.reconfigure(encoding="utf-8")
    sys.exit(main())

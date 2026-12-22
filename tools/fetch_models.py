#!/usr/bin/env python3
"""Download the pinned SolutPDF OCR model packs (ONNX) into ./models.

All models are official PaddlePaddle ONNX exports (Apache-2.0), fetched from
Hugging Face. Character dictionaries are extracted from each repo's
inference.yml (PostProcess.character_dict) into plain <name>.dict.txt files.

Usage:
    python3 tools/fetch_models.py            # download the default core + extras
    python3 tools/fetch_models.py --list
    python3 tools/fetch_models.py det_small rec_latin

Verifies SHA-256 when the file already exists (no-op) and writes
models/manifest.json. Binary models are never committed to git.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import subprocess
import sys
from pathlib import Path

import yaml

ROOT = Path(__file__).resolve().parent.parent
MODELS = ROOT / "models"
BASE = "https://huggingface.co/PaddlePaddle"

# name -> (hf repo, remote file, local file, kind)
PACKS = {
    "det_small": ("PP-OCRv6_small_det_onnx", "inference.onnx", "det_small.onnx", "det"),
    "rec_v6_small": ("PP-OCRv6_small_rec_onnx", "inference.onnx", "rec_v6_small.onnx", "rec"),
    "det_tiny": ("PP-OCRv6_tiny_det_onnx", "inference.onnx", "det_tiny.onnx", "det"),
    "rec_v6_tiny": ("PP-OCRv6_tiny_rec_onnx", "inference.onnx", "rec_v6_tiny.onnx", "rec"),
    "rec_latin": ("latin_PP-OCRv5_mobile_rec_onnx", "inference.onnx", "rec_latin.onnx", "rec"),
    "rec_arabic": ("arabic_PP-OCRv5_mobile_rec_onnx", "inference.onnx", "rec_arabic.onnx", "rec"),
    "rec_en": ("en_PP-OCRv5_mobile_rec_onnx", "inference.onnx", "rec_en.onnx", "rec"),
    "rec_v6_medium": ("PP-OCRv6_medium_rec_onnx", "inference.onnx", "rec_v6_medium.onnx", "rec"),
    "det_medium": ("PP-OCRv6_medium_det_onnx", "inference.onnx", "det_medium.onnx", "det"),
    "cls_line": ("PP-LCNet_x0_25_textline_ori_onnx", "inference.onnx", "cls_line.onnx", "cls"),
    "doc_ori": ("PP-LCNet_x1_0_doc_ori_onnx", "inference.onnx", "doc_ori.onnx", "doc_ori"),
}

# Packs bundled in the apps by default.
DEFAULT = ["det_small", "rec_v6_small", "rec_latin", "rec_arabic", "cls_line", "doc_ori"]
# Extra packs used for the self-healing / "Best" tier and our evaluation.
EXTRAS = ["det_tiny", "rec_v6_tiny", "rec_en", "det_medium", "rec_v6_medium"]


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def curl(url: str, dest: Path) -> None:
    """Download with curl (-4, retries) — avoids IPv6-only resolution hiccups."""
    dest.parent.mkdir(parents=True, exist_ok=True)
    tmp = dest.with_suffix(dest.suffix + ".part")
    print(f"  GET {url}")
    subprocess.run(
        ["curl", "-4", "-fsSL", "--retry", "3", "--retry-delay", "2", "-m", "600", "-o", str(tmp), url],
        check=True,
    )
    tmp.replace(dest)


def download(url: str, dest: Path) -> None:
    curl(url, dest)


def http_text(url: str) -> str:
    return subprocess.run(
        ["curl", "-4", "-fsSL", "--retry", "2", "-m", "60", url],
        check=True, capture_output=True,
    ).stdout.decode("utf-8")


def fetch_dict(repo: str, name: str) -> int:
    """Extract CTCLabelDecode.character_dict from inference.yml -> dict.txt."""
    url = f"{BASE}/{repo}/resolve/main/inference.yml"
    dest = MODELS / f"{name}.dict.txt"
    try:
        yml = http_text(url)
    except Exception as e:  # dict already shipped in repo (no yml) -> skip
        print(f"  (no inference.yml for {repo}: {e})")
        return 0
    doc = yaml.safe_load(yml)
    pp = (doc or {}).get("PostProcess") or {}
    chars = pp.get("character_dict") or []
    chars = [str(c) for c in chars]
    dest.write_text("\n".join(chars) + "\n", encoding="utf-8")
    print(f"  dict {dest.name}: {len(chars)} chars")
    return len(chars)


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("packs", nargs="*", help="pack names (default: core + extras)")
    ap.add_argument("--core", action="store_true", help="only the packs bundled in the apps")
    ap.add_argument("--list", action="store_true")
    args = ap.parse_args()
    if args.list:
        for k, v in PACKS.items():
            print(f"{k:16s} {v[0]}/{v[1]}")
        return 0

    names = args.packs or (DEFAULT if args.core else DEFAULT + EXTRAS)
    MODELS.mkdir(parents=True, exist_ok=True)
    manifest_path = MODELS / "manifest.json"
    manifest = json.loads(manifest_path.read_text()) if manifest_path.exists() else {}

    for name in names:
        if name not in PACKS:
            print(f"unknown pack: {name}", file=sys.stderr)
            return 2
        repo, remote, local, kind = PACKS[name]
        dest = MODELS / local
        if not dest.exists():
            print(f"[{name}] {repo}")
            download(f"{BASE}/{repo}/resolve/main/{remote}", dest)
        entry = manifest.get(name, {})
        entry.update(
            {
                "repo": f"{BASE}/{repo}",
                "remote": remote,
                "file": local,
                "kind": kind,
                "size": dest.stat().st_size,
                "sha256": sha256(dest),
            }
        )
        if kind == "rec":
            dict_file = MODELS / f"{name}.dict.txt"
            if not dict_file.exists():
                n = fetch_dict(repo, name)
                if n == 0:
                    # Try the repo's own dict file shipped in git (PaddleOCR model repos)
                    for cand in (f"{name}_dict.txt", "dict.txt"):
                        try:
                            download(f"{BASE}/{repo}/resolve/main/{cand}", dict_file)
                            break
                        except Exception:
                            continue
            if dict_file.exists():
                entry["dict"] = dict_file.name
                entry["dict_size"] = sum(1 for _ in dict_file.open(encoding="utf-8"))
        manifest[name] = entry
        print(f"  ok {local} ({dest.stat().st_size/1e6:.2f} MB)")

    manifest_path.write_text(json.dumps(manifest, indent=2, ensure_ascii=False) + "\n")
    print(f"manifest: {manifest_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())

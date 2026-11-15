"""무결성 확인: 정리 당시의 파일 지문(MANIFEST.json, SHA-256)과 현재 파일을 비교합니다.

  python -X utf8 scripts/verify_integrity.py          # 확인
  python -X utf8 scripts/verify_integrity.py --make   # (관리자용) 지문 목록 다시 만들기

대상: whatif/, assets/, tests/, scripts/, examples/, docs/, 최상위 문서.
제외: runtime/(실행 중 쓰는 곳), output/, .git/, 가상환경·편집기 폴더, .env, __pycache__, MANIFEST.json
"""
from __future__ import annotations

import hashlib
import json
import sys
from pathlib import Path

BASE = Path(__file__).resolve().parent.parent
SKIP_TOP = {"runtime", "output", ".git", ".venv", "venv", ".vscode", ".idea"}


def tracked():
    for p in sorted(BASE.rglob("*")):
        if not p.is_file():
            continue
        rel = p.relative_to(BASE).as_posix()
        parts = rel.split("/")
        if parts[0] in SKIP_TOP or "__pycache__" in parts or rel in (".env", "MANIFEST.json"):
            continue
        yield rel, p


def sha(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


if __name__ == "__main__":
    man = BASE / "MANIFEST.json"
    if "--make" in sys.argv:
        files = {rel: sha(p) for rel, p in tracked()}
        man.write_text(json.dumps({"source": "ai_prototype v3.2", "files": files},
                                  ensure_ascii=False, indent=1), encoding="utf-8")
        print(f"MANIFEST: {len(files)} files")
        sys.exit(0)
    m = json.loads(man.read_text(encoding="utf-8"))["files"]
    cur = dict(tracked())
    changed = [r for r in m if r in cur and sha(cur[r]) != m[r]]
    missing = [r for r in m if r not in cur]
    extra = [r for r in cur if r not in m]
    ok = not (changed or missing)
    out = {"ok": ok, "checked": len(m), "changed": changed, "missing": missing, "extra_untracked": extra[:20]}
    lg = [r for r in missing if r.startswith("assets/data/lgu_")]
    if lg:   # private LG aggregates are not in git: tell the user how to get them instead of a bare "missing"
        out["note"] = (f"LG 집계 파일 {len(lg)}개가 없습니다. git에 올리지 않는 비공개 파일이니 담당자에게 받아 assets/data/ 에 "
                       "넣으세요. 받은 파일이 맞는지는 이 명령을 다시 실행하면 확인됩니다(지문 비교).")
    print(json.dumps(out, ensure_ascii=False, indent=1))
    sys.exit(0 if ok else 1)

"""Writes each kit's public API, read from its source and doc comments, to api/kits/<language>.json, which
the developer site builds its API pages from.

Usage: python3 tools/kit_api [--check] [c] [rust] [kotlin]    all three when none is named

With --check, writes nothing and fails when a file is not what the source makes. Fails on a public symbol
without a doc comment, and on a dead link in a Rust one.

c needs only Python. rust needs the toolchain rust.py pins, with wasm32-unknown-unknown.
kotlin runs Gradle.
"""
import argparse
import subprocess
import sys
from pathlib import Path

import c
import kotlin
import model
import rust

ROOT = Path(__file__).resolve().parents[2]
READERS = {"c": c.read, "rust": rust.read, "kotlin": kotlin.read}


def main():
    parser = argparse.ArgumentParser(prog="kit_api", description="Writes each kit's public API to api/kits/.")
    parser.add_argument("--check", action="store_true", help="fail when a file is out of date instead of writing it")
    parser.add_argument("language", nargs="*", help="c, rust, or kotlin; all three when none is named")
    args = parser.parse_args()
    unknown = set(args.language) - set(READERS)
    if unknown:
        parser.error(f"unknown language {', '.join(sorted(unknown))}")
    failed = False
    for language in args.language or READERS:
        try:
            api, problems = READERS[language](ROOT)
        except subprocess.CalledProcessError as error:
            print(f"{language}: {' '.join(error.cmd)} failed", file=sys.stderr)
            failed = True
            continue
        path = ROOT / "api" / "kits" / f"{language}.json"
        committed = path.read_text() if path.exists() else None
        released = model.last_release(ROOT, path.relative_to(ROOT).as_posix())
        version = model.kit_version(ROOT)
        new = model.set_since(api, model.parse(released or committed), version)
        # 1.1.0 was released without these files, so nothing later would correct a symbol wrongly said to be in it.
        if new and not released and model.is_released(ROOT, version):
            problems.append(f"{', '.join(new)}: new since {version}, which is released; raise the kit version first")
        text = model.dump(api)
        if args.check and text != committed:
            problems.append(f"{path.relative_to(ROOT)} is out of date: run python3 tools/kit_api {language}")
        for problem in problems:
            print(f"{language}: {problem}", file=sys.stderr)
        if problems:
            failed = True
        elif not args.check:
            path.parent.mkdir(exist_ok=True)
            path.write_text(text)
        print(f"{language}: {sum(1 for _ in model.items(api))} symbols")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main())

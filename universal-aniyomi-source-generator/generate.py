#!/usr/bin/env python3
"""Generate one Yuzono-compatible multi-source Aniyomi extension from URLs."""
from __future__ import annotations
import argparse
import re
import sys
from pathlib import Path
from urllib.parse import urlsplit, urlunsplit

ROOT = Path(__file__).resolve().parent
TEMPLATE = ROOT / "templates" / "UniversalAnimeSource.kt"
MODULE = "universalsource"


def normalize_url(raw: str) -> str:
    raw = raw.strip()
    if not raw or raw.startswith("#"):
        return ""
    if not re.match(r"^https?://", raw, re.I):
        raw = "https://" + raw
    parts = urlsplit(raw)
    if not parts.hostname:
        raise ValueError(f"Invalid website URL: {raw}")
    if parts.scheme not in ("http", "https"):
        raise ValueError(f"Only HTTP/HTTPS URLs are supported: {raw}")
    # A source base URL should be the site's origin, not a specific anime page.
    path = parts.path if parts.path else ""
    return urlunsplit((parts.scheme.lower(), parts.netloc.lower(), path.rstrip("/"), "", ""))


def display_name(url: str, used: set[str]) -> str:
    host = urlsplit(url).hostname or "Website"
    label = host.removeprefix("www.").split(".")[0]
    label = re.sub(r"[^A-Za-z0-9]+", " ", label).strip().title() or "Website"
    candidate = label
    n = 2
    while candidate.casefold() in used:
        candidate = f"{label} {n}"
        n += 1
    used.add(candidate.casefold())
    return candidate


def main() -> int:
    parser = argparse.ArgumentParser(description="Generate an Aniyomi multi-source extension from website URLs")
    parser.add_argument("--sites", default=str(ROOT / "sites.txt"), help="Text file containing one URL per line")
    parser.add_argument("--repo", required=True, help="Path to a checkout of yuzono/anime-extensions")
    args = parser.parse_args()

    sites_file = Path(args.sites).expanduser().resolve()
    repo = Path(args.repo).expanduser().resolve()
    if not sites_file.is_file():
        print(f"Missing URL list: {sites_file}", file=sys.stderr)
        return 2
    if not (repo / "gradlew").is_file() or not (repo / "settings.gradle.kts").is_file():
        print("--repo must point to the root of a Yuzono anime-extensions checkout.", file=sys.stderr)
        return 2

    urls, seen = [], set()
    for line_no, line in enumerate(sites_file.read_text(encoding="utf-8").splitlines(), 1):
        try:
            url = normalize_url(line)
        except ValueError as exc:
            print(f"{sites_file}:{line_no}: {exc}", file=sys.stderr)
            return 2
        if url and url not in seen:
            urls.append(url)
            seen.add(url)
    if not urls:
        print("No website URLs found. Add one URL per line to sites.txt.", file=sys.stderr)
        return 2

    module = repo / "src" / "all" / MODULE
    source_dir = module / "src" / "eu" / "kanade" / "tachiyomi" / "animeextension" / "all" / MODULE
    source_dir.mkdir(parents=True, exist_ok=True)
    used_names: set[str] = set()
    blocks = []
    for url in urls:
        name = display_name(url, used_names)
        escaped_name = name.replace('\\', '\\\\').replace('"', '\\"')
        escaped_url = url.replace('\\', '\\\\').replace('"', '\\"')
        blocks.append(f'''    source {{\n        name = "{escaped_name}"\n        lang = "en"\n        baseUrl = "{escaped_url}"\n    }}''')

    build_file = f'''import io.github.keiyoushi.gradle.api.ContentWarning\n\nplugins {{\n    alias(kei.plugins.extension)\n}}\n\nyuzono {{\n    name = "Universal Anime Sources"\n    versionCode = 1\n    contentWarning = ContentWarning.MIXED\n    libVersion = "14"\n\n{chr(10).join(blocks)}\n}}\n'''
    (module / "build.gradle.kts").write_text(build_file, encoding="utf-8")
    (source_dir / "UniversalAnimeSource.kt").write_text(TEMPLATE.read_text(encoding="utf-8"), encoding="utf-8")
    print(f"Generated {len(urls)} source(s) in: {module}")
    print("Next: build :src:all:universalsource:assembleRelease")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())

#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Fetch every raw source the app is built from, into tools/raw/.

Standard library only (urllib). Run once, then run prepare_data.py.

    python3 tools/download_sources.py            # everything
    python3 tools/download_sources.py --tafsir   # only the six tafsirs

Every URL is pinned to a tag or a commit, so a rebuild months later pulls the
same bytes. The sources and their licences are listed in README.md.
"""

import argparse
import hashlib
import json
import os
import sys
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor

HERE = os.path.dirname(os.path.abspath(__file__))
RAW = os.path.join(HERE, "raw")

# quran-ws/quran-tajweed, tag v0.5.0 (commit 839ffe0e3ddb7a86f5609b4fda5f7a7dbfb95885)
TAJWEED = "https://raw.githubusercontent.com/quran-ws/quran-tajweed/v0.5.0"
# quran-ws/quran-text, commit c35385e48f8a140ae24d1ecca375b29631d08334
TEXT = "https://raw.githubusercontent.com/quran-ws/quran-text/c35385e48f8a140ae24d1ecca375b29631d08334"
# spa5k/tafsir_api, release v1.4.1 (jsDelivr serves the exact tag)
TAFSIR = "https://cdn.jsdelivr.net/gh/spa5k/tafsir_api@v1.4.1/tafsir"

FILES = [
    ("edition-uthmani-hafs.json", TAJWEED + "/editions/uthmani-hafs.json"),
    ("tajweed-annotations.json", TAJWEED + "/packages/annotations/uthmani-hafs.json"),
    ("tajweed-rules.json", TAJWEED + "/packages/rules/rules.json"),
    ("tajweed-scheme-qurancom.json", TAJWEED + "/packages/schemes/qurancom.json"),
    ("mushaf-hafs.json", TEXT + "/data/mushaf/hafs.json"),
    ("UthmanicHafs-v-3.0.ttf", TEXT + "/data/fonts/UthmanicHafs-v-3.0.ttf"),
]

# The font digest declared by mushaf-hafs.json; the file is rejected if it differs.
FONT_SHA256 = "5c47602425fb4190327ab9e1a2e8ed2f53dceaf595d8ccc29ac32b8b209ad398"

# slug on the tafsir API -> id used inside the app
TAFSIRS = [
    ("ibn-kathir", "ar-tafsir-ibn-kathir"),
    ("tabari", "ar-tafsir-al-tabari"),
    ("qurtubi", "ar-tafseer-al-qurtubi"),
    ("saadi", "ar-tafsir-as-saadi"),
    ("muyassar", "ar-tafsir-muyassar"),
    ("baghawi", "ar-tafsir-al-baghawi"),
]

UA = "QuranReader/1.0 (+https://github.com/quran-ws/quran-tajweed)"


def fetch(url, path, retries=3):
    if os.path.exists(path) and os.path.getsize(path) > 0:
        return "kept", path
    tmp = path + ".part"
    last = None
    for _ in range(retries):
        try:
            req = urllib.request.Request(url, headers={"User-Agent": UA})
            with urllib.request.urlopen(req, timeout=60) as r:
                data = r.read()
            if not data:
                raise ValueError("empty response")
            with open(tmp, "wb") as f:
                f.write(data)
            os.replace(tmp, path)
            return "ok", path
        except (urllib.error.URLError, ValueError, OSError) as e:  # noqa: PERF203
            last = e
    raise SystemExit("failed to download %s\n  %s" % (url, last))


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--tafsir", action="store_true", help="download only the tafsir files")
    ap.add_argument("--skip-tafsir", action="store_true", help="download everything but the tafsir files")
    args = ap.parse_args()

    os.makedirs(RAW, exist_ok=True)

    if not args.tafsir:
        for name, url in FILES:
            status, path = fetch(url, os.path.join(RAW, name))
            print("%-4s %-32s %8d  %s" % (status, name, os.path.getsize(path), sha256(path)[:16]))

        font = os.path.join(RAW, "UthmanicHafs-v-3.0.ttf")
        if sha256(font) != FONT_SHA256:
            raise SystemExit("font digest does not match the one declared in mushaf-hafs.json")
        print("font digest matches mushaf-hafs.json")

    if not args.skip_tafsir:
        jobs = []
        for app_id, slug in TAFSIRS:
            d = os.path.join(RAW, "tafsir", slug)
            os.makedirs(d, exist_ok=True)
            for sura in range(1, 115):
                jobs.append((TAFSIR + "/%s/%d.json" % (slug, sura), os.path.join(d, "%d.json" % sura)))

        def run(job):
            url, path = job
            fetch(url, path)
            return path

        with ThreadPoolExecutor(max_workers=8) as ex:
            done = 0
            for _ in ex.map(run, jobs):
                done += 1
                if done % 57 == 0 or done == len(jobs):
                    sys.stdout.write("\rtafsir files: %d/%d" % (done, len(jobs)))
                    sys.stdout.flush()
        print()

        for app_id, slug in TAFSIRS:
            d = os.path.join(RAW, "tafsir", slug)
            n = len([f for f in os.listdir(d) if f.endswith(".json")])
            print("%-12s %3d sura files" % (app_id, n))

    print("\nraw sources are in %s" % RAW)


if __name__ == "__main__":
    main()

#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Build the app's bundled data from tools/raw/.

Outputs, all inside the Android module:

    app/src/main/assets/seed/suras.jsonl.gz           114 rows
    app/src/main/assets/seed/ayahs.jsonl.gz          6236 rows (text + tajweed segments)
    app/src/main/assets/seed/tajweed_classes.jsonl.gz  17 rows (legend + colours)
    app/src/main/assets/seed/tafsir_sources.jsonl.gz    6 rows
    app/src/main/assets/tafsir/<source>/<sura>.jsonl.gz  tafsir text, one pack per sura
    app/src/main/res/font/uthmanic_hafs.ttf           KFGQPC Hafs font

Room creates the schema; the seeder in the app reads these files once, on the
first launch, and inserts the rows. Nothing here needs the Android SDK.

    python3 tools/prepare_data.py
    python3 tools/prepare_data.py --skip-tafsir     # text and tajweed only
"""

import argparse
import bisect
import gzip
import io
import json
import os
import shutil
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(HERE)
RAW = os.path.join(HERE, "raw")
MAIN = os.path.join(ROOT, "app", "src", "main")
ASSETS = os.path.join(MAIN, "assets")
FONT_OUT = os.path.join(MAIN, "res", "font", "uthmanic_hafs.ttf")

# tafsir id used by the app -> (arabic name, english name, author, directory in raw/)
TAFSIR_SOURCES = [
    ("ibn-kathir", "تفسير ابن كثير", "Tafsir Ibn Kathir", "ابن كثير الدمشقي", "ar-tafsir-ibn-kathir"),
    ("tabari", "جامع البيان (الطبري)", "Tafsir al-Tabari", "ابن جرير الطبري", "ar-tafsir-al-tabari"),
    ("qurtubi", "الجامع لأحكام القرآن (القرطبي)", "Tafsir al-Qurtubi", "أبو عبد الله القرطبي", "ar-tafseer-al-qurtubi"),
    ("saadi", "تيسير الكريم الرحمن (السعدي)", "Tafsir al-Saadi", "عبد الرحمن بن ناصر السعدي", "ar-tafsir-as-saadi"),
    ("muyassar", "التفسير الميسر", "Al-Muyassar", "نخبة من العلماء", "ar-tafsir-muyassar"),
    ("baghawi", "معالم التنزيل (البغوي)", "Tafsir al-Baghawi", "أبو محمد الحسين البغوي", "ar-tafsir-al-baghawi"),
]

problems = []


def note(msg):
    problems.append(msg)


def load(name):
    path = os.path.join(RAW, name)
    if not os.path.exists(path):
        raise SystemExit("missing %s — run tools/download_sources.py first" % path)
    with open(path, "r", encoding="utf-8") as f:
        return json.load(f)


def gz_lines(path, rows):
    buf = io.BytesIO()
    with gzip.GzipFile(fileobj=buf, mode="wb", compresslevel=9, mtime=0) as g:
        for row in rows:
            g.write(json.dumps(row, ensure_ascii=False, separators=(",", ":")).encode("utf-8"))
            g.write(b"\n")
    data = buf.getvalue()
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(data)
    return len(data)


# --------------------------------------------------------------------------- #
# rule -> colour class
# --------------------------------------------------------------------------- #

def build_rule_class_map(rules_doc, scheme):
    """Return {ruleId: classId}, where classId is the scheme class priority."""
    class_by_hukum = {}
    class_by_rule = {}
    for c in scheme["classes"]:
        for h in c.get("hukums", []):
            class_by_hukum.setdefault(h, c["priority"])
        for r in c.get("rules", []):
            class_by_rule.setdefault(r, c["priority"])

    hukum_of = {r["id"]: r.get("hukum") for r in rules_doc["rules"]}
    uncoloured = set(scheme.get("uncoloured", []))

    out = {}
    unmapped = []
    for rule_id, hukum in hukum_of.items():
        if rule_id in class_by_rule:
            out[rule_id] = class_by_rule[rule_id]
        elif hukum in class_by_hukum:
            out[rule_id] = class_by_hukum[hukum]
        elif hukum in uncoloured:
            continue
        else:
            unmapped.append(rule_id)
    if unmapped:
        note("%d rules are neither coloured nor declared uncoloured: %s" % (len(unmapped), unmapped[:8]))
    return out


def disjoint_segments(spans, text_len):
    """Cut overlapping spans into non-overlapping segments, strongest rule wins.

    spans: [(start, end, classId, priority)]. Returns [(start, end, classId)]
    sorted by start, with neighbouring equal classes merged. The app can then
    paint each segment blindly, with no overlap logic in Kotlin.
    """
    if not spans:
        return []
    points = {0, text_len}
    for s, e, _, _ in spans:
        points.add(s)
        points.add(e)
    points = sorted(p for p in points if 0 <= p <= text_len)

    out = []
    for a, b in zip(points, points[1:]):
        if b <= a:
            continue
        best = None
        for s, e, cls, prio in spans:
            if s <= a and b <= e and (best is None or prio < best[1]):
                best = (cls, prio)
        if best is not None:
            out.append((a, b, best[0]))

    merged = []
    for seg in out:
        if merged and merged[-1][2] == seg[2] and merged[-1][1] == seg[0]:
            merged[-1] = (merged[-1][0], seg[1], seg[2])
        else:
            merged.append(seg)
    return merged


# --------------------------------------------------------------------------- #

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--skip-tafsir", action="store_true", help="do not rebuild the tafsir packs")
    args = ap.parse_args()

    edition = load("edition-uthmani-hafs.json")["ayahs"]
    annotations = load("tajweed-annotations.json")
    rules_doc = load("tajweed-rules.json")
    scheme = load("tajweed-scheme-qurancom.json")
    mushaf = load("mushaf-hafs.json")

    if annotations["corpusVersion"] != scheme["corpusVersion"]:
        raise SystemExit("annotations and scheme are from different corpus versions")
    if annotations["edition"]["ayahCount"] != 6236:
        raise SystemExit("unexpected ayah count in the annotations")

    rule_class = build_rule_class_map(rules_doc, scheme)

    # ---- navigation metadata, from the mushaf word index -------------------
    suras = mushaf["surahs"]
    word_starts = mushaf["ayah_starts"] + [len(mushaf["words"])]
    if len(word_starts) - 1 != 6236 or sum(s["ayah_count"] for s in suras) != 6236:
        raise SystemExit("ayah numbering in mushaf-hafs.json is not the expected 6236")

    page_starts = mushaf["page_starts"]
    juz_starts = mushaf["juz_starts"]
    hizb_starts = mushaf["hizb_starts"]
    rub_starts = mushaf["rubu_al_hizb_starts"]
    if (len(page_starts), len(juz_starts), len(hizb_starts), len(rub_starts)) != (604, 30, 60, 240):
        raise SystemExit("unexpected division counts in mushaf-hafs.json")

    mark_types = mushaf["mark_types"]
    sajda_types = {i for i, m in enumerate(mark_types) if m["kind"].startswith("sajdah")}
    sajda_words = [w for w, t in mushaf["marks"] if t in sajda_types]
    sajda_ayah_index = {bisect.bisect_right(mushaf["ayah_starts"], w) - 1 for w in sajda_words}

    # ---- per-ayah rows -----------------------------------------------------
    sura_rows = []
    ayah_rows = []
    global_id = 0
    seg_total = 0
    span_total = 0
    ayahs_without_spans = []
    bad_spans = 0

    for s in suras:
        first_id = global_id + 1
        sura_rows.append([
            s["number"], s["name_ar"], s["name_en"], s["ayah_count"],
            s["revelation"], 1 if s["has_basmalah"] else 0, first_id,
        ])
        for a in range(1, s["ayah_count"] + 1):
            key = "%d:%d" % (s["number"], a)
            text = edition.get(key)
            if text is None:
                raise SystemExit("ayah %s is missing from the edition" % key)
            text = text.strip()
            text_len = len(text)  # python counts code points, same as the offsets

            wi = word_starts[global_id]
            page = bisect.bisect_right(page_starts, wi)
            juz = bisect.bisect_right(juz_starts, wi)
            hizb = bisect.bisect_right(hizb_starts, wi)
            rub = bisect.bisect_right(rub_starts, wi)

            spans = []
            for sp in annotations["spans"].get(key, []):
                start, end, rule_idx = sp[0], sp[1], sp[2]
                if len(sp) == 5:
                    start, end = sp[3], sp[4]
                rule_id = annotations["ruleIds"][rule_idx]
                cls = rule_class.get(rule_id)
                if cls is None:
                    continue
                if not (0 <= start < end <= text_len):
                    bad_spans += 1
                    continue
                spans.append((start, end, cls, cls))
                span_total += 1

            if not spans:
                ayahs_without_spans.append(key)

            segments = disjoint_segments(spans, text_len)
            seg_total += len(segments)
            packed = ";".join("%d,%d,%d" % seg for seg in segments)

            ayah_rows.append([
                global_id + 1, s["number"], a, juz, hizb, rub, page,
                1 if global_id in sajda_ayah_index else 0,
                packed, text,
            ])
            global_id += 1

    if bad_spans:
        raise SystemExit("%d tajweed spans fall outside their ayah text" % bad_spans)
    if len(ayah_rows) != 6236:
        raise SystemExit("expected 6236 ayahs, built %d" % len(ayah_rows))
    if len({r[0] for r in ayah_rows}) != 6236:
        raise SystemExit("duplicate ayah ids")

    class_rows = [[c["priority"], c["label"]["ar"], c["label"]["en"], c["color"], c["priority"]]
                  for c in sorted(scheme["classes"], key=lambda c: c["priority"])]

    source_rows = [[sid, name_ar, name_en, author, i]
                   for i, (sid, name_ar, name_en, author, _) in enumerate(TAFSIR_SOURCES)]

    sizes = {}
    sizes["suras"] = gz_lines(os.path.join(ASSETS, "seed", "suras.jsonl.gz"), sura_rows)
    sizes["ayahs"] = gz_lines(os.path.join(ASSETS, "seed", "ayahs.jsonl.gz"), ayah_rows)
    sizes["tajweed_classes"] = gz_lines(os.path.join(ASSETS, "seed", "tajweed_classes.jsonl.gz"), class_rows)
    sizes["tafsir_sources"] = gz_lines(os.path.join(ASSETS, "seed", "tafsir_sources.jsonl.gz"), source_rows)

    os.makedirs(os.path.dirname(FONT_OUT), exist_ok=True)
    shutil.copyfile(os.path.join(RAW, "UthmanicHafs-v-3.0.ttf"), FONT_OUT)

    # ---- tafsir packs ------------------------------------------------------
    tafsir_bytes = 0
    if not args.skip_tafsir:
        for sid, _, _, _, slug in TAFSIR_SOURCES:
            src_dir = os.path.join(RAW, "tafsir", slug)
            out_dir = os.path.join(ASSETS, "tafsir", sid)
            if not os.path.isdir(src_dir):
                note("tafsir source missing, skipped: %s" % slug)
                continue
            got = 0
            for sura in range(1, 115):
                path = os.path.join(src_dir, "%d.json" % sura)
                rows = []
                if os.path.exists(path):
                    with open(path, "r", encoding="utf-8") as f:
                        try:
                            items = json.load(f)
                        except ValueError:
                            note("unreadable tafsir file: %s" % path)
                            items = []
                    for it in items:
                        txt = (it.get("text") or "").strip()
                        if txt and it.get("surah") == sura:
                            rows.append([it["ayah"], txt])
                got += len(rows)
                tafsir_bytes += gz_lines(os.path.join(out_dir, "%d.jsonl.gz" % sura), rows)
            if got < 6236:
                note("%s: %d of 6236 ayahs have text" % (sid, got))

    # ---- report -----------------------------------------------------------
    print("suras                %d" % len(sura_rows))
    print("ayahs                %d" % len(ayah_rows))
    print("tajweed spans        %d (kept) -> %d disjoint segments" % (span_total, seg_total))
    print("ayahs with no rule   %d %s" % (len(ayahs_without_spans), ayahs_without_spans[:4]))
    print("colour classes       %d" % len(class_rows))
    print("sajda ayahs          %d" % len(sajda_ayah_index))
    print("seed sizes           " + ", ".join("%s %.1f MB" % (k, v / 1e6) for k, v in sizes.items()))
    print("tafsir packs         %.1f MB" % (tafsir_bytes / 1e6))
    print("font                 %s" % FONT_OUT)
    if problems:
        print("\nnotes:")
        for p in problems:
            print("  - " + p)
    print("\ndone")


if __name__ == "__main__":
    main()

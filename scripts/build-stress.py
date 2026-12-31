#!/usr/bin/env python3
"""Makes stress.bin, the Ukrainian stress dictionary of the app. Not needed to build the app.

Usage: build-stress.py ENGLISH_WIKTIONARY.jsonl STRESS_LOOKUP.csv.gz OUT
1. kaikki.org-dictionary-Ukrainian.jsonl from https://kaikki.org/dictionary/Ukrainian/ (English Wiktionary, CC BY-SA 4.0)
2. stress_lookup.csv.gz from the release data-v4 of https://github.com/vacuum-in/accentuk-api. Only the rows of the
   Ukrainian Wiktionary (CC BY-SA 4.0) are read: the others come from a dictionary without a free licence.
The result is under CC BY-SA 4.0 as well. Its format is described in StressDictionary.kt.
"""
import collections
import csv
import gzip
import json
import re
import struct
import sys
import unicodedata

ACUTE = "\u0301"
VOWELS = "аеєиіїоуюя"
WORD = re.compile(r"[а-щьюяєіїґ]+(?:'[а-щьюяєіїґ]+)*")
WIKTIONARY_RANK = "5"
SMALL_WORDS = {"adv", "conj", "det", "intj", "num", "particle", "prep", "pron"}
# After a preposition the stress of these moves, see UkrainianReading.kt.
FIXED = {"мене": 2, "тебе": 2, "себе": 2, "його": 2, "того": 2, "цього": 2, "кого": 2, "чого": 2, "всього": 2, "усього": 3, "тому": 2, "цьому": 2, "чому": 2}


def parse(form):
    """"Вода́" -> ("вода", 2); None when the stress is missing, double or not needed."""
    form = unicodedata.normalize("NFC", form.lower().replace("’", "'").replace("ʼ", "'"))
    plain = form.replace(ACUTE, "")
    if form.count(ACUTE) != 1 or not WORD.fullmatch(plain) or sum(c in VOWELS for c in plain) < 2:
        return None
    before = form[:form.index(ACUTE)]
    return (plain, sum(c in VOWELS for c in before)) if before and before[-1] in VOWELS else None


def english(path):
    """Votes for every stress of a word, by the kind of the entry: from one to three for each grammatical form."""
    kinds = [collections.defaultdict(collections.Counter) for _ in range(3)]
    with open(path, encoding="utf-8") as lines:
        for line in lines:
            entry = json.loads(line)
            seen = set()
            for form in entry.get("forms", []):
                word = parse(form["form"])
                tags = frozenset(form.get("tags", [])) - {"imperfective", "perfective"}
                # The short infinitive is rare and looks like another form: "дивиться".
                if not word or word[0] in FIXED or "infinitive" in tags and word[0].endswith(("ть", "ться")):
                    continue
                # Of equal variants, "ко́штувати" and "кошту́вати", the first one is enough.
                cell = word[0], tags - {"canonical"}
                if cell in seen:
                    continue
                seen.add(cell)
                kind = 2 if entry["pos"] == "name" else 0 if entry["pos"] in SMALL_WORDS and "canonical" in tags else 1
                # The tables come from a checked template, the headings are typed by hand.
                kinds[kind][word[0]][word[1]] += 3 if "source" in form else 1
    return kinds


def ukrainian(path):
    found = collections.defaultdict(set)
    with gzip.open(path, "rt", encoding="utf-8") as rows:
        for row in csv.DictReader(rows):
            word = parse(row["stressed_form"]) if row["source_rank"] == WIKTIONARY_RANK else None
            if word:
                found[word[0]].add(word[1])
    return found


def fnv(word):
    value = 0xCBF29CE484222325
    for byte in word.encode():
        value = (value ^ byte) * 0x100000001B3 & 0xFFFFFFFFFFFFFFFF
    return value


def choose(votes, others):
    """"За́мок" is a castle and "замо́к" a lock: without the meaning no mark is better than a wrong one."""
    ranked = votes.most_common()
    if len(ranked) == 1 or ranked[0][1] >= 3 * ranked[1][1]:
        return ranked[0][0]
    common = votes.keys() & others
    return next(iter(common)) if len(common) == 1 else None


def main():
    small, words, names = english(sys.argv[1])
    second = ukrainian(sys.argv[2])
    chosen, unclear = dict(FIXED), 0
    for word in (small.keys() | words.keys() | names.keys() | second.keys()) - FIXED.keys():
        votes = small.get(word) or words.get(word) or names.get(word)
        if votes:
            vowel = choose(votes, names.get(word, {}).keys() or second.get(word, set()))
        else:
            vowel = next(iter(second[word])) if len(second[word]) == 1 else None
        if vowel:
            chosen[word] = vowel
        else:
            unclear += 1
    records = sorted(fnv(word) & ~0xFF | vowel for word, vowel in chosen.items())
    assert len({r >> 8 for r in records}) == len(records)
    with open(sys.argv[3], "wb") as out:
        out.write(struct.pack(f"<{len(records)}Q", *records))
    print(f"{len(records)} words, {unclear} left out as unclear")


main()

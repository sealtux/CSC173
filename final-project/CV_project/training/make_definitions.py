"""
Builds definitions.csv for the Android app: one short WordNet meaning for every word
in the CEFR-J + Octanove lists (so the app can show meanings offline).

One-time setup (in the project venv):
    pip install nltk
    python -m nltk.downloader wordnet

Run from the project folder:
    python make_definitions.py
Output:
    datasets/words/definitions.csv   (columns: word, pos, definition)
"""
import csv
from pathlib import Path

from nltk.corpus import wordnet as wn

WORD_FILES = [
    "datasets/words/cefrj-vocabulary-profile-1.5.csv",
    "datasets/words/octanove-vocabulary-profile-c1c2-1.0.csv",
]
OUT = Path("datasets/words/definitions.csv")

# CEFR-J part-of-speech names → WordNet's
POS_MAP = {"noun": wn.NOUN, "verb": wn.VERB, "adjective": wn.ADJ, "adverb": wn.ADV}


def first_definition(word, pos_name):
    """Most common meaning of the word, preferring the part of speech the word list gives."""
    pos = POS_MAP.get(pos_name.strip().lower())
    synsets = wn.synsets(word, pos=pos) if pos else []
    if not synsets:                                  # wrong/unknown POS → try any POS
        synsets = wn.synsets(word)
    if not synsets:
        return None, None
    s = synsets[0]                                   # WordNet lists the most common sense first
    return s.pos(), s.definition()


def main():
    seen, rows, missing = set(), [], 0
    for path in WORD_FILES:
        with open(path, newline="", encoding="utf-8-sig") as fh:
            for row in csv.DictReader(fh):
                for form in row["headword"].split("/"):
                    word = form.strip().lower()
                    if not word or " " in word or word in seen:
                        continue
                    seen.add(word)
                    pos, definition = first_definition(word, row.get("pos", ""))
                    if definition:
                        rows.append({"word": word, "pos": pos, "definition": definition})
                    else:
                        missing += 1

    with open(OUT, "w", newline="", encoding="utf-8") as fh:
        writer = csv.DictWriter(fh, fieldnames=["word", "pos", "definition"])
        writer.writeheader()
        writer.writerows(rows)

    size_kb = OUT.stat().st_size / 1024
    print(f"Saved {len(rows)} definitions to {OUT} ({size_kb:.0f} KB)")
    print(f"No WordNet entry for {missing} words (mostly function words like 'the', 'of')")
    for w in ["formidable", "adversary", "tyrant", "agility"]:
        hit = next((r for r in rows if r["word"] == w), None)
        if hit:
            print(f"  {w}: {hit['definition']}")


if __name__ == "__main__":
    main()
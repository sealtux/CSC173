"""
Manhwa Hard-Word Detector — Phase 3 prototype, step c: CEFR-J word check

Takes the OCR text of one region and returns the words above the reader's level.

  1. Split text into words, lowercase them
  2. Look each word up in CEFR-J (+ Octanove C1/C2 for advanced words)
  3. If not found, try its base form:  running -> run, stories -> story, went -> go
  4. If still not found, try fixing a likely OCR mistake:  stpength -> strength
     (same length, 1-2 letters off, and only typical OCR mix-ups like p/r or h/n —
      so names like "Aiden" and real words missing from the lists are left alone)
  5. Words still not found (names, made-up words, garbage) are skipped

Quick test on its own (from the project folder):
    python words.py "The STPENGTH of his INTELLECTUAL ambitions was overwhelming" --level B1
"""
import argparse
import csv
import re
from collections import defaultdict

LEVELS = ["A1", "A2", "B1", "B2", "C1", "C2"]
RANK = {lvl: i for i, lvl in enumerate(LEVELS)}

WORD_FILES = [
    "datasets/words/cefrj-vocabulary-profile-1.5.csv",           # A1–B2
    "datasets/words/octanove-vocabulary-profile-c1c2-1.0.csv",   # C1–C2
]

FUZZY_MIN_LEN = 5   # don't "correct" short words (hame -> name? game? home?) — too ambiguous

# Letter pairs OCR commonly mixes up in comic fonts. The OCR fix may only swap letters
# that form one of these pairs — so "stpength" -> "strength" (p/r) is allowed, but
# "insolent" -> "indolent" (s/d) is not: that word was read fine, it just isn't in the lists.
OCR_CONFUSIONS = {frozenset(p) for p in [
    "rp", "nh", "il", "lt", "ij", "ce", "co", "eo", "ao", "uv", "vy",
    "mn", "bh", "ft", "gq", "cg", "dc", "kx", "un",
]}

# common irregular forms the suffix rules can't handle
IRREGULAR = {
    "was": "be", "were": "be", "is": "be", "are": "be", "am": "be", "been": "be",
    "has": "have", "had": "have", "did": "do", "does": "do", "done": "do",
    "went": "go", "gone": "go", "saw": "see", "seen": "see", "came": "come",
    "took": "take", "taken": "take", "got": "get", "gotten": "get", "made": "make",
    "knew": "know", "known": "know", "thought": "think", "told": "tell", "said": "say",
    "found": "find", "gave": "give", "given": "give", "felt": "feel", "left": "leave",
    "kept": "keep", "brought": "bring", "bought": "buy", "caught": "catch",
    "fought": "fight", "taught": "teach", "ran": "run", "began": "begin", "begun": "begin",
    "wrote": "write", "written": "write", "spoke": "speak", "spoken": "speak",
    "broke": "break", "broken": "break", "chose": "choose", "chosen": "choose",
    "fell": "fall", "fallen": "fall", "held": "hold", "stood": "stand",
    "understood": "understand", "lost": "lose", "met": "meet", "paid": "pay",
    "sent": "send", "spent": "spend", "built": "build", "slept": "sleep", "won": "win",
    "ate": "eat", "eaten": "eat", "drank": "drink", "drove": "drive", "flew": "fly",
    "forgot": "forget", "forgotten": "forget", "hid": "hide", "hidden": "hide",
    "rode": "ride", "rose": "rise", "risen": "rise", "shook": "shake", "stole": "steal",
    "stolen": "steal", "threw": "throw", "thrown": "throw", "woke": "wake", "wore": "wear",
    "sang": "sing", "swam": "swim", "struck": "strike", "bound": "bind", "slain": "slay",
    "men": "man", "women": "woman", "children": "child", "feet": "foot", "teeth": "tooth",
    "mice": "mouse", "better": "good", "best": "good", "worse": "bad", "worst": "bad",
}

# (suffix, replacement) tried in order: stories->story, making->make, played->play ...
SUFFIX_RULES = [
    ("ies", "y"), ("ied", "y"), ("ier", "y"), ("iest", "y"),
    ("es", ""), ("s", ""),
    ("ing", ""), ("ing", "e"),
    ("ed", ""), ("ed", "e"),
    ("est", ""), ("est", "e"), ("er", ""), ("er", "e"),
    ("ly", ""),
]


def load_vocab(files=WORD_FILES):
    """word -> easiest CEFR level it appears at (a word can be listed under several parts of speech)."""
    vocab = {}
    for path in files:
        with open(path, newline="", encoding="utf-8-sig") as fh:
            for row in csv.DictReader(fh):
                level = (row.get("CEFR") or "").strip().upper()
                if level not in RANK:
                    continue
                # some headwords list variants: "a.m./A.M./am/AM"
                for form in row["headword"].split("/"):
                    w = form.strip().lower()
                    if not w or " " in w:          # skip multi-word phrases for now
                        continue
                    if w not in vocab or RANK[level] < RANK[vocab[w]]:
                        vocab[w] = level
    return vocab


def base_forms(word):
    """The word itself, then possible dictionary forms (running -> runn, run; went -> go)."""
    yield word
    if word in IRREGULAR:
        yield IRREGULAR[word]
    if "'" in word:                                # he's -> he, don't -> don
        yield word.split("'")[0]
    for suffix, rep in SUFFIX_RULES:
        if word.endswith(suffix) and len(word) - len(suffix) >= 2:
            stem = word[: -len(suffix)]
            yield stem + rep
            if rep == "" and len(stem) >= 3 and stem[-1] == stem[-2]:
                yield stem[:-1]                    # running -> runn -> run


def _letters_off(a, b):
    """Number of positions where two same-length words differ,
    or None if any difference is not a typical OCR mix-up."""
    off = 0
    for x, y in zip(a, b):
        if x != y:
            if frozenset((x, y)) not in OCR_CONFUSIONS:
                return None
            off += 1
    return off


class WordChecker:
    def __init__(self, files=WORD_FILES):
        self.vocab = load_vocab(files)
        self.by_length = defaultdict(list)          # for fast OCR-fix lookups
        for w in self.vocab:
            self.by_length[len(w)].append(w)

    def ocr_fix(self, word):
        """Closest vocab word with the same length and 1 wrong letter (2 if the word is 8+ long).
        Returns None if there is no match or if two different words are equally close."""
        if len(word) < FUZZY_MIN_LEN:
            return None
        max_off = 2 if len(word) >= 8 else 1
        best, best_off, tie = None, max_off + 1, False
        for cand in self.by_length[len(word)]:
            off = _letters_off(word, cand)
            if off is None or off == 0:
                continue
            if off < best_off:
                best, best_off, tie = cand, off, False
            elif off == best_off:
                tie = True
        return None if best is None or tie else best

    def lookup(self, word):
        """-> (dictionary_word, level, how) where how is 'found' or 'ocr-fixed'; None if unknown."""
        for form in base_forms(word):
            if form in self.vocab:
                return form, self.vocab[form], "found"
        for form in base_forms(word):
            fixed = self.ocr_fix(form)
            if fixed:
                return fixed, self.vocab[fixed], "ocr-fixed"
        return None

    def hard_words(self, text, reader_level="B1"):
        """Words in `text` above the reader's level, each listed once, in order of appearance."""
        limit = RANK[reader_level.upper()]
        seen, hard = set(), []
        for raw in re.findall(r"[A-Za-z]+(?:'[A-Za-z]+)?", text):
            word = raw.lower()
            if len(word) < 2:
                continue
            hit = self.lookup(word)
            if not hit:
                continue                            # names, garbage, words not in the lists
            base, level, how = hit
            if RANK[level] > limit and base not in seen:
                seen.add(base)
                hard.append({"read": raw, "word": base, "level": level, "how": how})
        return hard


def format_hard(hard):
    parts = []
    for h in hard:
        s = f"{h['word']} ({h['level']})"
        if h["how"] == "ocr-fixed":
            s += f" [read as '{h['read']}']"
        parts.append(s)
    return ", ".join(parts) if parts else "none"


if __name__ == "__main__":
    ap = argparse.ArgumentParser(description="Find words above a CEFR level")
    ap.add_argument("text")
    ap.add_argument("--level", default="B1", choices=LEVELS[:-1])
    args = ap.parse_args()
    checker = WordChecker()
    print(f"Loaded {len(checker.vocab)} words")
    print(f"Hard words (above {args.level}): {format_hard(checker.hard_words(args.text, args.level))}")
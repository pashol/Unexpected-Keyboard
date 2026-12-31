#!/usr/bin/env python3
"""Build the Swiss German (gsw_CH) suggestion dictionary. See README.md."""

import argparse
import base64
import bz2
import csv
import gzip
import hashlib
import json
import math
import re
import subprocess
import sys
import tempfile
import unicodedata
import urllib.request
import xml.etree.ElementTree as ET
from collections import Counter
from pathlib import Path

SOURCES = {
    "alswiki": (
        "https://dumps.wikimedia.org/alswiki/20261201/"
        "alswiki-20261201-pages-articles.xml.bz2",
        "736b42c8d74e0c5002e000baeef4ffbf66b65bfc445eb23a03e2eb29cfcf49ef"),
    # Tatoeba only publishes the latest export, which changes every week.
    "tatoeba": (
        "https://downloads.tatoeba.org/exports/per_language/gsw/"
        "gsw_sentences.tsv.bz2",
        "25141222df88f6c7e31c6d20e4e923aab10281d1e1ae75e344a3d0114153143b"),
    # Standard German word list, only used to compare. It adds no words.
    "german": (
        "https://codeberg.org/Helium314/aosp-dictionaries/raw/commit/"
        "69afafc3887d189515fa0be8b4585b91df80b92d/wordlists_experimental/"
        "main_de.combined",
        "873f0c90e104c574609d8da6a938e4a7c951d53e20cddc1b66301d4d37752b6d"),
}

MAX_WORDS = 100000
MAX_WORD_LENGTH = 32

# The Alemannic Wikipedia also covers dialects spoken outside of Switzerland.
FOREIGN_DIALECTS = (
    "els[aä]ss", "milhüs", "strossbur", "strasbur", "markgräf", "schwäbisch",
    "vorarlb", "allg[aä]u", "oberrhein", "oberrhiin", "bodensee", "kaiserstuhl",
    "kaiserstühl", "schwarzw", "liechtenst", "issime", "alagna", "badisch",
)
# Spellings of the Alsatian dialects, used to skip untagged articles.
ALSATIAN = re.compile(r"\b(?:hèt|diè|ùn|ìsch|ìn|vun|àn)\b")
DIALECT_TEMPLATE = re.compile(r"\{\{\s*(?:Dialekt|Dialäkt)\s*\|([^}]*)\}\}", re.I)

# Words that don't occur in Swiss German texts. Used to skip foreign sentences,
# never to remove words from the dictionary.
STANDARD_GERMAN_MARKERS = frozenset(
    "nicht wurde wurden ist auch sich wird einen einem eines zwischen "
    "seine seiner ihre ihrer diese dieser über für".split())
FOREIGN_MARKERS = STANDARD_GERMAN_MARKERS | frozenset(
    # French
    "le les des est dans une pour avec sur"
    # English
    " the of and is was with from that".split())
SWISS_MARKERS = frozenset(
    "isch ische sind sinn au aa uf vo vum vom nit nid nöd ned het hät hed hett "
    "isches gsi gsy gsii worde wore cha chan chasch chönd chöi öppis öpper "
    "nüt nüüt dr de dä s ä e en es wo mit vu bi by zum zur ischt".split()
    ) - FOREIGN_MARKERS

# Swiss German is written without accents, other than the umlauts, and without
# "ß". Words with other letters are from other dialects or languages.
NON_SWISS_LETTER = re.compile(r"[^a-zäöü'\-]", re.I)
# Documents with a higher share of such words are written in another dialect.
MAX_NON_SWISS_SHARE = 0.02
# Words that have their own Swiss German form, one per line.
EXCLUDED_FILE = Path(__file__).with_name("excluded_words.txt")
# Letters of the Latin script, apostrophes and hyphens inside of words.
_LETTER = r"[A-Za-zÀ-ÖØ-öø-ÿŒœẞ\u0300-\u036f]"
WORD = re.compile(rf"{_LETTER}+(?:['\-]{_LETTER}+)*")
# A chunk of text separated by spaces and punctuation.
CHUNK = re.compile(r"[^\s.,;:!?\"()\[\]{}<>«»‹›„“”‚‘…–—/|=*+]+")
URL = re.compile(r"(?:https?://|www\.)\S+|\S+@\S+|\b[\w\-]+\.(?:ch|com|org|net|de)\b\S*")
ROMAN = re.compile(r"(?=[IVXLCDM]{2,}$)[IVXLCDM]+$")


def read_excluded(path=EXCLUDED_FILE):
    lines = path.read_text(encoding="utf-8").splitlines()
    return frozenset(w for w in (l.split("#")[0].strip() for l in lines) if w)


def normalize(text):
    text = unicodedata.normalize("NFC", text)
    return text.replace("’", "'").replace("ʼ", "'").replace("\u00ad", "")


def valid_word(w):
    if len(w) > MAX_WORD_LENGTH or ROMAN.match(w):
        return False
    if re.search(r"(.)\1{3}", w, re.I):
        return False
    # Mixed case inside of a word is a sign of broken markup or names of
    # products. All caps abbreviations are kept.
    if not w.isupper() and re.search(r"[a-zà-öø-ÿ][A-ZÀ-ÖØ-Þ]", w):
        return False
    return True


def words_of(sentence):
    """Words of a sentence as [(word, is_first)]. Chunks containing digits or
    other symbols are dropped entirely."""
    words = []
    first = True
    for m in CHUNK.finditer(sentence):
        chunk = m.group().strip("'-·•#&%§°")
        if WORD.fullmatch(chunk):
            if valid_word(chunk):
                words.append((chunk, first))
        first = False
    return words


def is_foreign(words):
    lower = [w.lower() for w, _ in words]
    foreign = sum(w in FOREIGN_MARKERS for w in lower)
    if foreign == 0:
        return False
    return foreign > sum(w in SWISS_MARKERS for w in lower)


def sentences_of(text):
    text = URL.sub(" ", normalize(text))
    return re.split(r"\n+|(?<=[.!?])\s+", text)


def strip_wikitext(text):
    text = re.sub(r"<!--.*?-->", " ", text, flags=re.S)
    text = re.sub(r"^.*\bISBN\b.*$", " ", text, flags=re.M)
    # References and literature are mostly written in Standard German.
    text = re.sub(r"<ref[^>/]*/>", " ", text)
    text = re.sub(
        r"<(ref|math|source|syntaxhighlight|code|timeline|gallery|score|poem lang)"
        r"\b[^>]*>.*?</\1>", " ", text, flags=re.S | re.I)
    text = re.split(
        r"^==+\s*(?:Literatur|Weblink|Fuessnote|Fuessnoote|Fußnote|Quelle|Noowi|Noowy|Nochwii|"
        r"Eizelnoowys|Einzelnachweis|Referänz|Referenz)[^\n]*==+\s*$",
        text, maxsplit=1, flags=re.M | re.I)[0]
    for _ in range(6): # Nested templates and tables
        text = re.sub(r"\{\{[^{}]*\}\}|\{\|(?:(?!\{\|).)*?\|\}", " ", text, flags=re.S)
    # Links to files, categories and other languages.
    text = re.sub(r"\[\[[^\[\]|]*:(?:[^\[\]]|\[\[[^\]]*\]\])*\]\]", " ", text)
    text = re.sub(r"\[\[(?:[^\]|]*\|)?([^\]]*)\]\]", r"\1", text)
    text = re.sub(r"\[[a-z]+://[^\s\]]*([^\]]*)\]", r"\1", text)
    text = re.sub(r"<[^>]+>|&\w+;", " ", text)
    text = re.sub(r"''+|^[=:;*#]+|=+\s*$", " ", text, flags=re.M)
    return text


def is_foreign_dialect(wikitext):
    m = DIALECT_TEMPLATE.search(wikitext)
    if m is None:
        return len(ALSATIAN.findall(wikitext)) >= 3
    return re.search("|".join(FOREIGN_DIALECTS), m.group(1), re.I) is not None


def read_alswiki(path):
    with bz2.open(path) as inp:
        for _, e in ET.iterparse(inp):
            if not e.tag.endswith("}page"):
                continue
            if e.findtext("{*}ns") == "0" and e.find("{*}redirect") is None:
                text = e.findtext("{*}revision/{*}text") or ""
                if not is_foreign_dialect(text):
                    yield strip_wikitext(text)
            e.clear()


def read_tatoeba(path):
    with bz2.open(path, "rt", encoding="utf-8") as inp:
        for line in inp:
            yield line.rstrip("\n").split("\t")[2]


def read_german(path):
    """The words of a Standard German word list, in Swiss orthography."""
    with open(path, encoding="utf-8") as inp:
        return frozenset(
            m[1].replace("ß", "ss")
            for m in (re.match(r" word=([^,]+),", line) for line in inp) if m)


def read_swisscrawl(path):
    with open(path, encoding="utf-8", newline="") as inp:
        for row in csv.DictReader(inp):
            if float(row["crawl_proba"]) >= 0.99:
                yield row["text"]


def read_lines(path):
    """One sentence per line, the format of Leipzig "*-sentences.txt" files,
    which prefix each line with a number and a tab."""
    with open(path, encoding="utf-8") as inp:
        for line in inp:
            yield re.sub(r"^\d+\t", "", line.rstrip("\n"))


class Counts:
    def __init__(self, excluded=frozenset()):
        self.excluded = excluded
        self.words = Counter() # Every occurrence
        self.standard_german = Counter() # Lowercase, in the skipped sentences
        self.inside = Counter() # Not at the start of a sentence
        self.documents = Counter()

    def add(self, document):
        sentences = [words_of(s) for s in sentences_of(document)]
        words = [w for s in sentences for w, _ in s]
        odd = sum(bool(NON_SWISS_LETTER.search(w)) for w in words)
        # A single such word is not enough to judge a short document, names
        # like "René" are common.
        if odd > 1 and odd > MAX_NON_SWISS_SHARE * len(words):
            return
        seen = set()
        for words in sentences:
            if is_foreign(words):
                lower = [w.lower() for w, _ in words]
                if any(w in STANDARD_GERMAN_MARKERS for w in lower):
                    self.standard_german.update(lower)
                continue
            for w, first in words:
                if NON_SWISS_LETTER.search(w) or w.lower() in self.excluded:
                    continue
                self.words[w] += 1
                if not first:
                    self.inside[w] += 1
                seen.add(w.lower())
        self.documents.update(seen)

    def ranked(self, max_words=MAX_WORDS, min_count=2, german=frozenset()):
        """[(word, count)], the most frequent first. The case of a word is
        decided by its occurrences inside of sentences and by [german], the
        words of Standard German."""
        forms = {}
        for w in self.words:
            forms.setdefault(w.lower(), []).append(w)
        result = []
        for lower, variants in forms.items():
            # A word seen in a single document is often a typo or a name.
            if self.documents[lower] < min_count:
                continue
            total = sum(self.words[v] for v in variants)
            inside = {v: self.inside[v] for v in variants if self.inside[v] > 0}
            if not inside:
                result.append((lower, total))
                continue
            # "Morge" (noun) and "morge" (adverb) are both kept.
            all_inside = sum(inside.values())
            kept = {v: n for v, n in inside.items() if n >= 0.15 * all_inside}
            # Titles and quotes also contain capitalized words: "Das", "Neue".
            title = lower.capitalize()
            if (title != lower and title in kept
                    and kept.get(lower, 0) >= kept[title]
                    and lower in german and title not in german):
                del kept[title]
            for v, n in kept.items():
                result.append((v, max(1, round(total * n / sum(kept.values())))))
        result.sort(key=lambda e: (-e[1], e[0]))
        return result[:max_words]


def suspicious_words(counts, ranked, german, min_ratio=12):
    """Lowercase words that are known in Standard German and are mostly used in
    Standard German sentences: [(word, count, ratio)], the most frequent first.
    Being in both languages is not enough, a quarter of the words are."""
    swiss = Counter()
    for w, n in counts.words.items():
        swiss[w.lower()] += n
    # Like the average word: seen as often in both, relative to their size.
    scale = max(1, sum(swiss.values())) / max(1, sum(counts.standard_german.values()))
    result = []
    for w, n in ranked:
        seen = counts.standard_german[w]
        ratio = scale * seen / max(1, swiss[w])
        # The markers are frequent in the skipped sentences by definition.
        if (w in german and seen >= 3 and ratio >= min_ratio
                and w not in STANDARD_GERMAN_MARKERS):
            result.append((w, n, round(ratio)))
    return result


def weights(ranked):
    """Logarithmic frequencies from 1 to 250, like AOSP word lists."""
    if not ranked:
        return []
    top = math.log(max(2, ranked[0][1]))
    return [(w, max(1, min(250, round(250 * math.log(max(1, c)) / top))))
            for w, c in ranked]


def write_combined(path, entries):
    with open(path, "w", encoding="utf-8", newline="\n") as out:
        out.write("dictionary=main:gsw_ch,locale=gsw_CH,"
                  "description=Schweizerdeutsch,date=0,version=1\n")
        for w, f in entries:
            out.write(f" word={w},f={f}\n")


def fetch(name, cache):
    url, sha256 = SOURCES[name]
    path = cache / url.rsplit("/", 1)[1]
    if not path.exists():
        print(f"Downloading {url}", flush=True)
        partial = path.with_name(path.name + ".partial")
        request = urllib.request.Request(url, headers={"User-Agent": "dict-builder"})
        with urllib.request.urlopen(request) as inp, open(partial, "wb") as out:
            while chunk := inp.read(1 << 20):
                out.write(chunk)
        partial.rename(path)
    actual = hashlib.sha256(path.read_bytes()).hexdigest()
    if actual != sha256:
        sys.exit(f"{path}: SHA-256 is {actual}, expected {sha256}. "
                 "See 'Updating' in README.md.")
    return path


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, required=True,
                        help="Directory for the downloaded sources")
    parser.add_argument("--cdict-tool", type=Path, required=True)
    parser.add_argument("--output", type=Path, default=Path("dictionaries"))
    parser.add_argument("--leipzig", type=Path, action="append", default=[],
                        help="A Leipzig '*-sentences.txt' file")
    parser.add_argument("--swisscrawl", type=Path,
                        help="SwissCrawl CSV. The result is for personal use only")
    parser.add_argument("--review", type=Path,
                        help="Write the words that might have to be added to "
                        "excluded_words.txt to this file")
    args = parser.parse_args(argv)
    args.cache.mkdir(parents=True, exist_ok=True)

    german = read_german(fetch("german", args.cache))
    counts = Counts(read_excluded())
    for document in read_alswiki(fetch("alswiki", args.cache)):
        counts.add(document)
    for sentence in read_tatoeba(fetch("tatoeba", args.cache)):
        counts.add(sentence)
    for path in args.leipzig:
        for sentence in read_lines(path):
            counts.add(sentence)
    if args.swisscrawl:
        for sentence in read_swisscrawl(args.swisscrawl):
            counts.add(sentence)
    ranked = counts.ranked(german=german)
    if args.review:
        args.review.write_text("".join(
            f"{w}\t{n}\t{ratio}\n"
            for w, n, ratio in suspicious_words(counts, ranked, german)),
            encoding="utf-8")
    entries = weights(ranked)
    print(f"{len(entries)} words")

    version = subprocess.run(
        [args.cdict_tool, "format-version"], check=True, capture_output=True,
        text=True).stdout.strip()
    out_dir = args.output / f"v{version}"
    out_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        combined = Path(tmp) / "main_gsw_CH.combined"
        uncompressed = Path(tmp) / "gsw_CH.dict"
        write_combined(combined, entries)
        subprocess.run(
            [args.cdict_tool, "build", "--subst-file",
             Path(__file__).parent / "substitutions.json",
             "-o", uncompressed, f"main:{combined}"], check=True)
        data = uncompressed.read_bytes()
    compressed = gzip.compress(data, 9, mtime=0)
    (out_dir / "gsw_CH.dict").write_bytes(compressed)
    digest = hashlib.sha256(data).digest()
    (out_dir / "gsw_CH.dict.sha256").write_text(f"{digest.hex()}  gsw_CH.dict\n")
    print(f"Update res/values/dictionaries.xml:\n"
          f"  size:   {len(compressed)}\n"
          f"  sha256: {base64.b64encode(digest).decode()}")


if __name__ == "__main__":
    main()

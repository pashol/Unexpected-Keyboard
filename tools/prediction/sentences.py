"""Count which words follow each other in the sentences of a Tatoeba export."""

import bz2
import collections
import re


# Names used in a large part of the example sentences.
STOCK_NAMES = frozenset((
    "Tom", "Toms", "Tom's", "Maria", "Marias", "Mary", "Marys", "Mary's",
    "Johannes", "Boston",
))
WORD = re.compile(r"[^\W\d_]+(?:['-][^\W\d_]+)*")
CLAUSE_END = re.compile(r"[^\w\s'-]+")
# The decoder handles words of up to 48 characters.
MAX_CONTEXT_LENGTH = 47


def read_sentences(path):
    """Read an ``id<TAB>language<TAB>text`` export."""
    with bz2.open(path, "rt", encoding="utf-8") as source:
        for line in source:
            fields = line.rstrip("\n").split("\t")
            if len(fields) != 3:
                raise ValueError("malformed sentence export")
            yield fields[2].replace("\u2019", "'")


def clauses(sentence, words):
    """Split into lists of words. Words that can't be used are ``None``."""
    for clause in CLAUSE_END.split(sentence):
        tokens = WORD.findall(clause)
        # The first word is capitalized because of its position.
        if tokens and words.get(tokens[0].lower(), 0) > words.get(tokens[0], 0):
            tokens[0] = tokens[0].lower()
        yield [t if t in words and t not in STOCK_NAMES else None for t in tokens]


def count_followers(sentences, words):
    """Return the followers of each word and of each two words, with their count."""
    after_one = collections.defaultdict(collections.Counter)
    after_two = collections.defaultdict(collections.Counter)
    for sentence in sentences:
        for tokens in clauses(sentence, words):
            for i in range(1, len(tokens)):
                target, previous = tokens[i], tokens[i - 1]
                if target is None or previous is None:
                    continue
                after_one[previous][target] += 1
                if i > 1 and tokens[i - 2] is not None:
                    context = tokens[i - 2] + " " + previous
                    if len(context) <= MAX_CONTEXT_LENGTH:
                        after_two[context][target] += 1
    return after_one, after_two


def ranked(counter, minimum_count, limit):
    """The most frequent targets first."""
    kept = [(target, count) for target, count in counter.items() if count >= minimum_count]
    kept.sort(key=lambda item: (-item[1], item[0]))
    return [target for target, _ in kept[:limit]]

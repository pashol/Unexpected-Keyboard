import json
import os.path
import urllib.request

# This script generates res/raw/emoji_names.txt, which is used to search for
# emojis. It contains one line per searchable emoji of res/raw/emojis.txt:
#
#   <emoji> TAB <keywords> TAB <keywords> ...
#
# There is one list of keywords per language, separated by "|". The first
# keyword of each list is the name of the emoji.
#
# The names come from the Unicode CLDR project, distributed under the Unicode
# License v3 (https://www.unicode.org/license.txt).

LANGUAGES = [ "en", "de" ]
CLDR_VERSION = "49.1.0"
CLDR_URL = "https://raw.githubusercontent.com/unicode-org/cldr-json/%s/cldr-json/%s/%s/%s/annotations.json"
EMOJIS_PATH = "res/raw/emojis.txt"
OUTPUT_PATH = "res/raw/emoji_names.txt"
SKIN_TONES = [ chr(c) for c in range(0x1F3FB, 0x1F400) ]
VARIATION_SELECTOR = "\uFE0F"

def fetch(package, directory, root, lang):
    url = CLDR_URL % (CLDR_VERSION, package, directory, lang)
    print(f"Downloading {url}")
    with urllib.request.urlopen(url) as r:
        return json.load(r)[root]["annotations"]

def annotations(lang):
    # The derived annotations contains sequences, like flags.
    return {
        **fetch("cldr-annotations-derived-full", "annotationsDerived", "annotationsDerived", lang),
        **fetch("cldr-annotations-full", "annotations", "annotations", lang),
    }

def keywords(annots, emoji):
    a = annots.get(emoji) or annots.get(emoji.replace(VARIATION_SELECTOR, ""))
    if a is None:
        return []
    # Remove duplicates but keep the name first
    return list(dict.fromkeys(a.get("tts", []) + a.get("default", [])))

def read_emojis():
    with open(EMOJIS_PATH, encoding="UTF-8") as f:
        # The list of emojis ends with an empty line
        return f.read().split("\n\n")[0].split("\n")

def gen():
    langs = [ annotations(l) for l in LANGUAGES ]
    missing = 0
    with open(OUTPUT_PATH, "w", encoding="UTF-8") as out:
        for emoji in read_emojis():
            # Variants would fill the search results with duplicates
            if any(t in emoji for t in SKIN_TONES):
                continue
            names = [ keywords(annots, emoji) for annots in langs ]
            if not all(names):
                missing += 1
            if any(names):
                print("\t".join([ emoji ] + [ "|".join(n) for n in names ]), file=out)
    if missing > 0:
        print(f"Warning: {missing} emojis have no name in some languages")

os.chdir(os.path.dirname(os.path.abspath(__file__)))
gen()

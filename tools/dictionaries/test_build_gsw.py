import base64
import gzip
import hashlib
import re
import unittest
from pathlib import Path

from tools.dictionaries import build_gsw as b

ROOT = Path(__file__).resolve().parents[2]


class TextTest(unittest.TestCase):
    def words(self, text):
        return [w for w, _ in b.words_of(b.normalize(text))]

    def test_keeps_umlauts_and_spelling_variants_in_nfc(self):
        self.assertEqual(self.words("Gru\u0308ezi nöd nid ned d’Stadt"),
                         ["Grüezi", "nöd", "nid", "ned", "d'Stadt"])

    def test_drops_urls_numbers_and_corrupted_tokens(self):
        sentences = b.sentences_of("lueg https://x.ch/a a@b.ch 1990er Ã¤ heLLo jaaaaa XIV guet")
        self.assertEqual([w for s in sentences for w, _ in b.words_of(s)],
                         ["lueg", "guet"])

    def test_skips_foreign_sentences_but_not_shared_words(self):
        self.assertTrue(b.is_foreign(b.words_of("Das ist auch nicht für uns.")))
        self.assertFalse(b.is_foreign(b.words_of("Das isch au für eus.")))
        self.assertFalse(b.is_foreign(b.words_of("Das Huus")))

    def test_excludes_dialects_from_outside_switzerland(self):
        self.assertTrue(b.is_foreign_dialect("{{Dialekt|Elsässisch|Elsassisch}} x"))
        self.assertFalse(b.is_foreign_dialect("{{Dialekt|Berndeutsch|Bärndütsch}} x"))
        self.assertFalse(b.is_foreign_dialect("x"))
        self.assertTrue(b.is_foreign_dialect("Er hèt diè Stàdt ùn"))

    def test_removes_references_and_markup(self):
        text = b.strip_wikitext(
            "'''Bärn''' isch e [[Stadt|Stadt]].<ref>Der Band</ref> {{a|{{b}}}}\n"
            "== Literatur ==\nDie Geschichte")
        self.assertEqual(self.words(text), ["Bärn", "isch", "e", "Stadt"])

    def test_case_and_ranking(self):
        counts = b.Counts()
        for _ in range(2):
            counts.add("Und s Huus. Und d Stadt, und so.")
        counts.add("einisch")
        ranked = dict(counts.ranked())
        self.assertEqual(ranked["und"], 6)
        self.assertIn("Huus", ranked)
        self.assertNotIn("einisch", ranked) # Seen in a single document
        self.assertEqual(len(counts.ranked(max_words=2)), 2)

    def test_weights_are_in_range(self):
        w = b.weights([("a", 1000000), ("b", 2), ("c", 1)])
        self.assertEqual(w[0], ("a", 250))
        self.assertTrue(all(1 <= f <= 250 for _, f in w))


class CommittedDictionaryTest(unittest.TestCase):
    def test_matches_the_resources_of_the_app(self):
        path, = ROOT.glob("dictionaries/v*/gsw_CH.dict")
        compressed = path.read_bytes()
        digest = hashlib.sha256(gzip.decompress(compressed)).digest()
        self.assertEqual(path.with_name("gsw_CH.dict.sha256").read_text().split()[0],
                         digest.hex())
        xml = (ROOT / "res/values/dictionaries.xml").read_text(encoding="utf-8")
        arrays = {
            m[1]: re.findall(r"<item>(.*?)</item>", m[2])
            for m in re.finditer(r'-array name="(\w+)">(.*?)</\w+-array>', xml, re.S)}
        locales = arrays["dictionaries_locale"]
        self.assertEqual(locales, sorted(locales)) # Searched with binary search
        i = locales.index("gsw_CH")
        self.assertEqual(arrays["dictionaries_name"][i], "@string/dict_name_gsw_ch")
        self.assertEqual(arrays["dictionaries_size"][i], str(len(compressed)))
        self.assertEqual(arrays["dictionaries_sha256"][i],
                         base64.b64encode(digest).decode())


if __name__ == "__main__":
    unittest.main()

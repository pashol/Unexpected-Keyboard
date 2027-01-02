import bz2
import pathlib
import tempfile
import unittest

from tools.prediction import import_aosp_combined as importer
from tools.prediction import sentences


WORDS = {"wie": 200, "geht": 150, "es": 210, "dir": 120, "Haus": 130, "nicht": 220,
         "Tom": 90, "selten": 2, "ungenutzt": 2}


class SentencesTest(unittest.TestCase):
    def test_reads_the_text_of_an_export(self):
        with tempfile.TemporaryDirectory() as directory:
            path = pathlib.Path(directory) / "s.tsv.bz2"
            path.write_bytes(bz2.compress("1\tdeu\tWie geht\u2019s?\n".encode("utf-8")))
            self.assertEqual(["Wie geht's?"], list(sentences.read_sentences(path)))
            path.write_bytes(bz2.compress(b"1\tdeu\n"))
            with self.assertRaisesRegex(ValueError, "malformed"):
                list(sentences.read_sentences(path))

    def test_splits_clauses_and_hides_unusable_words(self):
        self.assertEqual(
            [["wie", "geht", "es", None], ["Haus", None, "nicht"], []],
            list(sentences.clauses("Wie geht es Tom? Haus xyz nicht.", WORDS)))

    def test_followers_do_not_cross_clauses_or_unknown_words(self):
        one, two = sentences.count_followers(["Wie geht es, dir?", "geht xyz nicht"], WORDS)
        self.assertEqual({"wie": {"geht": 1}, "geht": {"es": 1}}, one)
        self.assertEqual({"wie geht": {"es": 1}}, two)

    def test_ranks_sentences_before_the_word_list(self):
        one, two = sentences.count_followers(
            ["wie geht es"] * 3 + ["geht nicht"] * 2 + ["geht selten"], WORDS)
        ngrams, contexts = importer.rank_followers(
            WORDS, {("geht", "dir"): 1, ("geht", "es"): 3}, one, two, 64, 4)
        self.assertEqual({"wie geht"}, contexts)
        after = sorted((t for c, t in ngrams if c == "geht"), key=lambda t: -ngrams["geht", t])
        self.assertEqual(["es", "nicht", "dir"], after)
        self.assertEqual(255, ngrams["wie geht", "es"])

    def test_prunes_rare_words_that_are_not_used(self):
        self.assertEqual(
            {"geht", "selten"},
            set(importer.prune_words(
                {"geht": 150, "selten": 2, "ungenutzt": 2}, {("geht", "selten"): 255}, 20)))
        self.assertIn("ungenutzt", importer.prune_words(WORDS, {}, 20, {"ungenutzt"}))


if __name__ == "__main__":
    unittest.main()

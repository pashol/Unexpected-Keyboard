import gzip
import hashlib
import io
import json
import os
import pathlib
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

from tools.prediction import build_language_pack
from tools.prediction import import_google_books_ngrams

ROOT = pathlib.Path(__file__).resolve().parents[2]
FIXTURE_DIR = ROOT / "test" / "fixtures" / "latinime"
BUILDER = ROOT / "tools" / "prediction" / "build_language_pack.py"


class BuildLanguagePackTest(unittest.TestCase):
    def test_gsw_normalization_preserves_dialect_unicode_apostrophes_and_casing(self):
        self.assertEqual("nöd", build_language_pack.normalize_word("gsw", "nöd"))
        self.assertEqual("nid", build_language_pack.normalize_word("gsw", "nid"))
        self.assertEqual("ned", build_language_pack.normalize_word("gsw", "ned"))
        self.assertEqual("Chäs", build_language_pack.normalize_word("gsw", "Chäs"))
        self.assertEqual("d'Frau", build_language_pack.normalize_word("gsw", "d'Frau"))
        self.assertEqual("MÄR", build_language_pack.normalize_word("gsw", "MÄR"))

    def test_copier_runs_as_a_root_package_module_and_copies_the_fixture(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            output = pathlib.Path(temporary_directory) / "packs"
            result = subprocess.run(
                [
                    sys.executable, "-m", "tools.prediction.copy_development_language_packs",
                    "--registry", str(FIXTURE_DIR / "language_packs.json"), "--output", str(output),
                ],
                cwd=ROOT,
                capture_output=True,
                text=True,
            )

            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertEqual(
                (FIXTURE_DIR / "minimal_en.dict").read_bytes(),
                (output / "development_en_fixture.dict").read_bytes(),
            )

    def test_tsv_inputs_are_normalized_sorted_and_rendered_as_combined_source(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            words = directory / "words.tsv"
            ngrams = directory / "ngrams.tsv"
            words.write_text("z'Morge\t7\nChäs\t10\n", encoding="utf-8")
            ngrams.write_text("z'Morge\tChäs\t9\n", encoding="utf-8")

            self.assertEqual(
                "dictionary=main,locale=gsw\n"
                "word=Chäs,f=10\n"
                "word=z'Morge,f=7\n"
                "bigram=Chäs,f=9\n",
                build_language_pack.combined_source("gsw", words, ngrams),
            )

    def test_ranked_followers_are_written_in_order_with_the_same_frequency(self):
        with tempfile.TemporaryDirectory() as directory:
            words = pathlib.Path(directory) / "words.tsv"
            ngrams = pathlib.Path(directory) / "ngrams.tsv"
            words.write_text("a\t9\nb\t8\nc\t7\n", encoding="utf-8")
            ngrams.write_text("a\tb\t254\na\tc\t255\n", encoding="utf-8")
            self.assertIn(
                "word=a,f=9\nbigram=c,f=255\nbigram=b,f=255\nword=b",
                build_language_pack.combined_source("en", words, ngrams, True),
            )

    def test_combined_source_resolves_an_imported_current_generation_pair(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            source = directory / "input.tsv"
            words = directory / "words.tsv"
            ngrams = directory / "ngrams.tsv"
            source.write_text("hello world\t2000\t2\t1\n", encoding="utf-8")
            arguments = [
                "import_google_books_ngrams.py", "--input", str(source), "--locale", "en",
                "--words-output", str(words), "--ngrams-output", str(ngrams),
                "--minimum-count", "1", "--top-targets", "1",
            ]

            with mock.patch.object(sys, "argv", arguments):
                import_google_books_ngrams.main()

            self.assertEqual(
                "dictionary=main,locale=en\nword=hello,f=255\nbigram=world,f=255\nword=world,f=255\n",
                build_language_pack.combined_source("en", words, ngrams),
            )

    def test_combined_source_sorts_words_and_bigrams_independent_of_input_row_order(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            words = directory / "words.tsv"
            ngrams = directory / "ngrams.tsv"
            words.write_text(
                "tango\t14\necho\t13\nAlfa\t11\nbravo\t12\n", encoding="utf-8"
            )
            ngrams.write_text(
                "tango\tbravo\t9\n"
                "bravo\techo\t8\n"
                "Alfa\tbravo\t5\n"
                "echo\ttango\t6\n"
                "tango\techo\t7\n"
                "bravo\tAlfa\t2\n",
                encoding="utf-8",
            )

            self.assertEqual(
                "dictionary=main,locale=en\n"
                "word=Alfa,f=11\n"
                "bigram=bravo,f=5\n"
                "word=bravo,f=12\n"
                "bigram=Alfa,f=2\n"
                "bigram=echo,f=8\n"
                "word=echo,f=13\n"
                "bigram=tango,f=6\n"
                "word=tango,f=14\n"
                "bigram=bravo,f=9\n"
                "bigram=echo,f=7\n",
                build_language_pack.combined_source("en", words, ngrams),
            )

    def test_combined_source_emits_no_bigram_lines_for_words_without_bigrams(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            words = directory / "words.tsv"
            ngrams = directory / "ngrams.tsv"
            words.write_text("lonely\t4\npopular\t9\n", encoding="utf-8")
            ngrams.write_text("popular\tlonely\t3\n", encoding="utf-8")

            self.assertEqual(
                "dictionary=main,locale=en\n"
                "word=lonely,f=4\n"
                "word=popular,f=9\n"
                "bigram=lonely,f=3\n",
                build_language_pack.combined_source("en", words, ngrams),
            )

    def test_main_validates_provenance_stable_paths_against_imported_generation_content(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            source = directory / "input.tsv"
            words = directory / "words.tsv"
            ngrams = directory / "ngrams.tsv"
            provenance_path = directory / "provenance.json"
            registry_path = directory / "language_packs.json"
            source.write_text("hello world\t2000\t2\t1\n", encoding="utf-8")
            registry_path.write_text("{}", encoding="utf-8")
            import_arguments = [
                "import_google_books_ngrams.py", "--input", str(source), "--locale", "en",
                "--words-output", str(words), "--ngrams-output", str(ngrams),
                "--minimum-count", "1", "--top-targets", "1",
            ]
            with mock.patch.object(sys, "argv", import_arguments):
                import_google_books_ngrams.main()
            selected_words, selected_ngrams = import_google_books_ngrams.load_current_generation(
                words, ngrams
            )
            lock = {
                "state": "locked", "url": "https://example.invalid/corpus", "version": "v3",
                "shards": [{"name": "2-00000-of-00001.gz", "sha256": "a" * 64}],
            }
            lock_hash = build_language_pack.acquisition_lock_sha256(lock)
            provenance_path.write_text(json.dumps({
                "corpus": {
                    "type": "external_corpus", "license": "CC BY 3.0",
                    "source_sha256": lock_hash, "url": lock["url"], "version": lock["version"],
                },
                "ngrams": {
                    "license": "CC0-1.0", "source_path": "ngrams.tsv",
                    "source_sha256": hashlib.sha256(selected_ngrams.read_bytes()).hexdigest(),
                },
                "words": {
                    "license": "CC0-1.0", "source_path": "words.tsv",
                    "source_sha256": hashlib.sha256(selected_words.read_bytes()).hexdigest(),
                },
            }), encoding="utf-8")
            pack = {
                "locale": "en", "word_frequency_tsv": "words.tsv", "ngram_tsv": "ngrams.tsv",
                "provenance": "provenance.json", "source_sha256": lock_hash,
                "acquisition_lock": lock,
            }
            arguments = [
                "build_language_pack.py", "--source", str(directory / "aosp"), "--locale", "en",
                "--word-frequency-tsv", str(words), "--ngram-tsv", str(ngrams),
                "--provenance", str(provenance_path), "--registry", str(registry_path),
                "--output", str(directory / "en.dict"), "--manifest", str(directory / "en.json"),
            ]

            with mock.patch.object(sys, "argv", arguments), \
                    mock.patch.dict(os.environ, {"SOURCE_DATE_EPOCH": "0"}), \
                    mock.patch.object(build_language_pack, "load_language_packs", return_value=[pack]), \
                    mock.patch.object(build_language_pack, "verified_checkout", return_value=directory), \
                    mock.patch.object(build_language_pack, "build") as build:
                build_language_pack.main()

            self.assertTrue(build.called)

    def test_duplicate_tsv_rows_use_the_highest_frequency_independent_of_order(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            words = directory / "words.tsv"
            ngrams = directory / "ngrams.tsv"
            words.write_text("there\t20\nhello\t30\nhello\t10\n", encoding="utf-8")
            ngrams.write_text("hello\tthere\t9\nhello\tthere\t7\n", encoding="utf-8")

            combined = build_language_pack.combined_source("en", words, ngrams)

        self.assertIn("word=hello,f=30", combined)
        self.assertIn("bigram=there,f=9", combined)

    def test_manifest_records_provenance_hashes_compiler_and_epoch_timestamp(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            words = directory / "words.tsv"
            ngrams = directory / "ngrams.tsv"
            output = directory / "pack.dict"
            words.write_text("hello\t10\n", encoding="utf-8")
            ngrams.write_text("hello\tworld\t9\n", encoding="utf-8")
            output.write_bytes(b"dictionary")

            manifest = build_language_pack.manifest_data(
                "en", words, ngrams, words, output,
                {"corpus": {"license": "CC0-1.0", "source_sha256": "a" * 64}},
                42, {
                    "aosp_revision": build_language_pack.AOSP_COMMIT,
                    "input_sha256": "compiler-hash",
                    "jdk": {"javac_version": "javac test"},
                },
            )
            words_hash = hashlib.sha256(words.read_bytes()).hexdigest()
            ngrams_hash = hashlib.sha256(ngrams.read_bytes()).hexdigest()
            output_hash = hashlib.sha256(output.read_bytes()).hexdigest()

        self.assertEqual("en", manifest["locale"])
        self.assertEqual(202, manifest["format_version"])
        self.assertEqual("1970-01-01T00:00:42Z", manifest["timestamp"])
        self.assertEqual("CC0-1.0", manifest["sources"]["corpus"]["license"])
        self.assertEqual(words_hash, manifest["sources"]["word_frequency_tsv"]["sha256"])
        self.assertEqual(ngrams_hash, manifest["sources"]["ngram_tsv"]["sha256"])
        self.assertEqual(output_hash, manifest["output_sha256"])
        self.assertEqual(build_language_pack.AOSP_COMMIT, manifest["compiler"]["aosp_revision"])
        self.assertEqual("compiler-hash", manifest["compiler"]["input_sha256"])
        self.assertEqual("javac test", manifest["compiler"]["jdk"]["javac_version"])

    def test_provenance_requires_nonempty_licensed_sources_with_hashes(self):
        for provenance in (
            {},
            {"corpus": {}},
            {"corpus": {"license": "CC0-1.0"}},
            {"corpus": {"source_sha256": "a" * 64}},
            {"corpus": {"license": "", "source_sha256": "a" * 64}},
            {"corpus": {"license": "CC0-1.0", "source_sha256": "not-a-hash"}},
        ):
            with self.assertRaisesRegex(ValueError, "provenance"):
                build_language_pack.validate_provenance(provenance)

        self.assertEqual(
            {"corpus": {"license": "CC0-1.0", "source_sha256": "a" * 64}},
            build_language_pack.validate_provenance(
                {"corpus": {"license": "CC0-1.0", "source_sha256": "a" * 64}}
            ),
        )

    def test_provenance_hash_must_match_a_declared_input_file(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            words = directory / "words.tsv"
            ngrams = directory / "ngrams.tsv"
            words.write_text("hello\t1\n", encoding="utf-8")
            ngrams.write_text("", encoding="utf-8")
            provenance = {
                "fixture": {
                    "license": "CC0-1.0",
                    "source_path": "words.tsv",
                    "source_sha256": hashlib.sha256(words.read_bytes()).hexdigest(),
                }
            }

            self.assertEqual(
                provenance,
                build_language_pack.validate_provenance(provenance, directory, [words, ngrams]),
            )
            provenance["fixture"]["source_sha256"] = "a" * 64
            with self.assertRaisesRegex(ValueError, "does not match"):
                build_language_pack.validate_provenance(provenance, directory, [words, ngrams])

    def test_ready_pack_provenance_requires_one_external_corpus_matching_the_lock_hash(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            words = directory / "words.tsv"
            words.write_text("hello\t1\n", encoding="utf-8")
            lock = {
                "state": "locked", "url": "https://example.invalid/corpus", "version": "v3",
                "shards": [{"name": "2-00000-of-00001.gz", "sha256": "a" * 64}],
            }
            lock_hash = build_language_pack.acquisition_lock_sha256(lock)
            provenance = {
                "corpus": {
                    "type": "external_corpus", "license": "CC BY 3.0",
                    "source_sha256": lock_hash, "url": lock["url"], "version": lock["version"],
                },
                "generated_words": {
                    "license": "CC BY 3.0", "source_path": "words.tsv",
                    "source_sha256": hashlib.sha256(words.read_bytes()).hexdigest(),
                },
            }

            self.assertEqual(
                provenance,
                build_language_pack.validate_provenance(
                    provenance, directory, [words], acquisition_lock=lock,
                ),
            )
            provenance["corpus"]["url"] = "https://example.invalid/other"
            with self.assertRaisesRegex(ValueError, "source URL"):
                build_language_pack.validate_provenance(
                    provenance, directory, [words], acquisition_lock=lock,
                )
            provenance["corpus"]["url"] = lock["url"]
            provenance["corpus"]["version"] = "v2"
            with self.assertRaisesRegex(ValueError, "source version"):
                build_language_pack.validate_provenance(
                    provenance, directory, [words], acquisition_lock=lock,
                )
            provenance["corpus"]["version"] = lock["version"]
            provenance["corpus"]["source_path"] = "words.tsv"
            with self.assertRaisesRegex(ValueError, "must not declare source_path"):
                build_language_pack.validate_provenance(
                    provenance, directory, [words], acquisition_lock=lock,
                )
            provenance["corpus"].pop("source_path")
            provenance["corpus"]["source_sha256"] = "b" * 64
            with self.assertRaisesRegex(ValueError, "acquisition lock"):
                build_language_pack.validate_provenance(
                    provenance, directory, [words], acquisition_lock=lock,
                )
            provenance.pop("corpus")
            with self.assertRaisesRegex(ValueError, "exactly one external corpus"):
                build_language_pack.validate_provenance(
                    provenance, directory, [words], acquisition_lock=lock,
                )

    def test_ready_gsw_promotion_requires_locked_external_provenance_and_nc_sa_attribution(self):
        lock = {
            "state": "locked",
            "url": "https://example.invalid/archimob",
            "version": "1.0",
            "shards": [{"name": "swissubase_2269_1_0.zip", "sha256": "a" * 64}],
        }
        pack = {
            "acquisition_lock": lock,
            "asset_license": "CC BY-NC-SA 4.0",
            "attribution": "ATTRIBUTION.gsw.md",
            "development_supported": False,
            "dictionary": "gsw.dict",
            "locale": "gsw",
            "manifest": "gsw.json",
            "ngram_tsv": "sources/gsw.ngrams.tsv",
            "output_sha256": "b" * 64,
            "provenance": "sources/gsw.provenance.json",
            "source_sha256": build_language_pack.acquisition_lock_sha256(lock),
            "state": "ready",
            "word_frequency_tsv": "sources/gsw.words.tsv",
        }
        manifest = {
            "locale": "gsw",
            "output_sha256": "b" * 64,
            "sources": {
                "archimob": {
                    "license": "CC BY-NC-SA 4.0",
                    "source_sha256": pack["source_sha256"],
                    "type": "external_corpus",
                    "url": lock["url"],
                    "version": lock["version"],
                },
            },
        }
        attribution = (
            "CC BY-NC-SA 4.0, https://creativecommons.org/licenses/by-nc-sa/4.0/\n"
            "This generated GSW asset remains non-commercial and ShareAlike.\n"
        )

        self.assertEqual(
            pack,
            build_language_pack.validate_ready_pack_assets(pack, manifest, attribution),
        )
        manifest["sources"]["archimob"]["source_sha256"] = "c" * 64
        with self.assertRaisesRegex(ValueError, "acquisition lock"):
            build_language_pack.validate_ready_pack_assets(pack, manifest, attribution)
        manifest["sources"]["archimob"]["source_sha256"] = pack["source_sha256"]
        with self.assertRaisesRegex(ValueError, "CC BY-NC-SA 4.0"):
            build_language_pack.validate_ready_pack_assets(pack, manifest, "attribution only")

    def test_ready_pack_requires_a_hash_bound_attestation_with_generated_input_evidence(self):
        registry_path = ROOT / "assets" / "latinime" / "packs" / "language_packs.json"
        registry = json.loads(registry_path.read_text(encoding="utf-8"))
        pack = next(pack for pack in registry["packs"] if pack["locale"] == "gsw")

        self.assertIn("attestation", pack)
        self.assertEqual(registry["packs"], build_language_pack.load_language_packs(registry_path))

        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            (directory / "download").mkdir()
            for name in (pack["download"], "gsw.json", "ATTRIBUTION.gsw.md", pack["attestation"]):
                (directory / name).write_bytes((registry_path.parent / name).read_bytes())
            forged = {**pack, "dictionary": "gsw.dict", "manifest": "gsw.json",
                      "attribution": "ATTRIBUTION.gsw.md"}
            receipt = json.loads((directory / pack["attestation"]).read_text(encoding="utf-8"))
            receipt["generated_inputs"].pop("words")
            (directory / pack["attestation"]).write_text(json.dumps(receipt), encoding="utf-8")
            forged["attestation_sha256"] = hashlib.sha256(
                (directory / pack["attestation"]).read_bytes()
            ).hexdigest()
            (directory / "language_packs.json").write_text(json.dumps({
                "format_version": 202, "packs": [forged],
            }), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "generated input"):
                build_language_pack.load_language_packs(directory / "language_packs.json")

    def test_download_is_named_after_its_content_and_has_the_declared_size(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory).resolve()
            (directory / "download").mkdir()
            name = "download/" + "a" * 16 + "-en.dict.gz"
            (directory / name).write_bytes(gzip.compress(b"abc"))
            pack = {"dictionary": "en.dict", "output_sha256": "a" * 64, "download": name,
                    "download_size": (directory / name).stat().st_size}

            path = build_language_pack.validate_download(pack, directory)
            self.assertEqual(hashlib.sha256(b"abc").hexdigest(),
                             build_language_pack.dictionary_sha256(path))
            with self.assertRaisesRegex(ValueError, "download_size"):
                build_language_pack.validate_download({**pack, "download_size": 1}, directory)
            with self.assertRaisesRegex(ValueError, "must be named"):
                build_language_pack.validate_download({**pack, "output_sha256": "b" * 64}, directory)

    def test_committed_gsw_attestation_matches_available_promotion_generation(self):
        promotion = pathlib.Path("/tmp/opencode/gsw-production-promotion")
        if not promotion.is_dir():
            self.skipTest("external GSW promotion generation is unavailable")
        packs = ROOT / "assets" / "latinime" / "packs"
        receipt = json.loads((packs / "gsw.attestation.json").read_text(encoding="utf-8"))
        current = json.loads((promotion / "sources" / ".gsw.words.tsv.gsw.ngrams.tsv.current.json").read_text(encoding="utf-8"))

        self.assertEqual(hashlib.sha256((promotion / "gsw.dict").read_bytes()).hexdigest(), receipt["final_assets"]["dictionary_sha256"])
        self.assertEqual(hashlib.sha256((promotion / "gsw.json").read_bytes()).hexdigest(), receipt["final_assets"]["manifest_sha256"])
        self.assertEqual(current["words"]["sha256"], receipt["generated_inputs"]["words"]["sha256"])
        self.assertEqual(current["ngrams"]["sha256"], receipt["generated_inputs"]["ngrams"]["sha256"])
        self.assertEqual(current["report"]["sha256"], receipt["importer_reports"]["generation_report_sha256"])

    def test_ready_registry_lock_requires_canonical_shards_and_matching_aggregate_hash(self):
        lock = {
            "state": "locked", "url": "https://example.invalid/exports", "version": "v3",
            "shards": [
                {"name": "2-b.gz", "sha256": "b" * 64},
                {"name": "2-a.gz", "sha256": "a" * 64},
            ],
        }
        aggregate = build_language_pack.acquisition_lock_sha256(lock)
        reversed_lock = {**lock, "shards": list(reversed(lock["shards"]))}
        self.assertEqual(aggregate, build_language_pack.acquisition_lock_sha256(reversed_lock))
        pack = {
            "acquisition_lock": lock, "asset_license": "CC BY 3.0",
            "attribution": "ATTRIBUTION.en.md", "development_supported": False,
            "dictionary": "en.dict", "locale": "en", "manifest": "en.json",
            "ngram_tsv": "sources/en.ngrams.tsv", "output_sha256": "0" * 64,
            "provenance": "sources/en.provenance.json", "source_sha256": aggregate,
            "word_frequency_tsv": "sources/en.words.tsv",
        }

        with self.assertRaisesRegex(ValueError, "attestation"):
            build_language_pack.validate_registry_entry(pack)
        for state in (None, "unlocked"):
            candidate = {**pack, "acquisition_lock": dict(lock)}
            if state is None:
                candidate["acquisition_lock"].pop("state", None)
            else:
                candidate["acquisition_lock"]["state"] = state
            with self.subTest(state=state), self.assertRaisesRegex(ValueError, "state"):
                build_language_pack.validate_registry_entry(candidate)
        pack["source_sha256"] = "f" * 64
        with self.assertRaisesRegex(ValueError, "does not match"):
            build_language_pack.validate_registry_entry(pack)
        pack["source_sha256"] = aggregate
        pack["acquisition_lock"] = {"state": "locked", "url": lock["url"], "version": "v3", "shards": []}
        with self.assertRaisesRegex(ValueError, "shards"):
            build_language_pack.validate_registry_entry(pack)
        for malformed_lock in (
            None,
            {"url": lock["url"], "shards": lock["shards"]},
            {"url": lock["url"], "version": "v3", "shards": [{"name": "../escape", "sha256": "a" * 64}]},
        ):
            pack["acquisition_lock"] = malformed_lock
            with self.subTest(lock=malformed_lock), self.assertRaisesRegex(ValueError, "acquisition_lock"):
                build_language_pack.validate_registry_entry(pack)

    def test_source_pending_lock_keeps_known_metadata_without_shard_hashes(self):
        pack = {
            "acquisition_lock": {
                "state": "pending", "url": "https://example.invalid/exports",
                "version": "v3", "shards": [],
            },
            "asset_license": "CC BY 3.0", "attribution": "ATTRIBUTION.en.md",
            "dictionary": "en.dict", "locale": "en", "manifest": "en.json",
            "source_metadata": "sources/en.acquisition.json", "source_revision": None,
            "source_sha256": None, "source_url": "https://example.invalid/exports",
            "source_version": "v3", "state": "source_pending",
        }

        self.assertEqual(pack, build_language_pack.validate_source_pending_registry_entry(pack))

    def test_compiler_requires_the_pinned_jdk_identity(self):
        with mock.patch.object(
            build_language_pack, "jdk_identity", return_value={
                "java_version": "openjdk 21.0.0",
                "javac_version": "javac 21.0.0",
            }
        ):
            with self.assertRaisesRegex(ValueError, "pinned JDK"):
                build_language_pack.verified_jdk_identity()

    def test_compiler_rejects_java_from_a_different_jdk_than_javac(self):
        with mock.patch.object(
            build_language_pack, "jdk_identity", return_value={
                "java_path": "/other-jdk/bin/java",
                "java_version": "17.0.19",
                "javac_path": "/pinned-jdk/bin/javac",
                "javac_version": "javac 17.0.19",
            }
        ):
            with self.assertRaisesRegex(ValueError, "same JDK"):
                build_language_pack.verified_jdk_identity()

    def test_compiler_requires_the_pinned_java_runtime_version(self):
        with mock.patch.object(
            build_language_pack, "jdk_identity", return_value={
                "java_path": "/pinned-jdk/bin/java",
                "java_version": "21.0.0",
                "javac_path": "/pinned-jdk/bin/javac",
                "javac_version": "javac 17.0.19",
            }
        ):
            with self.assertRaisesRegex(ValueError, "pinned Java"):
                build_language_pack.verified_jdk_identity()

    def test_provenance_cannot_replace_generated_input_hashes(self):
        for reserved_name in ("ngram_tsv", "word_frequency_tsv"):
            with self.assertRaisesRegex(ValueError, "reserved"):
                build_language_pack.validate_provenance({
                    reserved_name: {"license": "CC0-1.0", "source_sha256": "a" * 64}
                })

    def test_compiler_identity_hashes_aosp_and_generated_java_inputs(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            aosp = directory / "aosp" / "Dicttool.java"
            generated = directory / "generated" / "CommandList.java"
            aosp.parent.mkdir()
            generated.parent.mkdir()
            aosp.write_text("class Dicttool {}\n", encoding="utf-8")
            generated.write_text("class CommandList {}\n", encoding="utf-8")

            with mock.patch.object(
                build_language_pack, "jdk_identity", return_value={
                    "java_path": "/pinned-jdk/bin/java",
                    "java_version": "17.0.19",
                    "javac_path": "/pinned-jdk/bin/javac",
                    "javac_version": "javac 17.0.19",
                }
            ):
                identity = build_language_pack.compiler_identity(
                    [("aosp/Dicttool.java", aosp), ("generated/CommandList.java", generated)]
                )
                generated.write_text("class CommandList { int changed; }\n", encoding="utf-8")
                changed_identity = build_language_pack.compiler_identity(
                    [("aosp/Dicttool.java", aosp), ("generated/CommandList.java", generated)]
                )

        self.assertEqual(build_language_pack.AOSP_COMMIT, identity["aosp_revision"])
        self.assertIn("builder", identity)
        self.assertEqual(
            {"java_version": "17.0.19", "javac_version": "javac 17.0.19"}, identity["jdk"]
        )
        self.assertNotEqual(identity["input_sha256"], changed_identity["input_sha256"])

    def test_builder_rejects_input_output_collision(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            input_path = pathlib.Path(temporary_directory) / "input.combined"
            input_path.write_text("input", encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "input and output"):
                build_language_pack.validate_paths(input_path, input_path, input_path.with_suffix(".json"))

    def test_builder_rejects_input_manifest_collision(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            input_path = pathlib.Path(temporary_directory) / "input.combined"
            input_path.write_text("input", encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "input and manifest"):
                build_language_pack.validate_paths(input_path, input_path.with_suffix(".dict"), input_path)

    def test_builder_rejects_output_manifest_collision(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            output = pathlib.Path(temporary_directory) / "output.dict"

            with self.assertRaisesRegex(ValueError, "output and manifest"):
                build_language_pack.validate_paths(output.with_suffix(".combined"), output, output)

    def test_builder_rejects_resolved_path_aliases(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            input_path = directory / "input.combined"
            input_path.write_text("input", encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "input and output"):
                build_language_pack.validate_paths(
                    input_path, directory / "." / "input.combined", directory / "manifest.json"
                )

    def test_builder_rejects_existing_hard_link_aliases(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            input_path = directory / "input.combined"
            output = directory / "output.dict"
            input_path.write_text("input", encoding="utf-8")
            output.hardlink_to(input_path)

            with self.assertRaisesRegex(ValueError, "input and output"):
                build_language_pack.validate_paths(input_path, output, directory / "manifest.json")

    def test_builder_rejects_collisions_before_creating_output_directories(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            words = directory / "words.tsv"
            ngrams = directory / "ngrams.tsv"
            provenance = directory / "provenance.json"
            words.write_text("hello\t1\n", encoding="utf-8")
            ngrams.write_text("", encoding="utf-8")
            provenance.write_text("{}", encoding="utf-8")
            collision = directory / "generated" / "output.dict"
            arguments = [
                str(BUILDER), "--source", str(directory), "--locale", "en",
                "--word-frequency-tsv", str(words), "--ngram-tsv", str(ngrams),
                "--provenance", str(provenance),
                "--output", str(collision), "--manifest", str(collision),
            ]

            with mock.patch.object(sys, "argv", arguments), \
                    mock.patch.object(pathlib.Path, "mkdir") as mkdir, \
                    mock.patch.dict(os.environ, {"SOURCE_DATE_EPOCH": "0"}), \
                    mock.patch("sys.stderr", new_callable=io.StringIO):
                with self.assertRaises(SystemExit) as error:
                    build_language_pack.main()

            self.assertEqual(error.exception.code, 2)
            mkdir.assert_not_called()

    def test_builder_requires_an_explicit_source_and_never_clones(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            words = directory / "words.tsv"
            ngrams = directory / "ngrams.tsv"
            provenance = directory / "provenance.json"
            words.write_text("hello\t1\n", encoding="utf-8")
            ngrams.write_text("", encoding="utf-8")
            provenance.write_text("{}", encoding="utf-8")
            arguments = [
                str(BUILDER), "--locale", "en", "--word-frequency-tsv", str(words),
                "--ngram-tsv", str(ngrams), "--provenance", str(provenance),
                "--output", str(directory / "output.dict"),
                "--manifest", str(directory / "output.json"),
            ]

            with mock.patch.object(sys, "argv", arguments), \
                    mock.patch.object(build_language_pack, "run") as run, \
                    mock.patch.object(build_language_pack, "verified_checkout"), \
                    mock.patch.object(build_language_pack, "build"), \
                    mock.patch("sys.stderr", new_callable=io.StringIO):
                with self.assertRaises(SystemExit) as error:
                    build_language_pack.main()

            self.assertEqual(error.exception.code, 2)
            run.assert_not_called()

    def test_canonical_combined_input_is_stable(self):
        combined = FIXTURE_DIR / "minimal_en.combined"

        self.assertEqual(
            combined.read_text(encoding="utf-8"),
            "dictionary=main,locale=en\n"
            "word=hello,f=255\n"
            "bigram=there,f=90\n"
            "bigram=world,f=100\n"
            "word=there,f=180\n"
            "word=world,f=200\n",
        )
        self.assertEqual(
            hashlib.sha256(combined.read_bytes()).hexdigest(),
            "1eef46e0e80f357d6196b184f3067ed6c1881ae7dfcc6693d8009353fc712c5b",
        )

    def test_generated_fixture_has_fixed_manifest_and_format_202_header(self):
        output = FIXTURE_DIR / "minimal_en.dict"
        manifest = FIXTURE_DIR / "minimal_en.json"

        self.assertEqual(output.read_bytes()[:6], b"\x9b\xc1\x3a\xfe\x00\xca")
        output_sha256 = hashlib.sha256(output.read_bytes()).hexdigest()
        data = json.loads(manifest.read_text(encoding="utf-8"))
        self.assertEqual("en", data["locale"])
        self.assertEqual(202, data["format_version"])
        self.assertEqual("1970-01-01T00:00:00Z", data["timestamp"])
        self.assertEqual(build_language_pack.AOSP_COMMIT, data["compiler"]["aosp_revision"])
        self.assertEqual("17.0.19", data["compiler"]["jdk"]["java_version"])
        self.assertEqual("javac 17.0.19", data["compiler"]["jdk"]["javac_version"])
        self.assertEqual(output_sha256, data["output_sha256"])
        self.assertEqual("CC0-1.0", data["sources"]["fixture"]["license"])

    def test_registry_accepts_only_supported_development_pack_with_matching_manifest_and_hash(self):
        registry = build_language_pack.load_language_packs(
            FIXTURE_DIR / "language_packs.json", development_only=True
        )

        self.assertEqual(["en"], [pack["locale"] for pack in registry])
        self.assertEqual("minimal_en.dict", registry[0]["dictionary"])
        self.assertEqual("CC0-1.0", registry[0]["asset_license"])
        self.assertEqual("ATTRIBUTION.en.md", registry[0]["attribution"])

    def test_registry_rejects_a_production_style_entry_without_asset_metadata(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            registry_path = pathlib.Path(temporary_directory) / "language_packs.json"
            registry = json.loads((FIXTURE_DIR / "language_packs.json").read_text(encoding="utf-8"))
            registry["packs"] = [registry["packs"][0]]
            registry["packs"][0]["dictionary"] = "minimal_en.dict"
            registry["packs"][0]["manifest"] = "minimal_en.json"
            registry["packs"][0].pop("asset_license")
            registry["packs"][0].pop("attribution")
            registry_path.write_text(json.dumps(registry), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "asset_license"):
                build_language_pack.load_language_packs(registry_path)

    def test_registry_rejects_an_artifact_pack_with_a_missing_attribution_file(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            registry_path = pathlib.Path(temporary_directory) / "language_packs.json"
            registry = json.loads((FIXTURE_DIR / "language_packs.json").read_text(encoding="utf-8"))
            registry["packs"] = [registry["packs"][0]]
            registry["packs"][0]["dictionary"] = "minimal_en.dict"
            registry["packs"][0]["manifest"] = "minimal_en.json"
            registry["packs"][0]["attribution"] = "missing-attribution.md"
            registry_path.write_text(json.dumps(registry), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "attribution file must exist"):
                build_language_pack.load_language_packs(registry_path)

    def test_production_registry_promotes_only_gsw_with_locked_ready_assets(self):
        registry_path = ROOT / "assets" / "latinime" / "packs" / "language_packs.json"
        registry = json.loads(registry_path.read_text(encoding="utf-8"))

        self.assertEqual(["de", "de-CH", "en", "gsw"], [pack["locale"] for pack in build_language_pack.load_language_packs(registry_path)])
        self.assertEqual(["de", "de-CH", "en", "gsw"], [pack["locale"] for pack in registry["packs"]])
        asset_licenses = {
            "de": "CC BY 4.0, CC BY 2.0 FR",
            "de-CH": "CC BY 4.0, CC BY 2.0 FR, Apache-2.0, CC BY-SA 4.0 (openthesaurus Helvetismen)",
            "en": "CC BY 4.0, CC BY 2.0 FR",
            "gsw": "CC BY-NC-SA 4.0",
        }
        for pack, source_url, source_version, state in zip(registry["packs"], (
            "https://codeberg.org/Helium314/aosp-dictionaries",
            "https://codeberg.org/Helium314/aosp-dictionaries",
            "https://codeberg.org/Helium314/aosp-dictionaries",
            "https://www.swissubase.ch/en/catalogue/studies/20154/19410/overview",
        ), (
            "69afafc3887d189515fa0be8b4585b91df80b92d",
            "69afafc3887d189515fa0be8b4585b91df80b92d",
            "69afafc3887d189515fa0be8b4585b91df80b92d",
            "1.0",
        ), ("ready", "ready", "ready", "ready")):
            self.assertEqual(state, pack["state"])
            self.assertEqual(asset_licenses[pack["locale"]], pack["asset_license"])
            self.assertTrue((registry_path.parent / pack["attribution"]).is_file())
            self.assertEqual("locked", pack["acquisition_lock"]["state"])
            self.assertEqual(source_url, pack["acquisition_lock"]["url"])
            self.assertEqual(source_version, pack["acquisition_lock"]["version"])
            self.assertTrue(pack["output_sha256"])
            self.assertFalse(pack["development_supported"])
            self.assertEqual(pack["locale"] + ".dict", pack["dictionary"])
            self.assertEqual(pack["locale"] + ".json", pack["manifest"])
            self.assertFalse(pathlib.PurePath(pack["dictionary"]).is_absolute())
            self.assertFalse(pathlib.PurePath(pack["manifest"]).is_absolute())

    def test_registry_rejects_source_pending_pack_without_a_source_url(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            registry_path = pathlib.Path(temporary_directory) / "language_packs.json"
            registry_path.write_text(json.dumps({
                "format_version": 202,
                "packs": [{
                    "asset_license": "CC BY 3.0",
                    "attribution": str((FIXTURE_DIR / "ATTRIBUTION.en.md").resolve()),
                    "acquisition_lock": "pending",
                    "dictionary": "en.dict",
                    "locale": "en",
                    "manifest": "en.json",
                    "source_metadata": "sources/en.acquisition.json",
                    "source_revision": None,
                    "source_sha256": None,
                    "source_version": "v3",
                    "state": "source_pending",
                }],
            }), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "source_url"):
                build_language_pack.load_language_packs(registry_path)

    def test_registry_rejects_source_pending_pack_without_planned_artifact_paths(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            registry_path = pathlib.Path(temporary_directory) / "language_packs.json"
            registry_path.write_text(json.dumps({
                "format_version": 202,
                "packs": [{
                    "asset_license": "CC BY 3.0",
                    "attribution": str((FIXTURE_DIR / "ATTRIBUTION.en.md").resolve()),
                    "acquisition_lock": "pending",
                    "locale": "en",
                    "source_metadata": "sources/en.acquisition.json",
                    "source_revision": None,
                    "source_sha256": None,
                    "source_url": "https://example.invalid/source",
                    "source_version": "v3",
                    "state": "source_pending",
                }],
            }), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "dictionary"):
                build_language_pack.load_language_packs(registry_path)

    def test_registry_rejects_absolute_source_pending_artifact_paths(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            registry_path = pathlib.Path(temporary_directory) / "language_packs.json"
            registry_path.write_text(json.dumps({
                "format_version": 202,
                "packs": [{
                    "asset_license": "CC BY 3.0",
                    "attribution": str((FIXTURE_DIR / "ATTRIBUTION.en.md").resolve()),
                    "acquisition_lock": "pending",
                    "dictionary": "/planned/en.dict",
                    "locale": "en",
                    "manifest": "en.json",
                    "source_metadata": "sources/en.acquisition.json",
                    "source_revision": None,
                    "source_sha256": None,
                    "source_url": "https://example.invalid/source",
                    "source_version": "v3",
                    "state": "source_pending",
                }],
            }), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "relative"):
                build_language_pack.load_language_packs(registry_path)

    def test_registry_rejects_source_pending_pack_with_an_unlocked_hash(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            registry_path = pathlib.Path(temporary_directory) / "language_packs.json"
            registry_path.write_text(json.dumps({
                "format_version": 202,
                "packs": [{
                    "asset_license": "CC BY 3.0",
                    "attribution": str((FIXTURE_DIR / "ATTRIBUTION.en.md").resolve()),
                    "acquisition_lock": "pending",
                    "dictionary": "en.dict",
                    "locale": "en",
                    "manifest": "en.json",
                    "source_metadata": "sources/en.acquisition.json",
                    "source_revision": None,
                    "source_sha256": "a" * 64,
                    "source_url": "https://example.invalid/source",
                    "source_version": "v3",
                    "state": "source_pending",
                }],
            }), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "acquisition_lock"):
                build_language_pack.load_language_packs(registry_path)

    def test_ready_pack_rejects_an_unlocked_acquisition(self):
        pack = json.loads((FIXTURE_DIR / "language_packs.json").read_text(encoding="utf-8"))["packs"][0]
        pack["acquisition_lock"] = "unlocked"
        pack["source_sha256"] = None

        with self.assertRaisesRegex(ValueError, "source_sha256"):
            build_language_pack.validate_registry_entry(pack)

    def test_ready_production_pack_requires_a_locked_source_hash(self):
        pack = json.loads((FIXTURE_DIR / "language_packs.json").read_text(encoding="utf-8"))["packs"][0]

        with self.assertRaisesRegex(ValueError, "source_sha256"):
            build_language_pack.validate_registry_entry(pack)

    def test_registry_rejects_traversal_or_absolute_ready_builder_inputs(self):
        for field, value in (
            ("word_frequency_tsv", "../sources/en.words.tsv"),
            ("ngram_tsv", "/sources/en.ngrams.tsv"),
            ("provenance", "../sources/en.provenance.json"),
        ):
            with self.subTest(field=field), tempfile.TemporaryDirectory() as temporary_directory:
                directory = pathlib.Path(temporary_directory)
                registry_path = directory / "language_packs.json"
                registry = json.loads((FIXTURE_DIR / "language_packs.json").read_text(encoding="utf-8"))
                for name in ("minimal_en.dict", "minimal_en.json", "ATTRIBUTION.en.md"):
                    (directory / name).write_bytes((FIXTURE_DIR / name).read_bytes())
                registry["packs"] = [registry["packs"][0]]
                registry["packs"][0]["dictionary"] = "minimal_en.dict"
                registry["packs"][0]["manifest"] = "minimal_en.json"
                registry["packs"][0]["attribution"] = "ATTRIBUTION.en.md"
                registry["packs"][0][field] = value
                registry_path.write_text(json.dumps(registry), encoding="utf-8")

                with self.assertRaisesRegex(ValueError, "under the registry|relative"):
                    build_language_pack.load_language_packs(registry_path)

    def test_registry_rejects_traversal_in_ready_or_pending_file_references(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            registry_path = pathlib.Path(temporary_directory) / "language_packs.json"
            ready = json.loads((FIXTURE_DIR / "language_packs.json").read_text(encoding="utf-8"))["packs"][0]
            ready["dictionary"] = "minimal_/../../minimal_en.dict"
            registry_path.write_text(json.dumps({"format_version": 202, "fixture_only": True, "packs": [ready]}), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "under the registry"):
                build_language_pack.load_language_packs(registry_path)

            pending = {
                "asset_license": "CC BY 3.0",
                "attribution": "ATTRIBUTION.en.md",
                "acquisition_lock": "pending",
                "dictionary": "en.dict",
                "locale": "en",
                "manifest": "en.json",
                "source_metadata": "../sources/en.acquisition.json",
                "source_revision": None,
                "source_sha256": None,
                "source_url": "https://example.invalid/source",
                "source_version": "v3",
                "state": "source_pending",
            }
            registry_path.write_text(json.dumps({"format_version": 202, "packs": [pending]}), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "under the registry"):
                build_language_pack.load_language_packs(registry_path)

    def test_registry_rejects_duplicate_locales_and_non_object_shapes(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            registry_path = pathlib.Path(temporary_directory) / "language_packs.json"
            pack = json.loads((FIXTURE_DIR / "language_packs.json").read_text(encoding="utf-8"))["packs"][0]
            registry_path.write_text(json.dumps({"format_version": 202, "fixture_only": True, "packs": [pack, pack]}), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "duplicate locale"):
                build_language_pack.load_language_packs(registry_path)

            registry_path.write_text(json.dumps([]), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "invalid format"):
                build_language_pack.load_language_packs(registry_path)

            registry_path.write_text(json.dumps({"format_version": 202, "packs": ["not-an-object"]}), encoding="utf-8")
            with self.assertRaisesRegex(ValueError, "entry must be an object"):
                build_language_pack.load_language_packs(registry_path)

    def test_registry_rejects_an_unknown_pack_state(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            registry_path = pathlib.Path(temporary_directory) / "language_packs.json"
            registry = json.loads((FIXTURE_DIR / "language_packs.json").read_text(encoding="utf-8"))
            registry["packs"] = [registry["packs"][0]]
            registry["packs"][0]["attribution"] = str((FIXTURE_DIR / "ATTRIBUTION.en.md").resolve())
            registry["packs"][0]["dictionary"] = str((FIXTURE_DIR / "minimal_en.dict").resolve())
            registry["packs"][0]["manifest"] = str((FIXTURE_DIR / "minimal_en.json").resolve())
            registry["packs"][0]["state"] = "unknown"
            registry_path.write_text(json.dumps(registry), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "state"):
                build_language_pack.load_language_packs(registry_path)

    def test_gsw_attribution_names_generated_asset_license_obligations(self):
        attribution = (ROOT / "assets" / "latinime" / "packs" / "ATTRIBUTION.gsw.md").read_text(encoding="utf-8")

        self.assertIn("CC BY-NC-SA 4.0 requires attribution", attribution)
        self.assertIn("ShareAlike", attribution)
        self.assertIn("generated GSW asset", attribution)

    def test_production_attributions_identify_sources_licenses_and_transformations(self):
        directory = ROOT / "assets" / "latinime" / "packs"
        english = (directory / "ATTRIBUTION.en.md").read_text(encoding="utf-8")
        german = (directory / "ATTRIBUTION.de.md").read_text(encoding="utf-8")
        swiss = (directory / "ATTRIBUTION.de-CH.md").read_text(encoding="utf-8")
        gsw = (directory / "ATTRIBUTION.gsw.md").read_text(encoding="utf-8")

        for attribution in (english, german, swiss):
            self.assertIn("https://tatoeba.org", attribution)
            self.assertIn("https://creativecommons.org/licenses/by/2.0/fr/", attribution)
        for attribution in (english, german):
            self.assertIn("Leipzig Corpora Collection", attribution)
            self.assertIn("Helium314/aosp-dictionaries", attribution)
            self.assertIn("https://creativecommons.org/licenses/by/4.0/", attribution)
            self.assertIn("format 202", attribution)
            self.assertIn("replaces the previous ECDC", attribution)
        self.assertIn("Leipzig Corpora Collection", swiss)
        self.assertIn("OpenBoard", swiss)
        self.assertIn("Apache-2.0", swiss)
        self.assertIn("https://creativecommons.org/licenses/by-sa/4.0/", swiss)
        self.assertIn("distinct from the dialect (gsw) pack", swiss)
        self.assertIn("ArchiMob", gsw)
        self.assertIn("https://www.swissubase.ch/en/catalogue/studies/20154/19410/overview", gsw)
        self.assertIn("https://creativecommons.org/licenses/by-nc-sa/4.0/", gsw)
        self.assertIn("transformed into a frequency dictionary", gsw)
        self.assertIn("attribution", gsw)
        self.assertIn("ShareAlike", gsw)

    def test_registry_rejects_an_entry_with_a_stale_output_hash(self):
        with tempfile.TemporaryDirectory() as temporary_directory:
            directory = pathlib.Path(temporary_directory)
            registry_path = directory / "language_packs.json"
            registry = json.loads((FIXTURE_DIR / "language_packs.json").read_text(encoding="utf-8"))
            for name in ("minimal_en.dict", "minimal_en.json", "ATTRIBUTION.en.md"):
                (directory / name).write_bytes((FIXTURE_DIR / name).read_bytes())
            registry["packs"][0]["dictionary"] = "minimal_en.dict"
            registry["packs"][0]["manifest"] = "minimal_en.json"
            registry["packs"][0]["attribution"] = "ATTRIBUTION.en.md"
            registry["packs"][0]["output_sha256"] = "0" * 64
            registry_path.write_text(json.dumps(registry), encoding="utf-8")

            with self.assertRaisesRegex(ValueError, "does not match its manifest"):
                build_language_pack.load_language_packs(registry_path)

class MultiShardProvenanceTest(unittest.TestCase):
    LOCK = {
        "state": "locked",
        "url": "https://example.test/src",
        "version": "v1",
        "shards": [
            {"name": "a.combined", "sha256": "a" * 64},
            {"name": "b.combined", "sha256": "b" * 64},
        ],
    }

    @staticmethod
    def _corpus(name, sha, shard=None):
        source = {
            "type": "external_corpus",
            "license": "Test License",
            "source_sha256": sha,
            "url": "https://example.test/" + name,
            "version": "v1",
        }
        if shard is not None:
            source["shard"] = shard
        return source

    def test_multi_shard_accepts_one_corpus_per_shard(self):
        provenance = {
            "s1": self._corpus("a.combined", "a" * 64, "a.combined"),
            "s2": self._corpus("b.combined", "b" * 64, "b.combined"),
        }
        self.assertEqual(
            provenance,
            build_language_pack.validate_provenance(provenance, acquisition_lock=self.LOCK),
        )

    def test_multi_shard_rejects_duplicate_shard_name(self):
        provenance = {
            "s1": self._corpus("a.combined", "a" * 64, "a.combined"),
            "s2": self._corpus("b.combined", "b" * 64, "a.combined"),
        }
        with self.assertRaisesRegex(ValueError, "unique acquisition shard"):
            build_language_pack.validate_provenance(provenance, acquisition_lock=self.LOCK)

    def test_multi_shard_rejects_unknown_shard_name(self):
        provenance = {
            "s1": self._corpus("a.combined", "a" * 64, "missing.combined"),
            "s2": self._corpus("b.combined", "b" * 64, "b.combined"),
        }
        with self.assertRaisesRegex(
                ValueError, "names an unknown acquisition shard"):
            build_language_pack.validate_provenance(provenance, acquisition_lock=self.LOCK)

    def test_multi_shard_duplicate_message_is_distinct_from_unknown(self):
        provenance = {
            "s1": self._corpus("a.combined", "a" * 64, "a.combined"),
            "s2": self._corpus("b.combined", "b" * 64, "./a.combined"),
        }
        with self.assertRaisesRegex(
                ValueError, "unique acquisition shard names"):
            build_language_pack.validate_provenance(provenance, acquisition_lock=self.LOCK)

    def test_multi_shard_accepts_dot_prefixed_shard_names(self):
        provenance = {
            "s1": self._corpus("a.combined", "a" * 64, "./a.combined"),
            "s2": self._corpus("b.combined", "b" * 64, "b.combined"),
        }
        self.assertEqual(
            provenance,
            build_language_pack.validate_provenance(
                provenance, acquisition_lock=self.LOCK
            ),
        )

    def test_multi_shard_rejects_incomplete_coverage(self):
        provenance = {"s1": self._corpus("a.combined", "a" * 64, "a.combined")}
        with self.assertRaisesRegex(ValueError, "cover every acquisition shard"):
            build_language_pack.validate_provenance(provenance, acquisition_lock=self.LOCK)

    def test_multi_shard_rejects_shard_hash_mismatch(self):
        provenance = {
            "s1": self._corpus("a.combined", "c" * 64, "a.combined"),
            "s2": self._corpus("b.combined", "b" * 64, "b.combined"),
        }
        with self.assertRaisesRegex(ValueError, "must match its acquisition shard"):
            build_language_pack.validate_provenance(provenance, acquisition_lock=self.LOCK)

    def test_single_shard_keeps_canonical_lock_hash_semantics(self):
        single = {
            "state": "locked",
            "url": "https://example.test/src",
            "version": "v1",
            "shards": [{"name": "one.zip", "sha256": "1" * 64}],
        }
        provenance = {
            "only": self._corpus(
                "one.zip",
                build_language_pack.acquisition_lock_sha256(single),
            )
        }
        provenance["only"]["url"] = single["url"]
        self.assertEqual(
            provenance,
            build_language_pack.validate_provenance(provenance, acquisition_lock=single),
        )

    def test_single_shard_still_rejects_foreign_hash(self):
        single = {
            "state": "locked",
            "url": "https://example.test/src",
            "version": "v1",
            "shards": [{"name": "one.zip", "sha256": "1" * 64}],
        }
        provenance = {"only": self._corpus("one.zip", "2" * 64)}
        with self.assertRaisesRegex(ValueError, "must match the acquisition lock"):
            build_language_pack.validate_provenance(provenance, acquisition_lock=single)

    def test_single_shard_rejects_declared_shard(self):
        single = {
            "state": "locked",
            "url": "https://example.test/src",
            "version": "v1",
            "shards": [{"name": "one.zip", "sha256": "1" * 64}],
        }
        provenance = {
            "only": self._corpus(
                "one.zip",
                build_language_pack.acquisition_lock_sha256(single),
            )
        }
        provenance["only"]["url"] = single["url"]
        provenance["only"]["shard"] = "one.zip"
        with self.assertRaisesRegex(
                ValueError,
                "single-shard provenance must not declare acquisition shard names"):
            build_language_pack.validate_provenance(provenance, acquisition_lock=single)


if __name__ == "__main__":
    unittest.main()

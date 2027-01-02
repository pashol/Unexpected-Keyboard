#!/usr/bin/env python3
"""Rebuild the en, de and de-CH packs from the sources in sources/aosp-dictionaries.md.

The java and javac on PATH must be the pinned version, see build_language_pack.py.
The gsw pack is left as it is, its corpus isn't available.
"""

import argparse
import gzip
import hashlib
import json
import pathlib
import sys
import tempfile

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parents[2]))
from tools.prediction import build_language_pack as builder
from tools.prediction import import_aosp_combined
from tools.prediction import import_google_books_ngrams


ROOT = pathlib.Path(__file__).resolve().parents[2]
PACKS = ROOT / "assets" / "latinime" / "packs"
AOSP_DICTIONARIES = {
    "license": "CC BY 4.0",
    "url": "https://codeberg.org/Helium314/aosp-dictionaries",
    "version": "69afafc3887d189515fa0be8b4585b91df80b92d",
}
OPENBOARD = {
    "license": "Apache-2.0",
    "url": "https://github.com/openboard-team/openboard/raw/v1.4.5/dictionaries/de_wordlist.combined.gz",
    "version": "v1.4.5",
}
TATOEBA = {
    "license": "CC BY 2.0 FR",
    "url": "https://downloads.tatoeba.org/exports/per_language/",
    "version": "export downloaded on 2027-01-02",
}
MAIN_DE = ("main_de.combined", AOSP_DICTIONARIES,
           "873f0c90e104c574609d8da6a938e4a7c951d53e20cddc1b66301d4d37752b6d")
DEU = ("deu_sentences.tsv.bz2", TATOEBA,
       "dc56c411041fed2d56e3e98e203818da32906f76e1bb102c7236acc1bcd2c294")
# The word list, the sentences and the overlay. Each has a name, an origin and a hash.
SOURCES = {
    "de": (MAIN_DE, DEU, None),
    "de-CH": (MAIN_DE, DEU, (
        "openboard_de_CH_wordlist.combined.gz", OPENBOARD,
        "58841f047644ef8472378271de08d30ad80fa08f1902991159db7dc2018a0398")),
    "en": (
        ("main_en_US.combined", AOSP_DICTIONARIES,
         "466c2eb4737fa1a9453e5f4a33337db8dd703f75012b70c2534490fd189c9487"),
        ("eng_sentences.tsv.bz2", TATOEBA,
         "97eeb4cdb9ea60c4c90501fbf50b39896e2effa99bf44690da876e5b74f83ebf"), None),
}


def write_json(path, data):
    path.write_text(json.dumps(data, indent=2, sort_keys=True) + "\n", encoding="utf-8")


def set_download(pack, dictionary):
    """Publish the content of ``dictionary``. Previous files are kept for the released app."""
    name = hashlib.sha256(dictionary).hexdigest()[:16] + "-" + pack["dictionary"] + ".gz"
    directory = PACKS / "download"
    directory.mkdir(exist_ok=True)
    data = gzip.compress(dictionary, 9, mtime=0)
    (directory / name).write_bytes(data)
    pack["download"] = "download/" + name
    pack["download_size"] = len(data)


def rebuild(pack, downloads, aosp, work):
    locale = pack["locale"]
    words_source, sentences, overlay = SOURCES[locale]
    words, ngrams, report = (work / (locale + suffix) for suffix in
                             (".words.tsv", ".ngrams.tsv", ".report.json"))
    arguments = [
        "--input", downloads / words_source[0], "--input-sha256", words_source[2],
        "--sentences", downloads / sentences[0], "--sentences-sha256", sentences[2],
        "--minimum-count", 1, "--top-targets", 16, "--minimum-word-frequency", 20,
        "--one-word-targets", 64, "--two-word-targets", 4,
        "--words-output", words, "--ngrams-output", ngrams, "--report-output", report,
    ]
    if overlay:
        arguments += ["--map", "\u00df:ss", "--overlay", downloads / overlay[0],
                      "--overlay-sha256", overlay[2]]
    import_aosp_combined.main([str(a) for a in arguments])

    shards = [s for s in SOURCES[locale] if s]
    lock = {
        "shards": [{"name": name, "sha256": digest} for name, _, digest in shards],
        "state": "locked",
        "url": AOSP_DICTIONARIES["url"],
        "version": AOSP_DICTIONARIES["version"],
    }
    provenance = {
        name: {**origin, "shard": name, "source_sha256": digest, "type": "external_corpus"}
        for name, origin, digest in shards}
    builder.validate_provenance(provenance, acquisition_lock=lock)
    words_tsv, ngrams_tsv = builder.resolve_tsv_inputs(words, ngrams)
    combined = work / (locale + ".combined")
    combined.write_text(builder.combined_source(locale, words, ngrams, True), encoding="utf-8")
    output = work / pack["dictionary"]
    manifest_path = PACKS / pack["manifest"]
    builder.build(aosp, combined, output, manifest_path, lambda compiler: builder.manifest_data(
        locale, words_tsv, ngrams_tsv, combined, output, provenance, 0, compiler))
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))

    write_json(PACKS / pack["attestation"], {
        "acquisition_lock_sha256": builder.acquisition_lock_sha256(lock),
        "combined_source_sha256": manifest["combined_source_sha256"],
        "compiler": manifest["compiler"],
        "final_assets": {
            "dictionary_sha256": manifest["output_sha256"],
            "manifest_sha256": builder.sha256(manifest_path),
        },
        "format_version": 1,
        "generated_inputs": {
            "ngrams": {"sha256": manifest["sources"]["ngram_tsv"]["sha256"]},
            "words": {"sha256": manifest["sources"]["word_frequency_tsv"]["sha256"]},
        },
        "importer_reports": {
            "generation_manifest_sha256": builder.sha256(
                import_google_books_ngrams.current_manifest_path(words, ngrams)),
            "generation_report_sha256": builder.sha256(report),
        },
        "locale": locale,
        "source_provenance": manifest["sources"],
    })
    licenses = dict.fromkeys(origin["license"] for _, origin, _ in shards)
    if overlay:
        licenses["CC BY-SA 4.0 (openthesaurus Helvetismen)"] = None
    pack.update({
        "acquisition_lock": lock,
        "asset_license": ", ".join(licenses),
        "attestation_sha256": builder.sha256(PACKS / pack["attestation"]),
        "output_sha256": manifest["output_sha256"],
        "source_sha256": builder.acquisition_lock_sha256(lock),
    })
    set_download(pack, output.read_bytes())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--downloads", required=True, type=pathlib.Path)
    parser.add_argument("--aosp", required=True, type=pathlib.Path,
                        help="LatinIME checkout at the pinned revision")
    arguments = parser.parse_args()
    aosp = builder.verified_checkout(arguments.aosp)
    registry_path = PACKS / "language_packs.json"
    registry = json.loads(registry_path.read_text(encoding="utf-8"))
    with tempfile.TemporaryDirectory(prefix="packs-") as work:
        for pack in registry["packs"]:
            if pack["locale"] in SOURCES:
                rebuild(pack, arguments.downloads, aosp, pathlib.Path(work))
    write_json(registry_path, registry)
    builder.load_language_packs(registry_path)


if __name__ == "__main__":
    main()

# Helium314 aosp-dictionaries wordlists (EN, DE, DE-CH)

The `en`, `de`, and `de-CH` production packs are built from the Leipzig Corpora
Collection wordlists compiled by https://codeberg.org/Helium314/aosp-dictionaries
(wordlists_experimental), pinned at Codeberg commit
`69afafc3887d189515fa0be8b4585b91df80b92d`:

- `main_en_US.combined` — SHA-256
  `466c2eb4737fa1a9453e5f4a33337db8dd703f75012b70c2534490fd189c9487`
  https://codeberg.org/Helium314/aosp-dictionaries/raw/commit/69afafc3887d189515fa0be8b4585b91df80b92d/wordlists_experimental/main_en_US.combined
  CC BY 4.0
- `main_de.combined` — SHA-256
  `873f0c90e104c574609d8da6a938e4a7c951d53e20cddc1b66301d4d37752b6d`
  https://codeberg.org/Helium314/aosp-dictionaries/raw/commit/69afafc3887d189515fa0be8b4585b91df80b92d/wordlists_experimental/main_de.combined
  CC BY 4.0

The `de-CH` pack additionally overlays the OpenBoard v1.4.5 Swiss wordlist:

- `de_wordlist.combined.gz` — SHA-256
  `58841f047644ef8472378271de08d30ad80fa08f1902991159db7dc2018a0398`
  https://github.com/openboard-team/openboard/raw/v1.4.5/dictionaries/de_wordlist.combined.gz
  Apache-2.0 (OpenBoard); the upstream source note credits added Helvetismen to
  openthesaurus.de "Schweizer Wörter" under CC BY-SA 4.0.

All three packs count the word sequences in the sentences of https://tatoeba.org,
exported per language and downloaded on 2027-01-02. The exports are replaced every
week, a newer one needs new hashes in `rebuild_production_packs.py`:

- `deu_sentences.tsv.bz2` — SHA-256
  `dc56c411041fed2d56e3e98e203818da32906f76e1bb102c7236acc1bcd2c294`
  https://downloads.tatoeba.org/exports/per_language/deu/deu_sentences.tsv.bz2
- `eng_sentences.tsv.bz2` — SHA-256
  `97eeb4cdb9ea60c4c90501fbf50b39896e2effa99bf44690da876e5b74f83ebf`
  https://downloads.tatoeba.org/exports/per_language/eng/eng_sentences.tsv.bz2

Licenses:

- Tatoeba: CC BY 2.0 FR by default, some sentences are CC0. Attribution required.
- Leipzig Corpora Collection: CC BY 4.0 — attribution required, share-alike not
  required. Attribution: "Leipzig Corpora Collection (wortschatz.uni-leipzig.de),
  CC BY 4.0"; compilation by Helium314/aosp-dictionaries.
- Combined effect for `de-CH`: CC BY 4.0 + Apache-2.0 + CC BY-SA 4.0 portions;
  documented in `ATTRIBUTION.de-CH.md`.

Transformations applied by `tools/prediction/import_aosp_combined.py`:

- NFC normalization and deterministic sorting happen in `build_language_pack.py`.
- `de-CH`: literal `ß -> ss` replacement on base and overlay (Swiss orthography);
  collisions keep the maximum frequency. The OpenBoard list is merged union-max.
- Bigram retention is bounded by `--minimum-count` and `--top-targets`.

Acquisition locks (registry `acquisition_lock` objects):

- `en` / `de`: url `https://codeberg.org/Helium314/aosp-dictionaries`,
  version `69afafc3887d189515fa0be8b4585b91df80b92d`, single shard named like the
  downloaded file.
- `de-CH`: same url/version, two shards (`main_de.combined`,
  `openboard_de_CH_wordlist.combined.gz`); each provenance corpus names its shard.

Never commit the downloads, generated TSVs, combined sources, or reports.
To rebuild and promote the packs, put the files above in a directory (the OpenBoard
list is named `openboard_de_CH_wordlist.combined.gz`) and run, with JDK `17.0.19` on
`PATH` and a clean LatinIME checkout at the pinned revision:

```sh
python3 tools/prediction/rebuild_production_packs.py --downloads DIR --aosp LATINIME
```

It writes the manifests, the attestations, the compressed dictionaries and the
registry, then verifies them.

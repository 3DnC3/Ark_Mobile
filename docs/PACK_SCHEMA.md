# Manual pack schema

Version 1. The app opens the core pack read-only and does not bundle it in the APK. User imports are a separate file, described below. The canonical SQL is `tools/pack/pack_schema.sql`. Rebuild and check the sample with:

```
python tools/pack/validate_pack.py --write
python tools/pack/validate_pack.py
python tools/pack/benchmark_pack.py
```

The sample at `tools/pack/sample_pack.sqlite` is placeholder drill text. It is not a procedure. On a device the app reads `Android/data/com.example.arkmobile/files/packs/core.sqlite`.

Imported PDF, TXT, and EPUB files are written to `packs/user.sqlite` with these same tables. The core pack is not modified. Search reads both files. Pack and library search open through a bundled SQLite that includes FTS5. If that engine fails to load, search uses the platform SQLite and scans `chunks`. A pack that already has `chunks_fts` is left as it is. A pack missing `chunks_fts`, or one whose `pack_meta` key `fts_state` is `building`, gets the FTS table built from the stored chunks. The chunk rows are not deleted. `fts_state` is `ready` after a finished build. The sample pack has no `fts_state` row. A row in `pack_meta` named `health:<document_id>` stores a text-health warning. `embeddings_ready` stays `0` until every chunk has a vector from the installed embedder.

## Tables

`PRAGMA user_version` is 1.

`pack_meta(key, value)` stores the identity below. Every required value must match `EmbedderContract` or the app refuses the pack and shows the mismatch. `embeddings_ready` may be `0` or `1`. A `0` still allows keyword search.

| key | required value |
| --- | --- |
| pack_version | 1 |
| embedding_model_name | BAAI/bge-small-en-v1.5 |
| embedding_model_version | 1.5 |
| embedding_dimension | 384 |
| tokenizer | bert-wordpiece-uncased |
| pooling | cls |
| normalization | l2 |
| query_prefix | `Represent this sentence for searching relevant passages: ` |
| max_sequence_length | 512 |
| embeddings_ready | 0 or 1 |

The query prefix has a trailing space. Indexing and querying must use this same model, tokenizer, pooling, and L2 normalization. The query string is the prefix plus the question. A passage string has no prefix. Pooling takes the first 384 floats of the last hidden state (the CLS position) and L2-normalizes them.

`documents(document_id, title, source_name, source)` is one row per manual.

`chunks` is the atomic unit. One passage is one row. One table cell is one row (`kind` = `table_cell`), not one row for the whole table. Columns: `chunk_id`, `document_id`, `source_name`, `page_number`, `section_title`, `body`, `ordinal`, `kind`. `page_number` may be null. `source_name` must match the parent document.

`embeddings(chunk_id, vector)` stores one little-endian float32 blob per chunk. The blob length is `384 * 4` bytes and the vector's L2 norm is 1 within 0.01. When `embeddings_ready` is `0` the table is empty. When it is `1` every chunk has one vector. The sample ships with `embeddings_ready` 0 so the metadata does not claim vectors that were never computed.

`chunks_fts` is FTS5 external content over `body`, `section_title`, and `source_name`, with `content_rowid` = `chunk_id` and the `unicode61` tokenizer. Triggers `chunks_ai`, `chunks_ad`, and `chunks_au` keep the index aligned because external-content FTS5 does not update itself.

## Retrieval

Keyword hits use `bm25(chunks_fts)` when the device SQLite includes the FTS5 module. SQLite bm25 is lower-is-better. Tokens are letters and digits, lowercased, quoted, and combined with OR. The app keeps 40 FTS hits.

The platform SQLite on the LG V60 (LM-V600, Android 13) has no FTS5 module. Pack and library search use the bundled engine instead. If that engine is unavailable, or a query raises `no such module: fts5`, the app scans `body`, `section_title`, and `source_name` with the same whole-word tokens. A scan hit is ranked by how many query tokens appear, then by smaller `chunk_id`. The scan path keeps a 200-row cap per term. The FTS path does not. Desktop SQLite used to build and benchmark the sample does include FTS5. A Recall@3 number from `benchmark_pack.py` is the desktop FTS result. It is not a phone FTS measurement.

Similar passages are a brute-force cosine over the stored blobs, also capped at 40. sqlite-vec is not used. Android's `SQLiteDatabase` cannot load an extension, and the platform build does not include a loadable sqlite-vec. Loading it would mean replacing the SQLite stack. The score is the dot product of two L2-normalized vectors.

`PackRanker` turns bm25 into a higher-is-better ratio against the best FTS hit in the candidate set, maps cosine from [-1, 1] to [0, 1] with `(dot + 1) / 2`, and averages the two when both exist. A hit with only one signal keeps that signal. Ties break toward the smaller `chunk_id`. The screen shows at most 8 passages.

The screen shows the passage text with the query words highlighted, the source, and the page before any answer is written. It does not call the chat model. A separate button can load the answer model after those passages are on screen. An empty result says "Not found in your offline manuals." Remarks that are not in the passages go under "Unverified by library." If the pack file is missing, keyword search still runs once a matching pack is installed. If the embedder files are missing, keyword search still runs and the screen says similar passages are not ranked. Those files are not in the APK. The manual-search screen can download them or sideload them. There is no download URL for a core pack. A sideloaded core pack is copied aside, checked for the identity rows above, and only then replaces `packs/core.sqlite`. A failed check leaves the installed pack in place.

The published files are Teradata/bge-small-en-v1.5 `onnx/model_uint8.onnx` (33976453 bytes, SHA-256 `f73cd6bfeb60c638311baf84937eb1e70b188335499cc3184cdf1e539b4721a8`) and `vocab.txt` (231508 bytes, SHA-256 `07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3`). The app activates them only when both checksums match. One file alone does not count as installed. The graph reads `input_ids` and `attention_mask`. Its `sentence_embedding` output is the CLS vector at sequence index 0 after L2 normalization. Imported passages in `packs/user.sqlite` get vectors only after that pair is installed. The installer does not write vectors into the core pack.

- `models/bge-small-en-v1.5/model_uint8.onnx`
- `models/bge-small-en-v1.5/vocab.txt`

The answer model is also not in the APK. It is ggml-org `Qwen3-1.7B-Q4_K_M.gguf` (1282439264 bytes, SHA-256 `d2387ca2dbfee2ffabce7120d3770dadca0b293052bc2f0e138fdc940d9bc7b5`), run by llama.cpp with a 4096-token context and an empty think block. The manual-search screen can download or sideload it. A checksum failure leaves the installed file. A larger GGUF is installed only when "Allow a larger answer model" is on and the phone reports at least 7 GiB of memory. Installing the answer model does not write vectors into the core pack. The file is `models/qwen3-1.7b/Qwen3-1.7B-Q4_K_M.gguf`. The model unloads after two minutes of inactivity and when the system trims memory.

## Benchmark

`tools/pack/benchmark_pack.py` reads `tools/pack/sample_queries.json`. Recall@3 is the fraction of labeled chunk ids that appear in the top 3. Queries are split into `critical` and `general`. When `embeddings_ready` is 0 the script skips the vector leg. The sample queries are placeholders. A perfect score on that file is a harness check, not a measure of a real manual and not a phone measurement.

Replace `sample_queries.json` with labeled queries later. Do not lower the critical bucket to hide a miss.

# Ark Mobile — Architecture Audit (Master Spec Phase 0 + Phase 2 Evaluation)

Date: 2026-12-12 · Scope: existing app on branch state after the RAG/Identify work.
Constraint honored throughout: no install, no commit/push, no Git history changes.

## 1. AI architecture (existing)

| Area | Finding |
|---|---|
| Runtime | LiteRT-LM Android 0.18.1 (`com.google.ai.edge.litertlm`), CPU backend only (`Backend.CPU()` in `LocalAiManager.createInitializedEngine`). Vision describer also CPU (`GemmaVisionDescriber`). |
| Models | Runtime-downloaded `.litertlm` tiers in chat UI: Qwen3 0.6B (613,722,264 B), 1.7B (977,184,032 B), 4B baseline `qwen3_4b_mixed_int4` (2,272,935,936 B). Vision: Gemma 4 E2B (2,588,147,712 B, Apache-2.0, public HF `litert-community`). Gemma 3n official repos are gated (401 unauthenticated) — not usable for in-app download. |
| Loading | `LocalAiManager` singleton-ish (`shared()`), single LiteRT worker thread, engine+conversation created/init inside worker, failed init never closed, OOM halve-and-retry on `MAX_NUM_TOKENS` (3072). Preloaded from `MainActivity.onCreate`. Manual tier switch via chat spinner (`switchModel`, queued behind in-flight generation). |
| Context | Fixed 3072 max tokens for chat; KV-cache exhaustion handled by conversation reset + one retry. No adaptive context sizing existed before this change. |
| Memory mgmt | Ad-hoc: halve-on-OOM in engine creation, engine close on switch/dispose, vision engine created per-photo and closed immediately. No device-wide resource policy. |
| Prompt pipeline | `AiChatActivity.modelPrompt` → contextual excerpt (reader Ask) takes precedence, else `RagRetriever.buildPrompt` (cited passages, ~6000 char cap). Streaming via `sendMessageAsync` callback → `Flow<AiResponseEvent>`. |

## 2. Knowledge engine (existing)

| Area | Finding |
|---|---|
| Retrieval | `library/rag/RagRetriever`: hybrid-in-one ranked list — document BM25-style chunk scoring (1800-char chunks, 400 overlap, IDF + filename/locator boosts, ≤2 hits/file, ≤4000 chunks, 250k chars/file), ZIM native search (`ZimReference` via libzim, ≤3 passages, fixed scores 60/50/40), Bible KJV **FTS5** (`verses_fts` + `bm25()`) + user marks, map metadata (MBTiles/GPX/KML text). |
| Database | SQLite via `DocumentIndexRepository` (document registry: id, relativePath, extraction status PENDING/EXTRACTING/READY/FAILED, extracted size) + JSON catalog (`library_catalog.json`). No Room. |
| FTS5 | Present only for Bible verses. Documents are scored in-memory per query (acceptable at current library sizes; scales linearly). |
| Embeddings/vector | None yet. LiteRT-LM 0.18.1 exposes `EmbeddingEngine`/`InputData` — a spike with EmbeddingGemma (public `litert-community/embeddinggemma-2-740m-litert-lm`) is feasible later; needs chunk-embedding storage (e.g. BLOB table in the index DB; sqlite-vec optional). Not migrated in this round per spec rule. |
| Chunking | Fixed windows over extracted sidecar text; EPUB/PDF extractors emit section/page markers used as locators. |
| Ranking/citations | Mixed-scale scores across source types (known quirk: ZIM/Bible fixed scores outrank doc BM25 in `RagRetriever.retrieve`); Identify re-ranks by term coverage. Citations rendered as `[source — locator]` in prompts and as clickable `SourceLink`s in chat (ZIM article deep link, document path, Bible ref). |
| Indexing | `DocumentIndexer.ensureIndexed` (idempotent, READY-skip, interrupted-extraction reset, `.partial` sidecar publish). Triggers: checked downloads (`publishSaved`), reader opens (PDF/TXT/HTML/CSV/EPUB), SAF import (`FileImportManager` registers+extracts inline, with categorization). Gap (fixed this round): files copied into library storage externally had no trigger → `FileIngestionManager.scanLibrary` at app start. |
| Archives | ZIMs kept intact, searched via libzim (no extraction/duplication); MBTiles/GPX/KML via metadata readers. |

## 3. File management (existing)

| Area | Finding |
|---|---|
| Library listing | `LibraryFilesActivity` + `LibraryFileVisibility.isUserContent`: hides `databases/`, `extracted/`, caches/index dirs, `*.partial`, `*.json.tmp`, catalog JSONs, `document_index.db*`, `map_memory.db*`, db journals/wal/shm. Internal files were already excluded from normal listing. |
| Categories | `LibraryPaths` categories (9 labeled + Review unclassified); downloads pick a category in Download Center; SAF imports auto-categorize (`DocumentCategoryClassifier` whole-token scoring) or keep an explicit override; ZIMs auto-filed by sampled articles (`ZimCategoryFiling`). |
| Import paths | SAF multi-pick (`ImportActivity`/`FileImportManager`: sniff → document/map/archive dispositions), in-app Download Center (checked pipeline: HEAD size, 5 % reserve via `StorageCapacity`, SHA-256 when sidecar published, libzim validation, atomic replace, Range resume), vision/identify captures (internal), Notepad files. Browser/USB/computer copies into public storage are **not** auto-imported (scoped storage) — only copies placed inside app library storage are swept by the new scan. |
| Types | Storable: PDF/TXT/MD/DOC/DOCX/EPUB/HTML/CSV/JSON/XML/YAML/MBTILES/GPX/KML/ZIM (`LibraryPaths`). Extractors: TXT/MD (+CSV/JSON/XML/YAML as text), PDF, DOCX, EPUB, HTML. `FileType` enum also names DOC/RTF/PPTX/XLSX/IMAGE (detection only — no extractor; they fail as unsupported at extraction, files still stored when storable). Image OCR/vision: ML Kit labels + Gemma vision for Identify only. Audio/video: metadata-only at best (not indexed) — see Phase 3 notes. |
| Relationships | Sidecars keyed by documentId under `documents/extracted/by-id`; catalog JSON is the registry; ZIM internal resources preserved. No explicit relationship records existed — `FileRelationshipManager` (this round) classifies PRIMARY/GENERATED_DERIVATIVE/INTERNAL_INDEX/SYSTEM/TEMPORARY/SUPPORTING_ATTACHMENT/THUMBNAIL for ingestion scans. |
| Hidden/internal | `.partial` downloads, `.txt.partial` extraction temps, DB journals — already excluded from listing and from `textFiles()` walks. |

## 4. Phase 2 evaluation (FTS5 + vectors)

- **SQLite FTS5 for documents**: Benefits — indexed exact/phrase/technical-term search without re-reading chunks per query; scales to large libraries; offline, no new dependency (`sqlite` with FTS5 is in Android's bundled SQLite — verify on device). Costs — migration of chunk storage into the index DB (schema + rebuild job), query-syntax escaping, ranking reconciliation with current BM25-ish scores. Recommendation: adopt incrementally — keep sidecars as canonical text, add FTS5 virtual table fed at extraction time, hybrid-rank FTS hits with existing chunk scores; do not rip out `RagRetriever` first.
- **Vector search**: LiteRT-LM `EmbeddingEngine` + EmbeddingGemma-2-740M (public, Apache-2.0) is the lowest-risk local option (same runtime, arm64). Costs — model download (~450 MB class), embedding generation over all chunks (resource-gated), storage (~384–768 dims × chunks), hybrid ranker tuning. Recommendation: spike behind `RagRetriever.scoreChunks` seam (already documented in code), gated by the new resource manager (never in Low Memory/Emergency), evaluate recall on the seeded test questions before committing.
- **Archive-native search stays** as the ZIM path (exact + ranked libzim search is better than extracting).

## 5. Implemented this round (Phases 1, 3, 4 — additive only)

- `ai/resource/` — `AIResourceManager` (snapshot/mode/policy/scheduler/monitor),
  `DeviceCapabilityDetector` (RAM/CPU/ABI/GL/battery/thermal/storage via
  `ActivityManager`, `BatteryManager`, `PowerManager`, `StatFs`/`StorageCapacity`),
  `ModelSelectionManager` (Lightweight/Standard/Baseline-4B/Advanced profiles,
  resident-memory heuristic, compatibility + recommendation; 4B stays baseline,
  nothing auto-downloads, manual chat tier selection untouched).
  Five operating modes drive context/retrieval budgets and indexing gates;
  a 30 s lifecycle `ResourceMonitor` is available via StateFlow.
- `library/FileIngestionManager` — centralized scan of library storage at app
  start (and reusable by future triggers): primary-document classification,
  idempotent `DocumentIndexer` runs, resource-gated deferral, bounded (200 files/scan).
- `library/FileRelationshipManager` — semantic classification used by the scan;
  listing visibility remains `LibraryFileVisibility` (unchanged behavior).
- `DocumentIndexer` gained `deferrable` (background work yields under memory/
  thermal pressure; reader opens force indexing). EPUB reader gained the missing
  on-open indexing trigger.
- Chat model card shows a resource summary line (mode · free RAM · recommended profile).

## 6. Known limitations / next steps

1. Deleted-file index cleanup: repository has `removeDocument` but no list-all API — scan does not yet prune records for vanished files (READY-skip keeps them harmless; a `findAllPaths` sweep is the follow-up).
2. Context-token budget from the policy is advisory until engine recreation is wired to it (deliberately not done here — engine lifecycle is delicate).
3. GPU/NPU backends remain unverified for Gemma 4 E2B on target hardware; CPU is the verified path.
4. Unsupported formats (RTF/DOC/XLSX/PPTX/images/audio/video) are stored but not text-indexed beyond metadata; OCR for images exists only via ML Kit labels in Identify.
5. FTS5 document index and embedding spike remain Phase 2 follow-ups (see §4) — no migration performed.
6. Browser/Download-folder files still require the in-app import picker (scoped storage); the scan covers copies placed inside app library storage.

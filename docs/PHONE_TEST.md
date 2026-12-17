# Phone test procedure

This is the Phase 8 procedure. The thresholds in the export are an UNVALIDATED ESTIMATE. They are not device results. Fill the measured column from the phone. Do not lower the critical Recall@3 bar below 1.0.

The sample queries are placeholders. A score on that file checks the harness. It is not a score for a real manual.

Do not run `:app:connectedDebugAndroidTest`. That task uninstalls the app and deletes its data.

## What the export records

The settings switch is off until you turn it on. A release build hides the card unless you assemble with `-Park.survivalDiagnostics=true`. The switch still starts off.

A line can contain timings, a status name, a passage count, a token count, a PSS figure, and a bucket score. Search text and manual text are dropped.

| Metric | UNVALIDATED ESTIMATE | Measured |
| --- | --- | --- |
| Cards open, model not loaded | openMs maximum 500 is still printed in the export header. The home screen does not write a cards line. | |
| Search latency | ms maximum 2000 | |
| Cold model load | ms maximum 5000 | |
| Peak resident memory | pssKb maximum 3500000 | |
| Tokens per second | minimum 2.0 | |
| General Recall@3 | minimum 0.67 | |
| Critical Recall@3 | minimum 1.0, do not lower | |
| Unclean exit after an app switch | maximum 0 | |

## Install

Use the serial from `adb devices`. On the LG V60 that has been used here, the serial is `LMV600TM5bf67fe3`.

```
adb -s LMV600TM5bf67fe3 install -r app\build\outputs\apk\debug\app-debug.apk
```

Do not uninstall. Do not clear data.

## Steps

1. Open Settings. Survival diagnostics is visible on a debug build. Leave Record timings off. Run a manual search. Export. The file should not gain a search line from that search.
2. Turn Record timings on and close the dialog.
3. Skip the old placeholder-card check. Those cards were removed, and the home screen does not write a `cards` line. The export header can still list `cards openMs maximum=500`.
4. Open Search manuals, search, and read the passages before asking for an answer. Export. Expect a `search` line with `ms`, `status`, and `passages`. The words you typed must not appear.
5. Tap Write from these passages and wait until the answer replaces the loading line. Export. Expect a `load` line and a `generate` line with `tokens`, `ms`, `tokensPerSec`, and `pssKb`.
6. While that load is on screen, and again after the answer appears, take the memory readings below.
7. Switch to another app for 10 seconds, then come back. Export. A `trim` line records memory pressure. If the process survived, the `resume` session number stays the same. A new `resume` line with `unclean=true` and a new `session` means the process was started again. Confirm the cause with the logcat filter below.
8. Push the placeholder query file and record the retrieval check:

```
adb -s LMV600TM5bf67fe3 push tools\pack\sample_queries.json /sdcard/Android/data/com.example.arkmobile/files/diagnostics/queries.json
```

Then tap Record retrieval check. Export. Expect `recall` lines for `critical` and `general` only. Copy those lines into the table. Do not paste query text.

The desktop harness is separate. It scores one pack file and does not load the embedder:

```
python tools\pack\benchmark_pack.py
```

Copy only the final `bucket=` lines into your notes. The phone check also searches the user pack, so the two scores can differ.

9. Pull the export:

```
adb -s LMV600TM5bf67fe3 pull /sdcard/Android/data/com.example.arkmobile/files/diagnostics/survival-export.txt
```

## Memory readings

Take three readings. Match `TOTAL PSS` to the export `pssKb` value taken at the same moment. Both are kilobytes.

Before the answer button:

```
adb -s LMV600TM5bf67fe3 shell dumpsys meminfo com.example.arkmobile
```

During the loading line, run that command again. After the answer appears, run it a third time. Write all three numbers in the measured column. The peak is the largest.

## Low-memory log

```
adb -s LMV600TM5bf67fe3 logcat -d -v time -s PassageSynthesizer:I ActivityManager:I
```

Then search that output for `lmkd`, `lowmemorykiller`, `am_kill`, and `am_proc_died`. Match those timestamps to the export `load`, `trim`, and `resume` lines. `PassageSynthesizer` lines already omit the question and the answer.

## Known issues

- AI Chat still sends through LiteRT. The manual-search answer path is llama.cpp. The `.litertlm` files are still present.
- Each answer load frees the GGUF and reads it again. A `cold=false` line can still include that read.
- The phone has not downloaded the GGUF over HTTP. The installed file was activated from a local copy.
- `document_index.db` was not restored after the earlier uninstall.
- DOCX and HTML extractors are not wired into the pack index. sqlite-vec is not used.
- The sample core pack has no vectors. Keyword search still runs.
- Unit tests depend on `org.json:json` 20250517. Production still uses Android `org.json`.
- `mobilenet_v3_large.tflite` was removed. Nothing in the app loaded it; photo labels come from ML Kit.
- `app/release/` is untracked and is not part of the app.

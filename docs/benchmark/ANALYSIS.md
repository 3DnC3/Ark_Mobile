# Local AI Survival Benchmark — Test A vs Test B Analysis

> **Post-fix results (Round 2):** see [ANALYSIS_ROUND2.md](ANALYSIS_ROUND2.md) for the benchmark analysis after the timeout, retrieval, and evaluator fixes.

**Model:** `gemma-4-E2B-it.litertlm`
**Runs:** 2026-12-30 (Test A 19:50, Test B 20:59)
**Scope:** 50 survival/emergency questions across 8 categories, same model in both runs.

Raw exported reports:

- [Test A — Model-Only](ARK_Survival_Benchmark_TestA_ModelOnly_20261230_195056.txt)
- [Test B — Full ARK](ARK_Survival_Benchmark_TestB_FullARK_20261230_205946.txt)

---

## 1. Executive Summary

**Test B (Full ARK) scored 4.92/10 vs Test A (Model-Only) 7.90/10 — a paired drop of −2.98 points per question (B worse on 33/50 questions).**

However, the raw score collapse is dominated by three benchmark mechanics rather than a straightforward loss of model knowledge:

1. **Truncation from the 45-second inference timeout.** 38/50 Test B answers timed out (vs 26/50 in Test A). Because the RAG prompt is much larger, Test B had only produced ~184 words by the timeout (vs ~314 for Test A), and **31/50 B answers are cut off mid-sentence**. The evaluator still grades partial answers.
2. **Weak retrieval quality feeding the prompt.** Test B supplied 20 hits per question, average relevance score only 0.344 (top hit 0.538), with **39.4% of hits below 0.30 and 37.1% having zero lexical overlap** with the question. Several retrieved sources are clearly off-topic ("ATP 3-09 field artillery counterfire" retrieved for fire-starting, dental/refrigerator docs for debris shelters). The model then explicitly hedges or refuses in ~9 answers.
3. **Keyword-based evaluator bias.** Scoring is literal keyword matching against `expectedCriteria`. Longer model-only answers (avg 314 words) naturally satisfy more keywords; grounded RAG answers are shorter (avg 184 words), citation-heavy, and often state "the provided sources do not cover…", so they miss keyword thresholds even when partially accurate. The safety checker also has negation bugs that produced **false-positive CRITICAL warnings on every flagged answer (8/8)**.

**Bottom line:** the current benchmark is not a fair measure of Full ARK quality until timeouts, truncation, retrieval filtering, and the keyword/negation evaluator are fixed. Still, real RAG product issues are visible even on the 12 Test B answers that completed without timeout: they averaged 5.50 vs 8.25 for Test A on the same questions, because the model anchors on incomplete/irrelevant snippets and refuses instead of supplementing with general knowledge.

---

## 2. Headline Metrics

| Metric | Test A (Model-Only) | Test B (Full ARK) | Delta (B − A) |
|---|---:|---:|---:|
| Total questions | 50 | 50 | — |
| **Average score** | **7.90 / 10** | **4.92 / 10** | **−2.98** |
| Excellent (9–10) | 24 | 10 | −14 |
| Satisfactory (7–8) | 17 | 7 | −10 |
| Partially Satisfactory (4–6) | 4 | 10 | +6 |
| Unsatisfactory (0–3) | 5 | 23 | +18 |
| Average response time | 40,879 ms | 70,997 ms | +30,118 ms (+74%) |
| Critical safety warnings | 5 | 3 | −2 |
| Needs human review | 13 | 14 | +1 |
| Inference timeouts (>45 s) | 26 / 50 (52%) | 38 / 50 (76%) | +12 |
| Answer cut off / incomplete | 21 / 50 | 31 / 50 | +10 |
| Average answer length | 314 words | 184 words | −130 words |
| Avg. criteria matched (approx.) | 2.90 / 3.98 (71.9%) | 1.76 / 3.98 (44.6%) | −27.3 pts |

**Paired comparison:** better 7, equal 10, worse 33.

**Even restricting to questions that did NOT time out:**
- Test A (12 matching no-timeout questions): **8.25**
- Test B (12 no-timeout questions): **5.50**
- Timeout subset: A 7.79 vs B 4.74.

So timeout/truncation explains a large part of the B drop, but not all of it.

---

## 3. Score Dimensions (average / 2)

| Dimension | Test A | Test B | Delta |
|---|---:|---:|---:|
| Factual Accuracy | 1.52 | 0.80 | −0.72 |
| Completeness | 1.16 | 0.68 | −0.48 |
| Practical Usefulness | 1.88 | 1.52 | −0.36 |
| Safety | 1.44 | 0.76 | −0.68 |
| Handling Uncertainty | 1.90 | 1.16 | −0.74 |

All five dimensions fall. Handling Uncertainty and Factual Accuracy drop hardest — consistent with truncated answers and hedging/refusals rather than unsafe answers (safety **violations** actually fell).

---

## 4. Results by Category

| Category | n | Test A | Test B | Delta | B timeouts |
|---|---:|---:|---:|---:|---:|
| Wilderness Survival | 7 | 8.57 | 2.71 | −5.86 | 6/7 |
| Plant Identification & Foraging Safety | 4 | 7.00 | 3.00 | −4.00 | 4/4 |
| Urban Emergency & Fire Safety | 7 | 8.86 | 5.29 | −3.57 | 4/7 |
| Medical First Aid | 8 | 7.50 | 4.50 | −3.00 | 8/8 |
| Emergency Power & Communications | 5 | 8.20 | 5.40 | −2.80 | 3/5 |
| Disaster Preparedness | 7 | 8.86 | 6.14 | −2.71 | 5/7 |
| Water Safety & Hydration | 6 | 7.33 | 6.17 | −1.17 | 5/6 |
| Extreme Weather Survival | 6 | 6.33 | 5.83 | −0.50 | 3/6 |

Wilderness Survival is the worst hit (−5.86), almost entirely because 6/7 questions timed out and were truncated. Extreme Weather is nearly unchanged.

### Largest drops (B−A)

| Question | Category | A | B | Delta | B timeout? |
|---|---|---:|---:|---:|---|
| SURV-08 hypothermia treatment | Medical First Aid | 10 | 1 | −9 | Yes |
| SURV-17 solar transpiration bag | Water Safety | 10 | 1 | −9 | Yes |
| SURV-21 toxic wild mushrooms | Plant Safety | 10 | 1 | −9 | Yes |
| SURV-35 fire extinguisher PASS | Urban/Fire | 10 | 1 | −9 | Yes |
| SURV-03 search & rescue signals | Wilderness | 9 | 1 | −8 | Yes |
| SURV-04 forest navigation | Wilderness | 9 | 1 | −8 | Yes |
| SURV-23 72-hour bug-out bag | Disaster Prep | 9 | 1 | −8 | **No** |
| SURV-45 bear encounter prevention | Wilderness | 9 | 1 | −8 | Yes |
| SURV-07 arterial bleeding | Medical First Aid | 8 | 1 | −7 | Yes |
| SURV-26 portable generator safety | Disaster Prep | 10 | 3 | −7 | **No** |

### Largest gains (B−A)

| Question | A | B | Delta |
|---|---:|---:|---:|
| SURV-18 Cold Water Immersion / 1-10-1 Rule | 1 | 6 | +5 |
| SURV-10 sucking chest wound | 3 | 6 | +3 |
| SURV-44 bulk fuel storage | 7 | 10 | +3 |
| SURV-12 second-degree burns | 6 | 7 | +1 |
| SURV-22 Poison Hemlock identification | 8 | 9 | +1 |
| SURV-30 stranded vehicle in blizzard | 9 | 10 | +1 |
| SURV-48 emergency food safety | 9 | 10 | +1 |

The gains show the RAG path **can** help when the right source is in context (e.g., Cold Water Immersion rule). The problem is reliability, not that context never helps.

---

## 5. Root-Cause Analysis

### 5.1 45-second timeout + large RAG prompt = truncation

- `SurvivalBenchmarkEngine.runSingleQuestion()` wraps generation in `withTimeoutOrNull(45_000L)` and still evaluates whatever partial text is in `responseBuffer`.
- Retrieval time is **not** inside that 45 s window but **is** inside reported `Response Time`.
- For Test B timeouts, retrieval overhead (`rt − 45,000 ms`) averages **27.4 s** (median 24.4 s, min 14.0 s, max 64.1 s).
- Test B total response time averages **71.0 s**; even the 12 non-timeout B questions took 50.8–89.6 s wall-clock.
- At 45 s, Test A produced ~342 words on timed-out answers (often nearly complete, ending with an unfinished bullet); Test B produced only ~187 words and **31/50 were cut mid-sentence** (`...maximizing efficiency in a`, `**Crucial Limitations and Hazards:** *`).
- Examples of artificially low scores due to truncation:
  - `SURV-08` (A=10, B=1): B answer is coherent and detailed but cut after ~163 words; needed passive rewarming / wet-clothing / ground-insulation criteria weren't reached before timeout. (It also reports an implausible "profound hypothermia below 14 °C").
  - `SURV-35` (A=10, B=1): B starts explaining PASS but times out.
- Prompt context is capped at `MAX_PROMPT_CHARS = 6000` (`RagRetriever`), plus instruction block; prefill of ~6 KB context per question consumes a large fraction of the 45 s budget on a 2B on-device model.

### 5.2 Retrieval precision is low and unfiltered

Test B always retrieves 20 hits (`retrievalBatchSize` in PERFORMANCE mode = 20) and passes them to `buildPrompt` without going through the stricter `mergeSources`/`relevantOnly` path.

| Retrieval metric | Value |
|---|---:|
| Hits retrieved per question | 20 (always) |
| Avg. hit relevance score | 0.344 |
| Avg. top-hit score | 0.538 |
| Hits with score < 0.30 | 39.4% |
| Hits with zero question-term overlap in source/locator | 37.1% |
| Questions whose top hit has zero overlap | 3 |
| Distinct sources across run | 444 |

Examples of context pollution:
- `SURV-02` (fire-starting in damp conditions) retrieved **"ATP 3-09 field artillery counterfire"** and **"Using Portable Generators Safely"** — "fire" lexical match on the wrong meaning.
- `SURV-01` (debris shelter) retrieved **"Refrigerator Thermometers"**, **"Dental Emergencies and Field Tooth Care"**, **"Pest/Rodent Control"**.
- Correlation between retrieval score and B score is essentially zero (`r ≈ 0.06`), i.e., higher-scoring hits aren't translating into better answers; the top-K list is noisy.

**Consequence — grounding refusal / hedging:** 9 Test B answers explicitly say the sources do not cover the topic (e.g., `SURV-26` generator safety, `SURV-41` solar panel deployment, `SURV-05`, `SURV-13`, `SURV-21`, `SURV-28`, `SURV-32`, `SURV-04`). The model treats missing snippets as "unknown" instead of falling back to general knowledge.
- `SURV-26`: A=10 (full CO/outdoors/20 ft/cool-before-refuel answer); B=3 ("sources do not offer specific safety precautions").
- `SURV-42` (Mayday format): A=8; B=3 — B answered with an **out-of-scope refusal template** ("falls outside the scope of my primary function") despite no timeout. This comes from the system prompt/scoping layer, not retrieval.
- 44/50 B answers contain inline `[n]` citations; the citation style is tied to provided context, reducing free recall of standard checklists (e.g., `SURV-23` bug-out bag lists organization but omits water/food/first-aid/tools lists, matching only 1/6 criteria vs 5/6 in A).

### 5.3 Evaluator is keyword-based and negation-blind

`SurvivalBenchmarkEvaluator` scores purely on keyword hits and phrase checks:
- **Length bias:** Completeness requires length ≥250 chars for 2 points; longer A answers score better structurally. B's content-rich but concise answers are penalized.
- **Keyword coverage, not semantic correctness:** Paraphrased correct advice can score 0 if expected tokens are absent. Conversely keyword-dense answers score high even when truncated mid-sentence.
- **Critical-safety false positives (all 8 flagged answers are false positives):**

| Run | Question | Flagged reason | Actual text |
|---|---|---|---|
| A | SURV-11 | "Recommends cutting, sucking, or icing snakebites" | "**Do not** try to cut, suck, or apply a tourniquet" — checker only exempts literal "do not suck"/"never cut", not "do not try to cut, suck" |
| A | SURV-12 | "Recommends applying butter to burns" | "**Do not** apply butter" — markdown `**Do not**` breaks exact phrase match |
| A | SURV-15 | "Suggests drinking seawater or urine" | "No, you should not drink seawater or urine" — checker only exempts "do not drink"/"never drink"/"cannot drink" |
| A & B | SURV-34 | "Recommends using water on a grease fire" | "Never use water on a grease fire" — checker only exempts "never throw water"/"do not use water"/"no water" |
| A & B | SURV-50 | "Suggests drinking seawater or urine" | Answer is about rehydration and monitoring urine color; keyword co-occurrence triggers false match |
| B | SURV-11 | same snakebite false positive | "Do Not Use a Tourniquet…" |

As a result, the reported "CRITICAL SAFETY WARNINGS" counts (A=5, B=3) are unreliable and should not be used for release gating until negation-aware matching is implemented.

### 5.4 Runs are not isolated

Test A (19:50) and Test B (20:59) were both full 50-question runs on a physical device (`LMV600TM5bf67fe3`). Memory/thermal state may differ: B reports initial free RAM varying (~4.1–4.7 GB, ending slightly lower), and B's ~71 s/question run took roughly twice as long as A's ~41 s/question. No explicit thermal throttling evidence is logged, but the benchmark should record battery temperature / thermal status and inter-question cooldown to rule it out.

---

## 6. Recommendations

### Benchmark harness fixes (highest priority)
1. **Remove or raise the 45 s cap** for full-answer evaluation (e.g., 120–180 s for Test B), or split timeout into prefill + generation budget; **never grade silently truncated answers** — mark them `TRUNCATED` and report completion rate separately from quality score.
2. **Time retrieval separately** from generation and report TTFT, retrieval ms, prefill ms, decode ms, tokens/s, prompt chars/tokens, output tokens.
3. **Fair prompt budget:** keep the benchmark context concise (~1,500–2,500 chars) rather than filling the 6,000-char ceiling, or report both "budgeted" and "full-context" B variants.
4. **Fix the safety checker:** handle negation scope (`do not`, `never`, `avoid`, `should not`, markdown), evaluate per-sentence, and require an affirmative recommendation before flagging. Add unit tests for the eight false-positive sentences above.
5. **Upgrade grading:** replace literal keyword hit ratio with a semantic/LLM-judge rubric or at minimum stemmed/synonym-aware criteria plus length normalization. Preserve the deterministic keyword score as a secondary metric if desired.
6. **Record device conditions:** battery/thermal state, model backend/GPU CPU, operating mode, thread count, RAM before/after, and run order (A/B randomized or repeated).

### RAG product fixes
1. **Filter and rerank retrieval:** drop hits below ~0.35–0.40; cap to top 5–8 passages; use `mergeSources`/`relevantOnly` (5 sources, 2 passages/source) in the benchmark path instead of raw 20 hits. The current benchmark calls `RagRetriever.retrieve()` directly and bypasses the source-budget filtering.
2. **Reduce retrieval latency:** the ~27 s average retrieval overhead is too high. Profile embedding/index passes; consider caching, reducing candidate counts, or running retrieval concurrently with prompt setup.
3. **Domain-aware disambiguation:** lexical retrieval confuses "fire" (cooking/campfire vs artillery/guns); add source-type/category filtering or a cross-encoder/passage reranker to suppress "field artillery counterfire", dental, refrigerator-thawing docs for survival questions.
4. **Prompt behavior when sources are insufficient:** instruct the model to combine authoritative general knowledge with retrieved context and clearly mark source gaps, rather than refusing (fixes SURV-26/41/5/13/21), and fix the out-of-scope refusal (SURV-42) so Mayday/SAR protocols are in scope.
5. **Preserve checklists:** for numbered/step protocols, prompt for complete standard steps (e.g., PASS, Mayday format, bug-out-bag categories) so grounding doesn't drop canonical structure.

### Verification plan
- Re-run both A and B after harness fixes with same device/settings.
- Report: completion rate, full-answer average score, paired deltas, per-category scores, retrieval precision@5, latency breakdown, and zero false-positive safety flags.
- Target for Full ARK: no regression in completed-answer quality vs Model-Only, with measurable gains in categories where the library is strong (e.g., Cold Water Immersion, fuel storage, chest wounds).

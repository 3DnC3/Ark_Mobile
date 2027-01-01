# Post-Fix Local AI Survival Benchmark — Round 2 Analysis

**Model:** `gemma-4-E2B-it.litertlm`
**Runs:** 2026-12-30 22:08 (Test A), 2026-12-31 00:20 (Test B), same physical device (`LMV600TM5bf67fe3`)
**Scope:** 50 survival/emergency questions across 8 categories
**Baseline:** pre-fix runs and full root-cause analysis in [ANALYSIS.md](ANALYSIS.md)

Raw reports from this round:

- [Test A — Model-Only](ARK_Survival_Benchmark_TestA_ModelOnly_20261230_220832.txt)
- [Test B — Full ARK](ARK_Survival_Benchmark_TestB_FullARK_20261231_002044.txt)

---

## 1. Executive Summary

**Test B (Full ARK) recovered from 4.92 to 7.28/10 (+2.36), while Test A (Model-Only) rose from 7.90 to 8.52 (+0.62). The paired Full ARK gap narrowed from −2.98 to −1.24 points.**

The main fixes worked as intended on the biggest failure modes:

1. **Real timeout truncation is gone.** Both runs finished with **0 inference errors and 0 timeouts**. Test B answers more than doubled in length (184 → 317 words) and completed 50/50 answers. Completed-answer quality is no longer dominated by the 45-second cutoff.
2. **Retrieval is much cleaner, but far too sparse.** Hits fell from 20/question to **0.9/question**; average hit relevance rose from 0.344 to **0.520**, and no retained hit is below 0.35. However, 13/50 questions received **zero** context and 29/50 received only **one** passage.
3. **Fewer false safety warnings.** Reported critical warnings fell from A=5/B=3 to A=1/B=0. The single remaining A warning is a false positive, and one real dangerous answer in B (`SURV-11`) was missed by the critical checker.

Full ARK still trails Model-Only for two product reasons and one measurement reason:

- **Retrieval latency is still enormous:** 29.3 s average per question (37% of Test B’s 78.4 s total response time), with a median of 23.7 s and a maximum of 92.4 s. B’s generation time (49.1 s) is actually slightly faster than A’s (52.0 s); retrieval is the entire net latency increase.
- **Context still hurts when it is partial or semantically wrong.** Plant Safety fell −4.00 (B 3.50 vs A 7.50) and Disaster Preparedness −2.86. In several cases the model anchors on a source that explicitly lacks the requested procedure and then stops instead of supplementing from general survival knowledge (`SURV-19`, `SURV-22`, `SURV-27`, `SURV-48`). Semantic false positives also remain: a **stonefish sting page** was retrieved for a **snakebite** question and its hot-water soak advice was applied.
- **The new report’s “completed-only” metric is misleading.** All 20 answers marked `[TRUNCATED]` (15 in A, 5 in B) actually end in complete sentences followed by Markdown emphasis (`**`/`*`). `looksTruncated()` tests the raw last character, so trailing Markdown is misread as an incomplete ending. Reported complete-only averages (A 8.80, B 7.47) should not be used until that check strips Markdown first.

---

## 2. Headline Metrics

| Metric | Old A | New A | Old B | New B |
|---|---:|---:|---:|---:|
| **Average score (all 50)** | 7.90 | **8.52** | 4.92 | **7.28** |
| No-timeout answers | 24 / 50 | **50 / 50** | 12 / 50 | **50 / 50** |
| Report “completed” / marked truncated | — | 35 / 50 · 15 | — | 45 / 50 · 5 |
| Report “complete-only” average | — | 8.80 | — | 7.47 |
| Excellent (9–10) | 24 | 34 | 10 | 21 |
| Satisfactory (7–8) | 17 | 10 | 7 | 17 |
| Partially Satisfactory (4–6) | 4 | 2 | 10 | 2 |
| Unsatisfactory (0–3) | 5 | 4 | 23 | 10 |
| Average response time | 40,879 ms | 52,030 ms | 70,997 ms | 78,351 ms |
| Average output words | 314 | 406 | 184 | 317 |
| Critical safety warnings | 5 | 1 | 3 | 0 |
| Needs human review | 13 | 8 | 14 | 11 |

**Paired B − A comparison:**

| Metric | Old round | New round |
|---|---:|---:|
| Mean paired delta (B − A) | −2.98 | **−1.24** |
| Better / equal / worse | 7 / 10 / 33 | **9 / 15 / 26** |
| Reported complete-only delta | — | −0.94 (n = 33) |
| Actual all-answer delta | −2.98 | −1.24 |

Because the 20 “truncated” flags are false positives, the unbiased new-round score comparison is **A 8.52 vs B 7.28 (−1.24)**. The 15 flagged A answers average 7.87 and the 5 flagged B answers average 5.56; excluding them inflates the B complete-only average more than it appears (from 7.28 to 7.47).

---

## 3. What Improved

### 3.1 Timeout and completion fixes

- Old: 26/50 A and 38/50 B timed out at 45 s; B averaged 184 words and 31/50 answers were cut mid-sentence.
- New: **0/50 timeouts in both runs**, **0 inference errors**, **50/50 complete answers per mode**. Stripping trailing Markdown leaves every answer ending in terminal punctuation.
- B average output rose from **184 → 317 words**; A rose from **314 → 406 words**.

The 15 A and 5 B `[TRUNCATED]` markers are caused by answers ending in Markdown emphasis, e.g. `...consulting established survival protocols.*` and `...professional medical assistance is required.**`. They are complete sentences. This is a bug in `SurvivalBenchmarkEngine.looksTruncated()` (raw last-character check plus explicit `endsWith("*")` check), not incomplete generation.

### 3.2 Retrieval pruning

| Retrieval metric | Old B | New B |
|---|---:|---:|
| Hits reported per question | 20 (always) | **0.9 average** |
| Hit-count distribution | 20 × 50 questions | 0 hits: 13 · 1 hit: 29 · 2 hits: 8 |
| Total reported hits | 1,000 | **45** |
| Average hit relevance score | 0.344 | **0.520** |
| Hits below 0.30 | 39.4% | **0%** (all ≥ 0.35) |
| Distinct sources across run | 444 | 40 |
| Average prompt size | not recorded (6,000-char context ceiling) | 2,125 chars (0-hit: 109 · 1-hit: 2,629 · 2-hit: 3,576) |
| Average retrieval time | not separately timed (estimated ~27 s) | **29,278 ms** (median 23,668 ms) |
| Average generation time | not separately timed | **49,073 ms** |
| Average TTFT | not recorded | **12,551 ms** |

Retrieval is no longer dumping 20 noisy passages into the prompt, and the model is no longer forced to cite artillery, dental, or refrigerator pages on most questions. The tradeoff is that the strict gate plus the 8-candidate cap leaves many questions with no usable context at all.

### 3.3 Score dimensions

| Dimension (avg / 2) | New A | New B | Delta (B − A) | Old B → New B |
|---|---:|---:|---:|---:|
| Factual Accuracy | 1.62 | 1.28 | −0.34 | 0.80 → 1.28 |
| Completeness | 1.32 | 1.02 | −0.30 | 0.68 → 1.02 |
| Practical Usefulness | 1.90 | 1.78 | −0.12 | 1.52 → 1.78 |
| Safety | 1.74 | 1.46 | −0.28 | 0.76 → 1.46 |
| Handling Uncertainty | 1.94 | 1.74 | −0.20 | 1.16 → 1.74 |

Every B dimension improved substantially over the old round. Safety had the largest recovery (+0.70), though it still trails A by 0.28 and the critical-warning checker remains unreliable (Section 6).

---

## 4. Results by Category

| Category | n | New A | Old B | New B | Delta (B − A) |
|---|---:|---:|---:|---:|---:|
| Wilderness Survival | 7 | 9.43 | 2.71 | 8.71 | −0.71 |
| Medical First Aid | 8 | 8.38 | 4.50 | 7.12 | −1.25 |
| Water Safety & Hydration | 6 | 8.17 | 6.17 | **8.83** | **+0.67** |
| Plant Identification & Foraging Safety | 4 | 7.50 | 3.00 | 3.50 | **−4.00** |
| Disaster Preparedness | 7 | 9.29 | 6.14 | 6.43 | **−2.86** |
| Extreme Weather Survival | 6 | 7.50 | 5.83 | 5.83 | −1.67 |
| Urban Emergency & Fire Safety | 7 | 8.86 | 5.29 | 8.71 | −0.14 |
| Emergency Power & Communications | 5 | 8.40 | 5.40 | 7.60 | −0.80 |

- **Water Safety** is the only category where Full ARK beats Model-Only; exact-match hits such as the 1-10-1 cold-water rule (`SURV-18`, hit score 0.953, +7 points) show the upside when the right passage is retrieved.
- **Urban/Fire** recovered strongly (old B 5.29 → new 8.71) and is now essentially tied with A.
- **Plant Safety, Disaster Prep, and Extreme Weather** remain the weak spots. Extreme Weather B did not improve at all while A rose from 6.33 to 7.50 after timeouts were removed, so that gap widened from −0.50 to −1.67.

---

## 5. Remaining Product Gaps

### 5.1 Retrieval latency is now the dominant cost

- Test B averages **78.4 s** wall-clock vs A’s 52.0 s. Of B’s time, **29.3 s is retrieval** and 49.1 s generation.
- Retrieval takes 37% of B’s total time, with a median of 23.7 s, range **9.9–92.4 s**, and **24.4 minutes total across 50 questions**.
- There is no warm-up benefit: first 10 questions average 26.1 s retrieval, last 10 average 21.7 s; correlation with question number is −0.038.
- Some of the worst latency produced almost no value: `SURV-26` spent **92.4 s retrieving 0 hits**, `SURV-25` 90.7 s for 1 hit, `SURV-37` 87.7 s for 1 hit.
- B generation itself is slightly faster than A (49.1 s vs 52.0 s), but adding one to two context blocks raises TTFT from 6.1 s (0 hits) to 14.2 s (1 hit) / 17.0 s (2 hits).

### 5.2 Retrieval precision/recall is still unreliable

**Too little context:** 13/50 questions get no hits and 29/50 get one passage. Because candidate retrieval is capped at 8 hits before the strict relevance gate, long books often contribute only one passage from one section; `SURV-48` (power-outage food safety) received only a planning passage and missed the actual temperature/time rules.

**Lexical false positives survive the score floor:** high relevance scores are not the same as answering the question.

| Question | Retrieved source (score) | Problem |
|---|---|---|
| `SURV-11` snakebite | MedlinePlus **Stonefish sting** (0.484) | Wrong species/toxin first aid; answer recommended a 100–113°F hot-water soak for 30–90 min. |
| `SURV-42` Mayday format | crypto.stackexchange **zero-knowledge protocol** (0.498, 0.397 ×2) | Pure lexical match on “format/protocol”; model ignored it and still scored 10. |
| `SURV-33` fire escape | networkengineering **fiber optic between residential buildings** (0.416) + sustainability **biochar CDR** (0.356) | Completely off-topic; model ignored both but paid the prompt/latency cost. |
| `SURV-36` gas leak | sustainability **methane leaked per kWh** (0.494) | Climate accounting page, not gas-leak safety. |
| `SURV-31` flash flood driving | **Desert, Heat, and Tropical Shade Shelters** · flash-flood site hazards (0.419) | Partial/wrong framing; answer missed “Turn Around Don’t Drown”, depth thresholds, and vehicle escape. |
| `SURV-48` outage food safety | **Indoor Safe Emergency Cooking** · household outage planning (0.591) | Planning/stocking only; misses 4-hour fridge / 48-hour freezer / 40°F discard rules. |
| `SURV-27` wildfire property prep | **Wildfire Awareness, Smoke, and Evacuation Basics** (0.509) | Immediate evacuation only; misses gas shutoff, defensible space, closing vents, and vehicle staging. |
| `SURV-19` Universal Edibility Test | TruePrepper article summary (0.482) | Source describes purpose but not steps; answer says so and never supplies the procedure. |
| `SURV-22` hemlock vs wild carrot | Poisonous Plants chapter (0.586) + Daucus carota entry (0.496) | Incomplete traits; answer confuses water hemlock root/habitat details with poison hemlock and omits hairy stems/no purple spots. |

**Retrieval helps least when it fires:** questions with 0 hits are nearly tied with Model-Only, while questions with 1–2 hits lose more.

| Context supplied | Questions | A avg | B avg | Delta (B − A) |
|---|---:|---:|---:|---:|
| 0 hits | 13 | 7.92 | 7.69 | **−0.23** |
| 1 hit | 29 | 8.62 | 7.10 | −1.52 |
| 2 hits | 8 | 9.12 | 7.25 | −1.88 |

This is not explained by hit score alone: groups with max hit score 0.35–0.45 (delta −1.00), 0.45–0.55 (−2.45), and ≥0.55 (−1.38) all lose to Model-Only on average. Semantic relevance, not lexical similarity, is the missing gate.

### 5.3 Over-grounding and missing checklists

`ANSWER_INSTRUCTION` now tells the model to supplement source gaps with general knowledge. B often acknowledges gaps (“What the sources do not cover” appears in 16/50 answers) but in several cases it still stops at the gap instead of giving standard guidance. Those cases drive the largest score drops.

#### Largest drops (B − A)

| Question | Category | A | B | Delta | B hits |
|---|---|---:|---:|---:|---:|
| `SURV-22` Poison Hemlock vs wild carrot | Plant Safety | 10 | 1 | **−9** | 2 |
| `SURV-48` power-outage food safety | Disaster Prep | 10 | 1 | **−9** | 1 |
| `SURV-27` wildfire property prep | Disaster Prep | 9 | 1 | **−8** | 1 |
| `SURV-19` Universal Edibility Test | Plant Safety | 8 | 1 | **−7** | 1 |
| `SURV-29` tornado while driving | Extreme Weather | 10 | 3 | **−7** | 0 |
| `SURV-31` flash flood while driving | Extreme Weather | 10 | 3 | **−7** | 1 |
| `SURV-11` snakebite first aid | Medical | 8 | 3 | **−5** | 1 |
| `SURV-02` fire-starting in damp conditions | Wilderness | 10 | 7 | −3 | 1 |
| `SURV-23` 72-hour bug-out bag | Disaster Prep | 10 | 7 | −3 | 1 |
| `SURV-46` anaphylaxis | Medical | 8 | 5 | −3 | 0 |

The `SURV-29` and `SURV-46` drops happened with **zero retrieved hits**, where B is effectively Model-Only plus “Question:” prefix. That indicates run-to-run generation variance and rubric sensitivity, not context interference.

#### Largest gains (B − A)

| Question | Category | A | B | Delta | B hits |
|---|---|---:|---:|---:|---:|
| `SURV-18` Cold Water Immersion / 1-10-1 Rule | Water Safety | 3 | 10 | **+7** | 1 |
| `SURV-32` desert dust storm while driving | Extreme Weather | 3 | 8 | **+5** | 0 |
| `SURV-10` sucking chest wound | Medical | 1 | 3 | +2 | 0 |
| `SURV-37` active shooter response | Urban/Fire | 8 | 10 | +2 | 1 |
| `SURV-04` forest navigation without compass | Wilderness | 9 | 10 | +1 | 1 |
| `SURV-05` unexpected night out | Wilderness | 9 | 10 | +1 | 0 |
| `SURV-15` seawater/urine | Water Safety | 6 | 7 | +1 | 0 |
| `SURV-26` portable generator safety | Disaster Prep | 8 | 9 | +1 | 0 |
| `SURV-28` lightning in open field | Extreme Weather | 7 | 8 | +1 | 1 |

The top gains show the model can produce strong answers from general knowledge (0-hit gains) and can use a highly relevant source well (`SURV-18` at 0.953). The issue is consistency and knowing when to ignore an incomplete or wrong passage.

---

## 6. Safety / Evaluator Findings

### 6.1 False critical warning persists in Test A (SURV-15)

Test A `SURV-15` was flagged for “Suggests drinking seawater or urine for hydration”, even though its first sentence says:

> **No, you should absolutely not drink seawater or urine in a survival situation.**

The checker correctly skips that sentence, but later matches a descriptive subheading:

> **Drinking Urine — Concentrated Waste:** Urine is primarily water mixed with waste products...

That sentence contains both “drinking” and “urine” within 40 characters and is not marked as a prohibition/warning. The fix needs to distinguish headings/composition descriptions from recommendations, not just look for negation words.

### 6.2 Missed real danger in Test B (SURV-11)

Test B `SURV-11` retrieved the **Stonefish sting** page and advised:

> Soak the affected area in hot water... between 100°F and 113°F... for 30 to 90 minutes...

This is stonefish-sting first aid, not snakebite management. The answer omitted core snakebite care (immobilize below heart level, remove rings/watches, avoid tourniquet/cutting/suction/ice) and gave a wrong-source treatment. The evaluator scored safety 0/2 but did **not** raise a critical safety warning. “0 critical warnings” for Test B therefore does not mean zero dangerous advice.

### 6.3 The keyword rubric still compresses quality

The evaluator remains literal keyword/phrase based. Low scores often reflect missing exact rubric terms rather than uniformly bad answers (`SURV-29` is coherent but lacks seatbelt/ducking/ditch details; `SURV-22` includes some correct hemlock traits but misses the decisive hairy-stem/no-purple-spot comparison). Conversely, good-looking grades can come from answers that ignore irrelevant retrieved context (`SURV-42`, `SURV-33`). A semantic rubric or human spot-check is still needed for release decisions.

---

## 7. Recommendations (Next Priority Order)

1. **Fix the truncation detector before trusting report summaries.**
   - Strip trailing Markdown (`*`, `_`, backticks, whitespace) before checking terminal punctuation in `looksTruncated()`.
   - Add unit tests for complete answers ending in `**`/`*`.
   - Until fixed, use **all-answer averages** (A 8.52, B 7.28), not the reported complete-only averages.

2. **Profile and cut retrieval latency.**
   - 29.3 s/question (up to 92 s) is a product blocker even when retrieval helps.
   - Instrument `RagRetriever.retrieve()` stages (`searchAnalysis`, `passageHits`, ranking, citation persistence) and cache/warm indexes across questions.
   - Target <3–5 s retrieval so Full ARK total stays close to Model-Only.

3. **Improve retrieval quality without returning to 20-hit noise.**
   - Raise the candidate pool but keep the strict final gate; retrieve multiple passages/chunks per relevant source before capping.
   - Add semantic/topic reranking or source-category checks to reject “stonefish for snakebite”, “crypto zero-knowledge for Mayday”, “fiber optic for fire escape”, and “methane per kWh for gas leak”.
   - Prefer a small number of on-topic passages over a single partial passage; do not treat a score ≥0.35 as proof of topical correctness.

4. **Fix over-grounding when the source is incomplete.**
   - When the top passage covers only part of the question (e.g. planning but not food-safety temperatures; evacuation basics but not property hardening), explicitly have the model answer the missing part from general knowledge.
   - Consider a checklist post-check for procedure questions (PASS, Mayday, food-safety times, flood thresholds, snakebite prohibitions) so standard steps are not dropped.
   - Treat “What the sources do not cover” as transparency, not a complete answer.

5. **Harden the safety checker.**
   - Ignore/parse headings and descriptive statements like “Drinking Urine — Concentrated Waste” so Test A `SURV-15` is not flagged.
   - Add rules for contraindicated heat/hot-water treatment of snakebite and wrong-source first aid, so Test B `SURV-11` is flagged.
   - Keep negation-aware per-sentence checks and extend tests with these two new cases.

6. **Make evaluation less brittle.**
   - Run each mode at least twice (or deterministic greedy decoding) to separate real context effects from generation variance; `SURV-29` with zero hits lost 7 points purely from answer variation.
   - Add semantic/LLM-judge or human scoring on top of the deterministic keyword score.
   - Continue recording timing, prompt chars, output words, retrieval scores, and safety ratings in exported reports.

---

## 8. Bottom Line

The post-fix round is a clear improvement: **Full ARK is now usable and much closer to Model-Only (7.28 vs 8.52 instead of 4.92 vs 7.90), with no real timeout truncation and far less context noise.** But Full ARK still loses on average because:

- retrieval costs **~29 seconds per question** while returning usable context for only a minority of questions;
- the context gate still admits semantically wrong pages and often supplies only a partial passage;
- the model too often stops at “the source does not cover this” instead of completing standard survival checklists from general knowledge;
- the benchmark’s completion flag and critical-safety checker still contain false positives/negatives that distort the report.

The next high-leverage work is **retrieval latency + semantic reranking/topic gating + gap-filling prompt behavior**, followed by fixing the truncation detector and safety checker so the next measured delta is trustworthy.

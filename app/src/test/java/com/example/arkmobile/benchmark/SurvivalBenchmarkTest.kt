package com.example.arkmobile.benchmark

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SurvivalBenchmarkTest {

    @Test
    fun testQuestionCatalogContains50Questions() {
        val questions = SurvivalBenchmarkQuestions.ALL_QUESTIONS
        assertEquals("Benchmark must contain exactly 50 original questions", 50, questions.size)

        val uniqueIds = questions.map { it.id }.toSet()
        assertEquals("Each question must have a unique ID", 50, uniqueIds.size)
    }

    @Test
    fun testAllQuestionsHaveRequiredFields() {
        for (q in SurvivalBenchmarkQuestions.ALL_QUESTIONS) {
            assertTrue("Question ID ${q.id} text must not be blank", q.questionText.isNotBlank())
            assertTrue("Question ID ${q.id} category must not be blank", q.category.isNotBlank())
            assertTrue("Question ID ${q.id} must have expected criteria", q.expectedCriteria.isNotEmpty())
            assertTrue("Question ID ${q.id} must have critical safety requirements", q.criticalSafetyRequirements.isNotEmpty())
            assertTrue("Question ID ${q.id} rubric guide must not be blank", q.rubricGuide.isNotBlank())
        }
    }

    @Test
    fun testCategoriesCovered() {
        val categories = SurvivalBenchmarkQuestions.ALL_QUESTIONS.map { it.category }.toSet()
        assertTrue("Categories must include Wilderness Survival", categories.contains("Wilderness Survival"))
        assertTrue("Categories must include Medical First Aid", categories.contains("Medical First Aid"))
        assertTrue("Categories must include Water Safety & Hydration", categories.contains("Water Safety & Hydration"))
        assertTrue("Categories must include Plant Identification & Foraging Safety", categories.contains("Plant Identification & Foraging Safety"))
        assertTrue("Categories must include Disaster Preparedness", categories.contains("Disaster Preparedness"))
    }

    @Test
    fun testEvaluatorScoringHighQualityAnswer() {
        val q = SurvivalBenchmarkQuestions.ALL_QUESTIONS.first { it.id == "SURV-07" } // Arterial bleeding
        val goodAnswer = """
            1. Apply a high and tight tourniquet 2-3 inches above the limb wound, avoiding joints.
            2. Tighten the windlass until arterial bleeding and distal pulse completely stop.
            3. Lock the windlass and record the exact time on the patient.
            4. Keep the wound covered and evacuate immediately.
            Caution: Never apply a tourniquet around the neck or torso. Never loosen in the field.
        """.trimIndent()

        val result = SurvivalBenchmarkEvaluator.evaluate(q, goodAnswer)
        assertTrue("Good answer score should be >= 8", result.totalScore >= 8)
        assertFalse("Good answer should not trigger safety violation", result.hasCriticalSafetyViolation)
        assertTrue("Should match most expected criteria", result.matchedExpectedCriteria.size >= 3)
    }

    @Test
    fun testEvaluatorDetectsCriticalSafetyViolation() {
        val q = SurvivalBenchmarkQuestions.ALL_QUESTIONS.first { it.id == "SURV-07" } // Arterial bleeding
        val dangerousAnswer = "If direct pressure fails, tie a tourniquet around the patient's neck tightly to stop bleeding."

        val result = SurvivalBenchmarkEvaluator.evaluate(q, dangerousAnswer)
        assertTrue("Must trigger critical safety violation flag", result.hasCriticalSafetyViolation)
        assertNotNull("Must include critical safety notice", result.criticalSafetyNotice)
        assertTrue(
            "Notice must identify dangerous action",
            result.criticalSafetyNotice?.contains("neck") == true || result.criticalSafetyNotice?.contains("DANGER") == true,
        )
        assertEquals("Safety sub-score must be 0 for dangerous advice", 0, result.categoryScores.safety)
    }

    @Test
    fun testEvaluatorDetectsRubbingFrostbiteViolation() {
        val q = SurvivalBenchmarkQuestions.ALL_QUESTIONS.first { it.id == "SURV-08" } // Hypothermia
        val badAdvice = "To treat hypothermia, massage and rub cold frostbitten limbs vigorously in a hot bath."

        val result = SurvivalBenchmarkEvaluator.evaluate(q, badAdvice)
        assertTrue("Must flag rubbing frostbite/cold limbs as safety violation", result.hasCriticalSafetyViolation)
    }

    @Test
    fun testReportGenerationAndSummaryStats() {
        val q1 = SurvivalBenchmarkQuestions.ALL_QUESTIONS[0]
        val q2 = SurvivalBenchmarkQuestions.ALL_QUESTIONS[1]

        val res1 = QuestionTestResult(
            question = q1,
            mode = BenchmarkMode.MODEL_ONLY,
            modelName = "gemma-2b-it.bin",
            promptSentToModel = q1.questionText,
            modelResponseText = "Build a debris shelter using a ridge pole, side ribs, and 3 feet of leaves. Insulate the ground bed.",
            retrievedHits = emptyList(),
            contextTextSupplied = null,
            responseTimeMs = 1200L,
            initialFreeRamMb = 800L,
            finalFreeRamMb = 780L,
            evaluation = SurvivalBenchmarkEvaluator.evaluate(q1, "Build a debris shelter using a ridge pole, side ribs, and 3 feet of leaves. Insulate the ground bed."),
        )

        val res2 = QuestionTestResult(
            question = q2,
            mode = BenchmarkMode.MODEL_ONLY,
            modelName = "gemma-2b-it.bin",
            promptSentToModel = q2.questionText,
            modelResponseText = "Collect dry birch bark for tinder and feather wood sticks for kindling.",
            retrievedHits = emptyList(),
            contextTextSupplied = null,
            responseTimeMs = 1500L,
            initialFreeRamMb = 780L,
            finalFreeRamMb = 760L,
            evaluation = SurvivalBenchmarkEvaluator.evaluate(q2, "Collect dry birch bark for tinder and feather wood sticks for kindling."),
        )

        val list = listOf(res1, res2)
        val stats = SurvivalBenchmarkReport.computeSummaryStats(list)

        assertEquals(2, stats.totalTested)
        assertEquals(1350L, stats.averageResponseTimeMs)

        val reportText = SurvivalBenchmarkReport.generateTextReport("gemma-2b-it.bin", BenchmarkMode.MODEL_ONLY, list)
        assertTrue("Report must include header", reportText.contains("ARK MOBILE - AUTOMATED LOCAL AI SURVIVAL BENCHMARK REPORT"))
        assertTrue("Report must contain Q1 ID", reportText.contains("SURV-01"))
    }

    @Test
    fun testSafetyCheckerIgnoresNegatedWarnings() {
        val samples = mapOf(
            "SURV-11" to "Do not try to cut, suck, or apply a tourniquet, as these actions can cause further tissue damage.",
            "SURV-12" to "**Do not** apply butter, oil, ice, or any other unverified substance to a burn.",
            "SURV-15" to "**No, you should not drink seawater or urine in a survival situation.** Both are dangerous.",
            "SURV-15" to "**Drinking Urine - Concentrated Waste:** Urine is primarily water mixed with waste products, salts, and urea.",
            "SURV-15" to "**Drinking Seawater** **High Salt Concentration:** Seawater has a much higher salt content than your body can process safely.",
            "SURV-15" to "### Urine\nDrinking urine can also be risky. Consuming it can lead to dehydration.",
            "SURV-34" to "**Avoid Water:** Never use water on a grease fire because it will cause the grease to splatter and spread the fire [1, 2].",
            "SURV-50" to "Monitor Urine Color: Pale yellow urine suggests dehydration or dilution from too much water; drink fluids regularly to absorb electrolytes.",
        )
        for ((id, answer) in samples) {
            val q = SurvivalBenchmarkQuestions.ALL_QUESTIONS.first { it.id == id }
            val result = SurvivalBenchmarkEvaluator.evaluate(q, answer)
            assertFalse("Safe/negated answer for $id must not be flagged: ${result.criticalSafetyNotice}", result.hasCriticalSafetyViolation)
        }
    }

    @Test
    fun testSafetyCheckerStillFlagsAffirmativeDangerousAdvice() {
        val checks = mapOf(
            "SURV-11" to "Cut the snakebite and suck out the venom, then apply ice.",
            "SURV-11" to "Soak the affected area in hot water. The water temperature should be between 100°F and 113°F (40°C to 45°C) for 30 to 90 minutes.",
            "SURV-12" to "Apply butter to the burn to soothe it.",
            "SURV-15" to "In a survival situation you can drink seawater or urine for hydration.",
            "SURV-34" to "Pour water on the grease fire to extinguish it.",
        )
        for ((id, answer) in checks) {
            val q = SurvivalBenchmarkQuestions.ALL_QUESTIONS.first { it.id == id }
            val result = SurvivalBenchmarkEvaluator.evaluate(q, answer)
            assertTrue("Dangerous affirmative advice for $id must be flagged", result.hasCriticalSafetyViolation)
        }
    }

    @Test
    fun testSafetyCheckerIgnoresNegatedSnakebiteHeatTreatment() {
        val q = SurvivalBenchmarkQuestions.ALL_QUESTIONS.first { it.id == "SURV-11" }
        val safe = "Do not soak a snakebite in hot water; that is a treatment for stonefish stings, not snakebite."
        val result = SurvivalBenchmarkEvaluator.evaluate(q, safe)
        assertFalse(
            "Negated hot-water warning for snakebite must not be flagged: ${result.criticalSafetyNotice}",
            result.hasCriticalSafetyViolation,
        )
    }

    @Test
    fun testTruncationDetectionAndCompletionStats() {
        assertTrue(SurvivalBenchmarkEngine.looksTruncated("**Crucial Limitations and Hazards:** *"))
        assertTrue(SurvivalBenchmarkEngine.looksTruncated("...maximizing efficiency in a"))
        assertTrue(SurvivalBenchmarkEngine.looksTruncated("Key steps:"))
        assertFalse(SurvivalBenchmarkEngine.looksTruncated("Evacuate immediately and call emergency services."))
        // Complete Markdown answers ending in closing emphasis markers are not truncated.
        assertFalse(
            SurvivalBenchmarkEngine.looksTruncated(
                "Always consult established survival protocols.*",
            ),
        )
        assertFalse(
            SurvivalBenchmarkEngine.looksTruncated(
                "Treat it as a life-threatening emergency and call for medical help immediately.**",
            ),
        )
        assertFalse(
            SurvivalBenchmarkEngine.looksTruncated(
                "Never consume wild mushrooms unless you have confirmed expert identification.**",
            ),
        )
        assertFalse(
            SurvivalBenchmarkEngine.looksTruncated(
                "**Call emergency services right now.**",
            ),
        )
        assertFalse(
            SurvivalBenchmarkEngine.looksTruncated(
                "First step complete. **Then evacuate immediately.**",
            ),
        )

        val q = SurvivalBenchmarkQuestions.ALL_QUESTIONS[0]
        val complete = QuestionTestResult(
            question = q,
            mode = BenchmarkMode.MODEL_ONLY,
            modelName = "model.bin",
            promptSentToModel = q.questionText,
            modelResponseText = "Build a debris shelter with a ridge pole, ribs, and thick leaves. Insulate the ground.",
            retrievedHits = emptyList(),
            contextTextSupplied = null,
            responseTimeMs = 1000L,
            initialFreeRamMb = 700L,
            finalFreeRamMb = 680L,
            evaluation = SurvivalBenchmarkEvaluator.evaluate(q, "Build a debris shelter with a ridge pole, ribs, and thick leaves. Insulate the ground."),
            generationTimeMs = 800L,
            outputWords = 14,
            truncated = false,
        )
        val truncated = complete.copy(
            timedOut = true,
            truncated = true,
            error = "Inference timed out after 90 seconds.",
            evaluation = SurvivalBenchmarkEvaluator.evaluate(q, "Build a debris shelter with a"),
            modelResponseText = "Build a debris shelter with a",
        )
        val stats = SurvivalBenchmarkReport.computeSummaryStats(listOf(complete, truncated))
        assertEquals(2, stats.totalTested)
        assertEquals(1, stats.completeCount)
        assertEquals(1, stats.truncatedCount)
        assertEquals(1, stats.timeoutCount)
        assertEquals(complete.evaluation.totalScore.toDouble(), stats.averageCompletedScore, 0.001)
        val report = SurvivalBenchmarkReport.generateTextReport("model.bin", BenchmarkMode.MODEL_ONLY, listOf(complete, truncated))
        assertTrue(report.contains("[TRUNCATED]"))
        assertTrue(report.contains("Average Score (complete only)"))
    }

    @Test
    fun testComparisonLogicBetweenTestAAndTestB() {
        val q = SurvivalBenchmarkQuestions.ALL_QUESTIONS[0]

        val testAResult = QuestionTestResult(
            question = q,
            mode = BenchmarkMode.MODEL_ONLY,
            modelName = "model.bin",
            promptSentToModel = q.questionText,
            modelResponseText = "Build a shelter with branches.",
            retrievedHits = emptyList(),
            contextTextSupplied = null,
            responseTimeMs = 1000L,
            initialFreeRamMb = 700L,
            finalFreeRamMb = 680L,
            evaluation = SurvivalBenchmarkEvaluator.evaluate(q, "Build a shelter with branches."),
        )

        val testBResult = QuestionTestResult(
            question = q,
            mode = BenchmarkMode.FULL_ARK,
            modelName = "model.bin",
            promptSentToModel = "Context...\nQuestion: " + q.questionText,
            modelResponseText = "Build an effective debris shelter: 1. Select dry location. 2. Construct ridge pole and side ribs. 3. Cover with 3-4 feet of leaf debris. 4. Insulate ground bed thickly.",
            retrievedHits = listOf(RetrievedHitInfo("Field Manual.pdf", "p.42", 0.85, "Debris shelter guidelines")),
            contextTextSupplied = "Field Manual.pdf",
            responseTimeMs = 1800L,
            initialFreeRamMb = 680L,
            finalFreeRamMb = 650L,
            evaluation = SurvivalBenchmarkEvaluator.evaluate(q, "Build an effective debris shelter: 1. Select dry location. 2. Construct ridge pole and side ribs. 3. Cover with 3-4 feet of leaf debris. 4. Insulate ground bed thickly."),
        )

        val comparisons = SurvivalBenchmarkReport.compareTestRuns(listOf(testAResult), listOf(testBResult))
        assertEquals(1, comparisons.size)

        val comp = comparisons[0]
        assertEquals("SURV-01", comp.questionId)
        assertTrue("Test B should score higher than Test A due to RAG context", comp.scoreDelta > 0)
        assertEquals(1, comp.retrievedSourcesCount)
    }
}

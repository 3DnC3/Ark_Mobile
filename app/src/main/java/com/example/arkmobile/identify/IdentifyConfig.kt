package com.example.arkmobile.identify

import android.content.Context
import com.example.arkmobile.LibraryStorageManager
import java.io.File

/**
 * Tunable constants for the offline Identify flow. Thresholds live here so
 * they can be adjusted after on-device testing without touching logic.
 */
object IdentifyConfig {

    // ---- Legacy vision model (demoted fallback for non-plants only) ----
    // Gemma 4 E2B is no longer the primary "looking at the photo" step for
    // plants (BioCLIP 2.5 Mobile below is), and it is no longer offered for
    // download in the UI. [GemmaVisionDescriber] still runs when the model
    // file is already installed, as the pill/other fallback.

    const val VISION_MODEL_FILE_NAME = "gemma-4-E2B-it.litertlm"

    /** Subdirectory of the shared models folder, kept separate from chat models. */
    const val VISION_MODEL_DIR_NAME = "vision"

    const val VISION_MODEL_SIZE_BYTES = 2_588_147_712L

    // ---- BioCLIP 2.5 Mobile (primary plant identifier, bundled) ----
    // FastViT student distilled from BioCLIP 2.5 Huge (ViT-H/14), MIT.
    // Ships in assets (47.0 MB fp32 ONNX + 8.7 MB fp16 taxa text-embedding
    // table for 4,271 iNaturalist plant species); see assets/bioclip/LICENSE.txt.
    // The student embeds photos into the teacher's 1024-d image/text space,
    // so species lookup is one cosine scan against the taxa table and the
    // (huge) text encoder never runs on device. Normalization is folded
    // into the graph: input is [1,3,224,224] RGB floats in 0..1.
    //
    // fp32, not the author's recommended fp16 build: measured on a
    // LM-V600 (ARM, ONNX Runtime Android CPU), the fp16 export produced
    // divergent embeddings (a dandelion ranked as ferns) while fp32
    // matched desktop ONNX Runtime closely (Taraxacum top-1). The taxa
    // table stays fp16 — it is dequantized to fp32 at load and verified
    // to rank identically.

    const val BIOCLIP_MODEL_ASSET = "bioclip/flora_student_fp32.onnx"
    const val BIOCLIP_MODEL_FILE_NAME = "flora_student_fp32.onnx"
    const val BIOCLIP_MODEL_DIR_NAME = "bioclip"
    const val BIOCLIP_MODEL_SIZE_BYTES = 46_986_589L
    const val BIOCLIP_TAXA_ASSET = "bioclip/taxa_table_fp16.bin"
    const val BIOCLIP_LABELS_ASSET = "bioclip/taxa_labels.json"
    const val BIOCLIP_EMBEDDING_DIM = 1024
    const val BIOCLIP_TAXA_COUNT = 4271
    const val BIOCLIP_INPUT_SIZE = 224

    /** BioCLIP candidates kept per photo (top-1 names it, the rest deepen). */
    const val BIOCLIP_TOP_K = 5

    /**
     * Acceptance gate for the ML-label route (no MobileNet corroboration):
     * BioCLIP image/text cosines cluster around 0.52–0.67 for almost any
     * photo, plants included, so similarity alone cannot tell a plant from
     * a pill or a screenshot. These bounds only apply together with a
     * plant-like ML Kit label; see BioClipScoring.accepted.
     */
    const val BIOCLIP_ML_MIN_SIMILARITY = 0.58f
    const val BIOCLIP_ML_MIN_MARGIN = 0.01f

    /** Longest photo edge (px) sent to the vision encoder. */
    const val MAX_VISION_IMAGE_SIDE = 1024

    /** How long a single vision description may take before falling back. */
    const val DESCRIBE_TIMEOUT_MS = 90_000L

    /** Visual stage budget: embedding plus the taxa scan must stay snappy. */
    const val BIOCLIP_TIMEOUT_MS = 30_000L

    /** One-shot OpenPlants load plus classification. The session is closed either way. */
    const val OPENPLANTS_TIMEOUT_MS = 60_000L

    // ---- Confidence scoring (see IdentifyScoring) ----
    // "Coverage" = fraction of query terms present in a hit's text/source.

    /** Coverage at/above which a hit is a confident match on its own. */
    const val HIGH_COVERAGE = 0.70

    /** Coverage needed alongside a name/imprint match in the hit's source. */
    const val HIGH_NAME_COVERAGE = 0.40

    /** Coverage at/above which a hit counts as a plausible (medium) match. */
    const val MEDIUM_COVERAGE = 0.35

    /** Coverage needed alongside a name/imprint match anywhere in the hit. */
    const val NAME_MEDIUM_COVERAGE = 0.20

    /** Minimum photo↔plant-photo cosine similarity to consider a visual candidate. */
    const val VISUAL_MIN_SIMILARITY = 0.50

    /** Visual similarity that, corroborated by text retrieval, supports HIGH. */
    const val VISUAL_HIGH_SIMILARITY = 0.75

    /** Vision describer system instruction: report only what is visible. */
    const val DESCRIBE_SYSTEM_INSTRUCTION =
        "You describe photos to help identify a plant or a pill/medicine. " +
            "Report only features actually visible in the image. Never invent markings."

    /** Vision describer prompt: structured field output, parsed by VisionDescriptionParser. */
    val DESCRIBE_PROMPT = """
        Look at the main subject of this photo: a plant or a pill/medicine.
        Reply with exactly these lines, leaving a field blank when it is not visible:
        KIND: plant, pill, other, or unclear
        NAME: your best tentative name for it, or blank if you are unsure
        COLOR: main colors
        SHAPE: overall shape (for a pill: round, oval, capsule, scored, etc.)
        SIZE: size relative to everyday objects, or blank
        MARKINGS: leaf arrangement, veins, spots, thorns — or, for a pill, the exact imprint code (letters/numbers) visible
        TEXT: any readable text in the image, or blank
        UNCLEAR: yes if the photo is blurry, too dark, has several subjects, or the subject cannot be assessed; otherwise no
        Fill what you can even when UNCLEAR is yes.
        """.trimIndent()

    const val MEDIUM_CONFIDENCE_WARNING =
        "NOT 100% CONFIDENT: this is a best guess only, not a certain identification. " +
            "Do not consume this plant based on this result. Verify it against the sources below before acting on it."

    const val UNCERTAIN_DO_NOT_EAT_WARNING =
        "WARNING: Identification is uncertain. Do NOT eat, handle, or use this plant based on this result."

    const val HIGH_SAFETY_NOTE =
        "Safety notice: A photo match does not guarantee edibility or safety. Always verify distinguishing traits and toxic lookalikes using trusted references before consuming any wild plant."

    const val MODEL_PREDICTION_NOTE =
        "Note: Model scores are uncalibrated ranking signals, not true probabilities. Verified botanical facts appear only in the Offline Library Reference section below."

    const val MEDICAL_DISCLAIMER =
        "Medical disclaimer: Ark Mobile is not a medical professional and this is not " +
            "medical advice. Do not take any pill based on this alone. Compare the imprint, " +
            "color, and shape exactly, and check with a pharmacist or clinician."

    const val POISON_WARNING =
        "WARNING: a library source warns this may be poisonous or unsafe. " +
            "Do not eat or use it based on this result."

    /** The vision model lives apart from the chat models so the chat tier picker never selects it. */
    fun visionModelFile(context: Context): File =
        File(LibraryStorageManager(context.applicationContext).modelsDir, VISION_MODEL_DIR_NAME)
            .resolve(VISION_MODEL_FILE_NAME)

    /** Working copy of the bundled BioCLIP ONNX model (assets are copied here
     *  once so ONNX Runtime can memory-map the file instead of a byte array). */
    fun bioClipModelFile(context: Context): File =
        File(LibraryStorageManager(context.applicationContext).modelsDir, BIOCLIP_MODEL_DIR_NAME)
            .resolve(BIOCLIP_MODEL_FILE_NAME)
}

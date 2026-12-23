package com.example.arkmobile.identify.plant

/**
 * Pinned OpenPlants classifier package.
 *
 * Repository: domai-tb/OpenPlants-Identification-ViT-Base-Patch16-224-ONNX
 * Revision 3b7b6f872f4fd59e29554a025c1d3d375cdbcae7 (2026-12-18).
 * The model card license is Apache-2.0. The weights are not in the APK.
 *
 * SHA-256 for model.onnx and model.onnx.data is the Git LFS oid published
 * for that revision. The three JSON sidecars are git blobs; their SHA-256
 * was measured from the same revision. A download is accepted only when
 * every file matches these sizes and hashes.
 */
object PlantModelManifest {

    const val REVISION = "3b7b6f872f4fd59e29554a025c1d3d375cdbcae7"
    const val REPOSITORY = "domai-tb/OpenPlants-Identification-ViT-Base-Patch16-224-ONNX"
    const val DIRECTORY = "openplants"
    const val STAMP_FILE = "install.sha256"

    const val LABEL_COUNT = 14_829
    const val INPUT_SIZE = 224
    const val INPUT_NAME = "pixel_values"
    const val OUTPUT_NAME = "logits"
    const val TOP_K = 5

    const val MODEL_FILE = "model.onnx"
    const val WEIGHTS_FILE = "model.onnx.data"
    const val LABELS_FILE = "labels.json"

    val pack: PlantPackage = PlantPackage(
        revision = REVISION,
        labelCount = LABEL_COUNT,
        files = listOf(
            PlantModelFile(
                name = MODEL_FILE,
                bytes = 90_751L,
                sha256 = "6d53fef9071d72788726d7961330be062a0a9279e40ec96986e3838ca22f65db",
            ),
            PlantModelFile(
                name = WEIGHTS_FILE,
                bytes = 388_847_437L,
                sha256 = "ccaa3083f40db470e125405870b19000609be26e805d2f312c5fdb07974d1483",
            ),
            PlantModelFile(
                name = LABELS_FILE,
                bytes = 486_843L,
                sha256 = "829dcabfbecb9dd123d973fb56ce01a6362a96321e4a5daffbdb983cb9c31d59",
            ),
            PlantModelFile(
                name = "preprocessor_config.json",
                bytes = 325L,
                sha256 = "a34861a24e781942424ad790b82bc99348404a2e64ea882de88c40905851698d",
            ),
            PlantModelFile(
                name = "onnx_export_info.json",
                bytes = 417L,
                sha256 = "e1f2b2c215b17f7f1aab6cbdcb05cebb73b4d93e990ebda3883815adbba837f2",
            ),
        ),
    )

    fun fileUrl(name: String): String =
        "https://huggingface.co/$REPOSITORY/resolve/$REVISION/$name"

    fun expectedStamp(packageSpec: PlantPackage = pack): String = buildString {
        append(packageSpec.revision)
        append('\n')
        for (file in packageSpec.files) {
            append(file.name)
            append(' ')
            append(file.bytes)
            append(' ')
            append(file.sha256)
            append('\n')
        }
    }
}

data class PlantModelFile(
    val name: String,
    val bytes: Long,
    val sha256: String,
)

data class PlantPackage(
    val revision: String,
    val labelCount: Int,
    val files: List<PlantModelFile>,
)

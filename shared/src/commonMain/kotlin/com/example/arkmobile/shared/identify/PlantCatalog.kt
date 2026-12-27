package com.example.arkmobile.shared.identify

/**
 * BioCLIP 2.5 Mobile flora student, MIT, published by crazedcodernate.
 * Checked against commit 29b474ea2a5d72b4646f036ead9441e0a22a5c62 on 2026-12-23.
 * The ONNX size and SHA-256 match the file already stored with the legacy app.
 * The taxa table is float32 NumPy, shape 4271 x 1024. None of these files
 * are packaged in the APK.
 */
data class PlantFile(
    val fileName: String,
    val bytes: Long,
    val sha256: String,
    val url: String,
)

object PlantCatalog {
    const val DIM = 1024
    const val TAXA = 4271
    const val INPUT = 224
    const val TOP_K = 5

    private const val ROOT =
        "https://huggingface.co/crazedcodernate/bioclip-2.5-mobile-fastvit/resolve/29b474ea2a5d72b4646f036ead9441e0a22a5c62/"

    val files = listOf(
        PlantFile(
            fileName = "flora_student_fp32.onnx",
            bytes = 46_986_589L,
            sha256 = "8624d44af3727b69a41dc2035c37018a30753b8d9c93ab8801a0c724dd42510f",
            url = ROOT + "flora_student_fp32.onnx",
        ),
        PlantFile(
            fileName = "taxa_labels.json",
            bytes = 308_912L,
            sha256 = "adb36a6af884fda71ad3d633c20ede66862b335915a282ea613604409b6d4d7f",
            url = ROOT + "taxa_labels.json",
        ),
        PlantFile(
            fileName = "taxa_table.npy",
            bytes = 17_494_144L,
            sha256 = "75626c967a00556f09bd6534d15c9c97c71ce37b0f3ae591187ba06d53377ae2",
            url = ROOT + "taxa_table.npy",
        ),
    )

    val totalBytes: Long = files.sumOf { it.bytes }
}

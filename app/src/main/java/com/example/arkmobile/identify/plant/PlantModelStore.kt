package com.example.arkmobile.identify.plant

import com.example.arkmobile.pack.FileDigest
import java.io.File

internal object PlantModelStore {

    fun directory(modelsDir: File): File = File(modelsDir, PlantModelManifest.DIRECTORY)

    fun stampFile(directory: File): File = File(directory, PlantModelManifest.STAMP_FILE)

    fun modelFile(directory: File): File = File(directory, PlantModelManifest.MODEL_FILE)

    fun labelsFile(directory: File): File = File(directory, PlantModelManifest.LABELS_FILE)

    fun partialFile(destination: File): File =
        File(destination.parentFile, destination.name + ".partial")

    fun isInstalled(directory: File, packageSpec: PlantPackage = PlantModelManifest.pack): Boolean {
        val stamp = stampFile(directory)
        if (!stamp.isFile) return false
        val recorded = runCatching { stamp.readText(Charsets.UTF_8) }.getOrNull() ?: return false
        if (recorded != PlantModelManifest.expectedStamp(packageSpec)) return false
        return packageSpec.files.all { spec ->
            val file = File(directory, spec.name)
            file.isFile && file.length() == spec.bytes
        }
    }

    fun matches(file: File, spec: PlantModelFile): Boolean =
        FileDigest.matches(file, spec.sha256, spec.bytes)

    fun bytesStillNeeded(directory: File, packageSpec: PlantPackage): Long {
        var sum = 0L
        for (spec in packageSpec.files) {
            val destination = File(directory, spec.name)
            if (matches(destination, spec)) continue
            val partial = partialFile(destination)
            val downloaded = when {
                matches(partial, spec) -> spec.bytes
                partial.isFile -> partial.length().coerceAtMost(spec.bytes)
                else -> 0L
            }
            val stillDownloading = spec.bytes - downloaded
            val copy = if (destination.isFile) destination.length() + spec.bytes else spec.bytes
            if (stillDownloading > Long.MAX_VALUE - copy) return Long.MAX_VALUE
            val needed = stillDownloading + copy
            if (needed > Long.MAX_VALUE - sum) return Long.MAX_VALUE
            sum += needed
        }
        return sum
    }
}

package com.example.arkmobile.identify.plant

import com.example.arkmobile.pack.CheckedReplace
import java.io.File

internal fun interface PlantSessionProbe {
    /** Null when [modelFile] loads. An error message when it does not. */
    fun probe(modelFile: File): String?
}

/**
 * Downloads the pinned package into [directory], checks every SHA-256, then
 * loads the ONNX file. The stamp is written only after that load succeeds.
 * A failed check leaves the previous stamped install in place.
 */
internal object PlantModelInstaller {

    const val STORAGE_MESSAGE =
        "Not enough free space for the plant identifier. About 371 MB is required, with the 5% reserve left free."

    fun install(
        directory: File,
        usableBytes: Long,
        packageSpec: PlantPackage,
        fetch: PlantFetch,
        probe: PlantSessionProbe,
        cancelled: () -> Boolean = { false },
        onProgress: (PlantInstallProgress) -> Unit = {},
        urlFor: (String) -> String = PlantModelManifest::fileUrl,
    ): String? {
        directory.mkdirs()
        if (PlantModelStore.isInstalled(directory, packageSpec)) return null
        val needed = PlantModelStore.bytesStillNeeded(directory, packageSpec)
        if (needed > usableBytes.coerceAtLeast(0L)) return STORAGE_MESSAGE
        val total = packageSpec.files.sumOf { it.bytes }
        for (spec in packageSpec.files) {
            if (cancelled()) return "The download was cancelled."
            val destination = File(directory, spec.name)
            val partial = PlantModelStore.partialFile(destination)
            if (PlantModelStore.matches(destination, spec)) {
                if (partial.isFile) partial.delete()
                report(onProgress, spec.name, installedBytes(directory, packageSpec), total)
                continue
            }
            if (!PlantModelStore.matches(partial, spec)) {
                val error = PlantModelDownloader.download(
                    url = urlFor(spec.name),
                    spec = spec,
                    partial = partial,
                    fetch = fetch,
                    cancelled = cancelled,
                    onFileBytes = {
                        report(onProgress, spec.name, installedBytes(directory, packageSpec), total)
                    },
                )
                if (error != null) return error
            }
        }
        val replaced = ArrayList<File>()
        for (spec in packageSpec.files) {
            val destination = File(directory, spec.name)
            if (PlantModelStore.matches(destination, spec)) continue
            val partial = PlantModelStore.partialFile(destination)
            val error = CheckedReplace.replace(
                destination = destination,
                incoming = partial,
                usableBytes = usableBytes,
                retainBackup = true,
                valid = { PlantModelStore.matches(it, spec) },
            )
            if (error != null) {
                restore(replaced)
                return error
            }
            replaced += destination
        }
        val labels = PlantLabelTable.read(
            PlantModelStore.labelsFile(directory),
            packageSpec.labelCount,
        )
        if (labels == null) {
            restore(replaced)
            return "The species list is not the published ${packageSpec.labelCount}-name table. The installed plant model was left as it is."
        }
        val probeError = probe.probe(PlantModelStore.modelFile(directory))
        if (probeError != null) {
            restore(replaced)
            return "$probeError The installed plant model was left as it is."
        }
        val stamp = PlantModelStore.stampFile(directory)
        val written = runCatching {
            stamp.parentFile?.mkdirs()
            stamp.writeText(PlantModelManifest.expectedStamp(packageSpec), Charsets.UTF_8)
        }.isSuccess
        if (!written || !PlantModelStore.isInstalled(directory, packageSpec)) {
            stamp.delete()
            restore(replaced)
            return "The plant model could not be marked installed. The previous install was left as it is."
        }
        for (file in replaced) CheckedReplace.deleteBackup(file)
        for (spec in packageSpec.files) {
            PlantModelStore.partialFile(File(directory, spec.name)).delete()
        }
        report(onProgress, packageSpec.files.last().name, total, total)
        return null
    }

    private fun installedBytes(directory: File, packageSpec: PlantPackage): Long {
        var sum = 0L
        for (spec in packageSpec.files) {
            val destination = File(directory, spec.name)
            val partial = PlantModelStore.partialFile(destination)
            sum += when {
                PlantModelStore.matches(destination, spec) -> spec.bytes
                partial.isFile -> partial.length().coerceAtMost(spec.bytes)
                else -> 0L
            }
        }
        return sum
    }

    private fun report(
        onProgress: (PlantInstallProgress) -> Unit,
        fileName: String,
        written: Long,
        total: Long,
    ) {
        onProgress(PlantInstallProgress(fileName, written, total))
    }

    private fun restore(replaced: List<File>) {
        for (file in replaced.asReversed()) CheckedReplace.restoreBackup(file)
    }
}

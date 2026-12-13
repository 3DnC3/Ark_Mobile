package com.example.arkmobile.identify

import com.example.arkmobile.LibraryIdentifySearch
import com.example.arkmobile.PhotoLabeler
import kotlinx.coroutines.CancellationException

/**
 * Fallback describer used when the vision model is not installed or fails:
 * ML Kit's on-device image labels, reduced to the single main-object label
 * by [LibraryIdentifySearch.usefulLabels]. Results from labels are capped
 * at medium confidence by IdentifyScoring.
 */
class LabelFallbackDescriber(
    private val labeler: PhotoLabeler = PhotoLabeler(),
) {

    suspend fun describe(photoPath: String): VisionDescription? {
        val labels = try {
            labeler.label(photoPath)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        val name = LibraryIdentifySearch.usefulLabels(labels).firstOrNull() ?: return null
        return VisionDescription(
            kind = SubjectKind.OTHER,
            name = name,
            source = DescriberSource.ML_LABELS,
        )
    }
}

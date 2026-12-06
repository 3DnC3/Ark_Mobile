package com.example.arkmobile

import android.content.Context
import com.example.arkmobile.library.ZimReference
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.InputStreamReader

/**
 * Labels a captured photo on device and compares those labels with offline library text.
 * The chat model is not asked to name the object.
 */
class OfflineIdentify(context: Context) {

    private val appContext = context.applicationContext
    private val storage = LibraryStorageManager(appContext)
    private val labeler = PhotoLabeler()

    suspend fun identify(photoPath: String): String {
        val photo = File(photoPath)
        if (!photo.isFile || photo.length() == 0L) {
            return LibraryIdentifySearch.COULD_NOT_IDENTIFY
        }
        val labels = try {
            labeler.label(photoPath)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
        return answer(LibraryIdentifySearch.usefulLabels(labels))
    }

    fun answerExplanation(text: String): String {
        return answer(LibraryIdentifySearch.explanationTerms(text))
    }

    private fun answer(terms: List<String>): String {
        if (terms.isEmpty()) return LibraryIdentifySearch.COULD_NOT_IDENTIFY
        val passages = documentPassages(terms) + zimPassages(terms)
        return LibraryIdentifySearch.report(LibraryIdentifySearch.search(passages, terms))
    }

    private fun documentPassages(terms: List<String>): List<LibraryPassage> {
        val passages = mutableListOf<LibraryPassage>()
        for (file in LibraryIdentifySearch.textFiles(storage.libraryDir)) {
            if (passages.size >= 3) break
            val text = readLimited(file)
            if (text.isBlank()) continue
            val passage = LibraryPassage(file.name, text)
            if (LibraryIdentifySearch.search(listOf(passage), terms).isEmpty()) continue
            passages += passage
        }
        return passages
    }

    private fun zimPassages(terms: List<String>): List<LibraryPassage> {
        return try {
            ZimReference.passages(appContext, storage.libraryDir, terms).map { (source, text) ->
                LibraryPassage(source, text)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        } catch (_: LinkageError) {
            emptyList()
        }
    }

    private fun readLimited(file: File): String {
        return try {
            file.inputStream().use { input ->
                val reader = InputStreamReader(input, Charsets.UTF_8)
                val buffer = CharArray(8_192)
                val text = StringBuilder()
                while (text.length < MAX_CHARS) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    val room = MAX_CHARS - text.length
                    text.append(buffer, 0, minOf(count, room))
                }
                text.toString()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            ""
        }
    }

    private companion object {
        const val MAX_CHARS = 250_000
    }
}

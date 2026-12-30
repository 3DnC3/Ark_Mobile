package com.example.arkmobile.fieldtools.morse

import kotlin.math.exp

sealed class MorseHeard {
    data class Glyph(val text: String, val uncertain: Boolean) : MorseHeard()
    data object WordSpace : MorseHeard()
}

/**
 * Turns a brightness stream into Morse. Unknown patterns are returned in
 * brackets. A leading ~ means the timing was between a dot and a dash,
 * or between a letter gap and a word gap. Nothing is guessed.
 */
class MorseDecoder {
    var unitMs: Long = 150
    var sensitivity: Float = 0.55f

    private var dark = 0f
    private var bright = 0f
    private var brightAt = 0L
    private var started = false
    private var isOn = false
    private var edgeAt = 0L
    private var lastSampleAt = Long.MIN_VALUE
    private val elements = StringBuilder()
    private var elementUncertain = false
    private var gapUncertain = false
    private var letterCommitted = false
    private var wordGapSent = false

    var signalWeak: Boolean = true
        private set
    var lastOnMs: Long = 0L
        private set

    val pending: String get() = elements.toString()

    fun reset() {
        dark = 0f
        bright = 0f
        brightAt = 0L
        started = false
        isOn = false
        edgeAt = 0L
        lastSampleAt = Long.MIN_VALUE
        elements.clear()
        elementUncertain = false
        gapUncertain = false
        letterCommitted = false
        wordGapSent = false
        signalWeak = true
        lastOnMs = 0L
    }

    fun sample(luma: Float, nowMs: Long): List<MorseHeard> {
        if (started && nowMs - lastSampleAt < 12L) return emptyList()
        val previous = lastSampleAt
        lastSampleAt = nowMs
        if (!started) {
            dark = luma
            bright = luma
            brightAt = nowMs
            edgeAt = nowMs
            started = true
            return emptyList()
        }
        val dt = (nowMs - previous).coerceAtLeast(0)
        trackLevels(luma, dt, nowMs)
        val contrast = bright - dark
        signalWeak = contrast < 0.12f
        if (signalWeak) return emptyList()
        val fraction = (1.05f - sensitivity.coerceIn(0.3f, 0.85f)).coerceIn(0.2f, 0.8f)
        val cut = dark + fraction * contrast
        val on = luma >= cut
        if (on == isOn) {
            return if (!on) gaps(nowMs) else emptyList()
        }
        if (isOn) {
            val duration = nowMs - edgeAt
            isOn = false
            edgeAt = nowMs
            if (duration >= unitMs.coerceAtLeast(40) * 0.4) {
                val mark = classifyOn(duration)
                elements.append(mark.symbol)
                if (mark.uncertain) elementUncertain = true
                lastOnMs = duration
            }
            return emptyList()
        }
        isOn = true
        edgeAt = nowMs
        letterCommitted = false
        wordGapSent = false
        return emptyList()
    }

    private fun trackLevels(luma: Float, dt: Long, nowMs: Long) {
        val darkKeep = exp(-dt / 4000.0).toFloat()
        dark = if (luma < dark) luma else luma + (dark - luma) * darkKeep
        if (luma >= bright) {
            bright = luma
            brightAt = nowMs
        } else if (nowMs - brightAt > 2500L) {
            bright = luma
            brightAt = nowMs
        }
    }

    private fun gaps(nowMs: Long): List<MorseHeard> {
        if (elements.isEmpty() || letterCommitted && wordGapSent) return emptyList()
        val gap = classifyOff(nowMs - edgeAt)
        val out = mutableListOf<MorseHeard>()
        if (!letterCommitted && gap.kind != GapKind.ELEMENT) {
            if (gap.uncertain) gapUncertain = true
            letterCommitted = true
            out.add(commitLetter())
        }
        if (letterCommitted && gap.kind == GapKind.WORD && !wordGapSent) {
            wordGapSent = true
            out.add(MorseHeard.WordSpace)
        }
        return out
    }

    private fun commitLetter(): MorseHeard.Glyph {
        val pattern = elements.toString()
        val uncertain = elementUncertain || gapUncertain
        elements.clear()
        elementUncertain = false
        gapUncertain = false
        val known = MorseCode.lookup(pattern)
        val text = when {
            known == null -> "[$pattern]"
            uncertain -> "~$known"
            else -> known
        }
        return MorseHeard.Glyph(text, uncertain || known == null)
    }

    private fun classifyOn(ms: Long): Mark {
        val u = ms.toDouble() / unitMs.coerceAtLeast(40)
        return Mark(symbol = if (u >= 2.0) "-" else ".", uncertain = u in 1.6..2.5)
    }

    private fun classifyOff(ms: Long): Gap {
        val u = ms.toDouble() / unitMs.coerceAtLeast(40)
        return when {
            u < 2.0 -> Gap(GapKind.ELEMENT, u >= 1.6)
            u < 5.0 -> Gap(GapKind.LETTER, u < 2.6 || u >= 4.4)
            else -> Gap(GapKind.WORD, u < 6.0)
        }
    }

    private data class Mark(val symbol: String, val uncertain: Boolean)
    private enum class GapKind { ELEMENT, LETTER, WORD }
    private data class Gap(val kind: GapKind, val uncertain: Boolean)
}

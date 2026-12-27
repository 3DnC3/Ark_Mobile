
package com.example.arkmobile.shared.calculator

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs

class CalculatorState {
    private val evaluator = Evaluator()
    private var lastValue: Double? = null

    var expression by mutableStateOf("")
        private set
    var result by mutableStateOf("")
        private set
    var evaluated by mutableStateOf(false)
        private set
    var isError by mutableStateOf(false)
        private set
    var degrees by mutableStateOf(true)
        private set
    var fractions by mutableStateOf(false)
        private set
    var memory by mutableDoubleStateOf(0.0)
        private set
    val history = mutableStateListOf<String>()

    init {
        evaluator.degrees = degrees
    }

    fun press(token: String) {
        isError = false
        if (evaluated) {
            expression = if (token.first() in "+−×÷^%!") "Ans" else ""
            evaluated = false
        }
        expression += token
        preview()
    }

    fun backspace() {
        if (evaluated) {
            clear()
            return
        }
        val multi = MULTI_TOKENS.firstOrNull { expression.endsWith(it) }
        expression = if (multi != null) expression.dropLast(multi.length) else expression.dropLast(1)
        preview()
    }

    fun clear() {
        expression = ""
        result = ""
        evaluated = false
        isError = false
    }

    fun negate() {
        if (evaluated) {
            expression = "Ans"
            evaluated = false
        }
        expression = if (expression.isEmpty()) "−" else "−($expression)"
        preview()
    }

    fun equals() {
        if (expression.isBlank()) return
        val value = tryEval(expression)
        if (value == null) {
            result = "Error"
            isError = true
            return
        }
        evaluator.ans = value
        lastValue = value
        history.add(0, "$expression = ${NumFmt.format(value)}")
        while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
        result = show(value)
        evaluated = true
    }

    fun toggleDegrees() {
        degrees = !degrees
        evaluator.degrees = degrees
        if (!evaluated) preview()
    }

    fun toggleFractions() {
        fractions = !fractions
        if (evaluated) lastValue?.let { result = show(it) } else preview()
    }

    fun memoryClear() = updateMemory(0.0)
    fun memoryAdd() { currentValue()?.let { updateMemory(memory + it) } }
    fun memorySubtract() { currentValue()?.let { updateMemory(memory - it) } }
    fun memoryStore() { currentValue()?.let { updateMemory(it) } }
    fun memoryRecall() {
        val shown = NumFmt.format(abs(memory))
        press(if (memory < 0) "(−$shown)" else shown)
    }

    fun reuse(line: String) {
        expression = line.substringBefore(" = ")
        evaluated = false
        isError = false
        preview()
    }

    fun clearHistory() {
        history.clear()
    }

    private fun updateMemory(value: Double) {
        memory = value
    }

    private fun currentValue(): Double? = if (evaluated) lastValue else tryEval(expression)
    private fun preview() {
        result = tryEval(expression)?.let { show(it) } ?: ""
    }
    private fun tryEval(expression: String): Double? = try {
        evaluator.evaluate(expression)
    } catch (_: Exception) {
        null
    }
    private fun show(value: Double) = if (fractions) Fractions.format(value) ?: NumFmt.format(value) else NumFmt.format(value)

    private companion object {
        const val MAX_HISTORY = 100
        val MULTI_TOKENS = listOf("asin(", "acos(", "atan(", "sin(", "cos(", "tan(", "log(", "ln(", "√(", "Ans", "×10^")
    }
}

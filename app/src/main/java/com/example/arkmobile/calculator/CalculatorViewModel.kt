package com.example.arkmobile.calculator

import android.app.Application
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.abs

class CalculatorViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("all_in_one_calculator", Context.MODE_PRIVATE)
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
    var degrees by mutableStateOf(prefs.getBoolean(KEY_DEG, true))
        private set
    var fractions by mutableStateOf(false)
        private set
    var memory by mutableDoubleStateOf(prefs.getString(KEY_MEM, "0")?.toDoubleOrNull() ?: 0.0)
        private set
    val history = mutableStateListOf<String>()

    init {
        evaluator.degrees = degrees
        prefs.getString(KEY_HIST, "")?.split('\n')?.filter { it.isNotBlank() }?.let { history.addAll(it) }
    }

    fun press(token: String) {
        isError = false
        if (evaluated) {
            // Operator after "=" continues from the answer; anything else starts fresh.
            expression = if (token.first() in "+−×÷^%!") "Ans" else ""
            evaluated = false
        }
        expression += token
        preview()
    }

    fun backspace() {
        if (evaluated) { clear(); return }
        val multi = MULTI_TOKENS.firstOrNull { expression.endsWith(it) }
        expression = if (multi != null) expression.dropLast(multi.length) else expression.dropLast(1)
        preview()
    }

    fun clear() {
        expression = ""; result = ""; evaluated = false; isError = false
    }

    fun negate() {
        if (evaluated) { expression = "Ans"; evaluated = false }
        expression = if (expression.isEmpty()) "−" else "−($expression)"
        preview()
    }

    fun equals() {
        if (expression.isBlank()) return
        val v = tryEval(expression)
        if (v == null) { result = "Error"; isError = true; return }
        evaluator.ans = v
        lastValue = v
        history.add(0, "$expression = ${NumFmt.format(v)}")
        while (history.size > MAX_HISTORY) history.removeAt(history.lastIndex)
        prefs.edit { putString(KEY_HIST, history.joinToString("\n")) }
        result = show(v)
        evaluated = true
    }

    fun toggleDegrees() {
        degrees = !degrees
        evaluator.degrees = degrees
        prefs.edit { putBoolean(KEY_DEG, degrees) }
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
        val s = BigDecimal(abs(memory)).round(MathContext(15)).stripTrailingZeros().toPlainString()
        press(if (memory < 0) "(−$s)" else s)
    }

    fun reuse(line: String) {
        expression = line.substringBefore(" = ")
        evaluated = false; isError = false
        preview()
    }

    fun clearHistory() {
        history.clear()
        prefs.edit { remove(KEY_HIST) }
    }

    private fun updateMemory(v: Double) {
        memory = v
        prefs.edit { putString(KEY_MEM, v.toString()) }
    }

    private fun currentValue(): Double? = if (evaluated) lastValue else tryEval(expression)
    private fun preview() { result = tryEval(expression)?.let { show(it) } ?: "" }
    private fun tryEval(e: String): Double? = try { evaluator.evaluate(e) } catch (e: Exception) { null }
    private fun show(v: Double) = if (fractions) Fractions.format(v) ?: NumFmt.format(v) else NumFmt.format(v)

    companion object {
        private const val KEY_DEG = "deg"
        private const val KEY_MEM = "mem"
        private const val KEY_HIST = "hist"
        private const val MAX_HISTORY = 100
        private val MULTI_TOKENS = listOf("asin(", "acos(", "atan(", "sin(", "cos(", "tan(", "log(", "ln(", "√(", "Ans", "×10^")
    }
}

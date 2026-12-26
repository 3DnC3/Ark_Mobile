package com.example.arkmobile.shared.calculator

import kotlin.math.*

/**
 * Recursive-descent expression evaluator.
 * Supports: + - × ÷ ^ % ! ( ), implicit multiplication (2π, 3(4)), unary minus,
 * sin cos tan asin acos atan sinh cosh tanh sqrt(√) cbrt log ln abs exp, π, e, Ans.
 * Phone-style percent: 200+10% = 220, 50×10% = 5. Missing ")" at the end is tolerated.
 */
class Evaluator(var degrees: Boolean = true) {
    var ans = 0.0
    private var s = ""
    private var pos = 0

    private class Num(val v: Double, val pct: Boolean = false)

    fun evaluate(input: String): Double {
        s = input.replace('×', '*').replace('÷', '/').replace('−', '-')
            .replace("π", "pi").replace("√", "sqrt").replace(" ", "").lowercase()
        pos = 0
        if (s.isEmpty()) throw IllegalArgumentException("Empty")
        val r = expr().v
        if (pos < s.length) throw IllegalArgumentException("Unexpected ${s[pos]}")
        if (r.isNaN() || r.isInfinite()) throw ArithmeticException("Math error")
        return r
    }

    private fun peek(): Char = if (pos < s.length) s[pos] else '\u0000'
    private fun eat(c: Char): Boolean = if (peek() == c) { pos++; true } else false

    private fun expr(): Num {
        var left = term()
        while (true) {
            left = when {
                eat('+') -> { val r = term(); Num(if (r.pct) left.v * (1 + r.v) else left.v + r.v) }
                eat('-') -> { val r = term(); Num(if (r.pct) left.v * (1 - r.v) else left.v - r.v) }
                else -> return left
            }
        }
    }

    private fun term(): Num {
        var left = unary()
        while (true) {
            left = when {
                eat('*') -> Num(left.v * unary().v)
                eat('/') -> {
                    val d = unary().v
                    if (d == 0.0) throw ArithmeticException("Divide by zero")
                    Num(left.v / d)
                }
                peek() == '(' || peek().isLetter() || peek().isDigit() -> Num(left.v * unary().v)
                else -> return left
            }
        }
    }

    private fun unary(): Num = when {
        eat('-') -> unary().let { Num(-it.v, it.pct) }
        eat('+') -> unary()
        else -> power()
    }

    private fun power(): Num {
        val base = postfix()
        return if (eat('^')) Num(base.v.pow(unary().v)) else base
    }

    private fun postfix(): Num {
        var n = primary()
        while (true) {
            n = when {
                eat('!') -> Num(factorial(n.v))
                eat('%') -> Num(n.v / 100.0, pct = true)
                else -> return n
            }
        }
    }

    private fun primary(): Num {
        if (eat('(')) {
            val v = expr().v
            eat(')')
            return Num(v)
        }
        val start = pos
        if (peek().isDigit() || peek() == '.') {
            while (peek().isDigit() || peek() == '.') pos++
            return Num(s.substring(start, pos).toDoubleOrNull() ?: throw IllegalArgumentException("Bad number"))
        }
        val name = NAMES.firstOrNull { s.startsWith(it, pos) } ?: throw IllegalArgumentException("Syntax error")
        pos += name.length
        when (name) {
            "pi" -> return Num(PI)
            "e" -> return Num(E)
            "ans" -> return Num(ans)
        }
        val x = if (eat('(')) expr().v.also { eat(')') } else unary().v
        return Num(applyFn(name, x))
    }

    private fun applyFn(f: String, x: Double): Double {
        val k = if (degrees) PI / 180 else 1.0
        val r = when (f) {
            "sin" -> sin(x * k)
            "cos" -> cos(x * k)
            "tan" -> {
                if (degrees && abs(x % 180) == 90.0) throw ArithmeticException("Undefined")
                tan(x * k)
            }
            "asin" -> asin(x) / k
            "acos" -> acos(x) / k
            "atan" -> atan(x) / k
            "sinh" -> sinh(x)
            "cosh" -> cosh(x)
            "tanh" -> tanh(x)
            "sqrt" -> { if (x < 0) throw ArithmeticException("Math error"); sqrt(x) }
            "cbrt" -> cbrt(x)
            "log" -> log10(x)
            "ln" -> ln(x)
            "abs" -> abs(x)
            "exp" -> exp(x)
            else -> throw IllegalArgumentException("Unknown $f")
        }
        return if (abs(r) < 1e-12) 0.0 else r   // cleans sin(180) = 1.2e-16
    }

    private fun factorial(n: Double): Double {
        if (n < 0 || n != floor(n) || n > 170) throw ArithmeticException("Factorial needs a whole number 0–170")
        var r = 1.0
        var i = 2
        while (i <= n) { r *= i; i++ }
        return r
    }

    companion object {
        private val NAMES = listOf(
            "sqrt", "cbrt", "asin", "acos", "atan", "sinh", "cosh", "tanh",
            "sin", "cos", "tan", "log", "abs", "exp", "ans", "ln", "pi", "e"
        ).sortedByDescending { it.length }
    }
}

object NumFmt {
    /** 10 significant digits, plain notation; scientific for very large/small numbers. */
    fun format(x: Double): String {
        if (x.isNaN() || x.isInfinite()) return "Error"
        if (x == 0.0) return "0"
        val a = abs(x)
        return if (a >= 1e12 || a < 1e-6) x.toString().replace("E+", "E") else plain(x, 10)
    }

    private fun plain(x: Double, dp: Int): String {
        val neg = x < 0
        val scale = 10.0.pow(dp)
        val v = round(abs(x) * scale).toLong()
        val head = v / scale.toLong()
        val frac = (v % scale.toLong()).toString().padStart(dp, '0').trimEnd('0')
        val body = if (frac.isEmpty()) head.toString() else "$head.$frac"
        return if (neg && v != 0L) "-$body" else body
    }
}

object Fractions {
    /** Best rational approximation via continued fractions; null if not a clean fraction. */
    fun approx(x: Double, maxDen: Long = 100_000): Pair<Long, Long>? {
        if (x.isNaN() || x.isInfinite() || abs(x) > 1e12) return null
        var h0 = 0L; var h1 = 1L; var k0 = 1L; var k1 = 0L
        var v = abs(x)
        for (i in 0 until 40) {
            val a = floor(v).toLong()
            val h2 = a * h1 + h0
            val k2 = a * k1 + k0
            if (k2 > maxDen) break
            h0 = h1; h1 = h2; k0 = k1; k1 = k2
            val frac = v - a
            if (frac < 1e-12) break
            v = 1 / frac
        }
        if (k1 == 0L) return null
        if (abs(h1.toDouble() / k1 - abs(x)) > 1e-9 * max(1.0, abs(x))) return null
        return Pair(if (x < 0) -h1 else h1, k1)
    }

    /** "1 3/4" (mixed) or "7/4". */
    fun format(x: Double, mixed: Boolean = true): String? {
        val (n, d) = approx(x) ?: return null
        if (d == 1L) return n.toString()
        if (!mixed || abs(n) < d) return "$n/$d"
        return "${n / d} ${abs(n % d)}/$d"
    }
}

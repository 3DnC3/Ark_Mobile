package com.example.arkmobile.pack

object VectorMath {
    fun dot(left: FloatArray, right: FloatArray): Double {
        val n = minOf(left.size, right.size)
        var sum = 0.0
        for (i in 0 until n) sum += left[i].toDouble() * right[i].toDouble()
        return sum
    }

    fun l2Normalize(values: FloatArray): FloatArray {
        var sum = 0.0
        for (value in values) sum += value.toDouble() * value.toDouble()
        val norm = kotlin.math.sqrt(sum)
        if (norm == 0.0) return values
        return FloatArray(values.size) { (values[it] / norm).toFloat() }
    }
}

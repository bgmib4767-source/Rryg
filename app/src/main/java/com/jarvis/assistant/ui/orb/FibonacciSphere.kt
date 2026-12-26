package com.jarvis.assistant.ui.orb

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Precomputes 700 evenly spaced unit-sphere coordinates using the golden angle. */
class FibonacciSphere(val count: Int = 700) {
    val xs = FloatArray(count)
    val ys = FloatArray(count)
    val zs = FloatArray(count)

    init {
        val goldenAngle = PI * (3.0 - sqrt(5.0))
        val denom = (count - 1).coerceAtLeast(1).toDouble()
        for (i in 0 until count) {
            val y = 1.0 - (i.toDouble() / denom) * 2.0
            val radiusAtY = sqrt((1.0 - y * y).coerceAtLeast(0.0))
            val theta = goldenAngle * i
            xs[i] = (cos(theta) * radiusAtY).toFloat()
            ys[i] = y.toFloat()
            zs[i] = (sin(theta) * radiusAtY).toFloat()
        }
    }
}

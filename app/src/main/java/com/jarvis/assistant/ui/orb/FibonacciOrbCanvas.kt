package com.jarvis.assistant.ui.orb

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

private val RedMain = Color(0xFFFF2020)
private val RedHighlight = Color(0xFFFF5555)
private val RedDark = Color(0xFF800000)
private val RedSecondary = Color(0xFFB00020)

private const val EMIT_POOL_SIZE = 72

/**
 * Native 60fps Jetpack Compose Canvas renderer for Jarvis's 3D Red Holographic Particle Orb.
 * Smoothly interpolates across STANDBY, LISTENING, THINKING (3D energy ribbons), and
 * SPEAKING (organic voice-reactive sphere + falling bottom particles).
 */
@Composable
fun FibonacciOrbCanvas(
    state: OrbState,
    audioLevel: Float,
    pulseEnabled: Boolean = true,
    onTap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val sphere = remember { FibonacciSphere(700) }
    val count = sphere.count

    // Precompute deterministic per-particle spherical coordinates & ribbon slots (zero GC in draw).
    val precomputed = remember(sphere) {
        val phi = FloatArray(count)
        val theta = FloatArray(count)
        val strand = IntArray(count)
        val strandU = FloatArray(count)
        val strandWidthOffset = FloatArray(count)
        val strandCount = 5
        val perStrand = (count / strandCount).coerceAtLeast(1)

        for (i in 0 until count) {
            val x = sphere.xs[i]
            val y = sphere.ys[i]
            val z = sphere.zs[i]
            phi[i] = atan2(sqrt((x * x + z * z).toDouble()), y.toDouble()).toFloat()
            theta[i] = atan2(z.toDouble(), x.toDouble()).toFloat()

            val s = i % strandCount
            val idxInStrand = i / strandCount
            strand[i] = s
            strandU[i] = (idxInStrand.toFloat() / perStrand.toFloat()) * (2f * PI.toFloat())
            strandWidthOffset[i] = ((idxInStrand % 3) - 1) * 0.032f
        }
        PrecomputedParticleData(phi, theta, strand, strandU, strandWidthOffset)
    }

    // Bottom particle emission pool for SPEAKING state.
    val emitPool = remember {
        EmissionPool(EMIT_POOL_SIZE)
    }

    val currentState by rememberUpdatedState(state)
    val currentAudio by rememberUpdatedState(audioLevel.coerceIn(0f, 1f))
    val currentPulse by rememberUpdatedState(pulseEnabled)

    var rotY by remember { mutableFloatStateOf(0f) }
    var rotX by remember { mutableFloatStateOf(0.24f) }
    var smoothAudio by remember { mutableFloatStateOf(0f) }
    var animTime by remember { mutableFloatStateOf(0f) }
    var ribbonPhase by remember { mutableFloatStateOf(0f) }
    var scanPhase by remember { mutableFloatStateOf(0f) }
    var wavePhase by remember { mutableFloatStateOf(0f) }

    // Continuous blended weights so all state transitions are smooth and uninterrupted.
    var wStandby by remember { mutableFloatStateOf(if (state == OrbState.STANDBY) 1f else 0f) }
    var wListening by remember { mutableFloatStateOf(if (state == OrbState.LISTENING) 1f else 0f) }
    var wThinking by remember { mutableFloatStateOf(if (state == OrbState.THINKING) 1f else 0f) }
    var wSpeaking by remember { mutableFloatStateOf(if (state == OrbState.SPEAKING) 1f else 0f) }
    var frameTick by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        var lastNs = 0L
        var spawnAccum = 0f
        var spawnCursor = 0

        while (true) {
            withFrameNanos { frameNs ->
                if (lastNs == 0L) {
                    lastNs = frameNs
                    return@withFrameNanos
                }
                val dt = ((frameNs - lastNs) / 1_000_000_000f).coerceIn(0.001f, 0.05f)
                lastNs = frameNs

                val targetAudio = if (currentPulse) currentAudio else 0f
                val audioRate = if (targetAudio > smoothAudio) 20f else 9f
                smoothAudio += (targetAudio - smoothAudio) * (1f - exp(-audioRate * dt))

                val targetStandby = if (currentState == OrbState.STANDBY) 1f else 0f
                val targetListening = if (currentState == OrbState.LISTENING) 1f else 0f
                val targetThinking = if (currentState == OrbState.THINKING) 1f else 0f
                val targetSpeaking = if (currentState == OrbState.SPEAKING) 1f else 0f

                val morphRate = 1f - exp(-5.8f * dt)
                wStandby += (targetStandby - wStandby) * morphRate
                wListening += (targetListening - wListening) * morphRate
                wThinking += (targetThinking - wThinking) * morphRate
                wSpeaking += (targetSpeaking - wSpeaking) * morphRate

                val weightSum = (wStandby + wListening + wThinking + wSpeaking).coerceAtLeast(0.0001f)
                wStandby /= weightSum
                wListening /= weightSum
                wThinking /= weightSum
                wSpeaking /= weightSum

                val speedY =
                    wStandby * 0.22f +
                        wListening * (0.48f + smoothAudio * 0.45f) +
                        wThinking * 1.15f +
                        wSpeaking * (0.62f + smoothAudio * 0.55f)
                val speedX =
                    wStandby * 0.06f +
                        wListening * 0.14f +
                        wThinking * 0.34f +
                        wSpeaking * 0.18f

                rotY += speedY * dt
                rotX += speedX * dt
                animTime += dt
                ribbonPhase += dt * (1.25f + wThinking * 1.15f)
                scanPhase = (scanPhase + dt * 0.55f) % 1f
                wavePhase = (wavePhase + dt * (0.85f + smoothAudio * 1.1f)) % 1f

                // Update falling bottom particles for SPEAKING state.
                emitPool.step(dt)
                if (wSpeaking > 0.25f && (smoothAudio > 0.04f || currentState == OrbState.SPEAKING)) {
                    val spawnRate = 12f + smoothAudio * 44f
                    spawnAccum += dt * spawnRate * wSpeaking
                    while (spawnAccum >= 1f) {
                        spawnAccum -= 1f
                        spawnCursor = (spawnCursor + 1) % count
                        // Pick deterministic bottom-hemisphere seed from Fibonacci distribution.
                        val idx = (spawnCursor * 37) % count
                        val sx = sphere.xs[idx]
                        val sy = abs(sphere.ys[idx]) * 0.45f + 0.55f // lower half
                        val sz = sphere.zs[idx] * 0.65f
                        emitPool.spawn(
                            x = sx * 0.62f,
                            y = sy,
                            z = sz,
                            vx = sx * (0.10f + smoothAudio * 0.18f),
                            vy = 0.42f + smoothAudio * 0.52f,
                            maxLife = 0.72f + (idx % 5) * 0.08f,
                            size = 0.75f + (idx % 4) * 0.22f,
                        )
                    }
                }
                frameTick++
            }
        }
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .semantics {
                role = Role.Button
                contentDescription = "Jarvis orb, status ${state.label}. Tap to toggle listening."
            }
            .pointerInput(Unit) {
                detectTapGestures(onTap = { onTap() })
            }
    ) {
        // Read frameTick so Canvas invalidates every animation frame without re-composing parent.
        @Suppress("UNUSED_EXPRESSION")
        frameTick

        val cx = size.width * 0.5f
        val cy = size.height * 0.5f
        val baseRadius = min(size.width, size.height) * 0.30f
        val densityScale = (baseRadius / 115f).coerceIn(0.75f, 1.85f)

        val breath = if (currentPulse) sin(animTime * 1.6f) * 0.028f else 0f
        val sphereRadiusScale =
            wStandby * (1f + breath) +
                wListening * (1f + smoothAudio * 0.22f + breath * 0.5f) +
                wThinking * 1.04f +
                wSpeaking * (1.03f + smoothAudio * 0.26f)
        val scaledRadius = baseRadius * sphereRadiusScale

        // Draw circular holographic sound waves & subtle scanning rings behind/around the orb.
        val waveActivity = (wListening * (0.35f + smoothAudio * 0.65f) + wSpeaking * (0.25f + smoothAudio * 0.75f))
        if (waveActivity > 0.03f) {
            for (ringIdx in 0..1) {
                val p = (wavePhase + ringIdx * 0.5f) % 1f
                val ringRadius = scaledRadius * (1.02f + p * (0.32f + smoothAudio * 0.24f))
                val ringAlpha = ((1f - p) * (1f - p) * 0.42f * waveActivity).coerceIn(0f, 0.45f)
                drawCircle(
                    color = RedSecondary,
                    radius = ringRadius,
                    center = Offset(cx, cy),
                    alpha = ringAlpha,
                    style = Stroke(width = (1.2f + smoothAudio * 1.4f) * densityScale),
                )
            }
        }

        // Subtle red scanning ring during LISTENING.
        if (wListening > 0.05f) {
            val scanNormY = -1f + scanPhase * 2f // -1 (top) to +1 (bottom)
            val sliceRadiusFactor = sqrt((1f - scanNormY * scanNormY).coerceIn(0f, 1f))
            val scanRadius = scaledRadius * sliceRadiusFactor * 1.04f
            if (scanRadius > 4f) {
                drawCircle(
                    color = RedSecondary,
                    radius = scanRadius,
                    center = Offset(cx, cy + scanNormY * scaledRadius * 0.92f),
                    alpha = (0.22f * wListening * (1f - abs(scanNormY) * 0.45f)).coerceIn(0f, 0.28f),
                    style = Stroke(width = 1.0f * densityScale),
                )
            }
        }

        val cosY = cos(rotY)
        val sinY = sin(rotY)
        val cosX = cos(rotX)
        val sinX = sin(rotX)

        val xs = sphere.xs
        val ys = sphere.ys
        val zs = sphere.zs
        val phis = precomputed.phi
        val thetas = precomputed.theta
        val strands = precomputed.strand
        val strandUs = precomputed.strandU
        val strandOffsets = precomputed.strandWidthOffset

        val listenWaveTime = animTime * 5.2f
        val speakTime = animTime * 4.8f
        val scanYPos = -1f + scanPhase * 2f

        for (i in 0 until count) {
            val sx = xs[i]
            val sy = ys[i]
            val sz = zs[i]
            val pPhi = phis[i]
            val pTheta = thetas[i]

            // 1) Listening harmonic radial displacement (smooth sound-reactive ripple).
            val listenWave = sin(pPhi * 5f - listenWaveTime) * cos(pTheta * 3f + listenWaveTime * 0.6f)
            val listenDisp = 1f + wListening * smoothAudio * (0.14f + 0.14f * listenWave)

            // 2) Speaking organic 3D surface undulation matching the reference video.
            val speakHarmonic =
                sin(sx * 3.1f + speakTime) * cos(sy * 2.9f - speakTime * 0.8f) +
                    0.45f * sin(sz * 4.2f + speakTime * 1.25f)
            val speakDisp = 1f + wSpeaking * (0.04f + smoothAudio * (0.16f + 0.18f * speakHarmonic))

            val sphereScale = listenDisp * speakDisp
            val spX = sx * sphereScale
            val spY = sy * sphereScale
            val spZ = sz * sphereScale

            // 3) Thinking flowing 3D energy ribbon coordinates (5 intertwined harmonic strands).
            var px3 = spX
            var py3 = spY
            var pz3 = spZ
            if (wThinking > 0.005f) {
                val sIdx = strands[i]
                val u = strandUs[i]
                val wOff = strandOffsets[i]
                val flow = u + ribbonPhase * (0.75f + sIdx * 0.10f)
                val strandAngle = sIdx * (2f * PI.toFloat() / 5f) + ribbonPhase * 0.22f

                // Parametric 3D twisted Lissajous/toroidal ribbon loop.
                val ringR = 0.86f + 0.26f * cos(flow * 2f + sIdx * 1.1f) + wOff
                val rxLocal = ringR * cos(flow)
                val ryLocal = 0.44f * sin(flow * 2f + sIdx * 0.85f) + wOff * 1.5f
                val rzLocal = ringR * sin(flow)

                // Tilt each strand around X/Z so ribbons weave through 3D space.
                val ct = cos(strandAngle)
                val st = sin(strandAngle)
                val rx = rxLocal * ct - ryLocal * st * 0.65f
                val ry = rxLocal * st * 0.65f + ryLocal * ct
                val rz = rzLocal * 0.92f + 0.18f * sin(flow * 3f + ribbonPhase)

                val m = wThinking
                px3 = spX * (1f - m) + rx * m
                py3 = spY * (1f - m) + ry * m
                pz3 = spZ * (1f - m) + rz * m
            }

            // Apply 3D Y then X rotation.
            val x1 = px3 * cosY + pz3 * sinY
            val z1 = -px3 * sinY + pz3 * cosY
            val y2 = py3 * cosX - z1 * sinX
            val z2 = py3 * sinX + z1 * cosX

            val perspective = 2.8f / (2.8f - z2 * 0.6f)
            val screenX = cx + x1 * scaledRadius * perspective
            val screenY = cy + y2 * scaledRadius * perspective

            val depth = ((z2 + 1f) * 0.5f).coerceIn(0f, 1f)
            val radialCenter = (1f - sqrt((x1 * x1 + y2 * y2).coerceAtLeast(0f))).coerceIn(0f, 1f)

            // Scan-line highlight intensity during LISTENING.
            val scanDist = abs(y2 - scanYPos)
            val scanBoost = if (wListening > 0.05f && scanDist < 0.18f) {
                (1f - scanDist / 0.18f) * wListening * 0.55f
            } else {
                0f
            }

            // Particle size & brightness driven by depth, state, and audio.
            val stateDotScale =
                wStandby * 0.92f +
                    wListening * (1.02f + smoothAudio * 0.24f) +
                    wThinking * 0.88f +
                    wSpeaking * (1.06f + smoothAudio * 0.42f)

            val dotRadius = (0.72f + depth * 1.48f) * stateDotScale * densityScale
            val baseAlpha =
                wStandby * (0.28f + depth * 0.58f) +
                    wListening * (0.38f + depth * 0.62f) +
                    wThinking * (0.36f + depth * 0.64f) +
                    wSpeaking * (0.46f + depth * 0.54f)

            val alpha = (baseAlpha + scanBoost * 0.35f).coerceIn(0.08f, 1f)

            // Color mapping strictly within the Red Holographic palette:
            // Center / front / audio peaks / scan hits -> Highlight (#FF5555)
            // Mid-front & body -> Main (#FF2020)
            // Outer rim & far back -> Dark (#800000)
            val intensity = (depth * 0.62f + radialCenter * 0.38f + scanBoost + smoothAudio * 0.22f)
            val dotColor = when {
                intensity >= 0.72f -> RedHighlight
                intensity >= 0.34f -> RedMain
                else -> RedDark
            }

            drawCircle(
                color = dotColor,
                radius = dotRadius,
                center = Offset(screenX, screenY),
                alpha = alpha,
            )
        }

        // Draw falling released bottom particles during SPEAKING (and smooth fade-out afterward).
        for (e in 0 until emitPool.count) {
            val life = emitPool.life[e]
            if (life <= 0f) continue
            val normLife = (life / emitPool.maxLife[e]).coerceIn(0f, 1f)
            val ex = emitPool.x[e]
            val ey = emitPool.y[e]
            val ez = emitPool.z[e]

            val persp = 2.8f / (2.8f - ez * 0.6f)
            val sx = cx + ex * scaledRadius * persp
            val sy = cy + ey * scaledRadius * persp
            val r = emitPool.size[e] * (0.65f + 0.55f * normLife) * densityScale
            val c = if (normLife > 0.6f) RedHighlight else if (normLife > 0.25f) RedMain else RedDark

            drawCircle(
                color = c,
                radius = r,
                center = Offset(sx, sy),
                alpha = (normLife * 0.85f).coerceIn(0f, 0.85f),
            )
        }
    }
}

private class PrecomputedParticleData(
    val phi: FloatArray,
    val theta: FloatArray,
    val strand: IntArray,
    val strandU: FloatArray,
    val strandWidthOffset: FloatArray,
)

private class EmissionPool(val count: Int) {
    val x = FloatArray(count)
    val y = FloatArray(count)
    val z = FloatArray(count)
    val vx = FloatArray(count)
    val vy = FloatArray(count)
    val life = FloatArray(count)
    val maxLife = FloatArray(count)
    val size = FloatArray(count)
    private var nextSlot = 0

    fun spawn(
        x: Float,
        y: Float,
        z: Float,
        vx: Float,
        vy: Float,
        maxLife: Float,
        size: Float,
    ) {
        val idx = nextSlot
        nextSlot = (nextSlot + 1) % count
        this.x[idx] = x
        this.y[idx] = y
        this.z[idx] = z
        this.vx[idx] = vx
        this.vy[idx] = vy
        this.life[idx] = maxLife
        this.maxLife[idx] = maxLife
        this.size[idx] = size
    }

    fun step(dt: Float) {
        for (i in 0 until count) {
            val l = life[i]
            if (l <= 0f) continue
            life[i] = l - dt
            x[i] += vx[i] * dt
            y[i] += vy[i] * dt
        }
    }
}

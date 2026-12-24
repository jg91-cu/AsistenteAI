package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun VividAgentOrbCanvas(
    smoothedAmplitude: Float,
    phase: Float,
    pulseProgress: Float,
    isSpeakingOrGreeting: Boolean,
    isListening: Boolean,
    isThinking: Boolean,
    primaryColor: Color,
    secondaryColor: Color,
    tertiaryColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val maxRadius = size.minDimension / 2f
        val activeAmp = when {
            isSpeakingOrGreeting -> smoothedAmplitude.coerceAtLeast(0.24f)
            isListening -> smoothedAmplitude.coerceAtLeast(0.10f)
            isThinking -> 0.28f + 0.16f * sin(phase * 2f)
            else -> 0.04f * (1f + sin(phase))
        }

        // 1. Expanding acoustic shockwave ripples when speaking or listening
        if (isSpeakingOrGreeting || isListening || isThinking) {
            val rippleCount = if (isSpeakingOrGreeting) 3 else 2
            for (rIdx in 0 until rippleCount) {
                val p = (pulseProgress + rIdx.toFloat() / rippleCount) % 1f
                val rippleRadius = maxRadius * (0.46f + p * (0.40f + activeAmp * 0.14f))
                val rippleAlpha = ((1f - p) * (0.20f + activeAmp * 0.45f)).coerceIn(0f, 0.70f)
                val rippleColor = when (rIdx % 3) {
                    0 -> primaryColor
                    1 -> secondaryColor
                    else -> tertiaryColor
                }
                drawCircle(
                    color = rippleColor.copy(alpha = rippleAlpha),
                    radius = rippleRadius,
                    center = center,
                    style = Stroke(width = (1.5f + activeAmp * 5f) * (1f - p * 0.6f))
                )
            }
        }

        // 2. Radial voice-reactive equalizer rays around the orb when speaking
        val baseR = maxRadius * (if (isSpeakingOrGreeting) 0.44f + activeAmp * 0.12f else 0.46f + activeAmp * 0.08f)
        if (isSpeakingOrGreeting || isListening) {
            val rayCount = 28
            for (i in 0 until rayCount) {
                val angle = (i.toFloat() / rayCount) * (2f * PI.toFloat())
                val waveFactor = (0.5f + 0.5f * sin(angle * 4f + phase * 3.5f)) *
                    (0.55f + 0.45f * cos(angle * 7f - phase * 2.5f))
                val rayLength = maxRadius * (activeAmp * (0.14f + waveFactor * 0.24f))
                val startR = baseR * 0.96f
                val endR = (startR + rayLength).coerceAtMost(maxRadius * 0.97f)
                val rayColor = if (i % 2 == 0) primaryColor else secondaryColor
                drawLine(
                    color = rayColor.copy(alpha = (0.35f + activeAmp * 0.55f).coerceIn(0f, 0.92f)),
                    start = Offset(center.x + startR * cos(angle), center.y + startR * sin(angle)),
                    end = Offset(center.x + endR * cos(angle), center.y + endR * sin(angle)),
                    strokeWidth = (maxRadius * 0.045f).coerceIn(2f, 6f),
                    cap = StrokeCap.Round
                )
            }
        }

        // 3. Soft glowing outer aura halo
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    primaryColor.copy(alpha = (0.28f + activeAmp * 0.45f).coerceIn(0f, 0.78f)),
                    tertiaryColor.copy(alpha = (0.14f + activeAmp * 0.25f).coerceIn(0f, 0.45f)),
                    Color.Transparent
                ),
                center = center,
                radius = maxRadius * (0.78f + activeAmp * 0.22f)
            ),
            radius = maxRadius * (0.78f + activeAmp * 0.22f),
            center = center
        )

        // 4. Organic multi-harmonic morphing plasma orb
        val path = Path()
        val steps = 60
        val dispScale = if (isSpeakingOrGreeting) 0.14f else 0.08f
        for (i in 0..steps) {
            val angle = (i.toFloat() / steps) * (2f * PI.toFloat())
            val harmonic = sin(angle * 3f + phase * 3f) * (activeAmp * maxRadius * dispScale) +
                cos(angle * 5f - phase * 4f) * (activeAmp * maxRadius * (dispScale * 0.65f))
            val r = baseR + harmonic
            val x = center.x + r * cos(angle)
            val y = center.y + r * sin(angle)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        val highlightOffset = Offset(
            center.x + cos(phase) * baseR * 0.22f,
            center.y + sin(phase) * baseR * 0.22f
        )
        drawPath(
            path = path,
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.92f),
                    primaryColor,
                    secondaryColor.copy(alpha = 0.92f),
                    tertiaryColor
                ),
                center = highlightOffset,
                radius = baseR * 1.35f
            )
        )

        // 5. Inner bright core pulsing directly to voice peaks
        drawCircle(
            color = Color.White.copy(alpha = (0.38f + activeAmp * 0.55f).coerceIn(0f, 0.95f)),
            radius = baseR * (0.32f + activeAmp * 0.24f),
            center = center
        )
    }
}

package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.prefs.AgentVoiceGender
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class AssistantActivityKind {
    THINKING_READING,
    WRITING,
    WEB_SEARCHING,
    PAINTING_IMAGE,
    LOADING_MODEL,
    RUNNING_PLUGIN,
    ANALYZING_MEDIA
}

data class AssistantActivityState(
    val kind: AssistantActivityKind,
    val label: String,
    val detail: String = ""
)

@Composable
fun AssistantActivityBanner(
    activity: AssistantActivityState,
    gender: AgentVoiceGender,
    modifier: Modifier = Modifier
) {
    val isFemale = gender == AgentVoiceGender.FEMALE
    val badgeBg = if (isFemale) {
        MaterialTheme.colorScheme.tertiaryContainer
    } else {
        MaterialTheme.colorScheme.primaryContainer
    }
    val borderColor = if (isFemale) {
        MaterialTheme.colorScheme.tertiary.copy(alpha = 0.28f)
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
    }
    val accent = if (isFemale) {
        MaterialTheme.colorScheme.tertiary
    } else {
        MaterialTheme.colorScheme.primary
    }

    val infinite = rememberInfiniteTransition(label = "assistant_dots")
    val dotPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "dot_phase"
    )
    val dots = when (dotPhase.toInt() % 3) {
        0 -> "."
        1 -> ".."
        else -> "..."
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier
            .fillMaxWidth()
            .border(1.dp, borderColor, RoundedCornerShape(16.dp))
            .testTag("assistant_activity_banner")
            .semantics {
                liveRegion = LiveRegionMode.Polite
                contentDescription = activity.label
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(badgeBg.copy(alpha = 0.65f))
            ) {
                AnimatedContent(
                    targetState = activity.kind,
                    transitionSpec = {
                        fadeIn(tween(220)) togetherWith fadeOut(tween(180))
                    },
                    label = "mascot_kind"
                ) { kind ->
                    AssistantCharacterCanvas(
                        kind = kind,
                        gender = gender,
                        size = 44.dp
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = activity.label,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = dots,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = accent
                    )
                }
                if (activity.detail.isNotBlank()) {
                    Text(
                        text = activity.detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
fun AssistantCharacterCanvas(
    kind: AssistantActivityKind,
    gender: AgentVoiceGender,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier
) {
    val isFemale = gender == AgentVoiceGender.FEMALE
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val onSurface = MaterialTheme.colorScheme.onSurface
    val surface = MaterialTheme.colorScheme.surface
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val onPrimary = MaterialTheme.colorScheme.onPrimary
    val outfitColor = if (isFemale) tertiary else primary
    val hairColor = if (isFemale) {
        onSurface.copy(alpha = 0.88f)
    } else {
        onSurface.copy(alpha = 0.85f)
    }
    val skinColor = MaterialTheme.colorScheme.secondaryContainer
    val cheekColor = tertiary.copy(alpha = 0.42f)

    val infinite = rememberInfiniteTransition(label = "assistant_mascot_anim")
    val cycle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "mascot_cycle"
    )
    val slowCycle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "mascot_slow_cycle"
    )

    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val rad = cycle * (2f * PI.toFloat())
        val bobY = sin(rad) * h * 0.025f
        val headTilt = when (kind) {
            AssistantActivityKind.THINKING_READING -> sin(rad) * 4.5f
            AssistantActivityKind.WRITING -> 6f + sin(rad * 2f) * 2f
            AssistantActivityKind.WEB_SEARCHING -> sin(rad) * 3.5f
            AssistantActivityKind.PAINTING_IMAGE -> -4f + sin(rad) * 4f
            AssistantActivityKind.LOADING_MODEL -> sin(rad) * 2f
            AssistantActivityKind.RUNNING_PLUGIN -> 3f + sin(rad) * 2f
            AssistantActivityKind.ANALYZING_MEDIA -> sin(rad) * 3f
        }
        val isBlinking = slowCycle in 0.90f..0.96f

        // Base character shifted slightly left when holding side props
        val centerX = when (kind) {
            AssistantActivityKind.PAINTING_IMAGE,
            AssistantActivityKind.WEB_SEARCHING,
            AssistantActivityKind.LOADING_MODEL,
            AssistantActivityKind.ANALYZING_MEDIA -> w * 0.40f
            else -> w * 0.48f
        }
        val headCenterY = h * 0.40f + bobY
        val headRadius = w * 0.21f

        // --- Shoulders / Torso ---
        val bodyTop = headCenterY + headRadius * 0.78f
        drawRoundRect(
            color = outfitColor,
            topLeft = Offset(centerX - headRadius * 0.95f, bodyTop),
            size = Size(headRadius * 1.9f, h * 0.44f),
            cornerRadius = CornerRadius(w * 0.16f, w * 0.16f)
        )
        // Collar detail
        drawArc(
            color = surface,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = true,
            topLeft = Offset(centerX - headRadius * 0.36f, bodyTop - h * 0.035f),
            size = Size(headRadius * 0.72f, h * 0.11f)
        )

        // --- Hair back layer (for female character) ---
        if (isFemale) {
            drawRoundRect(
                color = hairColor,
                topLeft = Offset(centerX - headRadius * 1.18f, headCenterY - headRadius * 0.65f),
                size = Size(headRadius * 2.36f, headRadius * 2.05f),
                cornerRadius = CornerRadius(headRadius * 0.85f, headRadius * 0.85f)
            )
            // Side ponytail sway
            rotate(degrees = sin(rad) * 6f, pivot = Offset(centerX - headRadius * 1.0f, headCenterY - headRadius * 0.45f)) {
                drawOval(
                    color = hairColor,
                    topLeft = Offset(centerX - headRadius * 1.48f, headCenterY - headRadius * 0.30f),
                    size = Size(headRadius * 0.62f, headRadius * 1.05f)
                )
            }
        }

        // --- Head group (tilts smoothly) ---
        rotate(degrees = headTilt, pivot = Offset(centerX, headCenterY + headRadius * 0.65f)) {
            // Ears
            drawCircle(
                color = skinColor,
                radius = headRadius * 0.22f,
                center = Offset(centerX - headRadius * 0.96f, headCenterY + headRadius * 0.08f)
            )
            drawCircle(
                color = skinColor,
                radius = headRadius * 0.22f,
                center = Offset(centerX + headRadius * 0.96f, headCenterY + headRadius * 0.08f)
            )

            // Face circle
            drawCircle(
                color = skinColor,
                radius = headRadius,
                center = Offset(centerX, headCenterY)
            )
            // Subtle face outline for crisp contrast on any background
            drawCircle(
                color = onSurface.copy(alpha = 0.22f),
                radius = headRadius,
                center = Offset(centerX, headCenterY),
                style = Stroke(width = w * 0.024f)
            )

            // Hair front cap
            if (isFemale) {
                val bangs = Path().apply {
                    moveTo(centerX - headRadius * 1.02f, headCenterY - headRadius * 0.08f)
                    cubicTo(
                        centerX - headRadius * 1.05f, headCenterY - headRadius * 1.15f,
                        centerX + headRadius * 1.05f, headCenterY - headRadius * 1.15f,
                        centerX + headRadius * 1.02f, headCenterY - headRadius * 0.08f
                    )
                    quadraticTo(
                        centerX + headRadius * 0.45f, headCenterY - headRadius * 0.56f,
                        centerX - headRadius * 0.05f, headCenterY - headRadius * 0.34f
                    )
                    quadraticTo(
                        centerX - headRadius * 0.55f, headCenterY - headRadius * 0.58f,
                        centerX - headRadius * 1.02f, headCenterY - headRadius * 0.08f
                    )
                    close()
                }
                drawPath(bangs, color = hairColor)
                // Cute hair bow / clip
                val bowX = centerX - headRadius * 0.72f
                val bowY = headCenterY - headRadius * 0.68f
                drawCircle(color = primary, radius = headRadius * 0.16f, center = Offset(bowX - headRadius * 0.13f, bowY))
                drawCircle(color = primary, radius = headRadius * 0.16f, center = Offset(bowX + headRadius * 0.13f, bowY))
                drawCircle(color = onPrimary, radius = headRadius * 0.08f, center = Offset(bowX, bowY))
            } else {
                val shortHair = Path().apply {
                    moveTo(centerX - headRadius * 0.98f, headCenterY - headRadius * 0.12f)
                    cubicTo(
                        centerX - headRadius * 1.06f, headCenterY - headRadius * 1.12f,
                        centerX - headRadius * 0.10f, headCenterY - headRadius * 1.28f,
                        centerX + headRadius * 0.25f, headCenterY - headRadius * 1.10f
                    )
                    // Little hair tuft
                    lineTo(centerX + headRadius * 0.52f, headCenterY - headRadius * 1.26f)
                    lineTo(centerX + headRadius * 0.62f, headCenterY - headRadius * 0.94f)
                    cubicTo(
                        centerX + headRadius * 1.06f, headCenterY - headRadius * 0.85f,
                        centerX + headRadius * 1.02f, headCenterY - headRadius * 0.35f,
                        centerX + headRadius * 0.96f, headCenterY - headRadius * 0.14f
                    )
                    quadraticTo(
                        centerX + headRadius * 0.45f, headCenterY - headRadius * 0.58f,
                        centerX - headRadius * 0.20f, headCenterY - headRadius * 0.44f
                    )
                    quadraticTo(
                        centerX - headRadius * 0.68f, headCenterY - headRadius * 0.50f,
                        centerX - headRadius * 0.98f, headCenterY - headRadius * 0.12f
                    )
                    close()
                }
                drawPath(shortHair, color = hairColor)
            }

            // Cheeks
            drawCircle(
                color = cheekColor,
                radius = headRadius * 0.17f,
                center = Offset(centerX - headRadius * 0.52f, headCenterY + headRadius * 0.24f)
            )
            drawCircle(
                color = cheekColor,
                radius = headRadius * 0.17f,
                center = Offset(centerX + headRadius * 0.52f, headCenterY + headRadius * 0.24f)
            )

            // Eyes glance toward active prop
            val lookX = when (kind) {
                AssistantActivityKind.WEB_SEARCHING,
                AssistantActivityKind.PAINTING_IMAGE,
                AssistantActivityKind.LOADING_MODEL,
                AssistantActivityKind.ANALYZING_MEDIA -> headRadius * 0.10f
                else -> sin(rad) * headRadius * 0.05f
            }
            val lookY = when (kind) {
                AssistantActivityKind.THINKING_READING,
                AssistantActivityKind.WRITING -> headRadius * 0.11f
                else -> 0f
            }
            val eyeY = headCenterY + headRadius * 0.02f
            val leftEyeX = centerX - headRadius * 0.36f + lookX
            val rightEyeX = centerX + headRadius * 0.36f + lookX

            if (isBlinking) {
                drawLine(
                    color = onSurface,
                    start = Offset(leftEyeX - headRadius * 0.12f, eyeY + lookY),
                    end = Offset(leftEyeX + headRadius * 0.12f, eyeY + lookY),
                    strokeWidth = w * 0.032f,
                    cap = StrokeCap.Round
                )
                drawLine(
                    color = onSurface,
                    start = Offset(rightEyeX - headRadius * 0.12f, eyeY + lookY),
                    end = Offset(rightEyeX + headRadius * 0.12f, eyeY + lookY),
                    strokeWidth = w * 0.032f,
                    cap = StrokeCap.Round
                )
            } else {
                val er = headRadius * 0.11f
                drawCircle(color = onSurface, radius = er, center = Offset(leftEyeX, eyeY + lookY))
                drawCircle(color = onSurface, radius = er, center = Offset(rightEyeX, eyeY + lookY))
                drawCircle(color = surface, radius = er * 0.36f, center = Offset(leftEyeX - er * 0.25f, eyeY + lookY - er * 0.28f))
                drawCircle(color = surface, radius = er * 0.36f, center = Offset(rightEyeX - er * 0.25f, eyeY + lookY - er * 0.28f))
                if (isFemale) {
                    drawLine(
                        color = onSurface,
                        start = Offset(leftEyeX - er * 0.7f, eyeY + lookY - er * 0.7f),
                        end = Offset(leftEyeX - er * 1.4f, eyeY + lookY - er * 1.25f),
                        strokeWidth = w * 0.02f,
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = onSurface,
                        start = Offset(rightEyeX + er * 0.7f, eyeY + lookY - er * 0.7f),
                        end = Offset(rightEyeX + er * 1.4f, eyeY + lookY - er * 1.25f),
                        strokeWidth = w * 0.02f,
                        cap = StrokeCap.Round
                    )
                }
            }

            // Friendly mouth expression
            val mouthY = headCenterY + headRadius * 0.34f
            drawArc(
                color = onSurface,
                startAngle = 20f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = Offset(centerX - headRadius * 0.19f, mouthY - headRadius * 0.12f),
                size = Size(headRadius * 0.38f, headRadius * 0.26f),
                style = Stroke(width = w * 0.028f, cap = StrokeCap.Round)
            )
        }

        // --- Animated action prop ---
        when (kind) {
            AssistantActivityKind.THINKING_READING -> drawReadingBookProp(
                centerX = centerX,
                baseY = h * 0.80f + bobY * 0.5f,
                w = w,
                h = h,
                cycle = cycle,
                coverColor = secondary,
                pageColor = surface,
                inkColor = onSurface.copy(alpha = 0.45f),
                sparkColor = primary
            )

            AssistantActivityKind.WRITING -> drawWritingPadProp(
                centerX = centerX,
                baseY = h * 0.79f,
                w = w,
                h = h,
                cycle = cycle,
                paperColor = surface,
                borderColor = onSurface.copy(alpha = 0.38f),
                inkColor = primary,
                pencilColor = tertiary
            )

            AssistantActivityKind.WEB_SEARCHING -> drawWebSearchProp(
                globeCenter = Offset(w * 0.76f, h * 0.62f),
                radius = w * 0.17f,
                cycle = cycle,
                slowCycle = slowCycle,
                globeColor = secondary,
                lineColor = surface,
                lensColor = primary,
                rimColor = onSurface
            )

            AssistantActivityKind.PAINTING_IMAGE -> drawPaintingEaselProp(
                topLeft = Offset(w * 0.64f, h * 0.44f),
                canvasSize = Size(w * 0.29f, h * 0.30f),
                cycle = cycle,
                frameColor = onSurface.copy(alpha = 0.65f),
                paperColor = surface,
                strokeA = primary,
                strokeB = tertiary,
                brushColor = secondary
            )

            AssistantActivityKind.LOADING_MODEL -> drawLoadingGearProp(
                center = Offset(w * 0.77f, h * 0.62f),
                outerRadius = w * 0.16f,
                slowCycle = slowCycle,
                gearColor = primary,
                hubColor = surface
            )

            AssistantActivityKind.RUNNING_PLUGIN -> drawPluginPhoneProp(
                center = Offset(centerX + w * 0.24f, h * 0.72f),
                w = w,
                h = h,
                cycle = cycle,
                phoneColor = onSurface,
                screenColor = primary,
                waveColor = tertiary
            )

            AssistantActivityKind.ANALYZING_MEDIA -> drawAnalyzingMediaProp(
                topLeft = Offset(w * 0.64f, h * 0.46f),
                cardSize = Size(w * 0.27f, h * 0.30f),
                cycle = cycle,
                cardColor = surface,
                borderColor = onSurface.copy(alpha = 0.4f),
                beamColor = primary,
                accentColor = surfaceVariant
            )
        }
    }
}

private fun DrawScope.drawReadingBookProp(
    centerX: Float,
    baseY: Float,
    w: Float,
    h: Float,
    cycle: Float,
    coverColor: Color,
    pageColor: Color,
    inkColor: Color,
    sparkColor: Color
) {
    val bookW = w * 0.56f
    val bookH = h * 0.22f
    val left = centerX - bookW / 2f
    val top = baseY - bookH / 2f
    // Cover
    drawRoundRect(
        color = coverColor,
        topLeft = Offset(left - w * 0.02f, top + h * 0.02f),
        size = Size(bookW + w * 0.04f, bookH),
        cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
    )
    // Left & right pages
    drawRoundRect(
        color = pageColor,
        topLeft = Offset(left, top),
        size = Size(bookW / 2f - w * 0.01f, bookH - h * 0.015f),
        cornerRadius = CornerRadius(w * 0.02f, w * 0.02f)
    )
    drawRoundRect(
        color = pageColor,
        topLeft = Offset(centerX + w * 0.01f, top),
        size = Size(bookW / 2f - w * 0.01f, bookH - h * 0.015f),
        cornerRadius = CornerRadius(w * 0.02f, w * 0.02f)
    )
    // Flipping page arc
    val flip = (cos(cycle * 2f * PI.toFloat()))
    val pageTipX = centerX + flip * (bookW * 0.42f)
    val pageLiftY = top - (1f - kotlin.math.abs(flip)) * h * 0.08f
    drawLine(
        color = pageColor,
        start = Offset(centerX, top + bookH - h * 0.02f),
        end = Offset(pageTipX, pageLiftY),
        strokeWidth = w * 0.032f,
        cap = StrokeCap.Round
    )
    drawLine(
        color = inkColor,
        start = Offset(centerX, top),
        end = Offset(centerX, top + bookH),
        strokeWidth = w * 0.02f
    )
    // Floating thought bubble dot
    val dotOffset = sin(cycle * 2f * PI.toFloat()) * h * 0.03f
    drawCircle(
        color = sparkColor.copy(alpha = 0.78f),
        radius = w * 0.042f,
        center = Offset(w * 0.80f, h * 0.22f + dotOffset)
    )
    drawCircle(
        color = sparkColor.copy(alpha = 0.50f),
        radius = w * 0.024f,
        center = Offset(w * 0.73f, h * 0.30f - dotOffset * 0.5f)
    )
}

private fun DrawScope.drawWritingPadProp(
    centerX: Float,
    baseY: Float,
    w: Float,
    h: Float,
    cycle: Float,
    paperColor: Color,
    borderColor: Color,
    inkColor: Color,
    pencilColor: Color
) {
    val padW = w * 0.48f
    val padH = h * 0.26f
    val left = centerX - padW * 0.52f
    val top = baseY - padH * 0.5f
    drawRoundRect(
        color = paperColor,
        topLeft = Offset(left, top),
        size = Size(padW, padH),
        cornerRadius = CornerRadius(w * 0.04f, w * 0.04f)
    )
    drawRoundRect(
        color = borderColor,
        topLeft = Offset(left, top),
        size = Size(padW, padH),
        cornerRadius = CornerRadius(w * 0.04f, w * 0.04f),
        style = Stroke(width = w * 0.02f)
    )
    // Animated writing lines
    val progress = (cycle * 1.2f).coerceIn(0f, 1f)
    val line1End = left + padW * (0.20f + 0.62f * (progress * 1.8f).coerceIn(0f, 1f))
    drawLine(inkColor, Offset(left + padW * 0.14f, top + padH * 0.35f), Offset(line1End, top + padH * 0.35f), w * 0.026f, cap = StrokeCap.Round)
    val line2Frac = ((progress - 0.35f) * 1.6f).coerceIn(0f, 1f)
    if (line2Frac > 0f) {
        drawLine(
            inkColor.copy(alpha = 0.7f),
            Offset(left + padW * 0.14f, top + padH * 0.62f),
            Offset(left + padW * (0.14f + 0.66f * line2Frac), top + padH * 0.62f),
            w * 0.026f,
            cap = StrokeCap.Round
        )
    }
    // Moving pencil
    val px = left + padW * (0.22f + 0.58f * progress)
    val py = top + padH * (if (progress < 0.4f) 0.35f else 0.62f) + sin(cycle * 6f * PI.toFloat()) * h * 0.02f
    drawLine(
        color = pencilColor,
        start = Offset(px, py),
        end = Offset(px + w * 0.18f, py - h * 0.22f),
        strokeWidth = w * 0.055f,
        cap = StrokeCap.Round
    )
    drawCircle(color = inkColor, radius = w * 0.024f, center = Offset(px, py))
}

private fun DrawScope.drawWebSearchProp(
    globeCenter: Offset,
    radius: Float,
    cycle: Float,
    slowCycle: Float,
    globeColor: Color,
    lineColor: Color,
    lensColor: Color,
    rimColor: Color
) {
    // Globe
    drawCircle(color = globeColor, radius = radius, center = globeCenter)
    // Equator
    drawLine(
        color = lineColor.copy(alpha = 0.75f),
        start = Offset(globeCenter.x - radius, globeCenter.y),
        end = Offset(globeCenter.x + radius, globeCenter.y),
        strokeWidth = radius * 0.12f
    )
    // Spinning meridian ellipse
    val spin = cos(slowCycle * 2f * PI.toFloat())
    val mWidth = (kotlin.math.abs(spin) * radius * 1.4f).coerceAtLeast(radius * 0.22f)
    drawOval(
        color = lineColor.copy(alpha = 0.8f),
        topLeft = Offset(globeCenter.x - mWidth / 2f, globeCenter.y - radius),
        size = Size(mWidth, radius * 2f),
        style = Stroke(width = radius * 0.11f)
    )
    // Orbiting magnifying glass
    val angle = cycle * 2f * PI.toFloat()
    val lensPos = Offset(
        globeCenter.x + cos(angle) * radius * 0.45f,
        globeCenter.y + sin(angle) * radius * 0.45f
    )
    val lensR = radius * 0.62f
    drawLine(
        color = rimColor,
        start = Offset(lensPos.x + lensR * 0.68f, lensPos.y + lensR * 0.68f),
        end = Offset(lensPos.x + lensR * 1.45f, lensPos.y + lensR * 1.45f),
        strokeWidth = radius * 0.26f,
        cap = StrokeCap.Round
    )
    drawCircle(color = lineColor.copy(alpha = 0.55f), radius = lensR, center = lensPos)
    drawCircle(color = lensColor, radius = lensR, center = lensPos, style = Stroke(width = radius * 0.22f))
}

private fun DrawScope.drawPaintingEaselProp(
    topLeft: Offset,
    canvasSize: Size,
    cycle: Float,
    frameColor: Color,
    paperColor: Color,
    strokeA: Color,
    strokeB: Color,
    brushColor: Color
) {
    // Easel legs
    val cx = topLeft.x + canvasSize.width / 2f
    drawLine(frameColor, Offset(cx, topLeft.y + canvasSize.height), Offset(topLeft.x + 2f, topLeft.y + canvasSize.height + 12f), 3f, StrokeCap.Round)
    drawLine(frameColor, Offset(cx, topLeft.y + canvasSize.height), Offset(topLeft.x + canvasSize.width - 2f, topLeft.y + canvasSize.height + 12f), 3f, StrokeCap.Round)
    // Canvas board
    drawRoundRect(paperColor, topLeft, canvasSize, CornerRadius(4f, 4f))
    drawRoundRect(frameColor, topLeft, canvasSize, CornerRadius(4f, 4f), style = Stroke(width = 2.5f))
    // Painted swash
    val prog = (sin(cycle * 2f * PI.toFloat()) + 1f) / 2f
    val brushX = topLeft.x + canvasSize.width * (0.18f + 0.64f * prog)
    val brushY = topLeft.y + canvasSize.height * (0.35f + 0.30f * cos(cycle * 4f * PI.toFloat()))
    drawLine(
        color = strokeA.copy(alpha = 0.85f),
        start = Offset(topLeft.x + canvasSize.width * 0.16f, topLeft.y + canvasSize.height * 0.65f),
        end = Offset(brushX, brushY),
        strokeWidth = canvasSize.height * 0.18f,
        cap = StrokeCap.Round
    )
    drawCircle(color = strokeB, radius = canvasSize.width * 0.11f, center = Offset(topLeft.x + canvasSize.width * 0.70f, topLeft.y + canvasSize.height * 0.28f))
    // Moving brush handle
    drawLine(
        color = brushColor,
        start = Offset(brushX, brushY),
        end = Offset(brushX - canvasSize.width * 0.40f, brushY + canvasSize.height * 0.45f),
        strokeWidth = 4f,
        cap = StrokeCap.Round
    )
}

private fun DrawScope.drawLoadingGearProp(
    center: Offset,
    outerRadius: Float,
    slowCycle: Float,
    gearColor: Color,
    hubColor: Color
) {
    rotate(degrees = slowCycle * 360f, pivot = center) {
        val teeth = 6
        for (i in 0 until teeth) {
            rotate(degrees = i * (360f / teeth), pivot = center) {
                drawRoundRect(
                    color = gearColor,
                    topLeft = Offset(center.x - outerRadius * 0.24f, center.y - outerRadius * 1.18f),
                    size = Size(outerRadius * 0.48f, outerRadius * 0.46f),
                    cornerRadius = CornerRadius(3f, 3f)
                )
            }
        }
        drawCircle(color = gearColor, radius = outerRadius * 0.82f, center = center)
        drawCircle(color = hubColor, radius = outerRadius * 0.34f, center = center)
    }
}

private fun DrawScope.drawPluginPhoneProp(
    center: Offset,
    w: Float,
    h: Float,
    cycle: Float,
    phoneColor: Color,
    screenColor: Color,
    waveColor: Color
) {
    val pw = w * 0.18f
    val ph = h * 0.27f
    val topLeft = Offset(center.x - pw / 2f, center.y - ph / 2f)
    drawRoundRect(phoneColor, topLeft, Size(pw, ph), CornerRadius(4f, 4f))
    drawRoundRect(
        color = screenColor,
        topLeft = Offset(topLeft.x + pw * 0.14f, topLeft.y + ph * 0.14f),
        size = Size(pw * 0.72f, ph * 0.68f),
        cornerRadius = CornerRadius(2f, 2f)
    )
    // Radiating pulse waves
    val waveAlpha = 1f - cycle
    val waveR = pw * (0.7f + cycle * 0.8f)
    drawCircle(
        color = waveColor.copy(alpha = waveAlpha * 0.8f),
        radius = waveR,
        center = Offset(topLeft.x + pw * 0.9f, topLeft.y + ph * 0.1f),
        style = Stroke(width = 2.5f)
    )
}

private fun DrawScope.drawAnalyzingMediaProp(
    topLeft: Offset,
    cardSize: Size,
    cycle: Float,
    cardColor: Color,
    borderColor: Color,
    beamColor: Color,
    accentColor: Color
) {
    drawRoundRect(cardColor, topLeft, cardSize, CornerRadius(4f, 4f))
    drawRoundRect(borderColor, topLeft, cardSize, CornerRadius(4f, 4f), style = Stroke(width = 2.2f))
    drawRoundRect(
        accentColor,
        Offset(topLeft.x + cardSize.width * 0.15f, topLeft.y + cardSize.height * 0.18f),
        Size(cardSize.width * 0.70f, cardSize.height * 0.30f),
        CornerRadius(3f, 3f)
    )
    drawLine(
        accentColor,
        Offset(topLeft.x + cardSize.width * 0.16f, topLeft.y + cardSize.height * 0.64f),
        Offset(topLeft.x + cardSize.width * 0.82f, topLeft.y + cardSize.height * 0.64f),
        3f,
        StrokeCap.Round
    )
    drawLine(
        accentColor,
        Offset(topLeft.x + cardSize.width * 0.16f, topLeft.y + cardSize.height * 0.80f),
        Offset(topLeft.x + cardSize.width * 0.66f, topLeft.y + cardSize.height * 0.80f),
        3f,
        StrokeCap.Round
    )
    // Shimmer scan beam sweeping vertically
    val beamY = topLeft.y + cardSize.height * ((sin(cycle * 2f * PI.toFloat()) + 1f) / 2f)
    drawLine(
        color = beamColor,
        start = Offset(topLeft.x + 2f, beamY),
        end = Offset(topLeft.x + cardSize.width - 2f, beamY),
        strokeWidth = 3.2f,
        cap = StrokeCap.Round
    )
}

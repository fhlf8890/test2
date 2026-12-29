package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.model.ActivityKind
import com.example.model.ConnectionState
import com.example.model.DetectedGame
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusConnectingAmber
import com.example.ui.theme.StatusLiveGreen
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun PresencePreviewCard(
    activityName: String,
    customStatus: String,
    subline: String,
    activityKind: ActivityKind,
    showElapsedTimer: Boolean,
    syncCustomBubble: Boolean,
    connectionState: ConnectionState,
    activeSinceEpochMs: Long?,
    autoDetectGames: Boolean = true,
    detectedGame: DetectedGame? = null,
    modifier: Modifier = Modifier,
) {
    val isLive = connectionState is ConnectionState.Live
    val isConnecting = connectionState is ConnectionState.Connecting ||
        connectionState is ConnectionState.Reconnecting
    val isAutoGameActive = autoDetectGames && detectedGame != null

    val glowColor = when {
        isLive -> StatusLiveGreen.copy(alpha = 0.14f)
        isConnecting -> StatusConnectingAmber.copy(alpha = 0.12f)
        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.10f)
    }
    val secondaryGlow = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)

    val timerOriginMs = if (isAutoGameActive) detectedGame.startedAtEpochMs else activeSinceEpochMs

    var nowEpochMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timerOriginMs, showElapsedTimer, isLive) {
        if (showElapsedTimer && isLive && timerOriginMs != null) {
            while (true) {
                nowEpochMs = System.currentTimeMillis()
                delay(1000L)
            }
        }
    }

    val headerText = if (isAutoGameActive) {
        stringResource(R.string.preview_header_playing)
    } else {
        when (activityKind) {
            ActivityKind.PLAYING -> stringResource(R.string.preview_header_playing)
            ActivityKind.LISTENING -> stringResource(R.string.preview_header_listening)
            ActivityKind.WATCHING -> stringResource(R.string.preview_header_watching)
            ActivityKind.COMPETING -> stringResource(R.string.preview_header_competing)
        }
    }

    val baseName = activityName.trim().ifEmpty { "samsung" }
    val displayName = if (isAutoGameActive) detectedGame.displayName else baseName
    val trimmedStatus = customStatus.trim()
    val trimmedSubline = subline.trim().ifEmpty {
        if (isAutoGameActive) baseName else ""
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        tonalElevation = 2.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .drawBehind {
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(glowColor, glowColor.copy(alpha = 0f)),
                            center = Offset(size.width * 0.88f, size.height * 0.18f),
                            radius = size.width * 0.65f,
                        )
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(secondaryGlow, secondaryGlow.copy(alpha = 0f)),
                            center = Offset(size.width * 0.08f, size.height * 0.9f),
                            radius = size.width * 0.55f,
                        )
                    )
                }
                .border(
                    width = 1.dp,
                    color = if (isLive) {
                        StatusLiveGreen.copy(alpha = 0.28f)
                    } else {
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                    },
                    shape = RoundedCornerShape(28.dp),
                )
                .padding(20.dp),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = headerText,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 1.1.sp,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (isLive) {
                        LivePulseDot()
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // Rounded Samsung-inspired emblem tile with presence dot overlay
                    Box(modifier = Modifier.size(64.dp)) {
                        Box(
                            modifier = Modifier
                                .size(62.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(
                                    Brush.linearGradient(
                                        colors = listOf(
                                            MaterialTheme.colorScheme.primary,
                                            MaterialTheme.colorScheme.tertiary,
                                        )
                                    )
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(
                                    if (isAutoGameActive) R.drawable.ic_gamepad else R.drawable.ic_tile_rpc
                                ),
                                contentDescription = stringResource(R.string.cd_presence_emblem),
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(34.dp),
                            )
                        }

                        // Presence indicator badge anchored bottom-right
                        val dotColor = when {
                            isLive -> StatusLiveGreen
                            isConnecting -> StatusConnectingAmber
                            else -> MaterialTheme.colorScheme.outline
                        }
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .align(Alignment.BottomEnd)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                .padding(3.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                    }

                    Spacer(modifier = Modifier.width(16.dp))

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = displayName,
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )

                        if (trimmedStatus.isNotEmpty()) {
                            Text(
                                text = trimmedStatus,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.88f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        } else {
                            Text(
                                text = "Add a custom status message below",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        if (trimmedSubline.isNotEmpty()) {
                            Text(
                                text = trimmedSubline,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        if (showElapsedTimer) {
                            val elapsedText = if (isLive && timerOriginMs != null) {
                                formatElapsed((nowEpochMs - timerOriginMs).coerceAtLeast(0L)) + " elapsed"
                            } else {
                                "00:00 elapsed"
                            }
                            Text(
                                text = elapsedText,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMono,
                                    letterSpacing = 0.2.sp,
                                ),
                                color = if (isLive) StatusLiveGreen else MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = syncCustomBubble && trimmedStatus.isNotEmpty(),
                    enter = fadeIn(tween(180)),
                    exit = fadeOut(tween(140)),
                ) {
                    Row(
                        modifier = Modifier
                            .padding(top = 14.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f))
                            .padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chat_bubble),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = trimmedStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LivePulseDot() {
    val transition = rememberInfiniteTransition(label = "live_pulse")
    val pulseAlpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1000, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_alpha",
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .alpha(pulseAlpha)
                .clip(CircleShape)
                .background(StatusLiveGreen)
        )
        Text(
            text = "ACTIVE",
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.8.sp,
            ),
            color = StatusLiveGreen,
        )
    }
}

private fun formatElapsed(elapsedMs: Long): String {
    val totalSeconds = elapsedMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.ConnectionState
import com.example.model.ErrorKind
import com.example.model.LaunchableApp
import com.example.ui.components.AppIconBadge
import com.example.ui.components.InstalledGamesSheet
import com.example.ui.components.StatusEditorSheet
import com.example.ui.components.TokenBottomSheet
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusConnectingAmber
import com.example.ui.theme.StatusLiveGreen
import com.example.ui.theme.StatusPresetBlue
import com.example.ui.theme.StatusPresetGold
import com.example.ui.theme.StatusPresetPlum
import com.example.ui.theme.StatusPresetRose
import com.example.ui.theme.StatusPresetSlate
import com.example.ui.theme.StatusPresetTeal
import kotlinx.coroutines.delay
import java.util.Locale

private val PresetSwatchColors = listOf(
    StatusPresetBlue,
    StatusPresetTeal,
    StatusPresetGold,
    StatusPresetPlum,
    StatusPresetRose,
    StatusPresetSlate,
)

@Composable
fun SamRpcScreen(
    viewModel: SamRpcViewModel,
    onRequestPowerToggle: () -> Unit,
    onRequestAddTile: () -> Unit,
    onRequestUsageAccess: () -> Unit,
) {
    val runtime by viewModel.runtimeState.collectAsStateWithLifecycle()
    val config by viewModel.config.collectAsStateWithLifecycle()
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(ui.feedbackMessage) {
        val message = ui.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeFeedback()
    }

    val activeGame = runtime.detectedGame?.takeIf {
        it.isManualFake || config.autoDetectGames
    }
    val activeTitle = activeGame?.displayName ?: config.effectiveActivityName
    val installedGames = remember(ui.installedApps) {
        ui.installedApps.filter { it.isAutoDetectedGame || it.isCustomEnabled }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.padding(bottom = 84.dp),
            )
        },
        bottomBar = {
            FloatingRpcBar(
                title = activeTitle,
                customStatus = config.customStatus,
                connectionState = runtime.connectionState,
                activeSinceEpochMs = if (activeGame != null) {
                    activeGame.startedAtEpochMs
                } else {
                    runtime.activeSinceEpochMs
                },
                showElapsedTimer = config.showElapsedTimer,
                activeGamePackage = activeGame?.packageName,
                isManualFake = activeGame?.isManualFake == true,
                hasToken = config.hasToken,
                onPowerClick = onRequestPowerToggle,
                onBarClick = viewModel::openStatusSheet,
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding()),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .statusBarsPadding()
                    .padding(horizontal = 20.dp),
            ) {
                Spacer(modifier = Modifier.height(10.dp))

                // Minimal Android top bar (emblem left, circular status/settings right)
                MinimalTopBar(
                    connectionState = runtime.connectionState,
                    hasToken = config.hasToken,
                    onSettingsClick = viewModel::openTokenSheet,
                )

                Spacer(modifier = Modifier.height(20.dp))

                // Calm rounded headline greeting
                val headlineText = when (val state = runtime.connectionState) {
                    is ConnectionState.Live -> state.username?.let { "Live, $it" } ?: "Live on Discord"
                    is ConnectionState.Connecting -> "Connecting…"
                    is ConnectionState.Reconnecting -> "Retrying…"
                    is ConnectionState.Error -> "Can't connect"
                    ConnectionState.Offline -> if (config.hasToken) "Ready to go" else "Welcome to SamRPC"
                }

                Text(
                    text = headlineText,
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                // Concise single-line diagnostic subtitle only when relevant
                val statusHint = when (val state = runtime.connectionState) {
                    is ConnectionState.Reconnecting -> {
                        val extra = state.reason?.let { " · $it" } ?: ""
                        "Attempt ${state.attempt}/5$extra"
                    }
                    is ConnectionState.Error -> {
                        val base = when (state.kind) {
                            ErrorKind.TOKEN_MISSING -> "Add your Discord token to start"
                            ErrorKind.AUTH_FAILED -> "Token rejected by Discord"
                            ErrorKind.NETWORK -> "Check connection or token"
                            ErrorKind.SERVICE_TIMEOUT -> "Background limit reached"
                        }
                        state.detail?.let { "$base ($it)" } ?: base
                    }
                    is ConnectionState.Live -> {
                        val ping = state.latencyMs?.let { " · ${it}ms" } ?: ""
                        if (activeGame != null) {
                            val modeTag = if (activeGame.isManualFake) "Fake playing" else "Playing"
                            "$modeTag ${activeGame.displayName}$ping"
                        } else {
                            "Showing \"${config.effectiveActivityName}\"$ping"
                        }
                    }
                    is ConnectionState.Connecting -> "Connecting to Discord Gateway…"
                    ConnectionState.Offline -> if (activeGame?.isManualFake == true) {
                        "Fake game ready: ${activeGame.displayName}"
                    } else null
                }

                AnimatedVisibility(
                    visible = statusHint != null,
                    enter = fadeIn(tween(150)),
                    exit = fadeOut(tween(120)),
                ) {
                    if (statusHint != null) {
                        val hintColor = when (runtime.connectionState) {
                            is ConnectionState.Error -> MaterialTheme.colorScheme.error
                            is ConnectionState.Live -> StatusLiveGreen
                            is ConnectionState.Connecting, is ConnectionState.Reconnecting -> StatusConnectingAmber
                            ConnectionState.Offline -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        Row(
                            modifier = Modifier.padding(top = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = statusHint,
                                style = MaterialTheme.typography.bodySmall,
                                color = hintColor,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (runtime.connectionState is ConnectionState.Error ||
                                runtime.connectionState is ConnectionState.Reconnecting
                            ) {
                                Text(
                                    text = "View log",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .clickable { viewModel.openTokenSheet() }
                                        .padding(horizontal = 6.dp, vertical = 2.dp),
                                )
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                // Horizontal quick-action pill chips (mirrors reference layout)
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    contentPadding = PaddingValues(end = 8.dp),
                ) {
                    item {
                        val isAutoActive = config.autoDetectGames && runtime.hasUsageAccess
                        QuickActionPill(
                            label = if (!runtime.hasUsageAccess && config.autoDetectGames) {
                                "Allow games"
                            } else if (config.autoDetectGames) {
                                "Auto-detect"
                            } else {
                                "Manual"
                            },
                            iconRes = R.drawable.ic_gamepad,
                            highlighted = isAutoActive,
                            warningDot = config.autoDetectGames && !runtime.hasUsageAccess,
                            onClick = {
                                if (!runtime.hasUsageAccess && config.autoDetectGames) {
                                    onRequestUsageAccess()
                                } else {
                                    viewModel.onToggleAutoDetectGames(!config.autoDetectGames)
                                }
                            },
                            modifier = Modifier.testTag("auto_detect_games_switch"),
                        )
                    }

                    item {
                        QuickActionPill(
                            label = "Games",
                            iconRes = R.drawable.ic_chat_bubble,
                            highlighted = false,
                            onClick = viewModel::openGamesSheet,
                            modifier = Modifier.testTag("manage_games_button"),
                        )
                    }

                    item {
                        QuickActionPill(
                            label = "Quick tile",
                            iconRes = R.drawable.ic_qs_add,
                            highlighted = false,
                            onClick = onRequestAddTile,
                            modifier = Modifier.testTag("add_qs_tile_button"),
                        )
                    }

                    item {
                        QuickActionPill(
                            label = if (config.hasToken) "Token" else "Add token",
                            iconRes = R.drawable.ic_tile_rpc,
                            highlighted = false,
                            warningDot = !config.hasToken,
                            onClick = viewModel::openTokenSheet,
                            modifier = Modifier.testTag("settings_pill_button"),
                        )
                    }
                }

                Spacer(modifier = Modifier.height(26.dp))

                // Installed Games section with real icons for 1-tap fake RPC
                if (installedGames.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Installed games",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                        if (config.hasPinnedGame) {
                            Text(
                                text = "Use ${config.effectiveActivityName}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { viewModel.clearPinnedGame() }
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        installedGames.take(6).chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                pair.forEach { game ->
                                    val isPinned = config.pinnedGamePackage == game.packageName
                                    InstalledGameTile(
                                        app = game,
                                        selected = isPinned,
                                        onClick = { viewModel.togglePinnedGame(game) },
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                if (pair.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(26.dp))
                }

                // Section header matching "Quick play"
                Text(
                    text = "Quick status",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )

                Spacer(modifier = Modifier.height(14.dp))

                // Clean 2-column compact rounded tile grid
                val presets = config.presets
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    presets.chunked(2).forEachIndexed { rowIndex, pair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            pair.forEachIndexed { colIndex, preset ->
                                val itemIndex = rowIndex * 2 + colIndex
                                val selected = config.customStatus.trim().equals(preset, ignoreCase = true)
                                val swatchColor = PresetSwatchColors[itemIndex % PresetSwatchColors.size]
                                QuickStatusTile(
                                    label = preset,
                                    swatchColor = swatchColor,
                                    selected = selected,
                                    onClick = { viewModel.selectPreset(preset) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (pair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(22.dp))

                // Subtle centered action button matching "Edit Home"
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    TextButton(
                        onClick = viewModel::openStatusSheet,
                        modifier = Modifier.testTag("edit_status_button"),
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_tune),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Edit status",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(28.dp))
            }
        }
    }

    if (ui.showStatusSheet) {
        StatusEditorSheet(
            draftStatus = ui.draftStatus,
            draftActivityName = ui.draftActivityName,
            draftSubline = ui.draftSubline,
            activityKind = config.activityKind,
            showElapsedTimer = config.showElapsedTimer,
            syncCustomBubble = config.syncCustomBubble,
            presets = config.presets,
            onDraftStatusChange = viewModel::onDraftStatusChange,
            onDraftActivityNameChange = viewModel::onDraftActivityNameChange,
            onDraftSublineChange = viewModel::onDraftSublineChange,
            onSelectActivityKind = viewModel::selectActivityKind,
            onToggleElapsedTimer = viewModel::toggleElapsedTimer,
            onToggleCustomBubble = viewModel::toggleCustomBubble,
            onSavePreset = viewModel::saveCurrentAsPreset,
            onRemovePreset = viewModel::removePreset,
            onApply = { viewModel.applyPresenceDrafts() },
            onDismiss = viewModel::dismissStatusSheet,
        )
    }

    if (ui.showTokenSheet) {
        TokenBottomSheet(
            tokenInput = ui.tokenInput,
            tokenInputError = ui.tokenInputError,
            hasSavedToken = config.hasToken,
            connectionState = runtime.connectionState,
            connectionLogs = runtime.connectionLogs,
            onTokenInputChange = viewModel::onTokenInputChange,
            onSaveAndConnect = { viewModel.saveToken(connectImmediately = true) },
            onSaveOnly = { viewModel.saveToken(connectImmediately = false) },
            onClearToken = viewModel::clearToken,
            onDismiss = viewModel::dismissTokenSheet,
        )
    }

    if (ui.showGamesSheet) {
        InstalledGamesSheet(
            apps = ui.installedApps,
            pinnedGamePackage = config.pinnedGamePackage,
            onSelectFakeGame = viewModel::togglePinnedGame,
            onToggleCustomAuto = viewModel::toggleCustomGame,
            onDismiss = viewModel::dismissGamesSheet,
        )
    }
}

@Composable
private fun MinimalTopBar(
    connectionState: ConnectionState,
    hasToken: Boolean,
    onSettingsClick: () -> Unit,
) {
    val dotColor = when (connectionState) {
        is ConnectionState.Live -> StatusLiveGreen
        is ConnectionState.Connecting, is ConnectionState.Reconnecting -> StatusConnectingAmber
        is ConnectionState.Error -> MaterialTheme.colorScheme.error
        ConnectionState.Offline -> if (hasToken) MaterialTheme.colorScheme.outline else StatusConnectingAmber
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_tile_rpc),
            contentDescription = stringResource(R.string.app_name),
            tint = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.size(30.dp),
        )

        Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            IconButton(
                onClick = onSettingsClick,
                modifier = Modifier.testTag("settings_button"),
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .border(1.5.dp, dotColor.copy(alpha = 0.7f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (hasToken) Icons.Rounded.Settings else Icons.Rounded.Lock,
                        contentDescription = stringResource(R.string.action_settings),
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(19.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QuickActionPill(
    label: String,
    iconRes: Int,
    highlighted: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    warningDot: Boolean = false,
) {
    val containerColor by animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        label = "pill_bg",
    )
    val contentColor by animateColorAsState(
        targetValue = if (highlighted) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        label = "pill_fg",
    )

    Surface(
        modifier = modifier
            .height(44.dp)
            .clip(RoundedCornerShape(50))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(50),
        color = containerColor,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (warningDot) {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = StatusConnectingAmber,
                    modifier = Modifier.size(16.dp),
                )
            } else {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(17.dp),
                )
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun QuickStatusTile(
    label: String,
    swatchColor: Color,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            swatchColor.copy(alpha = 0.42f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        label = "tile_bg",
    )

    Surface(
        modifier = modifier
            .height(60.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(swatchColor),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_chat_bubble),
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.9f),
                        modifier = Modifier.size(18.dp),
                    )
                }

                Text(
                    text = label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            if (selected) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .align(Alignment.BottomCenter)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f))
                )
            }
        }
    }
}

@Composable
private fun InstalledGameTile(
    app: LaunchableApp,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor by animateColorAsState(
        targetValue = if (selected) {
            StatusLiveGreen.copy(alpha = 0.22f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        label = "game_tile_bg",
    )

    Surface(
        modifier = modifier
            .height(60.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        color = bgColor,
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(11.dp),
            ) {
                AppIconBadge(
                    packageName = app.packageName,
                    contentDescription = app.label,
                    size = 40.dp,
                    cornerRadius = 10.dp,
                )

                Text(
                    text = app.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }

            if (selected) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .align(Alignment.BottomCenter)
                        .background(StatusLiveGreen),
                )
            }
        }
    }
}

@Composable
private fun FloatingRpcBar(
    title: String,
    customStatus: String,
    connectionState: ConnectionState,
    activeSinceEpochMs: Long?,
    showElapsedTimer: Boolean,
    activeGamePackage: String?,
    isManualFake: Boolean,
    hasToken: Boolean,
    onPowerClick: () -> Unit,
    onBarClick: () -> Unit,
) {
    val isLive = connectionState is ConnectionState.Live
    val isBusy = connectionState is ConnectionState.Connecting ||
        connectionState is ConnectionState.Reconnecting

    var nowEpochMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(activeSinceEpochMs, showElapsedTimer, isLive) {
        if (showElapsedTimer && isLive && activeSinceEpochMs != null) {
            while (true) {
                nowEpochMs = System.currentTimeMillis()
                delay(1000L)
            }
        }
    }

    val pulseAlpha = if (isBusy) {
        val transition = rememberInfiniteTransition(label = "bar_pulse")
        val value by transition.animateFloat(
            initialValue = 0.35f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(750, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "bar_pulse_val",
        )
        value
    } else {
        1f
    }

    val accentColor = when {
        isLive -> StatusLiveGreen
        isBusy -> StatusConnectingAmber
        connectionState is ConnectionState.Error -> MaterialTheme.colorScheme.error
        else -> Color.Transparent
    }

    val subtitle = when {
        isLive -> {
            val timerPart = if (showElapsedTimer && activeSinceEpochMs != null) {
                formatElapsed((nowEpochMs - activeSinceEpochMs).coerceAtLeast(0L))
            } else {
                null
            }
            val msg = customStatus.trim()
            val modePrefix = if (isManualFake) "Fake" else null
            listOfNotNull(
                modePrefix,
                msg.ifEmpty { null },
                timerPart ?: "Live",
            ).joinToString(" · ")
        }
        connectionState is ConnectionState.Reconnecting -> "Attempt ${connectionState.attempt}…"
        isBusy -> "Connecting…"
        connectionState is ConnectionState.Error -> "Tap power to retry"
        !hasToken -> "Add token to start"
        isManualFake -> "Fake RPC ready · tap power"
        customStatus.isNotBlank() -> customStatus.trim()
        else -> "Offline"
    }

    val powerCd = stringResource(R.string.cd_power_toggle)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 580.dp)
                .clip(RoundedCornerShape(20.dp))
                .clickable(role = Role.Button, onClick = onBarClick),
            shape = RoundedCornerShape(20.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 4.dp,
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    AppIconBadge(
                        packageName = activeGamePackage,
                        contentDescription = stringResource(R.string.cd_presence_emblem),
                        size = 44.dp,
                        cornerRadius = 12.dp,
                        fallbackIconRes = R.drawable.ic_tile_rpc,
                        fallbackContainerColor = if (isLive) StatusLiveGreen.copy(alpha = 0.2f)
                        else MaterialTheme.colorScheme.primaryContainer,
                        fallbackTint = if (isLive) StatusLiveGreen else MaterialTheme.colorScheme.onPrimaryContainer,
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = if (isLive && showElapsedTimer) JetBrainsMono
                                else MaterialTheme.typography.bodySmall.fontFamily,
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    IconButton(
                        onClick = onBarClick,
                        modifier = Modifier.testTag("bar_edit_button"),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_tune),
                            contentDescription = "Edit status",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    IconButton(
                        onClick = onPowerClick,
                        modifier = Modifier
                            .testTag("power_toggle_button")
                            .semantics { contentDescription = powerCd },
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isLive -> StatusLiveGreen
                                        isBusy -> StatusConnectingAmber
                                        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
                                    }
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_power),
                                contentDescription = null,
                                tint = when {
                                    isLive || isBusy -> Color(0xFF0E1410)
                                    else -> MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }
                }

                // Thin bottom status bar mirroring the player progress line
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.5.dp)
                        .alpha(pulseAlpha)
                        .background(accentColor),
                )
            }
        }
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

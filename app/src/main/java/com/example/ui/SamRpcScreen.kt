package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.model.ActivityKind
import com.example.model.ConnectionState
import com.example.model.ErrorKind
import com.example.model.RpcConfig
import com.example.ui.components.GameDetectionCard
import com.example.ui.components.InstalledGamesSheet
import com.example.ui.components.PresencePreviewCard
import com.example.ui.components.TokenBottomSheet
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.StatusConnectingAmber
import com.example.ui.theme.StatusLiveGreen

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
    val focusManager = LocalFocusManager.current

    LaunchedEffect(ui.feedbackMessage) {
        val message = ui.feedbackMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(message)
        viewModel.consumeFeedback()
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TopHeader(
                    connectionState = runtime.connectionState,
                    onSettingsClick = viewModel::openTokenSheet,
                )

                // Hero Discord-style live presence preview
                PresencePreviewCard(
                    activityName = ui.draftActivityName,
                    customStatus = ui.draftStatus,
                    subline = ui.draftSubline,
                    activityKind = config.activityKind,
                    showElapsedTimer = config.showElapsedTimer,
                    syncCustomBubble = config.syncCustomBubble,
                    connectionState = runtime.connectionState,
                    activeSinceEpochMs = runtime.activeSinceEpochMs,
                    autoDetectGames = config.autoDetectGames,
                    detectedGame = runtime.detectedGame,
                )

                // Expressive Material You power toggle button card
                PowerToggleCard(
                    activityName = ui.draftActivityName.ifBlank { RpcConfig.DEFAULT_ACTIVITY_NAME },
                    hasToken = config.hasToken,
                    connectionState = runtime.connectionState,
                    detectedGameName = if (config.autoDetectGames) runtime.detectedGame?.displayName else null,
                    onClick = onRequestPowerToggle,
                )

                // Animated inline error banner when connection or token fails
                AnimatedVisibility(
                    visible = runtime.connectionState is ConnectionState.Error,
                    enter = fadeIn() + expandVertically(),
                    exit = fadeOut() + shrinkVertically(),
                ) {
                    val errorState = runtime.connectionState as? ConnectionState.Error
                    if (errorState != null) {
                        ErrorBanner(
                            errorKind = errorState.kind,
                            onSetupToken = viewModel::openTokenSheet,
                            onDismiss = viewModel::dismissError,
                        )
                    }
                }

                // Custom status message composer + quick presets + expandable presence options
                StatusComposerCard(
                    draftStatus = ui.draftStatus,
                    draftActivityName = ui.draftActivityName,
                    draftSubline = ui.draftSubline,
                    activityKind = config.activityKind,
                    showElapsedTimer = config.showElapsedTimer,
                    syncCustomBubble = config.syncCustomBubble,
                    presets = config.presets,
                    optionsExpanded = ui.showOptionsExpanded,
                    isLiveOrConnecting = runtime.isRunningOrConnecting,
                    hasUnsavedDraftChanges = ui.draftStatus != config.customStatus ||
                        ui.draftActivityName != config.activityName ||
                        ui.draftSubline != config.subline,
                    onDraftStatusChange = viewModel::onDraftStatusChange,
                    onDraftActivityNameChange = viewModel::onDraftActivityNameChange,
                    onDraftSublineChange = viewModel::onDraftSublineChange,
                    onApply = {
                        focusManager.clearFocus()
                        viewModel.applyPresenceDrafts()
                    },
                    onSavePreset = {
                        focusManager.clearFocus()
                        viewModel.saveCurrentAsPreset()
                    },
                    onSelectPreset = { preset ->
                        focusManager.clearFocus()
                        viewModel.selectPreset(preset)
                    },
                    onRemovePreset = viewModel::removePreset,
                    onSelectActivityKind = viewModel::selectActivityKind,
                    onToggleElapsedTimer = viewModel::toggleElapsedTimer,
                    onToggleCustomBubble = viewModel::toggleCustomBubble,
                    onToggleOptionsExpanded = viewModel::toggleOptionsExpanded,
                )

                // Automatic foreground game detection card
                GameDetectionCard(
                    autoDetectEnabled = config.autoDetectGames,
                    hasUsageAccess = runtime.hasUsageAccess,
                    isRpcActive = runtime.isRunningOrConnecting,
                    defaultActivityName = ui.draftActivityName.ifBlank { RpcConfig.DEFAULT_ACTIVITY_NAME },
                    detectedGame = runtime.detectedGame,
                    onToggleAutoDetect = viewModel::onToggleAutoDetectGames,
                    onGrantAccessClick = onRequestUsageAccess,
                    onManageGamesClick = viewModel::openGamesSheet,
                )

                // Quick Settings tile card with live miniature tile preview
                QuickSettingsCard(
                    isActive = runtime.isRunningOrConnecting,
                    hasToken = config.hasToken,
                    customStatus = config.customStatus,
                    detectedGameName = if (config.autoDetectGames) runtime.detectedGame?.displayName else null,
                    onAddTileClick = onRequestAddTile,
                )

                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

    if (ui.showTokenSheet) {
        TokenBottomSheet(
            tokenInput = ui.tokenInput,
            tokenInputError = ui.tokenInputError,
            hasSavedToken = config.hasToken,
            connectionState = runtime.connectionState,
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
            onToggleApp = viewModel::toggleCustomGame,
            onDismiss = viewModel::dismissGamesSheet,
        )
    }
}

@Composable
private fun TopHeader(
    connectionState: ConnectionState,
    onSettingsClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.headlineMedium,
                color = MaterialTheme.colorScheme.onBackground,
            )
            StatusBadgePill(connectionState = connectionState)
        }

        IconButton(
            onClick = onSettingsClick,
            modifier = Modifier.testTag("settings_button"),
        ) {
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = stringResource(R.string.action_settings),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatusBadgePill(connectionState: ConnectionState) {
    val (label, dotColor, bgColor) = when (connectionState) {
        is ConnectionState.Live -> Triple(
            connectionState.latencyMs?.let { "Live · ${it}ms" } ?: stringResource(R.string.status_live),
            StatusLiveGreen,
            StatusLiveGreen.copy(alpha = 0.14f),
        )
        is ConnectionState.Connecting -> Triple(
            stringResource(R.string.status_connecting),
            StatusConnectingAmber,
            StatusConnectingAmber.copy(alpha = 0.16f),
        )
        is ConnectionState.Reconnecting -> Triple(
            stringResource(R.string.status_reconnecting),
            StatusConnectingAmber,
            StatusConnectingAmber.copy(alpha = 0.16f),
        )
        is ConnectionState.Error -> Triple(
            stringResource(R.string.status_error),
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer,
        )
        ConnectionState.Offline -> Triple(
            stringResource(R.string.status_offline),
            MaterialTheme.colorScheme.outline,
            MaterialTheme.colorScheme.surfaceContainerHigh,
        )
    }

    val animatedBg by animateColorAsState(targetValue = bgColor, label = "badge_bg")
    val animatedDot by animateColorAsState(targetValue = dotColor, label = "badge_dot")

    Surface(
        shape = RoundedCornerShape(50),
        color = animatedBg,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(animatedDot),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFamily = if (connectionState is ConnectionState.Live && connectionState.latencyMs != null) {
                        JetBrainsMono
                    } else {
                        MaterialTheme.typography.labelSmall.fontFamily
                    },
                    fontWeight = FontWeight.SemiBold,
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun PowerToggleCard(
    activityName: String,
    hasToken: Boolean,
    connectionState: ConnectionState,
    detectedGameName: String? = null,
    onClick: () -> Unit,
) {
    val isLive = connectionState is ConnectionState.Live
    val isBusy = connectionState is ConnectionState.Connecting ||
        connectionState is ConnectionState.Reconnecting

    val containerColor by animateColorAsState(
        targetValue = when {
            isLive -> MaterialTheme.colorScheme.primary
            isBusy -> MaterialTheme.colorScheme.primaryContainer
            else -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "power_bg",
    )
    val contentColor by animateColorAsState(
        targetValue = when {
            isLive -> MaterialTheme.colorScheme.onPrimary
            isBusy -> MaterialTheme.colorScheme.onPrimaryContainer
            else -> MaterialTheme.colorScheme.onSurface
        },
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "power_fg",
    )
    val cornerRadius by animateDpAsState(
        targetValue = if (isLive || isBusy) 36.dp else 24.dp,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "power_corner",
    )

    val title = when {
        isLive -> stringResource(R.string.toggle_on_title)
        isBusy -> stringResource(R.string.toggle_connecting_title)
        else -> stringResource(R.string.toggle_off_title)
    }

    val subtitle = when {
        isLive && detectedGameName != null -> "Playing $detectedGameName · tap to turn off"
        isLive -> connectionState.username?.let { "Connected as $it · tap to turn off" }
            ?: "Broadcasting \"$activityName\" · tap to turn off"
        connectionState is ConnectionState.Reconnecting -> "Attempt ${connectionState.attempt} · tap to cancel"
        isBusy -> "Handshaking with Discord Gateway…"
        !hasToken -> stringResource(R.string.toggle_no_token_subtitle)
        else -> stringResource(R.string.toggle_off_subtitle, activityName)
    }

    val powerCd = stringResource(R.string.cd_power_toggle)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("power_toggle_button")
            .semantics { contentDescription = powerCd }
            .clip(RoundedCornerShape(cornerRadius))
            .clickable(role = Role.Switch, onClick = onClick),
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        tonalElevation = if (isLive) 4.dp else 0.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(50.dp)
                    .clip(CircleShape)
                    .background(contentColor.copy(alpha = if (isLive) 0.18f else 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_power),
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(26.dp),
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = contentColor,
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor.copy(alpha = 0.8f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Surface(
                shape = RoundedCornerShape(50),
                color = contentColor.copy(alpha = if (isLive) 0.2f else 0.1f),
            ) {
                Text(
                    text = if (isLive || isBusy) "ON" else "OFF",
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                    color = contentColor,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(
    errorKind: ErrorKind,
    onSetupToken: () -> Unit,
    onDismiss: () -> Unit,
) {
    val message = when (errorKind) {
        ErrorKind.TOKEN_MISSING -> stringResource(R.string.toggle_no_token_subtitle)
        ErrorKind.AUTH_FAILED -> stringResource(R.string.error_auth_failed)
        ErrorKind.NETWORK -> stringResource(R.string.error_network)
        ErrorKind.SERVICE_TIMEOUT -> stringResource(R.string.error_service_timeout)
    }
    val showTokenAction = errorKind == ErrorKind.TOKEN_MISSING || errorKind == ErrorKind.AUTH_FAILED

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Warning,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .padding(top = 2.dp)
                        .size(18.dp),
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss) {
                    Text(
                        text = stringResource(R.string.action_dismiss),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
                if (showTokenAction) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Button(
                        onClick = onSetupToken,
                        modifier = Modifier.testTag("error_setup_token_button"),
                    ) {
                        Text(stringResource(R.string.action_add_token))
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusComposerCard(
    draftStatus: String,
    draftActivityName: String,
    draftSubline: String,
    activityKind: ActivityKind,
    showElapsedTimer: Boolean,
    syncCustomBubble: Boolean,
    presets: List<String>,
    optionsExpanded: Boolean,
    isLiveOrConnecting: Boolean,
    hasUnsavedDraftChanges: Boolean,
    onDraftStatusChange: (String) -> Unit,
    onDraftActivityNameChange: (String) -> Unit,
    onDraftSublineChange: (String) -> Unit,
    onApply: () -> Unit,
    onSavePreset: () -> Unit,
    onSelectPreset: (String) -> Unit,
    onRemovePreset: (String) -> Unit,
    onSelectActivityKind: (ActivityKind) -> Unit,
    onToggleElapsedTimer: () -> Unit,
    onToggleCustomBubble: () -> Unit,
    onToggleOptionsExpanded: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.custom_status_section_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "${draftStatus.length}/${RpcConfig.MAX_STATUS_LENGTH}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMono),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedTextField(
                value = draftStatus,
                onValueChange = onDraftStatusChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("custom_status_input"),
                placeholder = { Text(stringResource(R.string.custom_status_placeholder)) },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { onApply() }),
                trailingIcon = {
                    if (draftStatus.isNotEmpty()) {
                        IconButton(
                            onClick = { onDraftStatusChange("") },
                            modifier = Modifier.testTag("clear_status_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Clear,
                                contentDescription = stringResource(R.string.action_clear_message),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
            )

            // Apply / Save preset actions row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isLiveOrConnecting) {
                        stringResource(R.string.custom_status_helper)
                    } else {
                        stringResource(R.string.presets_label)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (draftStatus.isNotBlank() &&
                        presets.none { it.equals(draftStatus.trim(), ignoreCase = true) }
                    ) {
                        TextButton(
                            onClick = onSavePreset,
                            modifier = Modifier.testTag("save_preset_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(stringResource(R.string.save_preset))
                        }
                    }

                    if (hasUnsavedDraftChanges || isLiveOrConnecting) {
                        FilledTonalButton(
                            onClick = onApply,
                            modifier = Modifier.testTag("apply_status_button"),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.apply_live))
                        }
                    }
                }
            }

            // Quick status preset chips
            if (presets.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(presets, key = { it }) { preset ->
                        val selected = draftStatus.trim().equals(preset, ignoreCase = true)
                        InputChip(
                            selected = selected,
                            onClick = { onSelectPreset(preset) },
                            label = {
                                Text(
                                    text = preset,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingIcon = {
                                val deleteCd = stringResource(R.string.cd_delete_preset, preset)
                                Box(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .clickable(
                                            role = Role.Button,
                                            onClick = { onRemovePreset(preset) },
                                        )
                                        .semantics { contentDescription = deleteCd },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            },
                            shape = RoundedCornerShape(14.dp),
                        )
                    }
                }
            }

            // Expandable presence details section
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(
                        role = Role.Button,
                        onClick = onToggleOptionsExpanded,
                    )
                    .padding(horizontal = 4.dp, vertical = 10.dp)
                    .testTag("toggle_options_row"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.details_options_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                Icon(
                    imageVector = if (optionsExpanded) {
                        Icons.Rounded.KeyboardArrowUp
                    } else {
                        Icons.Rounded.KeyboardArrowDown
                    },
                    contentDescription = stringResource(R.string.action_expand_options),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }

            AnimatedVisibility(
                visible = optionsExpanded,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = draftActivityName,
                        onValueChange = onDraftActivityNameChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("activity_name_input"),
                        label = { Text(stringResource(R.string.activity_name_label)) },
                        placeholder = { Text(stringResource(R.string.activity_name_default)) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                    )

                    OutlinedTextField(
                        value = draftSubline,
                        onValueChange = onDraftSublineChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("activity_subline_input"),
                        label = { Text(stringResource(R.string.activity_subline_label)) },
                        placeholder = { Text(stringResource(R.string.activity_subline_placeholder)) },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                    )

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(ActivityKind.entries) { kind ->
                            FilterChip(
                                selected = activityKind == kind,
                                onClick = { onSelectActivityKind(kind) },
                                label = { Text(kind.label) },
                                shape = RoundedCornerShape(14.dp),
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        FilterChip(
                            selected = showElapsedTimer,
                            onClick = onToggleElapsedTimer,
                            label = { Text(stringResource(R.string.chip_elapsed_timer)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_timer),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.testTag("timer_chip"),
                        )
                        FilterChip(
                            selected = syncCustomBubble,
                            onClick = onToggleCustomBubble,
                            label = { Text(stringResource(R.string.chip_custom_bubble)) },
                            leadingIcon = {
                                Icon(
                                    painter = painterResource(R.drawable.ic_chat_bubble),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.testTag("bubble_chip"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickSettingsCard(
    isActive: Boolean,
    hasToken: Boolean,
    customStatus: String,
    detectedGameName: String? = null,
    onAddTileClick: () -> Unit,
) {
    val tileBg by animateColorAsState(
        targetValue = if (isActive) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        label = "mini_tile_bg",
    )
    val tileFg by animateColorAsState(
        targetValue = if (isActive) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        label = "mini_tile_fg",
    )

    val tileSubtitle = when {
        !hasToken -> stringResource(R.string.qs_tile_setup_subtitle)
        isActive && detectedGameName != null -> detectedGameName
        isActive -> customStatus.trim().ifEmpty { stringResource(R.string.qs_tile_active_subtitle) }
        else -> stringResource(R.string.qs_tile_inactive_subtitle)
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.qs_card_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = stringResource(R.string.qs_card_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                FilledTonalButton(
                    onClick = onAddTileClick,
                    modifier = Modifier.testTag("add_qs_tile_button"),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_qs_add),
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.qs_add_button))
                }
            }

            // Live miniature preview of the Android Quick Settings tile
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = tileBg,
                modifier = Modifier.widthIn(max = 260.dp),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_tile_rpc),
                        contentDescription = null,
                        tint = tileFg,
                        modifier = Modifier.size(22.dp),
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.qs_tile_label),
                            style = MaterialTheme.typography.labelLarge,
                            color = tileFg,
                            maxLines = 1,
                        )
                        Text(
                            text = tileSubtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = tileFg.copy(alpha = 0.82f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

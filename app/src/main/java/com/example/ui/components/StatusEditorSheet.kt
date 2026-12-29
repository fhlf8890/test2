package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.ActivityKind
import com.example.model.RpcConfig
import com.example.ui.theme.JetBrainsMono

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatusEditorSheet(
    draftStatus: String,
    draftActivityName: String,
    draftSubline: String,
    activityKind: ActivityKind,
    showElapsedTimer: Boolean,
    syncCustomBubble: Boolean,
    presets: List<String>,
    onDraftStatusChange: (String) -> Unit,
    onDraftActivityNameChange: (String) -> Unit,
    onDraftSublineChange: (String) -> Unit,
    onSelectActivityKind: (ActivityKind) -> Unit,
    onToggleElapsedTimer: () -> Unit,
    onToggleCustomBubble: () -> Unit,
    onSavePreset: () -> Unit,
    onRemovePreset: (String) -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val focusManager = LocalFocusManager.current

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding()
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Edit status",
                    style = MaterialTheme.typography.titleLarge,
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
                label = { Text(stringResource(R.string.custom_status_section_title)) },
                placeholder = { Text(stringResource(R.string.custom_status_placeholder)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = {
                    focusManager.clearFocus()
                    onApply()
                }),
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

            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ActivityKind.entries) { kind ->
                    FilterChip(
                        selected = activityKind == kind,
                        onClick = { onSelectActivityKind(kind) },
                        label = { Text(kind.label) },
                        shape = RoundedCornerShape(12.dp),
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
                    shape = RoundedCornerShape(12.dp),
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
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.testTag("bubble_chip"),
                )
            }

            if (presets.isNotEmpty()) {
                Text(
                    text = stringResource(R.string.presets_label),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(presets, key = { it }) { preset ->
                        InputChip(
                            selected = draftStatus.trim().equals(preset, ignoreCase = true),
                            onClick = { onDraftStatusChange(preset) },
                            label = {
                                Text(
                                    text = preset,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            trailingIcon = {
                                Box(
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .size(22.dp)
                                        .clip(CircleShape)
                                        .clickable(
                                            role = Role.Button,
                                            onClick = { onRemovePreset(preset) },
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.cd_delete_preset, preset),
                                        modifier = Modifier.size(14.dp),
                                    )
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(
                    onClick = onSavePreset,
                    enabled = draftStatus.isNotBlank() &&
                        presets.none { it.equals(draftStatus.trim(), ignoreCase = true) },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("save_preset_button"),
                    shape = RoundedCornerShape(50),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.save_preset))
                }
                Button(
                    onClick = {
                        focusManager.clearFocus()
                        onApply()
                        onDismiss()
                    },
                    modifier = Modifier
                        .weight(1.2f)
                        .height(48.dp)
                        .testTag("apply_status_button"),
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 20.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(stringResource(R.string.apply_live))
                }
            }
        }
    }
}

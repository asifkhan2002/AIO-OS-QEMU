package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.AppPreferences
import com.example.ui.UpdateUiState
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.vm.HostDiagnostics

@Composable
fun SettingsScreen(
    prefs: AppPreferences,
    diagnostics: HostDiagnostics,
    updateState: UpdateUiState,
    onSetLanguage: (String) -> Unit,
    onSetTheme: (String) -> Unit,
    onSetAudio: (Boolean) -> Unit,
    onSetNetworking: (Boolean) -> Unit,
    onSetKeepScreenOn: (Boolean) -> Unit,
    onSetPreferKvm: (Boolean) -> Unit,
    onSetVncFit: (Boolean) -> Unit,
    onSetUpdateRepo: (String) -> Unit,
    onSetAutoCheckUpdates: (Boolean) -> Unit,
    onCheckUpdates: () -> Unit,
    modifier: Modifier = Modifier
) {
    var repoDraft by remember { mutableStateOf(prefs.updateRepo) }
    LaunchedEffect(prefs.updateRepo) {
        if (repoDraft.isBlank() && prefs.updateRepo.isNotBlank()) {
            repoDraft = prefs.updateRepo
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .widthIn(max = 840.dp),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SettingsCard(title = stringResource(R.string.settings_language)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = prefs.languageCode == "en",
                        onClick = { onSetLanguage("en") },
                        label = { Text(stringResource(R.string.settings_lang_en)) },
                        modifier = Modifier.testTag("lang_en_chip")
                    )
                    FilterChip(
                        selected = prefs.languageCode == "hi",
                        onClick = { onSetLanguage("hi") },
                        label = { Text(stringResource(R.string.settings_lang_hi)) },
                        modifier = Modifier.testTag("lang_hi_chip")
                    )
                }
            }
        }

        item {
            SettingsCard(title = stringResource(R.string.settings_theme)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = prefs.themeMode == "dark",
                        onClick = { onSetTheme("dark") },
                        label = { Text(stringResource(R.string.settings_theme_dark)) }
                    )
                    FilterChip(
                        selected = prefs.themeMode == "light",
                        onClick = { onSetTheme("light") },
                        label = { Text(stringResource(R.string.settings_theme_light)) }
                    )
                    FilterChip(
                        selected = prefs.themeMode == "system",
                        onClick = { onSetTheme("system") },
                        label = { Text(stringResource(R.string.settings_theme_system)) }
                    )
                }
            }
        }

        item {
            SettingsCard(title = stringResource(R.string.settings_vm_defaults)) {
                ToggleRow(
                    label = stringResource(R.string.settings_audio),
                    checked = prefs.audioEnabled,
                    onCheckedChange = onSetAudio
                )
                ToggleRow(
                    label = stringResource(R.string.settings_networking),
                    checked = prefs.userNetworkingEnabled,
                    onCheckedChange = onSetNetworking
                )
                ToggleRow(
                    label = stringResource(R.string.settings_keep_screen_on),
                    checked = prefs.keepScreenOn,
                    onCheckedChange = onSetKeepScreenOn
                )
                ToggleRow(
                    label = stringResource(R.string.settings_prefer_kvm),
                    checked = prefs.preferKvmIfAvailable,
                    onCheckedChange = onSetPreferKvm
                )
                ToggleRow(
                    label = stringResource(R.string.settings_vnc_fit),
                    checked = prefs.vncScalingFit,
                    onCheckedChange = onSetVncFit
                )
            }
        }

        item {
            SettingsCard(title = stringResource(R.string.settings_updates)) {
                OutlinedTextField(
                    value = repoDraft,
                    onValueChange = { repoDraft = it },
                    label = { Text(stringResource(R.string.settings_update_repo)) },
                    placeholder = { Text("asifkhan2002/AIO-OS-QEMU") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("update_repo_input")
                )
                ToggleRow(
                    label = stringResource(R.string.settings_update_auto),
                    checked = prefs.autoCheckUpdates,
                    onCheckedChange = onSetAutoCheckUpdates
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { onSetUpdateRepo(repoDraft) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("save_update_repo_button")
                    ) {
                        Text(
                            text = stringResource(R.string.action_save_repo),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Button(
                        onClick = {
                            if (repoDraft.trim() != prefs.updateRepo) {
                                onSetUpdateRepo(repoDraft)
                            }
                            onCheckUpdates()
                        },
                        enabled = !updateState.checking && !updateState.downloading,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("check_updates_button")
                    ) {
                        Text(
                            text = stringResource(R.string.action_check_updates),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                if (!updateState.statusMessage.isNullOrBlank()) {
                    Text(
                        text = updateState.statusMessage,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item {
            SettingsCard(title = stringResource(R.string.settings_native_dir)) {
                Text(
                    text = diagnostics.nativeLibraryDir,
                    fontFamily = JetBrainsMonoFontFamily,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = diagnostics.kvmDetail,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

@Composable
private fun SettingsCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary
            )
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

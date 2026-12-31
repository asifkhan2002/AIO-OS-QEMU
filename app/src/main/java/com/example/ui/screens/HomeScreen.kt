package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.VmEntity
import com.example.model.BootMode
import com.example.model.WindowsProfiles
import com.example.ui.components.MetricChip
import com.example.ui.components.StatusPill
import com.example.ui.components.SupportStatusBadge
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusErrorBgDark
import com.example.ui.theme.StatusErrorBgLight
import com.example.ui.theme.StatusOk
import com.example.ui.theme.StatusOkBgDark
import com.example.ui.theme.StatusOkBgLight
import com.example.ui.theme.StatusWarn
import com.example.ui.theme.StatusWarnBgDark
import com.example.ui.theme.StatusWarnBgLight
import com.example.vm.HostDiagnostics
import com.example.vm.VmRuntimeStatus
import java.util.Locale

@Composable
fun HomeScreen(
    vms: List<VmEntity>,
    diagnostics: HostDiagnostics,
    runtimeStatus: VmRuntimeStatus,
    onNewVm: () -> Unit,
    onOpenVm: (Long) -> Unit,
    onStartVm: (VmEntity) -> Unit,
    onStopVm: () -> Unit,
    onToggleBootMode: (VmEntity) -> Unit,
    onDeleteVm: (VmEntity) -> Unit,
    onRefreshDiagnostics: () -> Unit,
    modifier: Modifier = Modifier
) {
    var pendingDelete by remember { mutableStateOf<VmEntity?>(null) }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp)
                .align(Alignment.TopCenter),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                HostTelemetryCard(
                    diagnostics = diagnostics,
                    onRefresh = onRefreshDiagnostics
                )
            }

            if (vms.isEmpty()) {
                item {
                    EmptyVmsCard(onNewVm = onNewVm)
                }
            } else {
                items(vms, key = { it.id }) { vm ->
                    val isRunning = runtimeStatus is VmRuntimeStatus.Running && runtimeStatus.vmId == vm.id
                    val isError = runtimeStatus is VmRuntimeStatus.Error && runtimeStatus.vmId == vm.id
                    VmCard(
                        vm = vm,
                        isRunning = isRunning,
                        isError = isError,
                        onOpenConsole = { onOpenVm(vm.id) },
                        onStart = {
                            onStartVm(vm)
                            onOpenVm(vm.id)
                        },
                        onStop = onStopVm,
                        onToggleBoot = { onToggleBootMode(vm) },
                        onRequestDelete = { pendingDelete = vm }
                    )
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = onNewVm,
            icon = { Icon(Icons.Rounded.Add, contentDescription = null) },
            text = { Text(stringResource(R.string.home_new_vm)) },
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp)
                .testTag("new_vm_fab")
        )
    }

    pendingDelete?.let { vm ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.dialog_delete_title)) },
            text = { Text(stringResource(R.string.dialog_delete_body, vm.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteVm(vm)
                        pendingDelete = null
                    },
                    modifier = Modifier.testTag("confirm_delete_vm_button")
                ) {
                    Text(stringResource(R.string.action_delete), color = StatusError)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun HostTelemetryCard(
    diagnostics: HostDiagnostics,
    onRefresh: () -> Unit
) {
    val readyCount = diagnostics.binaries.count { it.exists && it.executable }
    val totalCount = diagnostics.binaries.size
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val gridColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f)
    val surfaceTop = MaterialTheme.colorScheme.surface
    val surfaceBottom = MaterialTheme.colorScheme.surfaceVariant

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier
                .background(Brush.linearGradient(listOf(surfaceTop, surfaceBottom)))
                .drawBehind {
                    val step = 28.dp.toPx()
                    var x = step
                    while (x < size.width) {
                        drawLine(gridColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = 1f)
                        x += step
                    }
                    var y = step
                    while (y < size.height) {
                        drawLine(gridColor, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
                        y += step
                    }
                }
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.home_host_status),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${diagnostics.deviceModel} • Android ${diagnostics.androidVersion} (${diagnostics.supportedAbis.firstOrNull() ?: "?"})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onRefresh,
                    modifier = Modifier.testTag("refresh_diagnostics_button")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Refresh,
                        contentDescription = stringResource(R.string.action_refresh),
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MetricChip(
                    label = stringResource(R.string.home_ram_stat),
                    value = String.format(Locale.US, "%.1f GB", diagnostics.availableRamMb / 1024.0),
                    modifier = Modifier.weight(1f)
                )
                MetricChip(
                    label = stringResource(R.string.home_storage_stat),
                    value = String.format(Locale.US, "%.1f GB", diagnostics.freeStorageGb),
                    modifier = Modifier.weight(1f)
                )
                MetricChip(
                    label = stringResource(R.string.home_cpu_stat),
                    value = "${diagnostics.cpuCores}",
                )
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val accelLabel = if (diagnostics.kvmAccessible) {
                    stringResource(R.string.home_accel_kvm)
                } else {
                    stringResource(R.string.home_accel_tcg)
                }
                StatusPill(
                    label = accelLabel,
                    accent = if (diagnostics.kvmAccessible) StatusOk else StatusWarn,
                    background = if (diagnostics.kvmAccessible) {
                        if (isDark) StatusOkBgDark else StatusOkBgLight
                    } else {
                        if (isDark) StatusWarnBgDark else StatusWarnBgLight
                    },
                    icon = Icons.Rounded.Memory
                )
                StatusPill(
                    label = stringResource(R.string.home_binaries_ready, readyCount, totalCount),
                    accent = if (readyCount >= 4) StatusOk else StatusError,
                    background = if (readyCount >= 4) {
                        if (isDark) StatusOkBgDark else StatusOkBgLight
                    } else {
                        if (isDark) StatusErrorBgDark else StatusErrorBgLight
                    },
                    icon = if (readyCount >= 4) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber
                )
            }

            if (readyCount == 0) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (isDark) StatusErrorBgDark.copy(alpha = 0.7f) else StatusErrorBgLight,
                    border = BorderStroke(1.dp, StatusError.copy(alpha = 0.4f))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.home_binaries_missing),
                            style = MaterialTheme.typography.labelLarge,
                            color = StatusError,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.home_binaries_missing_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyVmsCard(onNewVm: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 40.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(64.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Computer,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp)
                    )
                }
            }
            Text(
                text = stringResource(R.string.home_empty_title),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.home_empty_desc),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = onNewVm,
                modifier = Modifier.testTag("empty_new_vm_button")
            ) {
                Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.size(6.dp))
                Text(stringResource(R.string.home_new_vm))
            }
        }
    }
}

@Composable
private fun VmCard(
    vm: VmEntity,
    isRunning: Boolean,
    isError: Boolean,
    onOpenConsole: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onToggleBoot: () -> Unit,
    onRequestDelete: () -> Unit
) {
    val profile = WindowsProfiles.byId(vm.profileId)
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenConsole)
            .testTag("vm_card_${vm.id}"),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = when {
                isRunning -> StatusOk
                isError || vm.state == "ERROR" -> StatusError.copy(alpha = 0.7f)
                else -> MaterialTheme.colorScheme.outline
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.size(48.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = profile.shortCode,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = vm.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${vm.archName.lowercase()} • ${vm.ramMb} MB RAM • ${vm.diskSizeGb} GB qcow2",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                IconButton(
                    onClick = onRequestDelete,
                    modifier = Modifier.testTag("delete_vm_${vm.id}")
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SupportStatusBadge(status = profile.supportStatus)
                StatusPill(
                    label = if (vm.bootMode == BootMode.DISK.name) {
                        stringResource(R.string.action_boot_disk)
                    } else {
                        stringResource(R.string.action_boot_iso)
                    },
                    accent = MaterialTheme.colorScheme.primary,
                    background = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                    icon = Icons.Outlined.Storage
                )
                if (isRunning) {
                    StatusPill(
                        label = "RUNNING",
                        accent = StatusOk,
                        background = if (isDark) StatusOkBgDark else StatusOkBgLight
                    )
                } else if (isError || vm.state == "ERROR") {
                    StatusPill(
                        label = "ERROR",
                        accent = StatusError,
                        background = if (isDark) StatusErrorBgDark else StatusErrorBgLight
                    )
                }
            }

            if (!vm.lastError.isNullOrBlank()) {
                Text(
                    text = vm.lastError,
                    style = MaterialTheme.typography.labelSmall,
                    color = StatusError,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (isRunning) {
                    FilledTonalButton(
                        onClick = onStop,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = if (isDark) StatusErrorBgDark else StatusErrorBgLight,
                            contentColor = StatusError
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("stop_vm_${vm.id}")
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(4.dp))
                        Text(stringResource(R.string.action_stop_vm))
                    }
                } else {
                    Button(
                        onClick = onStart,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("start_vm_${vm.id}")
                    ) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(4.dp))
                        Text(stringResource(R.string.action_start))
                    }
                }
                OutlinedButton(
                    onClick = onOpenConsole,
                    modifier = Modifier.testTag("open_console_${vm.id}")
                ) {
                    Icon(Icons.Rounded.Terminal, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(4.dp))
                    Text(stringResource(R.string.action_display))
                }
                OutlinedButton(
                    onClick = onToggleBoot,
                    modifier = Modifier.testTag("toggle_boot_${vm.id}")
                ) {
                    Text(
                        text = if (vm.bootMode == BootMode.DISK.name) "ISO" else "HDD",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

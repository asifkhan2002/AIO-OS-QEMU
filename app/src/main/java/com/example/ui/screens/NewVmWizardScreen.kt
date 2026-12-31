package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.outlined.Album
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.iso.FindingSeverity
import com.example.iso.IsoInspectionReport
import com.example.iso.IsoInspector
import com.example.model.FirmwareType
import com.example.model.OsFamily
import com.example.model.WindowsProfiles
import com.example.ui.WizardState
import com.example.ui.components.SupportStatusBadge
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusErrorBgDark
import com.example.ui.theme.StatusErrorBgLight
import com.example.ui.theme.StatusOk
import com.example.ui.theme.StatusWarn
import com.example.ui.theme.StatusWarnBgDark
import com.example.ui.theme.StatusWarnBgLight
import com.example.vm.HostDiagnostics
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NewVmWizardScreen(
    wizard: WizardState,
    diagnostics: HostDiagnostics,
    onSelectProfile: (String, Boolean) -> Unit,
    onUpdateWizard: ((WizardState) -> WizardState) -> Unit,
    onIsoPicked: (Uri) -> Unit,
    onVerifySha256: () -> Unit,
    onFloppyPicked: (Uri, String) -> Unit,
    onCreateVm: () -> Unit,
    onBack: () -> Unit
) {
    var step by remember { mutableIntStateOf(0) }
    var familyFilter by remember { mutableStateOf<OsFamily?>(null) }
    val selectedProfile = WindowsProfiles.byId(wizard.selectedProfileId)
    val visibleProfiles = remember(familyFilter) {
        when (familyFilter) {
            OsFamily.WINDOWS -> WindowsProfiles.WINDOWS
            OsFamily.LINUX -> WindowsProfiles.LINUX
            null -> WindowsProfiles.ALL
        }
    }

    BackHandler {
        if (step > 0) step-- else onBack()
    }

    val isoPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onIsoPicked(uri) }

    val floppyPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) onFloppyPicked(uri, uri.lastPathSegment ?: "boot.img") }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.wizard_title)) },
                navigationIcon = {
                    IconButton(
                        onClick = { if (step > 0) step-- else onBack() },
                        modifier = Modifier.testTag("wizard_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (step > 0) {
                        OutlinedButton(
                            onClick = { step-- },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("wizard_prev_button")
                        ) {
                            Text(stringResource(R.string.wizard_prev))
                        }
                    }
                    Button(
                        onClick = {
                            if (step < 3) step++ else onCreateVm()
                        },
                        enabled = !wizard.creating && !wizard.isInspecting,
                        modifier = Modifier
                            .weight(1f)
                            .testTag(if (step < 3) "wizard_next_button" else "wizard_create_button")
                    ) {
                        Text(
                            if (step < 3) stringResource(R.string.wizard_next)
                            else stringResource(R.string.action_create_vm)
                        )
                    }
                }
            }
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .widthIn(max = 840.dp)
        ) {
            LinearProgressIndicator(
                progress = { (step + 1) / 4f },
                modifier = Modifier.fillMaxWidth(),
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = when (step) {
                    0 -> stringResource(R.string.wizard_step_os)
                    1 -> stringResource(R.string.wizard_step_iso)
                    2 -> stringResource(R.string.wizard_step_hw)
                    else -> stringResource(R.string.wizard_step_review)
                },
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                when (step) {
                    0 -> {
                        item {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    selected = familyFilter == null,
                                    onClick = { familyFilter = null },
                                    label = { Text(stringResource(R.string.wizard_filter_all)) },
                                    modifier = Modifier.testTag("filter_all_chip")
                                )
                                FilterChip(
                                    selected = familyFilter == OsFamily.WINDOWS,
                                    onClick = { familyFilter = OsFamily.WINDOWS },
                                    label = { Text(stringResource(R.string.wizard_filter_windows)) },
                                    modifier = Modifier.testTag("filter_windows_chip")
                                )
                                FilterChip(
                                    selected = familyFilter == OsFamily.LINUX,
                                    onClick = { familyFilter = OsFamily.LINUX },
                                    label = { Text(stringResource(R.string.wizard_filter_linux)) },
                                    modifier = Modifier.testTag("filter_linux_chip")
                                )
                            }
                        }
                        items(visibleProfiles, key = { it.id }) { profile ->
                            val selected = profile.id == wizard.selectedProfileId
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onSelectProfile(profile.id, true) }
                                    .testTag("profile_card_${profile.id}"),
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (selected) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                    } else {
                                        MaterialTheme.colorScheme.surface
                                    }
                                ),
                                border = BorderStroke(
                                    width = if (selected) 1.5.dp else 1.dp,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                                )
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = profile.displayName,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        SupportStatusBadge(profile.supportStatus)
                                    }
                                    Text(
                                        text = "${profile.arch.displayLabel} • ${profile.defaultRamMb} MB RAM • ${profile.defaultDiskGb} GB • ${profile.firmware.label}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Text(
                                        text = profile.statusNote,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    1 -> {
                        item {
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(
                                        text = wizard.isoDisplayName ?: stringResource(R.string.wizard_iso_none),
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                    Button(
                                        onClick = { isoPicker.launch(arrayOf("*/*")) },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("pick_iso_button")
                                    ) {
                                        Icon(Icons.Outlined.FolderOpen, contentDescription = null)
                                        Spacer(Modifier.size(8.dp))
                                        Text(stringResource(R.string.action_pick_iso))
                                    }

                                    if (selectedProfile.requiresBootFloppy || wizard.report?.detectedProfileId == "win95") {
                                        WarningBox(stringResource(R.string.wizard_win95_floppy_note))
                                        OutlinedButton(
                                            onClick = { floppyPicker.launch(arrayOf("*/*")) },
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("pick_floppy_button")
                                        ) {
                                            Icon(Icons.Outlined.Album, contentDescription = null)
                                            Spacer(Modifier.size(8.dp))
                                            Text(wizard.floppyDisplayName ?: stringResource(R.string.action_pick_floppy))
                                        }
                                    }

                                    OutlinedTextField(
                                        value = wizard.expectedSha256,
                                        onValueChange = { s -> onUpdateWizard { it.copy(expectedSha256 = s) } },
                                        label = { Text(stringResource(R.string.wizard_sha_hint)) },
                                        singleLine = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("sha256_input")
                                    )

                                    if (wizard.isoUri != null) {
                                        OutlinedButton(
                                            onClick = onVerifySha256,
                                            enabled = !wizard.isInspecting,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .testTag("verify_sha256_button")
                                        ) {
                                            Icon(Icons.Rounded.Fingerprint, contentDescription = null)
                                            Spacer(Modifier.size(8.dp))
                                            Text(stringResource(R.string.action_verify_sha))
                                        }
                                    }

                                    if (wizard.isInspecting) {
                                        Text(
                                            text = stringResource(R.string.wizard_iso_checking),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        if (wizard.hashProgress > 0f) {
                                            LinearProgressIndicator(
                                                progress = { wizard.hashProgress },
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        } else {
                                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                        }
                                    }
                                }
                            }
                        }

                        wizard.report?.let { report ->
                            item {
                                IsoReportCard(report = report)
                            }
                        }
                    }

                    2 -> {
                        item {
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    OutlinedTextField(
                                        value = wizard.vmName,
                                        onValueChange = { v -> onUpdateWizard { it.copy(vmName = v) } },
                                        label = { Text(stringResource(R.string.wizard_vm_name)) },
                                        singleLine = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("vm_name_input")
                                    )

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(stringResource(R.string.wizard_manual_override))
                                        Switch(
                                            checked = wizard.manualOsOverride,
                                            onCheckedChange = { c -> onUpdateWizard { it.copy(manualOsOverride = c) } }
                                        )
                                    }

                                    Text(stringResource(R.string.wizard_arch_label), style = MaterialTheme.typography.labelLarge)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        selectedProfile.supportedArches.forEach { archOption ->
                                            FilterChip(
                                                selected = wizard.arch == archOption,
                                                onClick = { onUpdateWizard { it.copy(arch = archOption) } },
                                                label = { Text(archOption.name) }
                                            )
                                        }
                                    }

                                    Text(stringResource(R.string.wizard_firmware_label), style = MaterialTheme.typography.labelLarge)
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        FirmwareType.entries.forEach { fw ->
                                            FilterChip(
                                                selected = wizard.firmware == fw,
                                                onClick = { onUpdateWizard { it.copy(firmware = fw) } },
                                                label = { Text(fw.name) }
                                            )
                                        }
                                    }

                                    Text(
                                        stringResource(R.string.wizard_ram_label, wizard.ramMb),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    val ramStep = if (selectedProfile.maxRamMb <= 512) 32 else 128
                                    Slider(
                                        value = wizard.ramMb.toFloat(),
                                        onValueChange = { v ->
                                            val snapped = ((v / ramStep).roundToInt() * ramStep)
                                                .coerceIn(selectedProfile.minRamMb, selectedProfile.maxRamMb)
                                            onUpdateWizard { it.copy(ramMb = snapped) }
                                        },
                                        valueRange = selectedProfile.minRamMb.toFloat()..selectedProfile.maxRamMb.toFloat()
                                    )
                                    if (wizard.ramMb > (diagnostics.availableRamMb - 1536)) {
                                        WarningBox(stringResource(R.string.wizard_ram_warning))
                                    }
                                    if (selectedProfile.requiresTpm) {
                                        WarningBox(stringResource(R.string.wizard_win11_warning))
                                    }

                                    Text(
                                        stringResource(R.string.wizard_cores_label, wizard.cpuCores),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Slider(
                                        value = wizard.cpuCores.toFloat(),
                                        onValueChange = { v -> onUpdateWizard { it.copy(cpuCores = v.roundToInt()) } },
                                        valueRange = 1f..diagnostics.cpuCores.coerceAtLeast(2).toFloat(),
                                        steps = (diagnostics.cpuCores.coerceAtLeast(2) - 2).coerceAtLeast(0)
                                    )

                                    Text(
                                        stringResource(R.string.wizard_disk_label, wizard.diskSizeGb),
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                    Slider(
                                        value = wizard.diskSizeGb.toFloat(),
                                        onValueChange = { v -> onUpdateWizard { it.copy(diskSizeGb = v.roundToInt()) } },
                                        valueRange = selectedProfile.minDiskGb.toFloat()..selectedProfile.maxDiskGb.toFloat()
                                    )
                                    if (wizard.diskSizeGb.toDouble() > diagnostics.freeStorageGb) {
                                        ErrorBox(stringResource(R.string.wizard_storage_warning))
                                    }

                                    OutlinedTextField(
                                        value = wizard.machineType,
                                        onValueChange = { v -> onUpdateWizard { it.copy(machineType = v) } },
                                        label = { Text(stringResource(R.string.wizard_machine_label)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = wizard.cpuModel,
                                        onValueChange = { v -> onUpdateWizard { it.copy(cpuModel = v) } },
                                        label = { Text(stringResource(R.string.wizard_cpu_label)) },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }

                    else -> {
                        item {
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ReviewRow("VM Name", wizard.vmName)
                                    ReviewRow("Profile", selectedProfile.displayName)
                                    ReviewRow("Architecture", wizard.arch.displayLabel)
                                    ReviewRow("Machine / CPU", "${wizard.machineType} / ${wizard.cpuModel}")
                                    ReviewRow("RAM / Cores", "${wizard.ramMb} MB / ${wizard.cpuCores} cores")
                                    ReviewRow("Disk", "${wizard.diskSizeGb} GB qcow2 (${wizard.diskInterface})")
                                    ReviewRow("Video / Audio / NIC", "${wizard.videoDevice} / ${wizard.audioDevice} / ${wizard.networkDevice}")
                                    ReviewRow("Firmware", wizard.firmware.label)
                                    ReviewRow("ISO", wizard.isoDisplayName ?: "None attached")
                                    if (wizard.floppyDisplayName != null) {
                                        ReviewRow("Boot Floppy", wizard.floppyDisplayName)
                                    }
                                    if (wizard.tpmEnabled) {
                                        ReviewRow("Virtual TPM 2.0", "Enabled (requires libswtpm.so)")
                                    }
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "Note: Creating the VM saves the configuration and runs qemu-img to create the qcow2 disk. If libqemu-img.so is not yet bundled in jniLibs/arm64-v8a/, the exact missing-binary error will be logged.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
private fun IsoReportCard(report: IsoInspectionReport) {
    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            1.dp,
            when {
                report.hasErrors -> StatusError
                report.hasWarnings -> StatusWarn
                else -> StatusOk
            }
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "ISO Inspection Report",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            ReviewRow("Detected OS", report.detectedOsLabel)
            ReviewRow("Detected Arch", report.detectedArch)
            ReviewRow("Actual Size", IsoInspector.formatBytes(report.actualSizeBytes))
            report.expectedSizeBytes?.let {
                ReviewRow("Descriptor Size", IsoInspector.formatBytes(it))
            }
            if (report.foundOsMarkers.isNotEmpty()) {
                ReviewRow("Markers", report.foundOsMarkers.joinToString())
            }
            if (report.foundBootFiles.isNotEmpty()) {
                ReviewRow("Boot Files", report.foundBootFiles.joinToString())
            }
            report.computedSha256?.let {
                Text(
                    text = "SHA-256: $it",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(4.dp))
            report.findings.forEach { finding ->
                val icon = when (finding.severity) {
                    FindingSeverity.OK -> Icons.Rounded.CheckCircle
                    FindingSeverity.WARNING -> Icons.Rounded.WarningAmber
                    FindingSeverity.ERROR -> Icons.Rounded.ErrorOutline
                }
                val color = when (finding.severity) {
                    FindingSeverity.OK -> StatusOk
                    FindingSeverity.WARNING -> StatusWarn
                    FindingSeverity.ERROR -> StatusError
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(finding.title, style = MaterialTheme.typography.labelLarge, color = color)
                        Text(finding.reason, style = MaterialTheme.typography.bodyMedium)
                        if (finding.severity != FindingSeverity.OK) {
                            Text(
                                text = "Fix: ${finding.fix}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun WarningBox(text: String) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isDark) StatusWarnBgDark else StatusWarnBgLight,
        border = BorderStroke(1.dp, StatusWarn.copy(alpha = 0.5f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp)
        )
    }
}

@Composable
private fun ErrorBox(text: String) {
    val isDark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = if (isDark) StatusErrorBgDark else StatusErrorBgLight,
        border = BorderStroke(1.dp, StatusError.copy(alpha = 0.5f))
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = StatusError,
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp)
        )
    }
}

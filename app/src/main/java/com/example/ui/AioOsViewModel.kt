package com.example.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.AioOsApplication
import com.example.data.AppPreferences
import com.example.data.LogEntryEntity
import com.example.data.SnapshotEntity
import com.example.data.VmEntity
import com.example.export.ExportUtils
import com.example.iso.IsoInspectionReport
import com.example.iso.IsoInspector
import com.example.model.BootMode
import com.example.model.FirmwareType
import com.example.model.VmArch
import com.example.model.WindowsProfiles
import com.example.vm.HostDiagnostics
import com.example.vm.NativeRuntimeProbe
import com.example.vm.VmRuntimeStatus
import com.example.BuildConfig
import com.example.update.AppReleaseInfo
import com.example.update.AppUpdater
import com.example.update.UpdateCheckResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class UpdateUiState(
    val checking: Boolean = false,
    val availableRelease: AppReleaseInfo? = null,
    val downloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val statusMessage: String? = null
)

data class WizardState(
    val selectedProfileId: String = "win98",
    val vmName: String = "Windows 98",
    val arch: VmArch = VmArch.I386,
    val machineType: String = "pc",
    val cpuModel: String = "pentium2",
    val ramMb: Int = 128,
    val cpuCores: Int = 1,
    val diskSizeGb: Int = 4,
    val diskInterface: String = "ide",
    val networkDevice: String = "rtl8139",
    val videoDevice: String = "cirrus",
    val audioDevice: String = "sb16",
    val firmware: FirmwareType = FirmwareType.BIOS,
    val tpmEnabled: Boolean = false,
    val isoUri: Uri? = null,
    val isoDisplayName: String? = null,
    val floppyUri: Uri? = null,
    val floppyDisplayName: String? = null,
    val expectedSha256: String = "",
    val isInspecting: Boolean = false,
    val hashProgress: Float = 0f,
    val report: IsoInspectionReport? = null,
    val manualOsOverride: Boolean = false,
    val creating: Boolean = false,
    val statusMessage: String? = null
)

class AioOsViewModel(private val app: AioOsApplication) : AndroidViewModel(app) {
    private val container = app.container
    private val repo = container.vmRepository
    private val prefsRepo = container.preferencesRepository
    private val session = container.sessionManager

    val vms: StateFlow<List<VmEntity>> = repo.allVms
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val logs: StateFlow<List<LogEntryEntity>> = repo.recentLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val preferences: StateFlow<AppPreferences> = prefsRepo.preferences
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AppPreferences())

    val runtimeStatus: StateFlow<VmRuntimeStatus> = session.status
    val liveOutput: StateFlow<List<String>> = session.liveOutput

    private val _diagnostics = MutableStateFlow(NativeRuntimeProbe.inspect(app))
    val diagnostics: StateFlow<HostDiagnostics> = _diagnostics.asStateFlow()

    private val _wizard = MutableStateFlow(WizardState())
    val wizard: StateFlow<WizardState> = _wizard.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _updateState = MutableStateFlow(UpdateUiState())
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    init {
        viewModelScope.launch {
            repo.log(
                "INFO",
                "Host",
                "AIO OS initialized on ${_diagnostics.value.deviceModel} (Android ${_diagnostics.value.androidVersion}, ABIs=${_diagnostics.value.supportedAbis.joinToString()})"
            )
            val missingCount = _diagnostics.value.binaries.count { !it.exists }
            if (missingCount > 0) {
                repo.log(
                    "WARN",
                    "QEMU",
                    "$missingCount native binary(s) missing in ${_diagnostics.value.nativeLibraryDir}. Run scripts/build_qemu_android.sh locally."
                )
            }
            val savedPrefs = prefsRepo.preferences.first()
            if (savedPrefs.autoCheckUpdates && savedPrefs.updateRepo.isNotBlank()) {
                checkForUpdates(manual = false)
            }
        }
    }

    fun clearBanner() {
        _bannerMessage.value = null
    }

    fun refreshDiagnostics() {
        _diagnostics.value = NativeRuntimeProbe.inspect(app)
    }

    fun observeVm(id: Long): Flow<VmEntity?> = repo.observeVm(id)
    fun observeSnapshots(vmId: Long): Flow<List<SnapshotEntity>> = repo.observeSnapshots(vmId)

    fun selectWizardProfile(profileId: String, manualOverride: Boolean = false) {
        val p = WindowsProfiles.byId(profileId)
        val diag = _diagnostics.value
        val safeRam = diag.recommendedRamMb(p.defaultRamMb, p.minRamMb, p.maxRamMb)
        _wizard.value = _wizard.value.copy(
            selectedProfileId = p.id,
            vmName = p.displayName,
            arch = p.arch,
            machineType = p.machineType,
            cpuModel = p.cpuModel,
            ramMb = safeRam,
            cpuCores = p.defaultCores.coerceAtMost(diag.cpuCores.coerceAtLeast(1)),
            diskSizeGb = p.defaultDiskGb,
            diskInterface = p.diskInterface,
            networkDevice = p.networkDevice,
            videoDevice = p.videoDevice,
            audioDevice = p.audioDevice,
            firmware = p.firmware,
            tpmEnabled = p.requiresTpm,
            manualOsOverride = manualOverride
        )
    }

    fun updateWizard(transform: (WizardState) -> WizardState) {
        _wizard.value = transform(_wizard.value)
    }

    fun resetWizard() {
        _wizard.value = WizardState()
        selectWizardProfile("win98")
    }

    fun onIsoPicked(uri: Uri) {
        runCatching {
            app.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        _wizard.value = _wizard.value.copy(
            isoUri = uri,
            isInspecting = true,
            hashProgress = 0f,
            report = null,
            statusMessage = null
        )
        viewModelScope.launch {
            val report = IsoInspector.inspectUri(
                context = app,
                uri = uri,
                expectedSha256 = _wizard.value.expectedSha256.takeIf { it.isNotBlank() },
                computeSha256 = false
            )
            repo.log(
                if (report.hasErrors) "ERROR" else if (report.hasWarnings) "WARN" else "INFO",
                "ISO",
                "Checked ${report.displayName}: ${report.detectedOsLabel} (${report.summaryStatus})"
            )
            _wizard.value = _wizard.value.copy(
                isoDisplayName = report.displayName,
                isInspecting = false,
                report = report
            )
            if (!_wizard.value.manualOsOverride && report.detectedProfileId != null) {
                selectWizardProfile(report.detectedProfileId, manualOverride = false)
            }
        }
    }

    fun verifyIsoSha256() {
        val uri = _wizard.value.isoUri ?: return
        _wizard.value = _wizard.value.copy(isInspecting = true, hashProgress = 0f)
        viewModelScope.launch {
            val report = IsoInspector.inspectUri(
                context = app,
                uri = uri,
                expectedSha256 = _wizard.value.expectedSha256.takeIf { it.isNotBlank() },
                computeSha256 = true,
                onHashProgress = { p -> _wizard.value = _wizard.value.copy(hashProgress = p) }
            )
            _wizard.value = _wizard.value.copy(
                isInspecting = false,
                hashProgress = 1f,
                report = report
            )
            repo.log(
                if (report.sha256Matches == false) "ERROR" else "INFO",
                "SHA256",
                "${report.displayName}: ${report.computedSha256}"
            )
        }
    }

    fun onFloppyPicked(uri: Uri, name: String) {
        runCatching {
            app.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        _wizard.value = _wizard.value.copy(floppyUri = uri, floppyDisplayName = name)
    }

    fun createVmFromWizard(onCreated: (Long) -> Unit) {
        val w = _wizard.value
        val slug = "${w.selectedProfileId}_${System.currentTimeMillis()}"
        val diskPath = session.diskFileFor(slug).absolutePath
        _wizard.value = w.copy(creating = true, statusMessage = null)

        viewModelScope.launch {
            val entity = VmEntity(
                name = w.vmName.ifBlank { WindowsProfiles.byId(w.selectedProfileId).displayName },
                profileId = w.selectedProfileId,
                archName = w.arch.name,
                machineType = w.machineType,
                cpuModel = w.cpuModel,
                ramMb = w.ramMb,
                cpuCores = w.cpuCores,
                diskSizeGb = w.diskSizeGb,
                diskPath = diskPath,
                diskCreated = false,
                diskInterface = w.diskInterface,
                networkDevice = w.networkDevice,
                videoDevice = w.videoDevice,
                audioDevice = w.audioDevice,
                firmware = w.firmware.name,
                tpmEnabled = w.tpmEnabled,
                isoUri = w.isoUri?.toString(),
                isoDisplayName = w.isoDisplayName,
                isoSizeBytes = w.report?.actualSizeBytes ?: 0L,
                isoSha256 = w.report?.computedSha256,
                isoStatus = w.report?.summaryStatus ?: "UNCHECKED",
                floppyUri = w.floppyUri?.toString(),
                floppyDisplayName = w.floppyDisplayName,
                bootMode = if (w.floppyUri != null && w.selectedProfileId == "win95") {
                    BootMode.FLOPPY.name
                } else {
                    BootMode.INSTALLER.name
                },
                vncPort = preferences.value.baseVncPort
            )
            val newId = repo.createVm(entity)
            val savedVm = entity.copy(id = newId)
            val diskResult = session.createDiskImage(savedVm)
            val msg = if (diskResult.isSuccess) {
                "VM created with ${w.diskSizeGb} GB qcow2 disk."
            } else {
                "VM saved. qcow2 disk creation deferred: ${diskResult.exceptionOrNull()?.message}"
            }
            _wizard.value = _wizard.value.copy(creating = false, statusMessage = msg)
            _bannerMessage.value = msg
            onCreated(newId)
        }
    }

    fun startVm(vm: VmEntity) {
        viewModelScope.launch {
            session.startVm(vm, preferences.value)
        }
    }

    fun stopVm() {
        viewModelScope.launch {
            session.stopActiveVm()
        }
    }

    fun shutdownVm(vm: VmEntity) {
        viewModelScope.launch {
            session.sendAcpiShutdown(vm)
        }
    }

    fun toggleBootMode(vm: VmEntity) {
        val next = when (vm.bootMode) {
            BootMode.INSTALLER.name -> BootMode.DISK.name
            else -> BootMode.INSTALLER.name
        }
        viewModelScope.launch {
            repo.updateVm(vm.copy(bootMode = next))
            repo.log("INFO", "VM", "${vm.name} boot order switched to $next", vm.id)
        }
    }

    fun createSnapshot(vm: VmEntity, name: String) {
        viewModelScope.launch {
            repo.addSnapshot(
                SnapshotEntity(
                    vmId = vm.id,
                    name = name.ifBlank { "Snapshot ${System.currentTimeMillis() % 10000}" },
                    description = "Recorded qcow2 snapshot tag (${vm.diskSizeGb} GB disk, ${vm.ramMb} MB RAM)"
                )
            )
            repo.log("INFO", "Snapshot", "Saved snapshot '$name' metadata for ${vm.name}", vm.id)
            _bannerMessage.value = "Snapshot '$name' saved."
        }
    }

    fun deleteVm(vm: VmEntity) {
        viewModelScope.launch {
            if (session.status.value is VmRuntimeStatus.Running &&
                (session.status.value as VmRuntimeStatus.Running).vmId == vm.id
            ) {
                session.stopActiveVm()
            }
            repo.deleteVm(vm)
            repo.log("INFO", "VM", "Deleted VM ${vm.name}")
        }
    }

    fun setLanguage(code: String) {
        viewModelScope.launch { prefsRepo.setLanguage(code) }
    }

    fun setThemeMode(mode: String) {
        viewModelScope.launch { prefsRepo.setThemeMode(mode) }
    }

    fun setAudioEnabled(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAudioEnabled(enabled) }
    }

    fun setNetworkingEnabled(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setNetworkingEnabled(enabled) }
    }

    fun setKeepScreenOn(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setKeepScreenOn(enabled) }
    }

    fun setPreferKvm(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setPreferKvm(enabled) }
    }

    fun setVncFit(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setVncFit(enabled) }
    }

    fun setUpdateRepo(repoSlug: String) {
        viewModelScope.launch {
            prefsRepo.setUpdateRepo(repoSlug)
            _bannerMessage.value = if (repoSlug.isBlank()) {
                "Update repository cleared."
            } else {
                "Saved update repo: ${repoSlug.trim()}"
            }
        }
    }

    fun setAutoCheckUpdates(enabled: Boolean) {
        viewModelScope.launch { prefsRepo.setAutoCheckUpdates(enabled) }
    }

    fun checkForUpdates(manual: Boolean = true) {
        if (_updateState.value.checking || _updateState.value.downloading) return
        viewModelScope.launch {
            val savedRepo = prefsRepo.preferences.first().updateRepo
            _updateState.value = _updateState.value.copy(checking = true, statusMessage = null)
            val result = AppUpdater.checkLatestRelease(savedRepo, BuildConfig.VERSION_NAME)
            when (result) {
                is UpdateCheckResult.UpdateAvailable -> {
                    _updateState.value = UpdateUiState(
                        checking = false,
                        availableRelease = result.release,
                        statusMessage = "Update ${result.release.tagName} available."
                    )
                    repo.log("INFO", "Update", "Found update ${result.release.tagName} (${result.release.apkName})")
                }
                is UpdateCheckResult.UpToDate -> {
                    val msg = "App is up to date (${result.currentVersion})."
                    _updateState.value = UpdateUiState(checking = false, statusMessage = msg)
                    if (manual) _bannerMessage.value = msg
                }
                is UpdateCheckResult.NotConfigured -> {
                    _updateState.value = UpdateUiState(checking = false, statusMessage = result.message)
                    if (manual) _bannerMessage.value = result.message
                }
                is UpdateCheckResult.Error -> {
                    _updateState.value = UpdateUiState(checking = false, statusMessage = result.message)
                    repo.log("WARN", "Update", result.message)
                    if (manual) _bannerMessage.value = result.message
                }
            }
        }
    }

    fun downloadAndInstallUpdate() {
        val release = _updateState.value.availableRelease ?: return
        if (_updateState.value.downloading) return
        viewModelScope.launch {
            _updateState.value = _updateState.value.copy(
                downloading = true,
                downloadProgress = 0f,
                statusMessage = "Downloading ${release.apkName}…"
            )
            val res = AppUpdater.downloadApk(app, release) { pct ->
                _updateState.value = _updateState.value.copy(downloadProgress = pct)
            }
            if (res.isSuccess) {
                val apkFile = res.getOrNull()!!
                val started = runCatching { AppUpdater.launchApkInstaller(app, apkFile) }
                if (started.isSuccess) {
                    val msg = if (started.getOrNull() == true) {
                        "Installer opened for ${release.tagName}."
                    } else {
                        "Enable 'Install unknown apps' for AIO OS, then tap Update again."
                    }
                    _updateState.value = UpdateUiState(
                        availableRelease = if (started.getOrNull() == true) null else release,
                        statusMessage = msg
                    )
                    _bannerMessage.value = msg
                } else {
                    val err = "Could not launch installer: ${started.exceptionOrNull()?.message}"
                    _updateState.value = _updateState.value.copy(downloading = false, statusMessage = err)
                    _bannerMessage.value = err
                }
            } else {
                val err = res.exceptionOrNull()?.message ?: "Update download failed."
                _updateState.value = _updateState.value.copy(downloading = false, statusMessage = err)
                repo.log("ERROR", "Update", err)
                _bannerMessage.value = err
            }
        }
    }

    fun dismissUpdateDialog() {
        if (!_updateState.value.downloading) {
            _updateState.value = _updateState.value.copy(availableRelease = null)
        }
    }

    fun exportSourceZip() {
        viewModelScope.launch {
            val res = ExportUtils.exportSourceZipToDownloads(app)
            if (res.isSuccess) {
                val path = res.getOrNull() ?: "Downloads/AIO_OS_src.zip"
                repo.log("INFO", "Export", "Saved source archive to $path")
                _bannerMessage.value = "Saved $path"
            } else {
                val err = res.exceptionOrNull()?.message ?: "Export failed"
                repo.log("ERROR", "Export", "Source zip export failed: $err")
                _bannerMessage.value = "Export failed: $err"
            }
        }
    }

    fun exportLogs() {
        viewModelScope.launch {
            val all = repo.getAllLogsChronological()
            val res = ExportUtils.exportLogsToDownloads(app, all)
            if (res.isSuccess) {
                val path = res.getOrNull() ?: "Downloads/aio_os_logs.txt"
                _bannerMessage.value = "Exported log to $path"
            } else {
                _bannerMessage.value = "Log export failed: ${res.exceptionOrNull()?.message}"
            }
        }
    }

    fun clearLogs() {
        viewModelScope.launch { repo.clearLogs() }
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = (this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as Application)
                    as AioOsApplication
                AioOsViewModel(app)
            }
        }
    }
}

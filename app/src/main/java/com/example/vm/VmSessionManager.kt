package com.example.vm

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.example.data.AppPreferences
import com.example.data.VmEntity
import com.example.data.VmRepository
import com.example.model.FirmwareType
import com.example.model.VmArch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.Socket

sealed class VmRuntimeStatus {
    data object Idle : VmRuntimeStatus()
    data class Starting(val vmId: Long, val commandPreview: String) : VmRuntimeStatus()
    data class Running(val vmId: Long, val vncPort: Int, val commandPreview: String) : VmRuntimeStatus()
    data class Error(
        val vmId: Long,
        val title: String,
        val detail: String,
        val commandPreview: String
    ) : VmRuntimeStatus()
}

class VmSessionManager(
    private val context: Context,
    private val repository: VmRepository
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow<VmRuntimeStatus>(VmRuntimeStatus.Idle)
    val status: StateFlow<VmRuntimeStatus> = _status.asStateFlow()

    private val _liveOutput = MutableStateFlow<List<String>>(emptyList())
    val liveOutput: StateFlow<List<String>> = _liveOutput.asStateFlow()

    private var activeProcess: Process? = null
    private var activeVmId: Long? = null

    fun diskFileFor(vmIdOrSlug: String): File {
        val dir = File(context.filesDir, "disks").apply { mkdirs() }
        return File(dir, "$vmIdOrSlug.qcow2")
    }

    suspend fun createDiskImage(vm: VmEntity): Result<String> = withContext(Dispatchers.IO) {
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val qemuImg = QemuCommandBuilder.qemuImgBinary(nativeDir)
        val cmd = QemuCommandBuilder.buildCreateDiskCommand(nativeDir, vm.diskPath, vm.diskSizeGb)
        appendOutput("$ ${cmd.joinToString(" ")}")

        if (!qemuImg.exists() || !qemuImg.canExecute()) {
            val err = "Missing executable: ${qemuImg.absolutePath}. " +
                "Android 10+ requires native QEMU binaries packaged in jniLibs/arm64-v8a/."
            repository.log("ERROR", "qemu-img", err, vm.id)
            appendOutput("ERROR: $err")
            return@withContext Result.failure(IllegalStateException(err))
        }

        return@withContext try {
            File(vm.diskPath).parentFile?.mkdirs()
            val proc = ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .apply { configureQemuEnv(environment(), nativeDir) }
                .start()
            val out = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            if (out.isNotBlank()) appendOutput(out.trim())
            if (code == 0) {
                repository.updateVm(vm.copy(diskCreated = true))
                repository.log("INFO", "qemu-img", "Created ${vm.diskSizeGb} GB qcow2 disk: ${vm.diskPath}", vm.id)
                Result.success(out.ifBlank { "Created ${vm.diskSizeGb} GB qcow2 image." })
            } else {
                val err = "qemu-img exited with code $code: $out"
                repository.log("ERROR", "qemu-img", err, vm.id)
                Result.failure(RuntimeException(err))
            }
        } catch (t: Throwable) {
            val err = "Failed to execute qemu-img: ${t.message}"
            repository.log("ERROR", "qemu-img", err, vm.id)
            appendOutput("ERROR: $err")
            Result.failure(t)
        }
    }

    suspend fun startVm(vm: VmEntity, prefs: AppPreferences) = withContext(Dispatchers.IO) {
        stopActiveVm()
        var effectiveVm = vm
        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val diagnostics = NativeRuntimeProbe.inspect(context)
        val arch = VmArch.entries.firstOrNull { it.name == effectiveVm.archName } ?: VmArch.X86_64
        val binary = QemuCommandBuilder.binaryForArch(nativeDir, arch)
        val firmwareDir = File(context.filesDir, "firmware")

        // Build preview command first without touching disk/media
        val previewCmd = QemuCommandBuilder.buildVmCommand(
            nativeLibraryDir = nativeDir,
            firmwareDir = firmwareDir,
            vm = effectiveVm,
            prefs = prefs,
            kvmAccessible = diagnostics.kvmAccessible,
            resolvedIsoPath = effectiveVm.isoDisplayName ?: effectiveVm.isoUri,
            resolvedFloppyPath = effectiveVm.floppyDisplayName ?: effectiveVm.floppyUri
        )
        val previewStr = previewCmd.joinToString(" ")
        _liveOutput.value = emptyList()
        appendOutput("Preparing ${effectiveVm.name} (${arch.displayLabel})...")
        _status.value = VmRuntimeStatus.Starting(effectiveVm.id, previewStr)
        repository.updateVmState(effectiveVm.id, "STARTING", null)
        repository.log("INFO", "VM", "Starting ${effectiveVm.name} (${arch.displayLabel})", effectiveVm.id)

        // Preflight check against nativeLibraryDir
        if (!binary.exists()) {
            val detail = "Binary not found at ${binary.absolutePath}\n\n" +
                "This APK requires cross-compiled GPLv2 QEMU binaries in " +
                "app/src/main/jniLibs/arm64-v8a/."
            handleError(effectiveVm.id, "QEMU binary missing (${arch.qemuBinaryName})", detail, previewStr)
            return@withContext
        }

        if (!binary.canExecute()) {
            val detail = "Binary exists at ${binary.absolutePath} but is not executable (EACCES). " +
                "Verify useLegacyPackaging = true and android:extractNativeLibs=\"true\"."
            handleError(effectiveVm.id, "QEMU binary not executable", detail, previewStr)
            return@withContext
        }

        // Extract bundled firmware ROMs + keymaps recursively if missing
        appendOutput("Checking bundled QEMU firmware & keymaps...")
        extractBundledFirmware(firmwareDir)

        // Auto-create virtual qcow2 disk for VMs created before libqemu-img.so was bundled
        val diskFile = File(effectiveVm.diskPath)
        if (!effectiveVm.diskCreated || !diskFile.exists() || diskFile.length() == 0L) {
            appendOutput("Virtual disk missing; creating ${effectiveVm.diskSizeGb} GB qcow2 image...")
            val diskResult = createDiskImage(effectiveVm)
            if (diskResult.isFailure) {
                val errMsg = diskResult.exceptionOrNull()?.message ?: "Failed to create qcow2 disk."
                handleError(effectiveVm.id, "Virtual disk creation failed", errMsg, previewStr)
                return@withContext
            }
            effectiveVm = effectiveVm.copy(diskCreated = true)
        }

        // Prepare per-VM writable UEFI NVRAM variables file
        val uefiVarsFile = if (effectiveVm.firmware == FirmwareType.UEFI.name) {
            prepareUefiVarsFile(effectiveVm.id, arch, firmwareDir)
        } else {
            null
        }

        // Stage SAF content:// media into internal storage so QEMU can read it reliably
        // (Android ProcessBuilder closes inherited /proc/self/fd/N handles via O_CLOEXEC).
        val isoPath = effectiveVm.isoUri?.let { uriStr ->
            val stageRes = stageMediaToInternalFile(
                uriString = uriStr,
                displayName = effectiveVm.isoDisplayName ?: "installer.iso",
                fallbackSizeBytes = effectiveVm.isoSizeBytes,
                vmId = effectiveVm.id,
                kind = "iso"
            )
            if (stageRes.isFailure) {
                val err = stageRes.exceptionOrNull()?.message ?: "Could not access selected ISO file."
                handleError(effectiveVm.id, "Failed to prepare ISO image", err, previewStr)
                return@withContext
            }
            stageRes.getOrNull()
        }

        val floppyPath = effectiveVm.floppyUri?.let { uriStr ->
            val stageRes = stageMediaToInternalFile(
                uriString = uriStr,
                displayName = effectiveVm.floppyDisplayName ?: "boot.img",
                fallbackSizeBytes = -1L,
                vmId = effectiveVm.id,
                kind = "floppy"
            )
            if (stageRes.isFailure) {
                val err = stageRes.exceptionOrNull()?.message ?: "Could not access selected floppy image."
                handleError(effectiveVm.id, "Failed to prepare boot floppy", err, previewStr)
                return@withContext
            }
            stageRes.getOrNull()
        }

        val cmd = QemuCommandBuilder.buildVmCommand(
            nativeLibraryDir = nativeDir,
            firmwareDir = firmwareDir,
            vm = effectiveVm,
            prefs = prefs,
            kvmAccessible = diagnostics.kvmAccessible,
            resolvedIsoPath = isoPath,
            resolvedFloppyPath = floppyPath,
            uefiVarsFile = uefiVarsFile
        )
        val cmdStr = cmd.joinToString(" ")
        appendOutput("$ $cmdStr")

        // Start Foreground Service
        val svcIntent = Intent(context, VmForegroundService::class.java).apply {
            action = VmForegroundService.ACTION_START
            putExtra(VmForegroundService.EXTRA_VM_NAME, effectiveVm.name)
            putExtra(VmForegroundService.EXTRA_VM_ID, effectiveVm.id)
        }
        runCatching { context.startForegroundService(svcIntent) }

        scope.launch {
            try {
                val proc = ProcessBuilder(cmd)
                    .redirectErrorStream(true)
                    .apply { configureQemuEnv(environment(), nativeDir) }
                    .start()
                activeProcess = proc
                activeVmId = effectiveVm.id
                repository.updateVm(
                    effectiveVm.copy(
                        state = "RUNNING",
                        lastError = null,
                        lastBootAt = System.currentTimeMillis()
                    )
                )
                _status.value = VmRuntimeStatus.Running(effectiveVm.id, effectiveVm.vncPort, cmdStr)

                BufferedReader(InputStreamReader(proc.inputStream)).use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        val safeLine = line ?: continue
                        appendOutput(safeLine)
                        repository.log("QEMU", effectiveVm.name, safeLine, effectiveVm.id)
                    }
                }

                val exitCode = proc.waitFor()
                appendOutput("QEMU exited with code $exitCode")
                repository.log(if (exitCode == 0) "INFO" else "WARN", "VM", "Exited with code $exitCode", effectiveVm.id)
                if (exitCode != 0 && _status.value is VmRuntimeStatus.Running) {
                    val lastLines = _liveOutput.value.takeLast(8).joinToString("\n")
                    handleError(
                        effectiveVm.id,
                        "QEMU exited (code $exitCode)",
                        lastLines.ifBlank { "Check Logs screen for stderr output." },
                        cmdStr
                    )
                } else {
                    repository.updateVmState(effectiveVm.id, "STOPPED", null)
                    _status.value = VmRuntimeStatus.Idle
                }
            } catch (t: Throwable) {
                handleError(
                    effectiveVm.id,
                    "Launch failed: ${t.javaClass.simpleName}",
                    t.message ?: "Unknown process execution error.",
                    cmdStr
                )
            } finally {
                activeProcess = null
                activeVmId = null
                stopService()
            }
        }
    }

    suspend fun sendAcpiShutdown(vm: VmEntity) = withContext(Dispatchers.IO) {
        val qmpPort = (vm.vncPort + 100).coerceAtMost(65000)
        runCatching {
            Socket("127.0.0.1", qmpPort).use { socket ->
                socket.soTimeout = 1500
                val out = socket.getOutputStream()
                out.write("{\"execute\":\"qmp_capabilities\"}\r\n".toByteArray())
                out.write("{\"execute\":\"system_powerdown\"}\r\n".toByteArray())
                out.flush()
            }
            repository.log("INFO", "QMP", "Sent ACPI system_powerdown to port $qmpPort", vm.id)
        }.onFailure {
            repository.log("WARN", "QMP", "ACPI powerdown unavailable (${it.message}); stopping process.", vm.id)
            stopActiveVm()
        }
    }

    suspend fun stopActiveVm() = withContext(Dispatchers.IO) {
        val vmId = activeVmId
        activeProcess?.destroy()
        activeProcess = null
        activeVmId = null
        if (vmId != null) {
            repository.updateVmState(vmId, "STOPPED", null)
        }
        _status.value = VmRuntimeStatus.Idle
        stopService()
    }

    private fun configureQemuEnv(env: MutableMap<String, String>, nativeDir: String) {
        env["LD_LIBRARY_PATH"] = nativeDir
        env["HOME"] = context.filesDir.absolutePath
        env["TMPDIR"] = context.cacheDir.absolutePath
        env["XDG_CACHE_HOME"] = context.cacheDir.absolutePath
    }

    private fun stopService() {
        val intent = Intent(context, VmForegroundService::class.java).apply {
            action = VmForegroundService.ACTION_STOP
        }
        runCatching { context.stopService(intent) }
    }

    private suspend fun handleError(vmId: Long, title: String, detail: String, cmd: String) {
        appendOutput("ERROR: $title")
        repository.log("ERROR", "VM", "$title: $detail", vmId)
        repository.updateVmState(vmId, "ERROR", title)
        _status.value = VmRuntimeStatus.Error(vmId, title, detail, cmd)
        stopService()
    }

    private fun stageMediaToInternalFile(
        uriString: String,
        displayName: String,
        fallbackSizeBytes: Long,
        vmId: Long,
        kind: String
    ): Result<String> {
        return runCatching {
            val uri = Uri.parse(uriString)
            if (uri.scheme == "file") {
                val path = uri.path ?: error("Invalid file:// URI path.")
                val f = File(path)
                if (!f.exists() || !f.canRead()) {
                    error("File is missing or unreadable: $path")
                }
                return@runCatching f.absolutePath
            }

            val expectedSize = queryContentSize(uri).takeIf { it > 0L }
                ?: fallbackSizeBytes.takeIf { it > 0L }
                ?: -1L

            val sanitized = displayName
                .replace(Regex("[^A-Za-z0-9._-]"), "_")
                .take(80)
                .ifBlank { "${kind}.bin" }
            val mediaDir = File(context.filesDir, "media/vm_$vmId").apply { mkdirs() }
            val target = File(mediaDir, "${kind}_$sanitized")
            val partFile = File(mediaDir, "${kind}_$sanitized.part")

            if (expectedSize > 0L && target.exists() && target.length() == expectedSize) {
                appendOutput("Using staged $kind: ${target.name} (${formatBytes(expectedSize)})")
                return@runCatching target.absolutePath
            }

            val stat = StatFs(context.filesDir.absolutePath)
            val available = stat.availableBytes
            val reserveBytes = 512L * 1024L * 1024L
            val requiredBytes = if (expectedSize > 0L) expectedSize + reserveBytes else reserveBytes
            if (available < requiredBytes) {
                error(
                    "Insufficient internal storage to stage $displayName. " +
                        "Available: ${formatBytes(available)}, needed: ${formatBytes(requiredBytes)} " +
                        "(includes 512 MB safety reserve)."
                )
            }

            if (partFile.exists()) partFile.delete()
            appendOutput(
                "Staging $kind to app storage: $displayName" +
                    if (expectedSize > 0L) " (${formatBytes(expectedSize)})" else ""
            )

            try {
                val input = context.contentResolver.openInputStream(uri)
                    ?: error("Cannot open selected $kind URI. Please re-select the file.")
                input.use { src ->
                    partFile.outputStream().buffered(1024 * 1024).use { dst ->
                        val buffer = ByteArray(1024 * 1024)
                        var copied = 0L
                        var lastPctBucket = -1
                        var lastUnboundedMb = 0L
                        while (true) {
                            val read = src.read(buffer)
                            if (read <= 0) break
                            dst.write(buffer, 0, read)
                            copied += read
                            if (expectedSize > 0L) {
                                val pct = ((copied * 100L) / expectedSize).toInt().coerceIn(0, 100)
                                val bucket = pct / 10
                                if (bucket > lastPctBucket) {
                                    lastPctBucket = bucket
                                    appendOutput(
                                        "Staging $kind: $pct% (${formatBytes(copied)} / ${formatBytes(expectedSize)})"
                                    )
                                }
                            } else {
                                val mb = copied / (1024L * 1024L)
                                if (mb - lastUnboundedMb >= 128L) {
                                    lastUnboundedMb = mb
                                    if (StatFs(context.filesDir.absolutePath).availableBytes < 256L * 1024L * 1024L) {
                                        error("Ran low on internal storage while staging $displayName.")
                                    }
                                    appendOutput("Staging $kind: ${formatBytes(copied)} copied...")
                                }
                            }
                        }
                        dst.flush()
                    }
                }
                if (target.exists()) target.delete()
                if (!partFile.renameTo(target)) {
                    error("Failed to finalize staged file: ${target.absolutePath}")
                }
                appendOutput("Staged $kind ready: ${target.name} (${formatBytes(target.length())})")
                target.absolutePath
            } catch (t: Throwable) {
                if (partFile.exists()) partFile.delete()
                throw t
            }
        }
    }

    private fun queryContentSize(uri: Uri): Long {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c ->
                val idx = c.getColumnIndex(OpenableColumns.SIZE)
                if (idx >= 0 && c.moveToFirst() && !c.isNull(idx)) c.getLong(idx) else -1L
            } ?: -1L
        }.getOrDefault(-1L)
    }

    private fun prepareUefiVarsFile(vmId: Long, arch: VmArch, firmwareDir: File): File? {
        val templateName = if (arch == VmArch.AARCH64) "edk2-arm-vars.fd" else "edk2-i386-vars.fd"
        val template = File(firmwareDir, templateName)
        if (!template.exists() || template.length() == 0L) return null
        val dir = File(context.filesDir, "uefi").apply { mkdirs() }
        val varsFile = File(dir, "vm_${vmId}_vars.fd")
        if (!varsFile.exists() || varsFile.length() == 0L) {
            runCatching { template.copyTo(varsFile, overwrite = true) }.getOrNull()
        }
        return varsFile.takeIf { it.exists() && it.length() > 0L }
    }

    private fun extractBundledFirmware(firmwareDir: File) {
        runCatching {
            extractAssetTree("firmware", firmwareDir)
        }
    }

    private fun extractAssetTree(assetPath: String, targetDir: File) {
        val children = context.assets.list(assetPath) ?: return
        if (children.isEmpty()) return
        targetDir.mkdirs()
        children.forEach { name ->
            val childAssetPath = "$assetPath/$name"
            val childTarget = File(targetDir, name)
            val grandChildren = context.assets.list(childAssetPath)
            if (!grandChildren.isNullOrEmpty()) {
                extractAssetTree(childAssetPath, childTarget)
            } else if (!childTarget.exists() || childTarget.length() == 0L) {
                context.assets.open(childAssetPath).use { input ->
                    childTarget.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
            }
        }
    }

    private fun formatBytes(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        if (gb >= 1.0) return String.format(java.util.Locale.US, "%.2f GB", gb)
        val mb = bytes / (1024.0 * 1024.0)
        if (mb >= 1.0) return String.format(java.util.Locale.US, "%.1f MB", mb)
        return "${bytes / 1024L} KB"
    }

    private fun appendOutput(line: String) {
        val next = (_liveOutput.value + line).takeLast(200)
        _liveOutput.value = next
    }
}

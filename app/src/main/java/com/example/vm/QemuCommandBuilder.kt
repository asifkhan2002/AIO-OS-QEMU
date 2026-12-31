package com.example.vm

import com.example.data.AppPreferences
import com.example.data.VmEntity
import com.example.model.BootMode
import com.example.model.FirmwareType
import com.example.model.VmArch
import java.io.File

object QemuCommandBuilder {

    fun binaryForArch(nativeLibraryDir: String, arch: VmArch): File =
        File(nativeLibraryDir, arch.qemuBinaryName)

    fun qemuImgBinary(nativeLibraryDir: String): File =
        File(nativeLibraryDir, "libqemu-img.so")

    fun buildCreateDiskCommand(
        nativeLibraryDir: String,
        diskPath: String,
        diskSizeGb: Int
    ): List<String> = listOf(
        qemuImgBinary(nativeLibraryDir).absolutePath,
        "create",
        "-f", "qcow2",
        diskPath,
        "${diskSizeGb}G"
    )

    fun buildSnapshotCreateCommand(
        nativeLibraryDir: String,
        diskPath: String,
        snapshotName: String
    ): List<String> = listOf(
        qemuImgBinary(nativeLibraryDir).absolutePath,
        "snapshot",
        "-c", snapshotName,
        diskPath
    )

    fun buildVmCommand(
        nativeLibraryDir: String,
        firmwareDir: File,
        vm: VmEntity,
        prefs: AppPreferences,
        kvmAccessible: Boolean,
        resolvedIsoPath: String? = null,
        resolvedFloppyPath: String? = null,
        tpmSocketPath: String? = null,
        uefiVarsFile: File? = null
    ): List<String> {
        val arch = VmArch.entries.firstOrNull { it.name == vm.archName } ?: VmArch.X86_64
        val binary = binaryForArch(nativeLibraryDir, arch)
        val cmd = mutableListOf(binary.absolutePath)

        // Machine & Acceleration (keep -accel separate; QEMU 11 rejects thread= on -machine)
        val useKvm = kvmAccessible && prefs.preferKvmIfAvailable &&
            (arch == VmArch.AARCH64)
        val tbSizeMb = when {
            vm.ramMb >= 2048 -> 512
            vm.ramMb >= 512 -> 256
            else -> 128
        }
        val accelSpec = if (useKvm) "kvm" else "tcg,thread=multi,tb-size=$tbSizeMb"
        if (arch == VmArch.AARCH64) {
            cmd += listOf("-machine", "virt")
            cmd += listOf("-accel", accelSpec)
            cmd += listOf("-cpu", if (useKvm) "host" else "cortex-a57")
        } else {
            cmd += listOf("-machine", vm.machineType)
            cmd += listOf("-accel", accelSpec)
            cmd += listOf("-cpu", vm.cpuModel)
        }

        // Memory & SMP
        cmd += listOf("-m", "${vm.ramMb}M")
        cmd += listOf("-smp", "${vm.cpuCores.coerceAtLeast(1)}")

        // Firmware directory (SeaBIOS, VGABIOS, NIC ROMs, keymaps)
        if (firmwareDir.isDirectory && (firmwareDir.listFiles()?.isNotEmpty() == true)) {
            cmd += listOf("-L", firmwareDir.absolutePath)
        }

        // UEFI firmware override if requested and file exists
        if (vm.firmware == FirmwareType.UEFI.name) {
            val edk2Name = if (arch == VmArch.AARCH64) "edk2-aarch64-code.fd" else "edk2-x86_64-code.fd"
            val fallbackName = if (arch == VmArch.AARCH64) "AAVMF_CODE.fd" else "OVMF_CODE.fd"
            val edk2File = File(firmwareDir, edk2Name)
            val fallbackFile = File(firmwareDir, fallbackName)
            when {
                edk2File.exists() -> {
                    cmd += listOf("-drive", "if=pflash,format=raw,readonly=on,file=${edk2File.absolutePath}")
                    if (uefiVarsFile != null && uefiVarsFile.exists()) {
                        cmd += listOf("-drive", "if=pflash,format=raw,file=${uefiVarsFile.absolutePath}")
                    }
                }
                fallbackFile.exists() -> cmd += listOf("-bios", fallbackFile.absolutePath)
            }
        }

        // Storage (writeback + threaded AIO significantly speeds up qcow2 I/O on Android flash)
        val diskIf = if (vm.diskInterface == "sata") "none" else vm.diskInterface
        if (vm.diskInterface == "sata") {
            cmd += listOf("-device", "ahci,id=ahci")
            cmd += listOf("-drive", "id=disk0,file=${vm.diskPath},if=none,format=qcow2,cache=writeback,aio=threads")
            cmd += listOf("-device", "ide-hd,drive=disk0,bus=ahci.0")
        } else {
            cmd += listOf("-drive", "file=${vm.diskPath},if=$diskIf,format=qcow2,media=disk,cache=writeback,aio=threads")
        }

        if (!resolvedIsoPath.isNullOrBlank()) {
            if (vm.diskInterface == "sata") {
                cmd += listOf("-drive", "id=cd0,file=$resolvedIsoPath,if=none,media=cdrom,readonly=on")
                cmd += listOf("-device", "ide-cd,drive=cd0,bus=ahci.1")
            } else {
                cmd += listOf("-cdrom", resolvedIsoPath)
            }
        }

        if (!resolvedFloppyPath.isNullOrBlank()) {
            cmd += listOf("-fda", resolvedFloppyPath)
        }

        // Boot order
        val bootMode = BootMode.entries.firstOrNull { it.name == vm.bootMode } ?: BootMode.INSTALLER
        cmd += listOf("-boot", "order=${bootMode.flag}c,menu=on")

        // Display via local loopback VNC only (never exposed externally)
        val vncDisplayIndex = (vm.vncPort - 5900).coerceIn(0, 99)
        cmd += listOf("-vnc", "127.0.0.1:$vncDisplayIndex")
        if (vm.videoDevice == "ramfb" || (arch == VmArch.AARCH64 && vm.videoDevice == "std")) {
            cmd += listOf("-vga", "none", "-device", "ramfb")
        } else {
            cmd += listOf("-vga", vm.videoDevice)
        }

        // Input devices
        if (arch == VmArch.AARCH64) {
            cmd += listOf("-device", "qemu-xhci")
            cmd += listOf("-device", "usb-kbd")
            cmd += listOf("-device", "usb-tablet")
        } else if (vm.profileId !in listOf("win95", "win98")) {
            cmd += listOf("-usb", "-device", "usb-tablet")
        }

        // Networking (user-mode SLiRP)
        if (prefs.userNetworkingEnabled) {
            cmd += listOf("-netdev", "user,id=net0")
            cmd += listOf("-device", "${vm.networkDevice},netdev=net0")
        } else {
            cmd += listOf("-nic", "none")
        }

        // Audio (map legacy saved IDs too so existing VMs like Win10 emit valid QEMU flags)
        if (prefs.audioEnabled && vm.audioDevice != "none") {
            cmd += listOf("-audiodev", "none,id=snd0")
            when (vm.audioDevice.lowercase()) {
                "ich9", "ich9-intel-hda" -> {
                    cmd += listOf("-device", "ich9-intel-hda")
                    cmd += listOf("-device", "hda-duplex,audiodev=snd0")
                }
                "ich6", "intel-hda" -> {
                    cmd += listOf("-device", "intel-hda")
                    cmd += listOf("-device", "hda-duplex,audiodev=snd0")
                }
                "ac97" -> cmd += listOf("-device", "AC97,audiodev=snd0")
                else -> cmd += listOf("-device", "${vm.audioDevice},audiodev=snd0")
            }
        }

        // Virtual TPM 2.0 (for Windows 11 when swtpm socket exists)
        if (vm.tpmEnabled && !tpmSocketPath.isNullOrBlank()) {
            cmd += listOf("-chardev", "socket,id=chrtpm,path=$tpmSocketPath")
            cmd += listOf("-tpmdev", "emulator,id=tpm0,chardev=chrtpm")
            cmd += listOf("-device", "tpm-tis,tpmdev=tpm0")
        }

        // QMP monitor over localhost TCP for clean powerdown
        val qmpPort = (vm.vncPort + 100).coerceAtMost(65000)
        cmd += listOf("-qmp", "tcp:127.0.0.1:$qmpPort,server=on,wait=off")

        // Real-time clock for Windows
        cmd += listOf("-rtc", "base=localtime,clock=host")
        cmd += listOf("-no-reboot")

        return cmd
    }
}

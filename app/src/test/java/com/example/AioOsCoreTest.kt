package com.example

import com.example.data.AppPreferences
import com.example.data.VmEntity
import com.example.iso.FindingSeverity
import com.example.iso.IsoInspector
import com.example.model.ProfileSupportStatus
import com.example.model.WindowsProfiles
import com.example.vm.QemuCommandBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

class AioOsCoreTest {

    @Test
    fun windowsProfiles_neverFalselyMarkedTested() {
        assertEquals(9, WindowsProfiles.WINDOWS.size)
        assertEquals(11, WindowsProfiles.LINUX.size)
        assertEquals(20, WindowsProfiles.ALL.size)
        assertTrue(WindowsProfiles.ALL.none { it.supportStatus == ProfileSupportStatus.TESTED })
        assertTrue(WindowsProfiles.byId("win95").requiresBootFloppy)
        assertTrue(WindowsProfiles.byId("win11").requiresTpm)
        assertTrue(
            listOf("linux", "ubuntu", "linuxmint", "debian", "fedora", "rhel", "centos", "kali", "arch", "opensuse", "zorin")
                .all { id -> WindowsProfiles.LINUX.any { it.id == id } }
        )
    }

    @Test
    fun qemuCommandBuilder_buildsLocalhostVncAndExpectedBinary() {
        val vm = VmEntity(
            id = 1L,
            name = "WinXP Test",
            profileId = "winxp",
            archName = "I386",
            machineType = "pc",
            cpuModel = "pentium3",
            ramMb = 512,
            cpuCores = 2,
            diskSizeGb = 10,
            diskPath = "/data/user/0/app/files/disks/xp.qcow2",
            diskInterface = "ide",
            networkDevice = "rtl8139",
            videoDevice = "std",
            audioDevice = "ac97",
            firmware = "BIOS",
            vncPort = 5902
        )
        val cmd = QemuCommandBuilder.buildVmCommand(
            nativeLibraryDir = "/data/app/lib/arm64",
            firmwareDir = File("/tmp/fw"),
            vm = vm,
            prefs = AppPreferences(),
            kvmAccessible = false,
            resolvedIsoPath = "/proc/self/fd/42"
        )
        assertEquals("/data/app/lib/arm64/libqemu-system-i386.so", cmd.first())
        val machineIdx = cmd.indexOf("-machine")
        assertTrue(machineIdx >= 0 && cmd[machineIdx + 1] == "pc")
        assertFalse(cmd[machineIdx + 1].contains("thread="))
        val accelIdx = cmd.indexOf("-accel")
        assertTrue(accelIdx >= 0 && cmd[accelIdx + 1] == "tcg,thread=multi,tb-size=256")
        assertTrue(cmd.any { it.contains("cache=writeback,aio=threads") })
        assertTrue(cmd.contains("127.0.0.1:2"))
        assertTrue(cmd.contains("-cdrom"))
        assertTrue(cmd.contains("/proc/self/fd/42"))
        assertTrue(cmd.contains("user,id=net0"))
        assertTrue(cmd.contains("AC97,audiodev=snd0"))

        val win10Vm = vm.copy(
            profileId = "win10",
            archName = "X86_64",
            machineType = "q35",
            diskInterface = "sata",
            audioDevice = "ich9"
        )
        val win10Cmd = QemuCommandBuilder.buildVmCommand(
            nativeLibraryDir = "/data/app/lib/arm64",
            firmwareDir = File("/tmp/fw"),
            vm = win10Vm,
            prefs = AppPreferences(),
            kvmAccessible = false
        )
        assertTrue(win10Cmd.contains("ich9-intel-hda"))
        assertTrue(win10Cmd.contains("hda-duplex,audiodev=snd0"))
        assertFalse(win10Cmd.contains("ich9,audiodev=snd0"))

        val fwDir = java.nio.file.Files.createTempDirectory("aio_fw_test").toFile()
        fwDir.deleteOnExit()
        File(fwDir, "bios-256k.bin").apply {
            writeBytes(ByteArray(16))
            deleteOnExit()
        }
        val fwCmd = QemuCommandBuilder.buildVmCommand(
            nativeLibraryDir = "/data/app/lib/arm64",
            firmwareDir = fwDir,
            vm = win10Vm,
            prefs = AppPreferences(),
            kvmAccessible = false
        )
        val lIdx = fwCmd.indexOf("-L")
        assertTrue(lIdx >= 0 && fwCmd[lIdx + 1] == fwDir.absolutePath)

        // UEFI pflash + writable vars check
        val edk2Code = File(fwDir, "edk2-x86_64-code.fd").apply {
            writeBytes(ByteArray(16))
            deleteOnExit()
        }
        val edk2Vars = File(fwDir, "vm_1_vars.fd").apply {
            writeBytes(ByteArray(16))
            deleteOnExit()
        }
        val uefiCmd = QemuCommandBuilder.buildVmCommand(
            nativeLibraryDir = "/data/app/lib/arm64",
            firmwareDir = fwDir,
            vm = win10Vm.copy(firmware = "UEFI", videoDevice = "ramfb"),
            prefs = AppPreferences(),
            kvmAccessible = false,
            uefiVarsFile = edk2Vars
        )
        assertTrue(uefiCmd.contains("if=pflash,format=raw,readonly=on,file=${edk2Code.absolutePath}"))
        assertTrue(uefiCmd.contains("if=pflash,format=raw,file=${edk2Vars.absolutePath}"))
        val vgaIdx = uefiCmd.indexOf("-vga")
        assertTrue(vgaIdx >= 0 && uefiCmd[vgaIdx + 1] == "none")
        assertTrue(uefiCmd.contains("ramfb"))
    }

    @Test
    fun isoInspector_detectsTooSmallImage() {
        val tmp = File.createTempFile("tiny", ".iso")
        tmp.deleteOnExit()
        tmp.writeBytes(ByteArray(1024))
        FileChannel.open(tmp.toPath(), StandardOpenOption.READ).use { ch ->
            val report = IsoInspector.inspectChannel(ch, tmp.length(), "tiny.iso")
            assertTrue(report.hasErrors)
            assertFalse(report.hasIso9660Pvd)
        }
    }

    @Test
    fun isoInspector_detectsIso9660ElToritoAndWin98Marker() {
        val sector = 2048
        val totalSectors = 22
        val image = ByteArray(totalSectors * sector)

        // Sector 16: Primary Volume Descriptor
        val pvd = 16 * sector
        image[pvd] = 1
        "CD001".toByteArray(Charsets.US_ASCII).copyInto(image, pvd + 1)
        image[pvd + 6] = 1
        val label = "WIN98SE_OEM".padEnd(32, ' ').toByteArray(Charsets.US_ASCII)
        label.copyInto(image, pvd + 40)
        ByteBuffer.wrap(image, pvd + 80, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(totalSectors)
        ByteBuffer.wrap(image, pvd + 128, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(sector.toShort())
        // Root dir record pointing to sector 19
        ByteBuffer.wrap(image, pvd + 156 + 2, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(19)
        ByteBuffer.wrap(image, pvd + 156 + 10, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(sector)

        // Sector 17: El Torito Boot Record
        val br = 17 * sector
        image[br] = 0
        "CD001".toByteArray(Charsets.US_ASCII).copyInto(image, br + 1)
        image[br + 6] = 1
        "EL TORITO SPECIFICATION".toByteArray(Charsets.US_ASCII).copyInto(image, br + 7)

        // Sector 18: Terminator
        val term = 18 * sector
        image[term] = 0xFF.toByte()
        "CD001".toByteArray(Charsets.US_ASCII).copyInto(image, term + 1)

        // Sector 19: Root directory with single WIN98 directory entry
        val root = 19 * sector
        val entryName = "WIN98".toByteArray(Charsets.US_ASCII)
        image[root] = (33 + entryName.size).toByte()
        ByteBuffer.wrap(image, root + 2, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(20)
        ByteBuffer.wrap(image, root + 10, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(sector)
        image[root + 25] = 0x02 // directory flag
        image[root + 32] = entryName.size.toByte()
        entryName.copyInto(image, root + 33)

        val tmp = File.createTempFile("win98_test", ".iso")
        tmp.deleteOnExit()
        tmp.writeBytes(image)

        FileChannel.open(tmp.toPath(), StandardOpenOption.READ).use { ch ->
            val report = IsoInspector.inspectChannel(ch, tmp.length(), "win98.iso")
            assertTrue(report.hasIso9660Pvd)
            assertTrue(report.hasElToritoBootRecord)
            assertEquals("win98", report.detectedProfileId)
            assertEquals("i386", report.detectedArch)
            assertTrue(report.foundOsMarkers.contains("WIN98/"))
            assertFalse(report.findings.any { it.severity == FindingSeverity.ERROR })
        }
    }

    @Test
    fun isoInspector_detectsTruncatedIso() {
        val sector = 2048
        val image = ByteArray(20 * sector)
        val pvd = 16 * sector
        image[pvd] = 1
        "CD001".toByteArray(Charsets.US_ASCII).copyInto(image, pvd + 1)
        // Claim 100 sectors exist when only 20 are present
        ByteBuffer.wrap(image, pvd + 80, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(100)
        ByteBuffer.wrap(image, pvd + 128, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(sector.toShort())

        val tmp = File.createTempFile("truncated", ".iso")
        tmp.deleteOnExit()
        tmp.writeBytes(image)

        FileChannel.open(tmp.toPath(), StandardOpenOption.READ).use { ch ->
            val report = IsoInspector.inspectChannel(ch, tmp.length(), "truncated.iso")
            assertTrue(report.hasErrors)
            assertTrue(report.findings.any { it.title.contains("Truncated", ignoreCase = true) })
        }
    }

    @Test
    fun isoInspector_detectsUbuntuLinuxIso() {
        val sector = 2048
        val totalSectors = 22
        val image = ByteArray(totalSectors * sector)

        val pvd = 16 * sector
        image[pvd] = 1
        "CD001".toByteArray(Charsets.US_ASCII).copyInto(image, pvd + 1)
        image[pvd + 6] = 1
        "Ubuntu 24.04 amd64".padEnd(32, ' ').toByteArray(Charsets.US_ASCII).copyInto(image, pvd + 40)
        ByteBuffer.wrap(image, pvd + 80, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(totalSectors)
        ByteBuffer.wrap(image, pvd + 128, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(sector.toShort())
        ByteBuffer.wrap(image, pvd + 156 + 2, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(19)
        ByteBuffer.wrap(image, pvd + 156 + 10, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(sector)

        val root = 19 * sector
        val entryName = "casper".toByteArray(Charsets.US_ASCII)
        image[root] = (33 + entryName.size).toByte()
        ByteBuffer.wrap(image, root + 2, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(20)
        ByteBuffer.wrap(image, root + 10, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(sector)
        image[root + 25] = 0x02
        image[root + 32] = entryName.size.toByte()
        entryName.copyInto(image, root + 33)

        val tmp = File.createTempFile("ubuntu_test", ".iso")
        tmp.deleteOnExit()
        tmp.writeBytes(image)

        FileChannel.open(tmp.toPath(), StandardOpenOption.READ).use { ch ->
            val report = IsoInspector.inspectChannel(ch, tmp.length(), "ubuntu-24.04-desktop-amd64.iso")
            assertEquals("ubuntu", report.detectedProfileId)
            assertEquals("x86_64", report.detectedArch)
            assertTrue(report.foundOsMarkers.contains("casper/"))
        }
    }

    @Test
    fun appUpdater_comparesSemverTags() {
        assertTrue(com.example.update.AppUpdater.isNewerVersion("v0.2.0", "0.1.0-phase1"))
        assertTrue(com.example.update.AppUpdater.isNewerVersion("v0.1.1", "0.1.0-phase1"))
        assertTrue(com.example.update.AppUpdater.isNewerVersion("1.0.0", "0.9.9"))
        assertFalse(com.example.update.AppUpdater.isNewerVersion("v0.1.0", "0.1.0-phase1"))
        assertFalse(com.example.update.AppUpdater.isNewerVersion("v0.0.9", "0.1.0"))
        assertTrue(com.example.update.AppUpdater.isValidRepoSlug("owner/AIO-OS"))
        assertFalse(com.example.update.AppUpdater.isValidRepoSlug("not a valid slug"))
    }
}

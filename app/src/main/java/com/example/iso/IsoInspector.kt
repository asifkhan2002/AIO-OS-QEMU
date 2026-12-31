package com.example.iso

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.Locale

enum class FindingSeverity {
    OK, WARNING, ERROR
}

data class IsoFinding(
    val severity: FindingSeverity,
    val title: String,
    val reason: String,
    val fix: String
)

data class IsoInspectionReport(
    val displayName: String,
    val actualSizeBytes: Long,
    val expectedSizeBytes: Long?,
    val hasIso9660Pvd: Boolean,
    val hasElToritoBootRecord: Boolean,
    val hasUdfDescriptor: Boolean,
    val volumeIdentifier: String?,
    val detectedProfileId: String?,
    val detectedOsLabel: String,
    val detectedArch: String,
    val foundBootFiles: List<String>,
    val foundOsMarkers: List<String>,
    val computedSha256: String? = null,
    val sha256Matches: Boolean? = null,
    val findings: List<IsoFinding>
) {
    val hasErrors: Boolean get() = findings.any { it.severity == FindingSeverity.ERROR }
    val hasWarnings: Boolean get() = findings.any { it.severity == FindingSeverity.WARNING }
    val summaryStatus: String
        get() = when {
            hasErrors -> "ISSUES_FOUND"
            hasWarnings -> "WARNINGS"
            else -> "VALID"
        }
}

object IsoInspector {
    private const val SECTOR_SIZE = 2048L
    private const val MAX_WALK_DEPTH = 4
    private const val MAX_DIRS_SCANNED = 160

    suspend fun inspectUri(
        context: Context,
        uri: Uri,
        expectedSha256: String? = null,
        computeSha256: Boolean = false,
        onHashProgress: (Float) -> Unit = {}
    ): IsoInspectionReport = withContext(Dispatchers.IO) {
        val displayName = queryDisplayName(context, uri) ?: "selected.iso"
        val pfd = context.contentResolver.openFileDescriptor(uri, "r")
            ?: return@withContext IsoInspectionReport(
                displayName = displayName,
                actualSizeBytes = 0L,
                expectedSizeBytes = null,
                hasIso9660Pvd = false,
                hasElToritoBootRecord = false,
                hasUdfDescriptor = false,
                volumeIdentifier = null,
                detectedProfileId = null,
                detectedOsLabel = "Unreadable",
                detectedArch = "Unknown",
                foundBootFiles = emptyList(),
                foundOsMarkers = emptyList(),
                findings = listOf(
                    IsoFinding(
                        severity = FindingSeverity.ERROR,
                        title = "Cannot open ISO file descriptor",
                        reason = "Android's Storage Access Framework returned null for this URI.",
                        fix = "Re-select the ISO from internal storage or verify the document provider is mounted."
                    )
                )
            )

        pfd.use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { fis ->
                val channel = fis.channel
                val actualSize = channel.size()
                val baseReport = inspectChannel(channel, actualSize, displayName)

                if (!computeSha256 && expectedSha256.isNullOrBlank()) {
                    return@withContext baseReport
                }

                val sha = computeSha256Hex(channel, actualSize, onHashProgress)
                val cleanedExpected = expectedSha256?.trim()?.lowercase(Locale.ROOT)?.replace(" ", "")
                val matches = if (!cleanedExpected.isNullOrEmpty()) {
                    sha.equals(cleanedExpected, ignoreCase = true)
                } else null

                val updatedFindings = baseReport.findings.toMutableList()
                when (matches) {
                    true -> updatedFindings.add(
                        IsoFinding(
                            severity = FindingSeverity.OK,
                            title = "SHA-256 checksum matches",
                            reason = "Computed hash matches the value you provided.",
                            fix = "No action needed."
                        )
                    )
                    false -> updatedFindings.add(
                        IsoFinding(
                            severity = FindingSeverity.ERROR,
                            title = "SHA-256 checksum mismatch",
                            reason = "Expected ${cleanedExpected?.take(16)}..., got ${sha.take(16)}.... File may be corrupted or modified.",
                            fix = "Re-copy the ISO from your original licensed source and verify again."
                        )
                    )
                    null -> updatedFindings.add(
                        IsoFinding(
                            severity = FindingSeverity.OK,
                            title = "SHA-256 computed",
                            reason = "Hash: $sha",
                            fix = "Compare with your trusted reference hash if available."
                        )
                    )
                }

                baseReport.copy(
                    computedSha256 = sha,
                    sha256Matches = matches,
                    findings = updatedFindings
                )
            }
        }
    }

    /**
     * Pure FileChannel ISO9660 + El Torito + UDF parser. Works safely for files > 4 GB using 64-bit offsets.
     */
    fun inspectChannel(
        channel: FileChannel,
        actualSizeBytes: Long,
        displayName: String
    ): IsoInspectionReport {
        val findings = mutableListOf<IsoFinding>()
        var hasPvd = false
        var hasElTorito = false
        var hasUdf = false
        var volumeId: String? = null
        var expectedSizeBytes: Long? = null
        var rootDirExtent = 0L
        var rootDirLength = 0L

        if (actualSizeBytes < 17L * SECTOR_SIZE) {
            findings.add(
                IsoFinding(
                    severity = FindingSeverity.ERROR,
                    title = "File is too small to be a valid ISO image ($actualSizeBytes bytes)",
                    reason = "ISO9660 volume descriptors start at sector 16 (32,768 bytes).",
                    fix = "Select a complete, uncompressed .iso image file."
                )
            )
            return IsoInspectionReport(
                displayName = displayName,
                actualSizeBytes = actualSizeBytes,
                expectedSizeBytes = null,
                hasIso9660Pvd = false,
                hasElToritoBootRecord = false,
                hasUdfDescriptor = false,
                volumeIdentifier = null,
                detectedProfileId = null,
                detectedOsLabel = "Invalid image",
                detectedArch = "Unknown",
                foundBootFiles = emptyList(),
                foundOsMarkers = emptyList(),
                findings = findings
            )
        }

        // Scan volume descriptors starting at sector 16
        val buf = ByteBuffer.allocate(SECTOR_SIZE.toInt()).order(ByteOrder.LITTLE_ENDIAN)
        for (sector in 16L..64L) {
            val offset = sector * SECTOR_SIZE
            if (offset + SECTOR_SIZE > actualSizeBytes) break
            buf.clear()
            if (readFully(channel, buf, offset) < SECTOR_SIZE.toInt()) break
            buf.flip()
            val arr = buf.array()
            val type = arr[0].toInt() and 0xFF
            val ident = String(arr, 1, 5, Charsets.US_ASCII)

            if (ident == "CD001") {
                when (type) {
                    0 -> { // Boot Record
                        val bootSystem = String(arr, 7, 23, Charsets.US_ASCII).trim('\u0000', ' ')
                        if (bootSystem.contains("EL TORITO", ignoreCase = true)) {
                            hasElTorito = true
                        }
                    }
                    1 -> { // Primary Volume Descriptor (PVD)
                        hasPvd = true
                        volumeId = String(arr, 40, 32, Charsets.US_ASCII).trim('\u0000', ' ').ifBlank { null }
                        val volumeSpaceSectors = readUInt32LE(arr, 80)
                        val logicalBlockSize = readUInt16LE(arr, 128).let { if (it > 0) it.toLong() else SECTOR_SIZE }
                        expectedSizeBytes = volumeSpaceSectors * logicalBlockSize
                        rootDirExtent = readUInt32LE(arr, 156 + 2)
                        rootDirLength = readUInt32LE(arr, 156 + 10)
                    }
                    255 -> break // Volume Descriptor Set Terminator
                }
            } else if (ident == "BEA01" || ident == "NSR02" || ident == "NSR03") {
                hasUdf = true
            }
        }

        // Check UDF Anchor Volume Descriptor Pointer at sector 256 (standard UDF)
        val udfAnchorOffset = 256L * SECTOR_SIZE
        if (!hasUdf && udfAnchorOffset + SECTOR_SIZE <= actualSizeBytes) {
            buf.clear()
            if (readFully(channel, buf, udfAnchorOffset) == SECTOR_SIZE.toInt()) {
                val tagId = readUInt16LE(buf.array(), 0)
                if (tagId == 2) { // AVDP Tag Identifier
                    hasUdf = true
                }
            }
        }

        // Structure checks
        if (!hasPvd && !hasUdf) {
            findings.add(
                IsoFinding(
                    severity = FindingSeverity.ERROR,
                    title = "Missing ISO9660 & UDF filesystem descriptors",
                    reason = "No 'CD001' Primary Volume Descriptor or UDF anchor found at sectors 16–64 / 256.",
                    fix = "The file may be corrupted, encrypted, or actually an archive (.zip/.rar) renamed to .iso."
                )
            )
        } else if (hasPvd) {
            findings.add(
                IsoFinding(
                    severity = FindingSeverity.OK,
                    title = "ISO9660 Primary Volume Descriptor valid",
                    reason = "Volume label: ${volumeId ?: "(empty)"}",
                    fix = "No action needed."
                )
            )
        }

        if (hasUdf) {
            findings.add(
                IsoFinding(
                    severity = FindingSeverity.OK,
                    title = "UDF descriptor detected",
                    reason = "Modern Windows Vista/7/8/10/11 ISOs use UDF for >4 GB install.wim/esd images.",
                    fix = "No action needed."
                )
            )
        }

        // Size vs Volume Descriptor check
        if (expectedSizeBytes != null && expectedSizeBytes > 0L) {
            val diff = expectedSizeBytes - actualSizeBytes
            if (diff > SECTOR_SIZE * 2) {
                findings.add(
                    IsoFinding(
                        severity = FindingSeverity.ERROR,
                        title = "Truncated ISO image",
                        reason = "Volume descriptor expects ${formatBytes(expectedSizeBytes)}, but file is only ${formatBytes(actualSizeBytes)} (short by ${formatBytes(diff)}).",
                        fix = "Re-transfer the complete ISO file; the download or copy ended early."
                    )
                )
            } else {
                findings.add(
                    IsoFinding(
                        severity = FindingSeverity.OK,
                        title = "File size matches volume descriptor",
                        reason = "Actual: ${formatBytes(actualSizeBytes)} | Descriptor: ${formatBytes(expectedSizeBytes)}",
                        fix = "No action needed."
                    )
                )
            }
        }

        // Walk ISO9660 directory tree to find real Windows markers
        val discoveredPaths = if (hasPvd && rootDirExtent > 0 && rootDirLength > 0) {
            walkIsoDirectories(channel, actualSizeBytes, rootDirExtent, rootDirLength)
        } else {
            emptySet()
        }

        val upperPaths = discoveredPaths.map { it.uppercase(Locale.ROOT) }.toSet()

        fun hasPath(vararg candidates: String): Boolean =
            candidates.any { cand -> upperPaths.any { it == cand || it.endsWith("/$cand") || it.startsWith("$cand/") } }

        val foundOsMarkers = mutableListOf<String>()
        val foundBootFiles = mutableListOf<String>()

        val hasWin95 = hasPath("WIN95")
        val hasWin98 = hasPath("WIN98")
        val hasI386 = hasPath("I386")
        val hasAmd64 = hasPath("AMD64")
        val hasNtldr = hasPath("I386/NTLDR", "I386/SETUPLDR.BIN")
        val hasBootmgr = hasPath("BOOTMGR")
        val hasInstallWim = hasPath("SOURCES/INSTALL.WIM")
        val hasInstallEsd = hasPath("SOURCES/INSTALL.ESD")
        val hasInstallSwm = hasPath("SOURCES/INSTALL.SWM")
        val hasEfiX64 = hasPath("EFI/BOOT/BOOTX64.EFI")
        val hasEfiAa64 = hasPath("EFI/BOOT/BOOTAA64.EFI")
        val hasSetupExe = hasPath("SETUP.EXE")

        // Linux markers
        val hasCasper = hasPath("CASPER")
        val hasIsolinux = hasPath("ISOLINUX")
        val hasLiveOs = hasPath("LIVEOS")
        val hasLiveDir = hasPath("LIVE")
        val hasDotDisk = hasPath(".DISK")
        val hasArchDir = hasPath("ARCH")
        val hasSuseDir = hasPath("SUSE", "CONTENT")
        val hasFedoraImages = hasPath("IMAGES/INSTALL.IMG", "IMAGES/SQUASHFS.IMG")
        val hasAnyLinuxMarker = hasCasper || hasIsolinux || hasLiveOs || hasLiveDir || hasDotDisk || hasArchDir || hasSuseDir || hasFedoraImages

        if (hasWin95) foundOsMarkers += "WIN95/"
        if (hasWin98) foundOsMarkers += "WIN98/"
        if (hasI386) foundOsMarkers += "I386/"
        if (hasAmd64) foundOsMarkers += "AMD64/"
        if (hasInstallWim) foundOsMarkers += "sources/install.wim"
        if (hasInstallEsd) foundOsMarkers += "sources/install.esd"
        if (hasInstallSwm) foundOsMarkers += "sources/install.swm"
        if (hasSetupExe) foundOsMarkers += "setup.exe"
        if (hasCasper) foundOsMarkers += "casper/"
        if (hasIsolinux) foundOsMarkers += "isolinux/"
        if (hasLiveOs) foundOsMarkers += "LiveOS/"
        if (hasLiveDir) foundOsMarkers += "live/"
        if (hasDotDisk) foundOsMarkers += ".disk/"
        if (hasArchDir) foundOsMarkers += "arch/"

        if (hasNtldr) foundBootFiles += "I386/SETUPLDR.BIN / NTLDR"
        if (hasBootmgr) foundBootFiles += "bootmgr"
        if (hasEfiX64) foundBootFiles += "EFI/BOOT/BOOTX64.EFI"
        if (hasEfiAa64) foundBootFiles += "EFI/BOOT/BOOTAA64.EFI"
        if (hasIsolinux) foundBootFiles += "isolinux/"

        // El Torito check
        if (!hasElTorito) {
            if (hasWin95) {
                findings.add(
                    IsoFinding(
                        severity = FindingSeverity.WARNING,
                        title = "No El Torito boot record (typical for Windows 95)",
                        reason = "Original Windows 95 retail CDs are not bootable on their own.",
                        fix = "Attach your own Windows 95/DOS boot floppy image (.img) in the VM wizard."
                    )
                )
            } else {
                findings.add(
                    IsoFinding(
                        severity = FindingSeverity.WARNING,
                        title = "El Torito boot record not detected in ISO9660 header",
                        reason = "BIOS mode needs an El Torito boot catalog. Modern UDF-only Windows ISOs may hide it from ISO9660 scanning.",
                        fix = "Try UEFI mode if EFI boot files exist, or verify this is a bootable install ISO."
                    )
                )
            }
        } else {
            findings.add(
                IsoFinding(
                    severity = FindingSeverity.OK,
                    title = "El Torito boot record present",
                    reason = "The image advertises bootable CD/DVD support for BIOS/UEFI.",
                    fix = "No action needed."
                )
            )
        }

        // Real OS & Arch classification
        val volUpper = "$volumeId $displayName".uppercase(Locale.ROOT)
        val hasArchKeyword = Regex("\\bARCH\\b|ARCHLINUX|ARCH_|ARCH-").containsMatchIn(volUpper)
        val hasLinuxKeyword = hasArchKeyword || listOf(
            "UBUNTU", "MINT", "DEBIAN", "FEDORA", "RHEL", "RED HAT", "REDHAT",
            "CENTOS", "KALI", "OPENSUSE", "SUSE", "ZORIN", "LINUX"
        ).any { volUpper.contains(it) }
        val isWindowsLike = hasWin95 || hasWin98 || hasI386 || hasInstallWim || hasInstallEsd || hasInstallSwm || hasBootmgr || hasSetupExe

        var detectedProfileId: String? = null
        var detectedOsLabel = "Unknown / UDF-only image"
        var detectedArch = "Unknown"

        when {
            hasWin95 -> {
                detectedProfileId = "win95"
                detectedOsLabel = "Windows 95"
                detectedArch = "i386"
            }
            hasWin98 -> {
                detectedProfileId = "win98"
                detectedOsLabel = "Windows 98"
                detectedArch = "i386"
            }
            !isWindowsLike && (hasAnyLinuxMarker || hasLinuxKeyword) -> {
                detectedArch = when {
                    hasEfiAa64 || volUpper.contains("ARM64") || volUpper.contains("AARCH64") -> "aarch64"
                    hasEfiX64 || volUpper.contains("AMD64") || volUpper.contains("X86_64") || volUpper.contains("64BIT") -> "x86_64"
                    volUpper.contains("I386") || volUpper.contains("I686") -> "i386"
                    else -> "x86_64"
                }
                detectedProfileId = when {
                    volUpper.contains("ZORIN") -> "zorin"
                    volUpper.contains("MINT") -> "linuxmint"
                    volUpper.contains("UBUNTU") -> "ubuntu"
                    volUpper.contains("KALI") -> "kali"
                    volUpper.contains("DEBIAN") -> "debian"
                    volUpper.contains("FEDORA") -> "fedora"
                    volUpper.contains("RHEL") || volUpper.contains("RED HAT") || volUpper.contains("REDHAT") -> "rhel"
                    volUpper.contains("CENTOS") -> "centos"
                    volUpper.contains("OPENSUSE") || volUpper.contains("SUSE") -> "opensuse"
                    hasArchKeyword || hasArchDir -> "arch"
                    else -> "linux"
                }
                detectedOsLabel = when (detectedProfileId) {
                    "zorin" -> "Zorin OS (Linux)"
                    "linuxmint" -> "Linux Mint"
                    "ubuntu" -> "Ubuntu (Linux)"
                    "kali" -> "Kali Linux"
                    "debian" -> "Debian (Linux)"
                    "fedora" -> "Fedora (Linux)"
                    "rhel" -> "Red Hat / RHEL (Linux)"
                    "centos" -> "CentOS (Linux)"
                    "opensuse" -> "openSUSE (Linux)"
                    "arch" -> "Arch Linux"
                    else -> "Linux ISO (detected from markers)"
                }
            }
            hasI386 && !hasInstallWim && !hasInstallEsd -> {
                detectedProfileId = "winxp"
                detectedOsLabel = "Windows XP (NT 5.x)"
                detectedArch = if (hasAmd64) "x86_64" else "i386"
            }
            hasInstallWim || hasInstallEsd || hasInstallSwm || hasEfiX64 || hasEfiAa64 || hasUdf -> {
                detectedArch = when {
                    hasEfiAa64 -> "aarch64"
                    hasEfiX64 -> "x86_64"
                    else -> "x86_64 / i386"
                }
                detectedProfileId = when {
                    volUpper.contains("WIN11") || volUpper.contains("WINDOWS 11") || hasEfiAa64 -> "win11"
                    volUpper.contains("WIN10") || volUpper.contains("WINDOWS 10") -> "win10"
                    volUpper.contains("WIN81") || volUpper.contains("8.1") -> "win81"
                    volUpper.contains("WIN8") || volUpper.contains("WINDOWS 8") -> "win8"
                    volUpper.contains("WIN7") || volUpper.contains("WINDOWS 7") || volUpper.contains("GSP1") -> "win7"
                    volUpper.contains("VISTA") || volUpper.contains("LRMC") -> "winvista"
                    else -> "win10"
                }
                detectedOsLabel = when (detectedProfileId) {
                    "win11" -> "Windows 11 (detected from volume/EFI)"
                    "win10" -> "Windows 10 / Modern NT (detected from markers)"
                    "win81" -> "Windows 8.1 (detected from volume label)"
                    "win8" -> "Windows 8 (detected from volume label)"
                    "win7" -> "Windows 7 (detected from volume label)"
                    "winvista" -> "Windows Vista (detected from volume label)"
                    else -> "Modern Windows ISO"
                }
            }
        }

        // Honest warning when UDF-only image hides install.wim from our ISO9660 directory walker
        if (hasUdf && !hasInstallWim && !hasInstallEsd && !hasInstallSwm && !hasWin95 && !hasWin98 && !hasI386 && !hasAnyLinuxMarker) {
            findings.add(
                IsoFinding(
                    severity = FindingSeverity.WARNING,
                    title = "UDF-only directory tree (sources/install.wim not inspected)",
                    reason = "Many Windows 7/8/10/11 ISOs store real files inside UDF while leaving only a stub README in ISO9660.",
                    fix = "Select your OS version manually in the wizard and confirm with SHA-256."
                )
            )
        } else if (!hasUdf && !isWindowsLike && !hasAnyLinuxMarker && !hasLinuxKeyword) {
            findings.add(
                IsoFinding(
                    severity = FindingSeverity.WARNING,
                    title = "No recognized Windows or Linux installation markers found",
                    reason = "Could not locate WIN95/, WIN98/, I386/, sources/install.wim, casper/, isolinux/, or LiveOS/ in the ISO9660 tree.",
                    fix = "Confirm this is an official Windows or Linux setup ISO and not a recovery stub or data disc."
                )
            )
        }

        return IsoInspectionReport(
            displayName = displayName,
            actualSizeBytes = actualSizeBytes,
            expectedSizeBytes = expectedSizeBytes,
            hasIso9660Pvd = hasPvd,
            hasElToritoBootRecord = hasElTorito,
            hasUdfDescriptor = hasUdf,
            volumeIdentifier = volumeId,
            detectedProfileId = detectedProfileId,
            detectedOsLabel = detectedOsLabel,
            detectedArch = detectedArch,
            foundBootFiles = foundBootFiles,
            foundOsMarkers = foundOsMarkers,
            findings = findings
        )
    }

    private fun walkIsoDirectories(
        channel: FileChannel,
        fileSize: Long,
        rootExtent: Long,
        rootLength: Long
    ): Set<String> {
        val result = linkedSetOf<String>()
        val queue = ArrayDeque<Triple<Long, Long, Pair<String, Int>>>()
        queue.add(Triple(rootExtent, rootLength, "" to 0))
        var scanned = 0

        while (queue.isNotEmpty() && scanned < MAX_DIRS_SCANNED) {
            val (extent, length, pathAndDepth) = queue.removeFirst()
            val (prefix, depth) = pathAndDepth
            val byteOffset = extent * SECTOR_SIZE
            val cappedLen = length.coerceAtMost(256L * 1024L).toInt()
            if (byteOffset < 0 || byteOffset >= fileSize || cappedLen <= 0) continue
            val toRead = minOf(cappedLen.toLong(), fileSize - byteOffset).toInt()
            val data = ByteBuffer.allocate(toRead)
            val actuallyRead = readFully(channel, data, byteOffset)
            val arr = data.array()
            scanned++

            var pos = 0
            while (pos + 33 < actuallyRead) {
                val recLen = arr[pos].toInt() and 0xFF
                if (recLen == 0) {
                    // Advance to next 2048-byte sector boundary
                    val nextSector = ((pos / SECTOR_SIZE.toInt()) + 1) * SECTOR_SIZE.toInt()
                    if (nextSector <= pos) break
                    pos = nextSector
                    continue
                }
                if (pos + recLen > actuallyRead) break
                val childExtent = readUInt32LE(arr, pos + 2)
                val childLen = readUInt32LE(arr, pos + 10)
                val flags = arr[pos + 25].toInt() and 0xFF
                val idLen = arr[pos + 32].toInt() and 0xFF
                if (idLen > 0 && pos + 33 + idLen <= pos + recLen) {
                    val rawId = String(arr, pos + 33, idLen, Charsets.US_ASCII)
                    // Skip '.' (0x00) and '..' (0x01)
                    if (rawId != "\u0000" && rawId != "\u0001") {
                        val cleanId = rawId.substringBefore(';').trimEnd('.')
                        val fullPath = if (prefix.isEmpty()) cleanId else "$prefix/$cleanId"
                        result.add(fullPath)
                        val isDir = (flags and 0x02) != 0
                        if (isDir && depth < MAX_WALK_DEPTH) {
                            queue.add(Triple(childExtent, childLen, fullPath to (depth + 1)))
                        }
                    }
                }
                pos += recLen
            }
        }
        return result
    }

    private fun computeSha256Hex(
        channel: FileChannel,
        totalSize: Long,
        onProgress: (Float) -> Unit
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteBuffer.allocate(1024 * 1024) // 1 MB chunks
        var offset = 0L
        while (offset < totalSize) {
            buffer.clear()
            val n = readFully(channel, buffer, offset)
            if (n <= 0) break
            digest.update(buffer.array(), 0, n)
            offset += n
            onProgress((offset.toFloat() / totalSize.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f))
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun readFully(channel: FileChannel, buffer: ByteBuffer, position: Long): Int {
        var total = 0
        var pos = position
        while (buffer.hasRemaining()) {
            val n = channel.read(buffer, pos)
            if (n <= 0) break
            total += n
            pos += n
        }
        return total
    }

    private fun readUInt16LE(arr: ByteArray, offset: Int): Int =
        (arr[offset].toInt() and 0xFF) or ((arr[offset + 1].toInt() and 0xFF) shl 8)

    private fun readUInt32LE(arr: ByteArray, offset: Int): Long =
        (arr[offset].toLong() and 0xFF) or
            ((arr[offset + 1].toLong() and 0xFF) shl 8) or
            ((arr[offset + 2].toLong() and 0xFF) shl 16) or
            ((arr[offset + 3].toLong() and 0xFF) shl 24)

    private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
    }.getOrNull()

    fun formatBytes(bytes: Long): String = when {
        bytes >= 1024L * 1024L * 1024L -> "%.2f GB".format(bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }
}

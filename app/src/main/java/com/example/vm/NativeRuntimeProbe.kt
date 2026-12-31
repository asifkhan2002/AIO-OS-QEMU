package com.example.vm

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import java.io.File

data class BinaryStatus(
    val fileName: String,
    val label: String,
    val fullPath: String,
    val exists: Boolean,
    val executable: Boolean,
    val sizeBytes: Long
)

data class HostDiagnostics(
    val deviceModel: String,
    val androidVersion: String,
    val apiLevel: Int,
    val supportedAbis: List<String>,
    val isArm64: Boolean,
    val totalRamMb: Long,
    val availableRamMb: Long,
    val cpuCores: Int,
    val freeStorageGb: Double,
    val totalStorageGb: Double,
    val kvmAccessible: Boolean,
    val kvmDetail: String,
    val nativeLibraryDir: String,
    val nativeBridgeLoaded: Boolean,
    val pageSizeBytes: Int,
    val binaries: List<BinaryStatus>
) {
    fun recommendedRamMb(profileDefault: Int, profileMin: Int, profileMax: Int): Int {
        // Reserve at least ~1.5 GB for Android OS so the process doesn't get OOM-killed
        val safeBudgetMb = (availableRamMb - 1536).coerceAtLeast(128L).toInt()
        val target = profileDefault.coerceAtMost(safeBudgetMb)
        return target.coerceIn(profileMin.coerceAtMost(safeBudgetMb.coerceAtLeast(32)), profileMax)
    }

    fun isBinaryReady(fileName: String): Boolean =
        binaries.firstOrNull { it.fileName == fileName }?.let { it.exists && it.executable } ?: false
}

object NativeRuntimeProbe {
    private val nativeBridgeLoaded: Boolean = try {
        System.loadLibrary("aio_native_bridge")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    private external fun nativeIsKvmAccessible(): Boolean
    private external fun nativeIsExecutablePresent(path: String): Boolean
    private external fun nativeGetPageSize(): Int

    private val expectedBinaries = listOf(
        "libqemu-system-x86_64.so" to "QEMU x86_64",
        "libqemu-system-i386.so" to "QEMU i386",
        "libqemu-system-aarch64.so" to "QEMU aarch64",
        "libqemu-img.so" to "qemu-img",
        "libswtpm.so" to "swtpm (vTPM 2.0)"
    )

    fun inspect(context: Context): HostDiagnostics {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)

        val statFs = StatFs(context.filesDir.absolutePath)
        val freeBytes = statFs.availableBytes
        val totalBytes = statFs.totalBytes

        val nativeDir = context.applicationInfo.nativeLibraryDir ?: ""
        val binaries = expectedBinaries.map { (fileName, label) ->
            val file = File(nativeDir, fileName)
            val exists = file.exists() && file.isFile
            val exec = if (exists) {
                if (nativeBridgeLoaded) nativeIsExecutablePresent(file.absolutePath) else file.canExecute()
            } else {
                false
            }
            BinaryStatus(
                fileName = fileName,
                label = label,
                fullPath = file.absolutePath,
                exists = exists,
                executable = exec,
                sizeBytes = if (exists) file.length() else 0L
            )
        }

        val kvmFile = File("/dev/kvm")
        val kvmAccessible = if (nativeBridgeLoaded) {
            nativeIsKvmAccessible()
        } else {
            kvmFile.exists() && kvmFile.canRead() && kvmFile.canWrite()
        }
        val kvmDetail = when {
            kvmAccessible -> "/dev/kvm read/write accessible — hardware acceleration available"
            kvmFile.exists() -> "/dev/kvm exists but denied (SELinux/permissions) — using TCG software emulation"
            else -> "/dev/kvm not present on kernel — using TCG software emulation"
        }

        val pageSize = if (nativeBridgeLoaded) nativeGetPageSize() else 4096
        val abis = Build.SUPPORTED_ABIS.toList()

        return HostDiagnostics(
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidVersion = Build.VERSION.RELEASE ?: "?",
            apiLevel = Build.VERSION.SDK_INT,
            supportedAbis = abis,
            isArm64 = abis.contains("arm64-v8a"),
            totalRamMb = memInfo.totalMem / (1024L * 1024L),
            availableRamMb = memInfo.availMem / (1024L * 1024L),
            cpuCores = Runtime.getRuntime().availableProcessors(),
            freeStorageGb = freeBytes / (1024.0 * 1024.0 * 1024.0),
            totalStorageGb = totalBytes / (1024.0 * 1024.0 * 1024.0),
            kvmAccessible = kvmAccessible,
            kvmDetail = kvmDetail,
            nativeLibraryDir = nativeDir,
            nativeBridgeLoaded = nativeBridgeLoaded,
            pageSizeBytes = pageSize,
            binaries = binaries
        )
    }
}

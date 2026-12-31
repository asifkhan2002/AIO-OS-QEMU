package com.example.data

import kotlinx.coroutines.flow.Flow
import java.io.File

class VmRepository(
    private val vmDao: VmDao,
    private val snapshotDao: SnapshotDao,
    private val logDao: LogDao
) {
    val allVms: Flow<List<VmEntity>> = vmDao.observeAll()
    val recentLogs: Flow<List<LogEntryEntity>> = logDao.observeRecent()

    fun observeVm(id: Long): Flow<VmEntity?> = vmDao.observeById(id)
    suspend fun getVm(id: Long): VmEntity? = vmDao.getById(id)

    fun observeSnapshots(vmId: Long): Flow<List<SnapshotEntity>> = snapshotDao.observeForVm(vmId)
    fun observeLogsForVm(vmId: Long): Flow<List<LogEntryEntity>> = logDao.observeForVm(vmId)

    suspend fun createVm(vm: VmEntity): Long = vmDao.insert(vm)
    suspend fun updateVm(vm: VmEntity) = vmDao.update(vm)
    suspend fun updateVmState(id: Long, state: String, error: String?) = vmDao.updateState(id, state, error)

    suspend fun deleteVm(vm: VmEntity) {
        snapshotDao.deleteForVm(vm.id)
        vmDao.deleteById(vm.id)
        runCatching {
            val disk = File(vm.diskPath)
            if (disk.exists()) disk.delete()
            val filesRoot = disk.parentFile?.parentFile
            if (filesRoot != null) {
                val mediaDir = File(filesRoot, "media/vm_${vm.id}")
                if (mediaDir.exists()) mediaDir.deleteRecursively()
                val uefiVars = File(filesRoot, "uefi/vm_${vm.id}_vars.fd")
                if (uefiVars.exists()) uefiVars.delete()
            }
        }
    }

    suspend fun addSnapshot(snapshot: SnapshotEntity): Long = snapshotDao.insert(snapshot)
    suspend fun deleteSnapshot(id: Long) = snapshotDao.deleteById(id)

    suspend fun log(level: String, tag: String, message: String, vmId: Long? = null) {
        logDao.insert(
            LogEntryEntity(
                vmId = vmId,
                level = level,
                tag = tag,
                message = message
            )
        )
    }

    suspend fun getAllLogsChronological(): List<LogEntryEntity> = logDao.getAllChronological()
    suspend fun clearLogs() = logDao.clearAll()
}

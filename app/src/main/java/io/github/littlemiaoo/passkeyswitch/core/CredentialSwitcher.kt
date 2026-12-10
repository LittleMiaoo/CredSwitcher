package io.github.littlemiaoo.passkeyswitch.core

import kotlinx.coroutines.CancellationException

enum class UnverifiableReason { MISMATCH, CONNECTION_LOST }

sealed interface RollbackResult {
    data object NotNeeded : RollbackResult
    data object Succeeded : RollbackResult
    data class Failed(val cause: String) : RollbackResult
}

sealed interface OperationResult {
    /** 读回值按含义与预期一致。 */
    data class Verified(val snapshot: CredentialSnapshot) : OperationResult

    data class Failed(val cause: String, val rollback: RollbackResult) : OperationResult

    /** 写入没报错，但读回对不上；[actual] 为 null 表示没能读回。 */
    data class Unverifiable(val reason: UnverifiableReason, val actual: CredentialSnapshot?) : OperationResult
    data object NoBackup : OperationResult
    data object NothingToCheck : OperationResult
}

/** 凭据设置的切换引擎；通道的打开和关闭由调用方负责。 */
class CredentialSwitcher(
    private val settings: PrivilegedSettings,
    private val backups: BackupStore,
    private val pending: PendingCheckStore,
    private val log: DiagnosticsLog,
    private val clock: () -> Long,
) {
    suspend fun readCurrent(): CredentialSnapshot {
        val snapshot = settings.readSnapshot()
        log.record("读取：${snapshot.describe()}")
        return snapshot
    }

    suspend fun switchTo(target: ComponentId): OperationResult {
        log.record("开始切换到 ${target.flatten()}")
        val original = readOrFail() ?: return finish(lastReadFailure())
        // 连续切换时，备份始终是第一次切换前的值
        if (backups.load() == null) {
            backups.save(Backup(original, clock()))
            log.record("已备份切换前的值")
        }
        val plan = planSwitch(original, target)
        writeAll(listOf(CredentialKey.ENABLED to plan.enabled, CredentialKey.PRIMARY to plan.primary), original)
            ?.let { return finish(it) }
        val check = PendingCheck.AfterSwitch(original, target)
        pending.save(check)
        return finish(verify(check))
    }

    suspend fun restore(): OperationResult {
        log.record("开始恢复")
        val backup = backups.load() ?: return finish(OperationResult.NoBackup)
        val current = readOrFail() ?: return finish(lastReadFailure())
        // 原样写回备份里的字符串，不按已安装的提供方过滤
        writeAll(
            listOf(CredentialKey.ENABLED to backup.snapshot.enabled, CredentialKey.PRIMARY to backup.snapshot.primary),
            current,
        )?.let { return finish(it) }
        val check = PendingCheck.AfterRestore(backup)
        pending.save(check)
        return finish(verify(check))
    }

    suspend fun recheck(): OperationResult {
        log.record("开始重新核对")
        val check = pending.load() ?: return finish(OperationResult.NothingToCheck)
        return finish(verify(check))
    }

    private var readFailure: String = ""

    private fun lastReadFailure() = OperationResult.Failed(readFailure, RollbackResult.NotNeeded)

    private suspend fun readOrFail(): CredentialSnapshot? = try {
        readCurrent()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        readFailure = e.summary()
        log.record("读取失败：$readFailure")
        null
    }

    private suspend fun writeAll(
        writes: List<Pair<CredentialKey, SettingValue?>>,
        before: CredentialSnapshot,
    ): OperationResult.Failed? {
        val attempted = mutableListOf<CredentialKey>()
        for ((key, value) in writes) {
            if (value == null) continue
            attempted += key
            try {
                settings.write(key, value)
                log.record("写入 ${key.settingName}=${value.describe()}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val cause = e.summary()
                log.record("写入 ${key.settingName} 失败：$cause")
                if (e is ChannelLostException) log.record("重连：${if (reconnectQuietly()) "成功" else "失败"}")
                return OperationResult.Failed(cause, rollback(attempted, before))
            }
        }
        return null
    }

    private suspend fun rollback(keys: List<CredentialKey>, before: CredentialSnapshot): RollbackResult {
        var firstError: String? = null
        for (key in keys) {
            val value = if (key == CredentialKey.ENABLED) before.enabled else before.primary
            try {
                settings.write(key, value)
                log.record("撤回 ${key.settingName}=${value.describe()}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.record("撤回 ${key.settingName} 失败：${e.summary()}")
                if (firstError == null) firstError = e.summary()
            }
        }
        return firstError?.let { RollbackResult.Failed(it) } ?: RollbackResult.Succeeded
    }

    // 对不上时不回滚：系统可能只调整了顺序或格式，回滚会撤掉实际成功的切换
    private suspend fun verify(check: PendingCheck): OperationResult {
        val actual = readBack() ?: return OperationResult.Unverifiable(UnverifiableReason.CONNECTION_LOST, null)
        val matches = when (check) {
            is PendingCheck.AfterSwitch -> matchesSwitch(actual, check.original, check.target)
            is PendingCheck.AfterRestore -> matchesRestore(actual, check.backup.snapshot)
        }
        if (!matches) return OperationResult.Unverifiable(UnverifiableReason.MISMATCH, actual)
        pending.clear()
        if (check is PendingCheck.AfterRestore) backups.clear()
        return OperationResult.Verified(actual)
    }

    private suspend fun readBack(): CredentialSnapshot? {
        repeat(2) { attempt ->
            try {
                val snapshot = settings.readSnapshot()
                log.record("读回：${snapshot.describe()}")
                return snapshot
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.record("读回失败：${e.summary()}")
                if (attempt == 0) {
                    val reconnected = reconnectQuietly()
                    log.record("重连：${if (reconnected) "成功" else "失败"}")
                    if (!reconnected) return null
                }
            }
        }
        return null
    }

    private suspend fun reconnectQuietly(): Boolean = try {
        settings.reconnect()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        false
    }

    private fun finish(result: OperationResult): OperationResult {
        log.record(
            when (result) {
                is OperationResult.Verified -> "结果：已核对"
                is OperationResult.Failed -> "结果：失败（${result.cause}）；撤回：${result.rollback.describe()}"
                is OperationResult.Unverifiable -> "结果：无法核对（${result.reason}）"
                OperationResult.NoBackup -> "结果：没有备份"
                OperationResult.NothingToCheck -> "结果：没有待核对的操作"
            },
        )
        return result
    }

    private fun RollbackResult.describe(): String = when (this) {
        RollbackResult.NotNeeded -> "不需要"
        RollbackResult.Succeeded -> "成功"
        is RollbackResult.Failed -> "失败（$cause）"
    }

    private fun Exception.summary(): String = "${javaClass.simpleName}: ${message.orEmpty()}"
}

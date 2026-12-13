package io.github.littlemiaoo.passkeyswitch.core

import kotlinx.coroutines.CancellationException

sealed interface RollbackResult {
    data object NotNeeded : RollbackResult
    data object Succeeded : RollbackResult
    data class Failed(val cause: String) : RollbackResult

    /** [actual] 为 null 表示没能读回。 */
    data class NotConfirmed(val actual: CredentialSnapshot?) : RollbackResult
}

data class Conflict(val record: ChangeRecord, val actual: CredentialSnapshot)

data class RestorePreview(val backupAtMillis: Long, val current: CredentialSnapshot, val rows: List<DiffRow>)

sealed interface OperationResult {
    /** 读回值按含义与预期一致。 */
    data class Verified(val kind: ChangeKind, val snapshot: CredentialSnapshot) : OperationResult

    /** 目标已是当前值，没有写入设置。 */
    data class NoChange(val snapshot: CredentialSnapshot) : OperationResult

    data class Failed(val cause: FailureCause, val rollback: RollbackResult) : OperationResult

    /** 写入后读不回来；待核对记录保留。 */
    data class Unverifiable(val record: ChangeRecord) : OperationResult

    /**
     * 读回与预期不一致，记录保留等用户选择；[blockedNewChange] 为真表示新改动因上一条记录不一致而没有开始。
     * [changedSinceShown] 为真表示设置已和用户看到的差异不同，没有写入。
     */
    data class Mismatch(
        val conflict: Conflict,
        val blockedNewChange: Boolean,
        val changedSinceShown: Boolean = false,
    ) : OperationResult
    data object NoBackup : OperationResult

    /** 已与备份一致：没有写入，备份和撤销记录已清除。 */
    data object AlreadyRestored : OperationResult
    data object NothingToCheck : OperationResult
    data object NothingToUndo : OperationResult

    /** 涉及的项已在别处被改动：没有写入，撤销记录已清除。 */
    data class ChangedElsewhere(val snapshot: CredentialSnapshot) : OperationResult

    /** 写入会让当前首选失效，没有写入；撤销时撤销记录已清除，保存或撤回时本机记录不变。 */
    data class PrimaryWouldBreak(val snapshot: CredentialSnapshot) : OperationResult

    /** 小米系统的「USB 调试（安全设置）」没打开：没有写入，也没有留下操作记录。 */
    data class AdbSecurityOff(val snapshot: CredentialSnapshot) : OperationResult

    /** 目标组件已被卸载或停用，没有写入。 */
    data object TargetUnavailable : OperationResult

    /** 等用户确认，没有写入；[changedSincePreview] 为真表示设置在上次预览后变了，需要重新确认。 */
    data class ConfirmRestore(val preview: RestorePreview, val changedSincePreview: Boolean) : OperationResult

    /** 没有可用连接；只由 ViewModel 给出，引擎不产生。 */
    data object NotConnected : OperationResult
}

/**
 * 凭据设置的改动引擎；通道的打开和关闭由调用方负责。
 * 写入前先持久化备份和操作记录，写入后一律以读回值判断结果。
 */
class CredentialSwitcher(
    private val settings: PrivilegedSettings,
    private val store: StateStore,
    private val log: DiagnosticsLog,
    // 只在小米系统上为 true：别的系统没有这个开关，查到的总是"没打开"
    private val checkAdbSecurity: Boolean = false,
    private val clock: () -> Long,
) {
    /** 失败时重连一次再读，仍失败则抛出异常。 */
    suspend fun readCurrent(): CredentialSnapshot = readWithRetry("读取")

    /**
     * 必须在写入前查：小米系统拒绝一次后会缓存结果，用户打开开关后马上重试仍会失败。
     * 查询出错时返回 false，由写入自己报错。
     */
    suspend fun isAdbSecurityOff(): Boolean {
        if (!checkAdbSecurity) return false
        val off = try {
            val raw = settings.adbSecurityProperty()
            (raw != null && raw !in ADB_SECURITY_ON).also { if (it) log.record("「USB 调试（安全设置）」没开（读到 \"$raw\"）") }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log.record("查询「USB 调试（安全设置）」失败：${e.summary()}")
            false
        }
        lastAdbSecurityOff = off
        return off
    }

    /** 最近一次查询结果；还没查过时为 null。 */
    var lastAdbSecurityOff: Boolean? = null
        private set

    /** 要停用的组件若已成为首选，返回 [OperationResult.PrimaryWouldBreak]，不写入。 */
    suspend fun apply(target: ChangeTarget): OperationResult {
        log.record("开始改动：${target.describe()}")
        val current = readOrFail() ?: return finish(lastReadFailure())
        settle(current)?.let { return finish(it) }
        if (target.disable.any { it in current.primary.components() }) {
            return finish(OperationResult.PrimaryWouldBreak(current))
        }
        val record = planChange(current, target)
        if (record.writes.isEmpty()) return finish(OperationResult.NoChange(current))
        return finish(writeAndVerify(record, current))
    }

    /**
     * 只撤销最近一次改动，撤销本身不能再撤销。
     * 最近一次改动没核对完且已不在时，不会越过它去撤更早的改动，而是在一次提交里清除两条记录，
     * 返回 [OperationResult.ChangedElsewhere]。
     */
    suspend fun undo(): OperationResult {
        log.record("开始撤销")
        val current = readOrFail() ?: return finish(lastReadFailure())
        val unsettled = store.load()
        val unfinished = unsettled.pending?.takeIf { it.supersedesUndo }
        if (unfinished != null && unsettled.undo != null &&
            !unfinished.reachedAfter(current) && unfinished.stillBefore(current)
        ) {
            log.record("上一次操作（${unfinished.kind}）已不在（没写进去或已在别处改回），清除记录；不撤更早的改动，更早的撤销记录一并作废")
            val cleared = unsettled.withoutPending(unfinished, nothingChanged = true)
            if (!store.commit(cleared)) {
                log.record("清除上一次操作的记录和撤销记录失败（写入存储失败）")
                return finish(OperationResult.Failed(FailureCause.Message.SETTLE_NOT_PERSISTED, RollbackResult.NotNeeded))
            }
            return finish(OperationResult.ChangedElsewhere(current))
        }
        settle(current)?.let { return finish(it) }
        val state = store.load()
        val undo = state.undo ?: return finish(OperationResult.NothingToUndo)
        // 撤销记录存的是读回值，对不上说明已在别处被改动
        if (!undo.reachedAfter(current)) {
            commitOrLog(state.copy(undo = null), "清除撤销记录")
            return finish(OperationResult.ChangedElsewhere(current))
        }
        val record = planBackTo(current, undo, ChangeKind.UNDO)
        if (dropsPrimary(current, record)) {
            commitOrLog(state.copy(undo = null), "清除撤销记录")
            return finish(OperationResult.PrimaryWouldBreak(current))
        }
        if (record.writes.isEmpty()) {
            commitOrLog(state.copy(undo = null), "清除撤销记录")
            return finish(OperationResult.Verified(ChangeKind.UNDO, current))
        }
        return finish(writeAndVerify(record, current))
    }

    /** 不写系统设置；已与备份一致时清除备份和撤销记录，返回 [OperationResult.AlreadyRestored]。 */
    suspend fun previewRestore(): OperationResult {
        log.record("开始预览恢复")
        if (store.load().backup == null) return finish(OperationResult.NoBackup)
        val current = readOrFail() ?: return finish(lastReadFailure())
        settle(current)?.let { return finish(it) }
        return finish(restorePreview(current, changedSincePreview = false))
    }

    /** [previewed] 是用户确认时看到的值；设置已变化时不写入，返回新的预览供重新确认。 */
    suspend fun restore(previewed: CredentialSnapshot): OperationResult {
        log.record("开始恢复")
        if (store.load().backup == null) return finish(OperationResult.NoBackup)
        val current = readOrFail() ?: return finish(lastReadFailure())
        // 预览之后可能又有操作没完成，不能直接按旧预览写入
        settle(current)?.let { return finish(it) }
        // 按原始值比较，任何一项变化都要重新确认
        if (current != previewed) {
            log.record("预览之后设置有变化，没有写入，请重新确认")
            return finish(restorePreview(current, changedSincePreview = true))
        }
        val (_, record) = planRestoreOrClear(current) ?: return finish(OperationResult.AlreadyRestored)
        return finish(writeAndVerify(record, current))
    }

    /**
     * 恢复到待核对操作之前，只写回它写过的项。
     * [shown] 是用户在差异表里看到的值；记录涉及的项已变化时不写入，返回新的差异供重新选择。
     * 被撤回的是用户改动时，更早的撤销记录在撤回开始时就作废，不等撤回完成。
     */
    suspend fun revertPending(shown: CredentialSnapshot): OperationResult {
        log.record("开始恢复到这次操作之前")
        val pending = store.load().pending ?: return finish(OperationResult.NothingToCheck)
        if (!pending.canRevert) {
            log.record("记录（${pending.kind}）没有操作之前的值")
            return finish(OperationResult.Failed(FailureCause.Message.CANNOT_REVERT, RollbackResult.NotNeeded))
        }
        val current = readOrFail() ?: return finish(lastReadFailure())
        // 只比较差异表列出的项；其余项撤回不碰，变了也不影响
        if (pending.changes.any { current[it.key] != shown[it.key] }) {
            log.record("看到差异之后设置有变化，没有写入，请重新选择")
            return finish(
                OperationResult.Mismatch(Conflict(pending, current), blockedNewChange = false, changedSinceShown = true),
            )
        }
        // 不调用 settle()：它要处理的正是这条记录。
        // createdBackup 不能照搬撤销记录上的值：那说的是更早那次改动，撤回后系统仍处于那次改动之后，备份还要用
        val record = if (pending.kind == ChangeKind.REVERT) {
            planRevertRetry(current, pending)
        } else {
            planBackTo(current, pending, ChangeKind.REVERT).copy(createdBackup = pending.dropsBackupIfNothingChanged)
        }
        // 撤回还没开始，记录和更早的撤销记录都保留
        if (dropsPrimary(current, record)) return finish(OperationResult.PrimaryWouldBreak(current))
        val dropUndo = pending.supersedesUndo
        if (record.writes.isEmpty()) {
            val state = store.load()
            val done = finalized(state, record, current)
            if (commitOrLog(if (dropUndo) done.copy(undo = null) else done, "清除操作记录") && dropUndo && state.undo != null) {
                log.record(UNDO_DROPPED)
            }
            return finish(OperationResult.Verified(ChangeKind.REVERT, current))
        }
        return finish(writeAndVerify(record, current, dropUndo))
    }

    suspend fun recheck(): OperationResult {
        log.record("开始重新核对")
        val pending = store.load().pending ?: return finish(OperationResult.NothingToCheck)
        return finish(verify(pending))
    }

    // 处理上一条待核对记录；返回 null 才能开始新操作，返回结果时没有写过任何设置
    private fun settle(current: CredentialSnapshot): OperationResult? {
        val state = store.load()
        val pending = state.pending ?: return null
        val settled = when {
            pending.reachedAfter(current) -> {
                log.record("上一次操作（${pending.kind}）核对通过，先收尾")
                finalized(state, pending, current)
            }
            // 撤回记录除外：一项都没写进去时，系统仍停在原操作写了一半的状态
            pending.stillBefore(current) && pending.kind != ChangeKind.REVERT -> {
                val cleared = state.withoutPending(pending, nothingChanged = true)
                log.record(
                    "上一次操作（${pending.kind}）已不在（没写进去或已在别处改回），清除记录" +
                        if (state.undo != null && cleared.undo == null) "；更早的撤销记录一并作废" else "",
                )
                cleared
            }
            else -> {
                // 可能只写了一部分，或在别处被改过，不能丢掉这条记录
                log.record("上一次操作（${pending.kind}）的结果不一致，不做新的修改")
                return OperationResult.Mismatch(Conflict(pending, current), blockedNewChange = true)
            }
        }
        if (store.commit(settled)) return null
        log.record("保存上一次操作的核对结果失败（写入存储失败）")
        return OperationResult.Failed(FailureCause.Message.SETTLE_NOT_PERSISTED, RollbackResult.NotNeeded)
    }

    // 备份已被 settle() 清掉时也返回 null：那次改动没有生效，系统就是备份时的值
    private fun planRestoreOrClear(current: CredentialSnapshot): Pair<Backup, ChangeRecord>? {
        val state = store.load()
        val backup = state.backup ?: return null
        val record = planRestore(current, backup.snapshot)
        if (record.writes.isNotEmpty()) return backup to record
        commitOrLog(state.copy(backup = null, undo = null), "清除备份")
        return null
    }

    private suspend fun restorePreview(current: CredentialSnapshot, changedSincePreview: Boolean): OperationResult {
        val (backup, _) = planRestoreOrClear(current) ?: return OperationResult.AlreadyRestored
        // 确认之后也写不进去，不让用户白确认一次
        if (isAdbSecurityOff()) return OperationResult.AdbSecurityOff(current)
        val preview = RestorePreview(backup.createdAtMillis, current, restoreRows(current, backup.snapshot))
        return OperationResult.ConfirmRestore(preview, changedSincePreview)
    }

    private suspend fun writeAndVerify(
        planned: ChangeRecord,
        current: CredentialSnapshot,
        dropUndo: Boolean = false,
    ): OperationResult {
        if (isAdbSecurityOff()) return OperationResult.AdbSecurityOff(current)
        val state = store.load()
        // 连续改动时，备份始终是第一次改动前的值
        val createsBackup = state.backup == null && planned.kind.isUserChange
        val record = if (createsBackup) planned.copy(createdBackup = true) else planned
        val backup = if (createsBackup) Backup(current, clock()) else state.backup
        val undo = if (dropUndo) null else state.undo
        // 写入前先落盘，中途被打断才能回来核对；备份和操作记录必须一次提交，避免只留下备份
        if (!store.commit(state.copy(backup = backup, pending = record, undo = undo))) return notPersisted()
        if (createsBackup) log.record("已备份改动前的值")
        if (state.undo != null && undo == null) log.record(UNDO_DROPPED)
        writeAll(record)?.let { failed ->
            // 只有确认已回滚才退回存储状态，否则保留记录供重新核对
            if (failed.rollback == RollbackResult.Succeeded) commitOrLog(state, "清除操作记录")
            return failed
        }
        return verify(record)
    }

    private suspend fun writeAll(record: ChangeRecord): OperationResult.Failed? {
        val attempted = mutableListOf<KeyChange>()
        for (change in record.writes) {
            attempted += change
            try {
                settings.write(change.key, change.after)
                log.record("写入 ${change.key.settingName}=${change.after.describe()}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val diagnostic = e.summary()
                log.record("写入 ${change.key.settingName} 失败：$diagnostic")
                if (e is ChannelLostException) reconnect()
                val denied = e is CommandFailedException && "WRITE_SECURE_SETTINGS" in e.stderr
                val cause = if (denied) FailureCause.WriteDenied(diagnostic) else FailureCause.Raw(diagnostic)
                return OperationResult.Failed(cause, rollback(attempted, record))
            }
        }
        return null
    }

    private suspend fun rollback(attempted: List<KeyChange>, record: ChangeRecord): RollbackResult {
        var firstError: String? = null
        for (change in attempted) {
            val before = checkNotNull(change.before) { "written change has no before value" }
            try {
                settings.write(change.key, before)
                log.record("撤回 ${change.key.settingName}=${before.describe()}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.record("撤回 ${change.key.settingName} 失败：${e.summary()}")
                if (firstError == null) firstError = e.summary()
            }
        }
        // 写命令没报错不等于已经回滚，以读回值为准
        val actual = readBack()
        return when {
            actual != null && record.stillBefore(actual) -> RollbackResult.Succeeded
            firstError != null -> RollbackResult.Failed(firstError)
            else -> RollbackResult.NotConfirmed(actual)
        }
    }

    // 对不上时不回滚：系统可能只调整了顺序或格式，回滚会撤掉实际成功的改动
    private suspend fun verify(record: ChangeRecord): OperationResult {
        val actual = readBack() ?: return OperationResult.Unverifiable(record)
        if (!record.reachedAfter(actual)) {
            return OperationResult.Mismatch(Conflict(record, actual), blockedNewChange = false)
        }
        // 没落盘时待核对记录还在，之后可以重新核对
        commitOrLog(finalized(store.load(), record, actual), "保存核对结果")
        return OperationResult.Verified(record.kind, actual)
    }

    private fun finalized(state: PersistedState, record: ChangeRecord, actual: CredentialSnapshot): PersistedState =
        when (record.kind) {
            // 没有实际写入的改动不产生撤销记录
            ChangeKind.PASSKEY, ChangeKind.AUTOFILL, ChangeKind.UNIFY -> state.copy(
                pending = null,
                undo = if (record.writes.isEmpty()) state.undo else record.settledAt(actual),
            )
            ChangeKind.UNDO -> state.copy(pending = null, undo = null)
            ChangeKind.RESTORE -> state.copy(backup = null, pending = null, undo = null)
            // 备份若是被撤回的操作新建的，留着会被误当成使用本 App 之前的设置
            ChangeKind.REVERT -> state.copy(pending = null, backup = if (record.createdBackup) null else state.backup)
        }

    private var readFailure: String = ""

    private suspend fun readOrFail(): CredentialSnapshot? = try {
        readCurrent()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        readFailure = e.summary()
        null
    }

    private fun lastReadFailure() = OperationResult.Failed(FailureCause.Raw(readFailure), RollbackResult.NotNeeded)

    private suspend fun readWithRetry(label: String): CredentialSnapshot {
        lateinit var last: Exception
        repeat(2) { attempt ->
            try {
                val snapshot = settings.readSnapshot()
                log.record("$label：${snapshot.describe()}")
                return snapshot
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                log.record("${label}失败：${e.summary()}")
                if (attempt == 0 && !reconnect()) throw e
            }
        }
        throw last
    }

    private suspend fun readBack(): CredentialSnapshot? = try {
        readWithRetry("读回")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun reconnect(): Boolean {
        val reconnected = try {
            settings.reconnect()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        log.record("重连：${if (reconnected) "成功" else "失败"}")
        return reconnected
    }

    private fun notPersisted(): OperationResult.Failed {
        log.record("无法保存备份和本次操作的记录（写入存储失败）")
        return OperationResult.Failed(
            FailureCause.Message.RECORD_NOT_PERSISTED,
            RollbackResult.NotNeeded,
        )
    }

    // 提交失败只记日志：存储保持原样，记录和入口都还在，下次操作会再处理
    private fun commitOrLog(state: PersistedState, what: String): Boolean {
        val persisted = store.commit(state)
        if (!persisted) log.record("${what}失败（写入存储失败）")
        return persisted
    }

    private fun finish(result: OperationResult): OperationResult {
        log.record(
            "结果：" + when (result) {
                is OperationResult.Verified -> "已核对（${result.kind}）"
                is OperationResult.NoChange -> "已经是目标值，没有修改"
                is OperationResult.Failed -> "失败（${result.cause.diagnostic}）；撤回：${result.rollback.describe()}"
                is OperationResult.Unverifiable -> "无法核对（读不回）"
                is OperationResult.Mismatch ->
                    "不一致（${result.conflict.record.kind}）" +
                        (if (result.blockedNewChange) "，没有做新的修改" else "") +
                        (if (result.changedSinceShown) "，看到差异之后设置有变化，没有写入" else "")
                OperationResult.NoBackup -> "没有备份"
                OperationResult.AlreadyRestored -> "已经是备份的值，已清除备份"
                OperationResult.NothingToCheck -> "没有待核对的操作"
                OperationResult.NothingToUndo -> "没有可撤销的改动"
                is OperationResult.ChangedElsewhere -> "涉及的项已在别处被改动，未撤销"
                is OperationResult.PrimaryWouldBreak -> "会让当前首选失效（或要关掉的已是首选），没有写入"
                is OperationResult.AdbSecurityOff -> "「USB 调试（安全设置）」没开，没有写入"
                OperationResult.TargetUnavailable -> "目标提供方不可用"
                is OperationResult.ConfirmRestore ->
                    "等待确认恢复（${result.preview.rows.count { it.changes }} 项不同）" +
                        if (result.changedSincePreview) "，预览之后设置有变化" else ""
                OperationResult.NotConnected -> "未连接"
            },
        )
        return result
    }

    private fun RollbackResult.describe(): String = when (this) {
        RollbackResult.NotNeeded -> "不需要"
        RollbackResult.Succeeded -> "成功"
        is RollbackResult.Failed -> "失败（$cause）"
        is RollbackResult.NotConfirmed -> if (actual == null) "读不回，未确认" else "读回不一致（${actual.describe()}）"
    }

    private fun ChangeTarget.describe(): String = if (enable.isNotEmpty() || disable.isNotEmpty()) {
        fun Set<ComponentId>.flatList() = if (isEmpty()) "无" else joinToString("、") { it.flatten() }
        "管理其他提供方：打开 ${enable.flatList()}；关掉 ${disable.flatList()}"
    } else {
        listOfNotNull(
            passkey?.let { "通行密钥 ${it.flatten()}" },
            "通行密钥 无（取消首选）".takeIf { clearPrimary },
            autofill?.let { "密码填充 ${it.flatten()}" },
            "密码填充 无".takeIf { clearAutofill },
        ).joinToString("，")
    }

    private fun Exception.summary(): String = "${javaClass.simpleName}: ${message.orEmpty()}"

    private companion object {
        // 与系统的 SystemProperties.getBoolean(key, false) 判断一致
        val ADB_SECURITY_ON = setOf("1", "true", "y", "yes", "on")
        const val UNDO_DROPPED = "撤回的是没核对通过的改动，更早的撤销记录一并作废"
    }
}

/**
 * 接受当前配置：只清除本机记录，不写系统设置，也不需要连接。返回是否已落盘。
 * [actual] 是差异里读到的值，用来判断那次操作是否一项都没生效。
 */
fun acceptPendingChange(store: StateStore, log: DiagnosticsLog, actual: CredentialSnapshot): Boolean {
    val state = store.load()
    val pending = state.pending ?: run {
        log.record("接受当前配置：没有待核对的操作")
        return true
    }
    val accepted = state.withoutPending(pending, nothingChanged = pending.stillBefore(actual))
    val persisted = store.commit(accepted)
    val droppedBackup = state.backup != null && accepted.backup == null
    val droppedUndo = state.undo != null && accepted.undo == null
    log.record(
        "接受当前配置（${pending.kind}）：" + when {
            !persisted -> "清除操作记录失败（写入存储失败）"
            droppedBackup -> "已清除操作记录和这次新建的备份"
            else -> "已清除操作记录"
        } + if (persisted && droppedUndo) "；更早的撤销记录一并作废" else "",
    )
    return persisted
}

// 旧撤销记录必须与待核对记录在同一次提交里作废，否则「撤销上一次改动」会越过它去改更早的项
private fun PersistedState.withoutPending(record: ChangeRecord, nothingChanged: Boolean): PersistedState = copy(
    pending = null,
    backup = if (nothingChanged && record.dropsBackupIfNothingChanged) null else backup,
    undo = if (record.supersedesUndo) null else undo,
)

// 不能用 planBackTo：它会把原操作写了一半的值写回去
private fun planRevertRetry(current: CredentialSnapshot, revert: ChangeRecord): ChangeRecord = ChangeRecord(
    ChangeKind.REVERT,
    revert.changes.map { KeyChange(it.key, current[it.key], it.after, Match.SAME) },
    revert.createdBackup,
)

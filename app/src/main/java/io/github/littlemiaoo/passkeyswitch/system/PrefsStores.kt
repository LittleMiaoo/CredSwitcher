package io.github.littlemiaoo.passkeyswitch.system

import android.content.Context
import io.github.littlemiaoo.passkeyswitch.core.Backup
import io.github.littlemiaoo.passkeyswitch.core.BackupStore
import io.github.littlemiaoo.passkeyswitch.core.PendingCheck
import io.github.littlemiaoo.passkeyswitch.core.PendingCheckStore
import io.github.littlemiaoo.passkeyswitch.core.StateCodec

private const val PREFS = "state"

// 用 commit() 同步写入：进程可能随后被杀，数据必须已经落盘

class PrefsBackupStore(context: Context) : BackupStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun load(): Backup? = prefs.getString(KEY, null)?.let(StateCodec::decodeBackup)

    override fun save(backup: Backup) {
        prefs.edit().putString(KEY, StateCodec.encodeBackup(backup)).commit()
    }

    override fun clear() {
        prefs.edit().remove(KEY).commit()
    }

    private companion object {
        const val KEY = "backup"
    }
}

class PrefsPendingCheckStore(context: Context) : PendingCheckStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun load(): PendingCheck? = prefs.getString(KEY, null)?.let(StateCodec::decodePending)

    override fun save(check: PendingCheck) {
        prefs.edit().putString(KEY, StateCodec.encodePending(check)).commit()
    }

    override fun clear() {
        prefs.edit().remove(KEY).commit()
    }

    private companion object {
        const val KEY = "pending_check"
    }
}

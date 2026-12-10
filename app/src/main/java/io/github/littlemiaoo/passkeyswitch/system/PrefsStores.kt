package io.github.littlemiaoo.passkeyswitch.system

import android.content.Context
import io.github.littlemiaoo.passkeyswitch.core.KeyValueFile

/** 用 commit() 同步写入并返回结果：改系统设置之前，数据必须已经落盘。 */
class PrefsKeyValueFile(context: Context) : KeyValueFile {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun read(key: String): String? = prefs.getString(key, null)

    override fun commit(changes: Map<String, String?>): Boolean {
        val editor = prefs.edit()
        for ((key, value) in changes) {
            if (value == null) editor.remove(key) else editor.putString(key, value)
        }
        return editor.commit()
    }

    private companion object {
        const val PREFS = "state"
    }
}

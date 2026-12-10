package io.github.littlemiaoo.passkeyswitch.adb

import android.content.Context
import com.flyfishxu.kadb.cert.KadbCert
import com.flyfishxu.kadb.cert.OkioFilePrivateKeyStore
import okio.Path.Companion.toOkioPath
import java.io.File

/** 密钥对保存在 App 私有目录。 */
object AdbIdentity {
    @Volatile
    private var configured = false

    fun ensureConfigured(context: Context) {
        if (configured) return
        synchronized(this) {
            if (configured) return
            val keyFile = File(File(context.applicationContext.filesDir, "adb"), "adbkey.pem")
            KadbCert.configure(OkioFilePrivateKeyStore(keyFile.toOkioPath()))
            configured = true
        }
    }
}

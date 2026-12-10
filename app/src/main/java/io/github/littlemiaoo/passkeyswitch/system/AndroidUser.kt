package io.github.littlemiaoo.passkeyswitch.system

import android.os.Process

object AndroidUser {
    /** UserHandle.getIdentifier 不是公开 API，这里按 uid = 用户 ID × 100000 + 应用 ID 计算。 */
    fun id(): Int = Process.myUid() / PER_USER_RANGE

    private const val PER_USER_RANGE = 100_000
}

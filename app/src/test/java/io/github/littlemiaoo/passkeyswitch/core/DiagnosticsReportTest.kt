package io.github.littlemiaoo.passkeyswitch.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class DiagnosticsReportTest {
    private val device = DeviceInfo("Xiaomi", "2509FPN0BC", "Xiaomi", "OS4.0.3.0.WOMCNXM", "OS4.0.3.0.WOMCNXM", "17", 37, "1.0")
    private val current = CredentialSnapshot(
        SettingValue.Unset, SettingValue.Present(""), SettingValue.Present("com.onepassword.android/.Autofill"),
    )
    private val utc = ZoneId.of("UTC")

    @Test fun formatsCompactReport() = assertEquals(
        """
        [CredSwitcher 诊断] 1.0
        设备: Xiaomi 2509FPN0BC (Xiaomi)
        系统: OS4.0.3.0.WOMCNXM / OS4.0.3.0.WOMCNXM / Android 17 (API 37)
        通道: 无线调试
        提供方: com.xiaomi.passkey/com.xiaomi.passkey.ProviderService, com.onepassword.android/com.onepassword.android.CredentialService
        当前: enabled=未设置 primary=(空) autofill=com.onepassword.android/.Autofill
        备份: 无
        记录:
        00:00:01 读取当前设置
        """.trimIndent(),
        DiagnosticsReport.format(
            device, ChannelKind.WIRELESS_DEBUGGING, listOf(X, OP), current,
            null, listOf(LogEntry(1000L, "读取当前设置")), utc,
        ),
    )

    @Test fun channelNullRendersUnauthorized() =
        assertTrue("通道: 未授权" in DiagnosticsReport.format(device, null, emptyList(), null, null, emptyList(), utc))

    @Test fun shizukuChannelIsNamed() =
        assertTrue("通道: Shizuku" in DiagnosticsReport.format(device, ChannelKind.SHIZUKU, emptyList(), null, null, emptyList(), utc))

    @Test fun backupRendersSameAsCurrentLine() {
        val report = DiagnosticsReport.format(device, null, emptyList(), null, Backup(current, 0L), emptyList(), utc)
        assertTrue("备份: enabled=未设置 primary=(空) autofill=com.onepassword.android/.Autofill" in report)
    }

    @Test fun unknownCurrentRendersUnknown() =
        assertTrue("当前: 未读取" in DiagnosticsReport.format(device, null, emptyList(), null, null, emptyList(), utc))
}

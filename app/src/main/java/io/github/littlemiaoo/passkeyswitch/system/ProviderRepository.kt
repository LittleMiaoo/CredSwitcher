package io.github.littlemiaoo.passkeyswitch.system

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Resources
import io.github.littlemiaoo.passkeyswitch.R
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.NameBrackets
import io.github.littlemiaoo.passkeyswitch.core.PasskeySupport
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.ProviderSource
import io.github.littlemiaoo.passkeyswitch.core.distinctDisplayNames
import io.github.littlemiaoo.passkeyswitch.core.passkeySupport
import io.github.littlemiaoo.passkeyswitch.core.providerDisplayName
import org.xmlpull.v1.XmlPullParser

/**
 * 只列普通提供方：只声明系统专用 action 的组件由系统始终启用，系统设置页也不当作可选项。
 * 密码填充列表同样排除系统 CredentialManager 的填充服务。
 */
class ProviderRepository(context: Context) : ProviderSource {
    private val appContext = context.applicationContext
    private val pm = appContext.packageManager

    override fun providers(): List<ProviderEntry> = queryEntries(
        action = CREDENTIAL_ACTION,
        permission = Manifest.permission.BIND_CREDENTIAL_PROVIDER_SERVICE,
        flags = PackageManager.GET_META_DATA,
    ) { info -> passkeySupport(readCapabilities(info)) }

    override fun autofillServices(): List<ProviderEntry> {
        val excluded = frameworkDefaultAutofill()
        return queryEntries(
            action = AUTOFILL_ACTION,
            permission = Manifest.permission.BIND_AUTOFILL_SERVICE,
            flags = 0,
            exclude = excluded,
        ) { PasskeySupport.UNKNOWN }
    }

    private fun queryEntries(
        action: String,
        permission: String,
        flags: Int,
        exclude: ComponentId? = null,
        passkeyOf: (ServiceInfo) -> PasskeySupport,
    ): List<ProviderEntry> {
        val services = pm.queryIntentServices(
            Intent(action),
            PackageManager.ResolveInfoFlags.of(flags.toLong()),
        ).mapNotNull { it.serviceInfo }
            // 系统只认声明了这个权限的服务
            .filter { it.permission == permission }
            .distinctBy { ComponentId(it.packageName, it.name) }
            .filter { exclude == null || ComponentId(it.packageName, it.name) != exclude }
        val servicesPerPackage = services.groupingBy { it.packageName }.eachCount()
        // 每次重新取：语言可能在运行期间切换
        val brackets = NameBrackets(
            open = appContext.getString(R.string.name_suffix_open),
            close = appContext.getString(R.string.name_suffix_close),
        )
        val entries = services.map { info ->
            val hasOwnLabel = info.labelRes != 0 || info.nonLocalizedLabel != null
            ProviderEntry(
                component = ComponentId(info.packageName, info.name),
                displayName = providerDisplayName(
                    appLabel = info.applicationInfo.loadLabel(pm).toString(),
                    serviceLabel = if (hasOwnLabel) info.loadLabel(pm).toString() else null,
                    className = info.name,
                    packageName = info.packageName,
                    packageHasMultipleServices = (servicesPerPackage[info.packageName] ?: 0) > 1,
                    brackets = brackets,
                ),
                isSystem = info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
                passkey = passkeyOf(info),
            )
        }
        return distinctDisplayNames(entries, brackets).sortedWith(compareBy({ it.isSystem }, { it.displayName }))
    }

    // capability 的 name 属性通常不带命名空间，所以先读无命名空间的，再读 android 命名空间的
    private fun readCapabilities(info: ServiceInfo): List<String>? = try {
        info.loadXmlMetaData(pm, CREDENTIAL_PROVIDER_META)?.use { parser ->
            val names = mutableListOf<String>()
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "capability") {
                    val name = parser.getAttributeValue(null, "name")
                        ?: parser.getAttributeValue(ANDROID_NS, "name")
                    if (name != null) names += name
                }
                event = parser.next()
            }
            names
        }
    } catch (e: Exception) {
        null
    }

    override fun credentialAutofillService(): ComponentId? = frameworkDefaultAutofill()

    private fun frameworkDefaultAutofill(): ComponentId? = try {
        val res = Resources.getSystem()
        val id = res.getIdentifier("config_defaultCredentialManagerAutofillService", "string", "android")
        if (id == 0) null else res.getString(id).takeIf { it.isNotEmpty() }?.let { ComponentId.parse(it) }
    } catch (e: Exception) {
        null
    }

    override fun labelOf(packageName: String): String? = try {
        pm.getApplicationInfo(packageName, 0).loadLabel(pm).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    private companion object {
        const val CREDENTIAL_ACTION = "android.service.credentials.CredentialProviderService"
        const val AUTOFILL_ACTION = "android.service.autofill.AutofillService"
        const val CREDENTIAL_PROVIDER_META = "android.credentials.provider"
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    }
}

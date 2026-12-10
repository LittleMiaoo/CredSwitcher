package io.github.littlemiaoo.passkeyswitch.system

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import io.github.littlemiaoo.passkeyswitch.core.ComponentId
import io.github.littlemiaoo.passkeyswitch.core.ProviderEntry
import io.github.littlemiaoo.passkeyswitch.core.ProviderSource
import io.github.littlemiaoo.passkeyswitch.core.distinctDisplayNames
import io.github.littlemiaoo.passkeyswitch.core.providerDisplayName

/** 只列普通提供方：只声明系统专用 action 的组件由系统始终启用，系统设置页也不当作可选项。 */
class ProviderRepository(context: Context) : ProviderSource {
    private val pm = context.applicationContext.packageManager

    override fun providers(): List<ProviderEntry> {
        val services = pm.queryIntentServices(
            Intent(SERVICE_ACTION),
            PackageManager.ResolveInfoFlags.of(0),
        ).mapNotNull { it.serviceInfo }
            // 系统只认声明了这个权限的服务
            .filter { it.permission == Manifest.permission.BIND_CREDENTIAL_PROVIDER_SERVICE }
            .distinctBy { ComponentId(it.packageName, it.name) }
        val servicesPerPackage = services.groupingBy { it.packageName }.eachCount()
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
                ),
                isSystem = info.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM != 0,
            )
        }
        return distinctDisplayNames(entries).sortedWith(compareBy({ it.isSystem }, { it.displayName }))
    }

    override fun labelOf(packageName: String): String? = try {
        pm.getApplicationInfo(packageName, 0).loadLabel(pm).toString()
    } catch (e: PackageManager.NameNotFoundException) {
        null
    }

    private companion object {
        const val SERVICE_ACTION = "android.service.credentials.CredentialProviderService"
    }
}

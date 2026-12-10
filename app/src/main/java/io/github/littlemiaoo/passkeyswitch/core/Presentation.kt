package io.github.littlemiaoo.passkeyswitch.core

data class ProviderEntry(val component: ComponentId, val displayName: String, val isSystem: Boolean)

interface ProviderSource {
    fun providers(): List<ProviderEntry>
    fun labelOf(packageName: String): String?
}

/** 包内有多个服务时加后缀区分。 */
fun providerDisplayName(
    appLabel: String?,
    serviceLabel: String?,
    className: String,
    packageName: String,
    packageHasMultipleServices: Boolean,
): String {
    val name = appLabel?.takeIf { it.isNotBlank() } ?: packageName
    if (!packageHasMultipleServices) return name
    val suffix = serviceLabel?.takeIf { it.isNotBlank() && it != appLabel } ?: className.substringAfterLast('.')
    return "$name（$suffix）"
}

/** 密码填充不是刚选的管理器时返回它的名称，用于提示；否则返回 null。 */
fun autofillNotice(autofill: SettingValue, target: ComponentId, labelOf: (String) -> String?): String? {
    val raw = (autofill as? SettingValue.Present)?.raw?.takeIf { it.isNotEmpty() } ?: return null
    val packageName = ComponentId.parse(raw)?.packageName ?: raw.substringBefore('/')
    if (packageName == target.packageName) return null
    return labelOf(packageName) ?: packageName
}

/** 保证列表里没有完全相同的名称。 */
fun distinctDisplayNames(entries: List<ProviderEntry>): List<ProviderEntry> {
    fun List<ProviderEntry>.renameDuplicates(suffixOf: (ProviderEntry, List<ProviderEntry>) -> String): List<ProviderEntry> {
        val groups = groupBy { it.displayName }
        return map { entry ->
            val group = groups.getValue(entry.displayName)
            if (group.size == 1) entry else entry.copy(displayName = entry.displayName.withSuffix(suffixOf(entry, group)))
        }
    }
    return entries
        .renameDuplicates { entry, group ->
            val packagesDiffer = group.map { it.component.packageName }.toSet().size == group.size
            if (packagesDiffer) entry.component.packageName else entry.component.className.substringAfterLast('.')
        }
        .renameDuplicates { entry, _ -> entry.component.flatten() }
}

private fun String.withSuffix(suffix: String): String =
    if (endsWith("）")) dropLast(1) + "·" + suffix + "）" else "$this（$suffix）"

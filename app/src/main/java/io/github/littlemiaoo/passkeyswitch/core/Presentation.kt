package io.github.littlemiaoo.passkeyswitch.core

enum class PasskeySupport { SUPPORTED, NOT_SUPPORTED, UNKNOWN }

const val PASSKEY_TYPE_JETPACK = "androidx.credentials.TYPE_PUBLIC_KEY_CREDENTIAL"
const val PASSKEY_TYPE_PLATFORM = "android.credentials.TYPE_PUBLIC_KEY_CREDENTIAL"

/** 没有能力声明时返回 UNKNOWN，不当作不支持。 */
fun passkeySupport(capabilities: List<String>?): PasskeySupport = when {
    capabilities.isNullOrEmpty() -> PasskeySupport.UNKNOWN
    capabilities.any { it == PASSKEY_TYPE_JETPACK || it == PASSKEY_TYPE_PLATFORM } -> PasskeySupport.SUPPORTED
    else -> PasskeySupport.NOT_SUPPORTED
}

data class ProviderEntry(
    val component: ComponentId,
    val displayName: String,
    val isSystem: Boolean,
    val passkey: PasskeySupport = PasskeySupport.UNKNOWN,
)

interface ProviderSource {
    fun providers(): List<ProviderEntry>

    /** 同一应用有多个服务时各占一项；结果里的 passkey 字段没有意义。 */
    fun autofillServices(): List<ProviderEntry>
    fun labelOf(packageName: String): String?
}

data class UnifyCandidate(
    val packageName: String,
    val appLabel: String,
    val providers: List<ProviderEntry>,
    val autofill: List<ProviderEntry>,
)

/** 只列同时提供两类服务的应用。 */
fun unifyCandidates(
    providers: List<ProviderEntry>,
    autofill: List<ProviderEntry>,
    labelOf: (String) -> String?,
): List<UnifyCandidate> {
    val providersByPackage = providers.groupBy { it.component.packageName }
    val autofillByPackage = autofill.groupBy { it.component.packageName }
    return providersByPackage.keys.filter { it in autofillByPackage }
        .map { pkg ->
            UnifyCandidate(
                packageName = pkg,
                appLabel = labelOf(pkg)?.takeIf { it.isNotBlank() } ?: pkg,
                providers = providersByPackage.getValue(pkg),
                autofill = autofillByPackage.getValue(pkg),
            )
        }
        .sortedBy { it.appLabel }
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

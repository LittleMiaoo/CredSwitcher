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

    /** 系统 CredentialManager 的密码填充服务；没有配置时返回 null。 */
    fun credentialAutofillService(): ComponentId?
    fun labelOf(packageName: String): String?
}

data class UnifyCandidate(
    val packageName: String,
    val appLabel: String,
    val providers: List<ProviderEntry>,
    val autofill: List<ProviderEntry>,
)

/** 只列同时提供两类服务的应用；明确不支持通行密钥的服务不算，支持情况未知的保留。 */
fun unifyCandidates(
    providers: List<ProviderEntry>,
    autofill: List<ProviderEntry>,
    labelOf: (String) -> String?,
): List<UnifyCandidate> {
    val providersByPackage = providers.filter { it.passkey != PasskeySupport.NOT_SUPPORTED }.groupBy { it.component.packageName }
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

/** 括号随界面语言变化，半角左括号前带空格。 */
data class NameBrackets(val open: String, val close: String)

/** 包内有多个服务时加后缀区分。 */
fun providerDisplayName(
    appLabel: String?,
    serviceLabel: String?,
    className: String,
    packageName: String,
    packageHasMultipleServices: Boolean,
    brackets: NameBrackets,
): String {
    val name = appLabel?.takeIf { it.isNotBlank() } ?: packageName
    if (!packageHasMultipleServices) return name
    val suffix = serviceLabel?.takeIf { it.isNotBlank() && it != appLabel } ?: className.substringAfterLast('.')
    return "$name${brackets.open}$suffix${brackets.close}"
}

/** 保证列表里没有完全相同的名称。 */
fun distinctDisplayNames(entries: List<ProviderEntry>, brackets: NameBrackets): List<ProviderEntry> {
    fun List<ProviderEntry>.renameDuplicates(suffixOf: (ProviderEntry, List<ProviderEntry>) -> String): List<ProviderEntry> {
        val groups = groupBy { it.displayName }
        return map { entry ->
            val group = groups.getValue(entry.displayName)
            if (group.size == 1) entry else entry.copy(displayName = entry.displayName.withSuffix(suffixOf(entry, group), brackets))
        }
    }
    return entries
        .renameDuplicates { entry, group ->
            val packagesDiffer = group.map { it.component.packageName }.toSet().size == group.size
            if (packagesDiffer) entry.component.packageName else entry.component.className.substringAfterLast('.')
        }
        .renameDuplicates { entry, _ -> entry.component.flatten() }
}

private fun String.withSuffix(suffix: String, brackets: NameBrackets): String =
    if (endsWith(brackets.close)) {
        removeSuffix(brackets.close) + "·" + suffix + brackets.close
    } else {
        this + brackets.open + suffix + brackets.close
    }

package io.github.littlemiaoo.passkeyswitch.core

/** [className] 始终是完整类名。 */
data class ComponentId(val packageName: String, val className: String) {
    fun flatten(): String = "$packageName/$className"

    companion object {
        /** 规则与 ComponentName.unflattenFromString 一致。 */
        fun parse(flat: String): ComponentId? {
            val sep = flat.indexOf('/')
            if (sep <= 0 || sep + 1 >= flat.length) return null
            val pkg = flat.substring(0, sep)
            val cls = flat.substring(sep + 1)
            return ComponentId(pkg, if (cls.startsWith('.')) pkg + cls else cls)
        }
    }
}

/** 忽略空项和 "null" 项，保留原顺序和写法。 */
fun SettingValue.tokens(): List<String> = when (this) {
    SettingValue.Unset -> emptyList()
    is SettingValue.Present -> raw.split(':').filter { it.isNotEmpty() && it != "null" }
}

/** 拆分规则与 AOSP 的 getStoredProviders 一致。 */
fun SettingValue.components(): Set<ComponentId> = tokens().mapNotNull(ComponentId::parse).toSet()

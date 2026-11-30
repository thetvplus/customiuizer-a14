package tv.withaibuild.customiuizer.utils

enum class PreferenceValueType {
    BOOLEAN,
    INT,
    LONG,
    FLOAT,
    STRING,
    STRING_SET;

    internal fun accepts(value: Any?): Boolean = when (this) {
        BOOLEAN -> value is Boolean
        INT -> value is Int
        LONG -> value is Long
        FLOAT -> value is Float
        STRING -> value is String
        STRING_SET -> value is Set<*> && value.all { it is String }
    }
}

/**
 * Resolves the persisted type of a preference key from generated catalog metadata.
 *
 * Action selectors also persist typed child keys. Families without a known storage
 * contract return null and use the caller's existing untyped fallback.
 */
internal object PreferenceValueTypes {

    @JvmStatic
    fun resolve(key: String): PreferenceValueType? {
        val storage = storagePreferenceKey(key) ?: key
        CurrentPreferenceCatalog.VALUE_TYPES[storage]?.let { return it }
        CurrentPreferenceCatalog.VALUE_TYPES[key]?.let { return it }
        return inferDynamic(storage)
    }

    private fun inferDynamic(storage: String): PreferenceValueType? {
        return when {
            // This feature-only toggle has no preference widget declaring its storage type.
            storage == "pref_key_system_ls_force_systemfonts" -> PreferenceValueType.BOOLEAN
            storage.startsWith("pref_key_launcher_renameapps_list:") -> PreferenceValueType.STRING
            storage.startsWith("pref_key_system_cleanopenwith_apps_") && '|' in storage -> PreferenceValueType.INT
            storage.endsWith("_apps") || storage.endsWith("_black") -> PreferenceValueType.STRING_SET
            storage.endsWith("_app") || storage.endsWith("_activity") || storage.endsWith("_shortcut") ||
                storage.endsWith("_shortcut_intent") || storage.endsWith("_shortcut_name") -> PreferenceValueType.STRING
            storage.endsWith("_action") || storage.endsWith("_toggle") || storage.endsWith("_user") -> PreferenceValueType.INT
            else -> null
        }
    }
}

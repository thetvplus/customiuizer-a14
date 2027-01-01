package tv.withaibuild.customiuizer.utils

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Bounded preference contract; also usable by the settings process without the Hook API. */
internal object WifiAutomaticSettings {
    const val PREFIX = "system_wifiauto_"
    const val REFRESH = "tv.withaibuild.customiuizer.mods.action.WifiAutomaticRefresh"
    const val MAX_RULES = 32
    const val KEEP = -1
    private val mac = Regex("[0-9a-f]{2}(:[0-9a-f]{2}){5}")

    data class Identity(val ssid: String, val bssid: String?, val binary: Boolean = false)
    data class Rule(val id: String, val name: String, val ssid: String, val bssid: String = "",
        val enabled: Boolean = true, val priority: Int = 0, val dnd: Int = KEEP, val ringer: Int = KEEP,
        val rotation: Int = KEEP, val vpn: Int = KEEP, val binary: Boolean = false) {
        val valid: Boolean get() = id.isNotBlank() && id.length <= 64 && name.isNotBlank() && name.length <= 80 &&
            validSsid(ssid, binary) && (bssid.isEmpty() || validBssid(bssid)) && priority in 0..999 &&
            dnd in -1..4 && dnd != 0 && ringer in -1..2 && rotation in -1..1 && vpn in -1..1
        val manages: Boolean get() = dnd != KEEP || ringer != KEEP || rotation != KEEP || vpn != KEEP
    }

    class Options(val source: String) {
        // Equal priority: exact AP first, then stable list order. Prepared only on configuration changes.
        private val ordered = decode(source).filter { it.enabled && it.manages }
            .sortedWith(compareByDescending<Rule> { it.priority }.thenByDescending { it.bssid.isNotEmpty() })
        val active get() = ordered.isNotEmpty()
        val audio = ordered.any { it.dnd != KEEP || it.ringer != KEEP }
        val rotation = ordered.any { it.rotation != KEEP }
        val vpn = ordered.any { it.vpn != KEEP }
        fun current(prefs: PrefMap) = source == publishedRules(prefs)

        private fun Rule.sameName(identity: Identity) = binary == identity.binary && ssid == identity.ssid

        // A higher-priority name rule wins on every AP. Otherwise keep an unreadable address pending.
        fun needsBssid(identity: Identity) = !ordered.firstOrNull { it.sameName(identity) }?.bssid.isNullOrEmpty()

        fun match(identity: Identity): Rule? {
            for (rule in ordered) if (rule.sameName(identity) && (rule.bssid.isEmpty() || rule.bssid == identity.bssid)) return rule
            return null
        }
    }

    private fun publishedRules(prefs: PrefMap): String {
        val values = prefs.getAll()
        if (values[PREFIX + "enabled"] != true) return ""
        return values[PREFIX + "rules"] as? String ?: ""
    }

    fun read(prefs: PrefMap, current: Options? = null): Options {
        val source = publishedRules(prefs)
        return if (current != null && current.source == source) current else Options(source)
    }

    fun validSsid(value: String, binary: Boolean = false): Boolean = if (binary) {
        value.length in 2..64 && value.length % 2 == 0 && value.all { it in '0'..'9' || it in 'a'..'f' }
    } else {
        value.isNotEmpty() && value != "<unknown ssid>" && value.toByteArray(Charsets.UTF_8).size <= 32
    }
    fun validBssid(value: String): Boolean = mac.matches(value) && value != "02:00:00:00:00:00" && value != "00:00:00:00:00:00"
    fun normalizedBssid(raw: String?) = raw?.lowercase(Locale.ROOT)?.takeIf(::validBssid)
    fun identity(rawSsid: String?, rawBssid: String?): Identity? {
        if (rawSsid == null) return null
        // A14 WifiSsid.toString quotes UTF-8 and renders undecodable bytes as bare lowercase hex.
        // Classify before removing quotes so a literal "fffe" stays distinct from bytes ff fe.
        if (validSsid(rawSsid, binary = true)) return Identity(rawSsid, normalizedBssid(rawBssid), binary = true)
        val ssid = rawSsid.removeSurrounding("\"")
        if (!validSsid(ssid)) return null
        return Identity(ssid, normalizedBssid(rawBssid))
    }

    fun decode(text: String): List<Rule> {
        if (text.isBlank() || text.length > 65536) return emptyList()
        return try {
            val array = JSONArray(text)
            if (array.length() > MAX_RULES) return emptyList()
            val rules = ArrayList<Rule>(array.length())
            val ids = HashSet<String>()
            repeat(array.length()) { index ->
                val value = array.getJSONObject(index)
                val rule = Rule(value.getString("id"), value.getString("name"), value.getString("ssid"),
                    value.optString("bssid").lowercase(Locale.ROOT), value.optBoolean("enabled", true), value.optInt("priority", 0),
                    value.optInt("dnd", KEEP), value.optInt("ringer", KEEP), value.optInt("rotation", KEEP), value.optInt("vpn", KEEP),
                    value.optBoolean("binary", false))
                if (!rule.valid || !ids.add(rule.id)) return emptyList()
                rules.add(rule)
            }
            rules
        } catch (_: org.json.JSONException) { emptyList() }
    }

    fun encode(rules: List<Rule>): String {
        require(rules.size <= MAX_RULES && rules.all { it.valid } && rules.map { it.id }.toSet().size == rules.size)
        return JSONArray().apply { rules.forEach { rule -> put(JSONObject().apply {
            put("id", rule.id); put("name", rule.name); put("ssid", rule.ssid); put("bssid", rule.bssid)
            if (rule.binary) put("binary", true)
            put("enabled", rule.enabled); put("priority", rule.priority); put("dnd", rule.dnd)
            put("ringer", rule.ringer); put("rotation", rule.rotation); put("vpn", rule.vpn)
        }) } }.toString()
    }
}

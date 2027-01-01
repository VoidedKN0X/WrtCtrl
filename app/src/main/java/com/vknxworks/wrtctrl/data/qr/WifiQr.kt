package com.vknxworks.wrtctrl.data.qr

/**
 * Whether the network has one password for everybody, told apart as OpenWrt's netifd-wireless.sh does ("wpa-psk2" too).
 * With Enterprise the same field is an old place for the RADIUS server's secret, with WEP the number of the key in use.
 */
internal fun onePassword(encryption: String): Boolean = encryption.startsWith("sae") || ("psk" in encryption && !encryption.startsWith("wpa3"))

/**
 * The "join this Wi-Fi" QR code phones understand: `WIFI:T:WPA;S:name;P:password;;`. Scanning it with a phone's
 * camera offers to join the network, so a visitor never has to type the password.
 */
object WifiQr {
    /** How a network is secured, as far as the code needs to say. */
    enum class Security { OPEN, WEP, WPA, SAE }

    /**
     * What the code can say about a network with uci encryption [encryption], or null when everybody has a login of their
     * own (Enterprise, and the other kinds where "key" is the RADIUS server's secret: that must never be in a code).
     */
    fun securityOf(encryption: String): Security? = when {
        encryption.isBlank() || encryption == "none" || encryption.startsWith("owe") -> Security.OPEN
        // WPA2/WPA3 mixed networks are joined as WPA: every phone can, and newer ones move up to WPA3 by themselves.
        onePassword(encryption) -> if ((encryption.startsWith("sae") || encryption.startsWith("psk3")) && "mixed" !in encryption) Security.SAE else Security.WPA
        "wep" in encryption -> Security.WEP
        else -> null
    }

    /**
     * The network's password out of its settings. With WEP, "key" can be the number of the key in use, 1 to 4 (1 when it is
     * missing), which is then in key1 to key4, and "s:" in front of a key isn't part of it (OpenWrt: hostapd_append_wep_key
     * in hostapd.sh, prepare_key_wep in netifd-wireless.sh).
     */
    fun key(encryption: String, option: (String) -> String): String {
        val key = option("key")
        if (securityOf(encryption) != Security.WEP) return key
        return when (key) { "" -> option("key1"); "1", "2", "3", "4" -> option("key$key"); else -> key }.removePrefix("s:")
    }

    /** `\`, `;`, `,`, `:` and `"` are part of the format and get a backslash. */
    internal fun escape(s: String): String = buildString {
        for (ch in s) {
            if (ch == '\\' || ch == ';' || ch == ',' || ch == ':' || ch == '"') append('\\')
            append(ch)
        }
    }

    /** The code's text, or null when there is nothing a phone could join with (no name, or no password where one is needed). */
    fun text(ssid: String, key: String, encryption: String, hidden: Boolean = false): String? {
        val security = securityOf(encryption) ?: return null
        if (ssid.isEmpty()) return null
        if (security != Security.OPEN && key.isEmpty()) return null
        return buildString {
            append("WIFI:T:")
            append(when (security) { Security.OPEN -> "nopass"; Security.WEP -> "WEP"; Security.WPA -> "WPA"; Security.SAE -> "SAE" })
            append(";S:").append(escape(ssid)).append(';')
            if (security != Security.OPEN) append("P:").append(escape(key)).append(';')
            if (hidden) append("H:true;")
            append(';')
        }
    }

    fun code(ssid: String, key: String, encryption: String, hidden: Boolean = false): QrCode? =
        text(ssid, key, encryption, hidden)?.let { QrCode.encode(it.toByteArray(Charsets.UTF_8)) }
}

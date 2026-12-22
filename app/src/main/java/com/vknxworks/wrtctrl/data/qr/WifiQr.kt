package com.vknxworks.wrtctrl.data.qr

/**
 * The "join this Wi-Fi" QR code phones understand: `WIFI:T:WPA;S:name;P:password;;`. Scanning it with a phone's
 * camera offers to join the network, so a visitor never has to type the password.
 */
object WifiQr {
    /** How a network is secured, as far as the code needs to say. */
    enum class Security { OPEN, WPA, SAE }

    /**
     * What the code can say about a network with uci encryption [encryption], or null when a code can't join it
     * (WPA-Enterprise needs a username, WEP is gone from current phones).
     */
    fun securityOf(encryption: String): Security? = when {
        encryption.isBlank() || encryption == "none" || encryption.startsWith("owe") -> Security.OPEN
        // WPA2/WPA3 mixed networks are joined as WPA: every phone can, and newer ones move up to WPA3 by themselves.
        encryption.startsWith("sae-mixed") -> Security.WPA
        encryption.startsWith("sae") -> Security.SAE
        encryption.startsWith("psk") -> Security.WPA
        else -> null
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
            append(when (security) { Security.OPEN -> "nopass"; Security.WPA -> "WPA"; Security.SAE -> "SAE" })
            append(";S:").append(escape(ssid)).append(';')
            if (security != Security.OPEN) append("P:").append(escape(key)).append(';')
            if (hidden) append("H:true;")
            append(';')
        }
    }

    fun code(ssid: String, key: String, encryption: String, hidden: Boolean = false): QrCode? =
        text(ssid, key, encryption, hidden)?.let { QrCode.encode(it.toByteArray(Charsets.UTF_8)) }
}

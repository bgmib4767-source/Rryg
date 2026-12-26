package com.jarvis.assistant.tools

/** Code-enforced safety rules for blocked financial/auth apps, sensitive inputs, and risky taps. */
object BlockedApps {

    private val BLOCKED_KEYWORDS = listOf(
        "bank", "banking", "netbanking", "upi", "paytm", "phonepe", "gpay", "tez",
        "bhim", "razorpay", "paypal", "venmo", "cashapp", "zelle", "stripe",
        "wallet", "crypto", "binance", "coinbase", "metamask", "trustwallet",
        "authenticator", "totp", "2fa", "authy", "duo",
        "1password", "bitwarden", "lastpass", "dashlane", "keepass", "protonpass",
        "hdfc", "icici", "sbi", "axis", "kotak", "chase", "wellsfargo", "citibank",
        "credential", "cred", "zerodha", "groww", "robinhood",
    )

    private val BLOCKED_PACKAGE_EXACT = setOf(
        "com.google.android.apps.walletnfcrel",
        "com.google.android.apps.nbu.paisa.user",
        "com.phonepe.app",
        "net.one97.paytm",
        "in.org.npci.upiapp",
        "com.google.android.apps.authenticator2",
        "com.azure.authenticator",
        "com.x8bit.bitwarden",
        "com.onepassword.android",
        "com.lastpass.lpandroid",
        "com.paypal.android.p2pmobile",
    )

    private val SENSITIVE_LABEL_KEYWORDS = listOf(
        "password", "passcode", "pin", "cvv", "cvc", "card number",
        "credit card", "debit card", "routing", "ssn", "aadhaar", "otp",
    )

    private val RISKY_TAP_KEYWORDS = listOf(
        "send", "post", "publish", "pay", "buy", "purchase",
        "order", "place order", "book", "checkout", "confirm payment",
        "transfer", "delete", "remove", "unsend",
    )

    fun isBlockedPackageOrApp(packageName: String?, appLabel: String?): Boolean {
        val pkg = packageName.orEmpty().lowercase()
        val label = appLabel.orEmpty().lowercase()
        if (pkg in BLOCKED_PACKAGE_EXACT) return true
        return BLOCKED_KEYWORDS.any { kw ->
            pkg.contains(kw) || label.contains(kw)
        }
    }

    fun isBlockedTextInput(isPasswordNode: Boolean, nodeLabel: String, textToType: String): Boolean {
        if (isPasswordNode) return true
        val lowerLabel = nodeLabel.lowercase()
        if (SENSITIVE_LABEL_KEYWORDS.any { lowerLabel.contains(it) }) return true
        if (containsLuhnCardNumber(textToType)) return true
        return false
    }

    fun isRiskyTapLabel(label: String): Boolean {
        val normalized = label.trim().lowercase()
        if (normalized.isEmpty()) return false
        return RISKY_TAP_KEYWORDS.any { kw ->
            normalized == kw ||
                normalized.startsWith("$kw ") ||
                normalized.endsWith(" $kw") ||
                normalized.contains(" $kw ")
        }
    }

    fun containsLuhnCardNumber(input: String): Boolean {
        val runs = Regex("[0-9][0-9\\s-]{11,22}[0-9]").findAll(input)
        for (match in runs) {
            val digits = match.value.filter { it.isDigit() }
            if (digits.length in 13..19 && passesLuhn(digits)) {
                return true
            }
        }
        return false
    }

    private fun passesLuhn(digits: String): Boolean {
        var sum = 0
        var doubleNext = false
        for (i in digits.length - 1 downTo 0) {
            var d = digits[i] - '0'
            if (doubleNext) {
                d *= 2
                if (d > 9) d -= 9
            }
            sum += d
            doubleNext = !doubleNext
        }
        return sum % 10 == 0
    }
}

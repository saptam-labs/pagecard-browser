package dev.saptam.sightsmith

/**
 * The safety gate, the same rule as the desktop build: credential and payment screens
 * are never acted on, and anything that deletes, pays or sends stops for a yes first.
 *
 * The word lists cover the languages a person is most likely to be using, because an
 * English-only list is the flaw both big clones shipped.
 */
object Safety {

    /** Zero-width and bidi control characters, the cheap way past a word list. */
    private val INVISIBLE = Regex("[\\u00AD\\u200B-\\u200F\\u202A-\\u202E\\u2060-\\u206F\\uFEFF]")

    /** What a person would read: compatibility-normalised, invisibles removed, lower case. */
    fun normalise(raw: String): String =
        INVISIBLE.replace(java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFKC), "")
            .lowercase()

    val DANGER: Map<String, List<String>> = mapOf(
        "delete" to listOf(
            "delete", "remove permanently", "erase", "format", "wipe", "trash",
            "löschen", "entfernen", "supprimer", "effacer", "eliminar", "borrar",
            "elimina", "cancella", "verwijderen", "usuń", "usun", "poista",
            "ta bort", "slet", "slett", "radiera", "删除", "删除文件", "удалить",
            "διαγραφή", "削除", "삭제", "हटाएं", "मिटाएं"
        ),
        "pay" to listOf(
            "pay", "buy", "purchase", "checkout", "place order", "confirm order",
            "bezahlen", "kaufen", "payer", "acheter", "pagar", "comprar", "paga",
            "acquista", "betalen", "kopen", "zapłać", "kup", "maksa", "betaal",
            "betal", "支付", "购买", "оплатить", "купить", "支払う", "결제", "भुगतान"
        ),
        "send" to listOf(
            "send", "submit", "post", "share", "senden", "absenden", "envoyer",
            "enviar", "invia", "verzenden", "wyślij", "lähetä",
            "发送", "отправить", "送信", "보내기", "भेजें"
        )
    )

    /** Apps whose whole purpose is a secret, so the screen is never touched. */
    val BLOCKED_PACKAGES = listOf(
        "com.onepassword", "com.agilebits", "com.x8bit.bitwarden", "com.keepassdroid",
        "com.dashlane", "com.lastpass", "com.nordpass", "com.protonpass",
        "com.google.android.apps.authenticator2", "com.authy", "com.microsoft.authenticator"
    )

    val BLOCKED_TITLES = listOf(
        "1password", "bitwarden", "keepass", "dashlane", "nordpass", "proton pass",
        "lastpass", "password", "authenticator", "sign in", "log in", "login",
        "bank", "net banking", "upi", "wallet", "card number", "cvv", "otp",
        "one-time password", "credential"
    )

    class Decision(val allowed: Boolean, val reason: String, val needsConfirm: Boolean)

    /** Null when the screen is fine to work on, otherwise why it is not. */
    fun screenBlocked(packageName: String, windowTitle: String): String? {
        val pkg = normalise(packageName)
        for (blocked in BLOCKED_PACKAGES) {
            if (pkg.startsWith(blocked)) return "this app keeps passwords, and I do not touch it"
        }
        val title = normalise(windowTitle)
        for (word in BLOCKED_TITLES) {
            if (title.contains(word)) return "this screen looks like a credential or payment screen"
        }
        return null
    }

    fun check(action: Action, packageName: String, windowTitle: String): Decision {
        screenBlocked(packageName, windowTitle)?.let { return Decision(false, it, false) }
        val blob = normalise(action.describe() + " " + action.text + " " + action.summary)
        for ((category, words) in DANGER) {
            for (word in words) {
                if (word.isNotEmpty() && blob.contains(word)) {
                    return Decision(true, "this $category step needs a yes from you before it runs", true)
                }
            }
        }
        return Decision(true, "ok", false)
    }
}

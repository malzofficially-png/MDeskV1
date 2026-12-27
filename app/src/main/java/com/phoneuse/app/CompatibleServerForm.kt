package com.phoneuse.app

/**
 * Form state for [AuthMode.COMPATIBLE]: the address being edited and the key that belongs to it. [keyText] is
 * only ever restored for the server it was saved with; changing the destination (preset or typed) clears it, so
 * an old server's key can never be saved or sent to a new one. Kept out of saveable state: only the address draft
 * survives rotation, and the key is reloaded from encrypted storage when that address is the saved server.
 */
data class CompatibleServerForm(
    val savedBaseUrl: String = "",
    val urlText: String = "",
    val keyText: String = "",
    val saved: Boolean = false,
) {
    companion object {
        fun load(savedBaseUrl: String, savedKey: String, draftUrl: String? = null): CompatibleServerForm {
            val url = draftUrl?.takeIf { it.isNotEmpty() } ?: savedBaseUrl
            val sameServer = url.trim() == savedBaseUrl
            return CompatibleServerForm(
                savedBaseUrl = savedBaseUrl,
                urlText = url,
                keyText = if (sameServer) savedKey else "",
                saved = false,
            )
        }
    }

    fun changeUrl(next: String): CompatibleServerForm =
        if (next.trim() != urlText.trim()) copy(urlText = next, keyText = "", saved = false)
        else copy(urlText = next, saved = false)

    fun changeKey(next: String): CompatibleServerForm = copy(keyText = next, saved = false)

    /** After the store accepted the address and key together. */
    fun accepted(baseUrl: String): CompatibleServerForm =
        copy(savedBaseUrl = baseUrl, urlText = baseUrl, saved = true)
}

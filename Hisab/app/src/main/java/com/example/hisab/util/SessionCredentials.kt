package com.example.hisab.util

/** Account-bound session access used by startup; storage remains encrypted in TokenManager. */
interface SessionCredentials {
    fun getUserId(): String?
    fun getToken(): String?
    fun clearAll()
    fun cachePrivacyVersion(userId: String, version: String?)
    fun cachedPrivacyVersion(userId: String): String?
    fun snapshot(): SavedSession? {
        val owner = getUserId()?.takeIf { it.isNotBlank() } ?: return null
        val token = getToken()?.takeIf { it.isNotBlank() } ?: return null
        return SavedSession(owner, token)
    }
    fun clearIfMatching(token: String): Boolean {
        if (getToken() != token) return false
        clearAll(); return true
    }
    fun clearForAccount(accountId: String): Boolean {
        val saved = snapshot()?.takeIf { it.userId == accountId } ?: return false
        return clearIfMatching(saved.token)
    }
}

data class SavedSession(val userId: String, val token: String) {
    override fun toString() = "SavedSession(userId=$userId, token=redacted)"
}

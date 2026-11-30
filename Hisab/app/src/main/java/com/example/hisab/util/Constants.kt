package com.example.hisab.util

import com.example.hisab.BuildConfig
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object Constants {
    const val API_BASE_URL = BuildConfig.API_BASE_URL
    const val DEFAULT_GOOGLE_AVATAR_URL = "https://ssl.gstatic.com/images/branding/product/1x/avatar_circle_blue_512dp.png"

    fun legacyUploadName(path: String?): String? {
        val raw = path ?: return null
        val origin = API_BASE_URL.toHttpUrl()
        val url = if (raw.startsWith("/static/uploads/")) origin.resolve(raw) else raw.toHttpUrlOrNull()
        if (url == null || url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
        val ownOrigin = url.scheme == origin.scheme && url.host == origin.host && url.port == origin.port
        val oldOrigin = url.scheme == "http" && url.host == "192.168.10.4" && url.port == 8080
        if (!ownOrigin && !oldOrigin) return null
        return Regex("^/static/uploads/([a-fA-F0-9-]{36}\\.(?:png|jpg))$").matchEntire(url.encodedPath)?.groupValues?.get(1)
    }

    fun profileImageUrl(path: String?): String? {
        if (path.isNullOrBlank() || path == DEFAULT_GOOGLE_AVATAR_URL) return null
        return if (path.startsWith("/media/") && Regex("^/media/[a-f0-9-]{36}$").matches(path)) {
            API_BASE_URL.toHttpUrl().resolve(path)?.toString()
        } else if (path.startsWith("/static/")) {
            API_BASE_URL.toHttpUrl().resolve(path)?.takeIf {
                it.encodedPath.startsWith("/static/") && it.encodedPath != "/static/default_profile.png"
            }?.toString()
        } else {
            path.toHttpUrlOrNull()?.takeIf {
                it.encodedPath != "/static/default_profile.png" && it.username.isEmpty() && it.password.isEmpty()
            }?.toString()
        }
    }
}

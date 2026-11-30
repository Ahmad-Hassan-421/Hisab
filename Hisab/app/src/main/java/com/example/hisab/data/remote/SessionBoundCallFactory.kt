package com.example.hisab.data.remote

import com.example.hisab.util.*
import okhttp3.Call
import okhttp3.Request
import java.io.IOException

internal data class RequestIdentity(val session: SavedSession?)
internal fun publicRequest(path: String) = path in setOf("/auth/login", "/auth/register", "/auth/recovery/request",
    "/auth/recovery/reset", "/privacy/policy", "/api/releases/latest", "/releases/latest", "/health",
    "/notifications/devices/revoke", "/account/data/deletion-status")

class SessionBoundCallFactory(private val delegate: Call.Factory, private val credentials: SessionCredentials) : Call.Factory {
    override fun newCall(request: Request): Call {
        val builder = request.newBuilder().removeHeader("Authorization")
        if (publicRequest(request.url.encodedPath)) return delegate.newCall(builder.removeHeader("X-Hisab-Account").build())
        val binding = activeRequestSession.get()
        val snapshot = if (binding != null) binding.session else credentials.snapshot()
        val expected = request.header("X-Hisab-Account") ?: expectedRequestAccount.get()
        if (expected != null && expected != snapshot?.userId) throw IOException("The active account changed")
        builder.tag(RequestIdentity::class.java, RequestIdentity(snapshot))
        snapshot?.let { builder.header("Authorization", "Bearer ${it.token}").header("X-Hisab-Account", it.userId) }
        return delegate.newCall(builder.build())
    }
}

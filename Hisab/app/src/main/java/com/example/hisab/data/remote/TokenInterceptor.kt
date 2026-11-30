package com.example.hisab.data.remote

import com.example.hisab.util.SessionCredentials
import com.example.hisab.util.SessionManager
import okhttp3.Interceptor
import okhttp3.Response
import javax.inject.Inject

class TokenInterceptor @Inject constructor(
    private val tokenManager: SessionCredentials,
    private val sessionManager: SessionManager
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (publicRequest(request.url.encodedPath)) {
            return chain.proceed(request.newBuilder().removeHeader("Authorization").removeHeader("X-Hisab-Account").build())
        }

        val identity = request.tag(RequestIdentity::class.java) ?: RequestIdentity(tokenManager.snapshot())
        if (identity.session != tokenManager.snapshot()) throw java.io.IOException("The active account changed")
        val token = identity.session?.token
        val bound = request.newBuilder().removeHeader("Authorization").apply {
            identity.session?.let { header("Authorization", "Bearer ${it.token}"); header("X-Hisab-Account", it.userId) }
        }.build()
        val response = chain.proceed(bound)
        if (identity.session != tokenManager.snapshot()) {
            response.close()
            throw java.io.IOException("The active account changed")
        }
        if (token == null) return response
        if (response.code == 401 && tokenManager.clearIfMatching(token)) {
            sessionManager.expire()
        }
        if (response.code == 428 && tokenManager.getToken() == token) sessionManager.requirePrivacyReview()
        return response
    }
}

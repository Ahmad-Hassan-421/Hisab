package com.example.hisab.data.remote

import com.example.hisab.util.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.*
import org.junit.Test
import java.io.IOException

class SessionBoundCallTest {
    private class Credentials : SessionCredentials {
        @Volatile var value: SavedSession? = SavedSession("first", "qa-first")
        override fun snapshot() = value
        override fun getUserId() = value?.userId
        override fun getToken() = value?.token
        override fun clearAll() { value = null }
        override fun cachePrivacyVersion(userId: String, version: String?) {}
        override fun cachedPrivacyVersion(userId: String): String? = null
    }
    private fun response(request: Request, code: Int = 200) = Response.Builder().request(request)
        .protocol(Protocol.HTTP_1_1).code(code).message("QA").body("{}".toResponseBody()).build()
    private fun request() = Request.Builder().url("https://qa.example.invalid/entries").post("{}".toRequestBody()).build()

    @Test fun queuedOldAccountRequestNeverUsesTheNewAccountsToken() {
        val credentials = Credentials()
        var sent = false
        val client = OkHttpClient.Builder().addInterceptor(TokenInterceptor(credentials, SessionManager()))
            .addInterceptor { sent = true; response(it.request()) }.build()
        val call = SessionBoundCallFactory(client, credentials).newCall(request())
        credentials.value = SavedSession("second", "qa-second")
        assertThrows(IOException::class.java) { call.execute() }
        assertFalse(sent)
    }

    @Test fun lateOldResponseCannotClearTheNewAccountsSession() {
        val credentials = Credentials()
        val session = SessionManager().apply { setSession("first", "user") }
        val client = OkHttpClient.Builder().addInterceptor(TokenInterceptor(credentials, session)).addInterceptor {
            credentials.value = SavedSession("second", "qa-second"); session.setSession("second", "user")
            response(it.request(), 401)
        }.build()
        assertThrows(IOException::class.java) { SessionBoundCallFactory(client, credentials).newCall(request()).execute() }
        assertEquals("second", credentials.getUserId()); assertEquals("second", session.currentUserId.value)
        assertFalse(session.requiresSignIn.value)
    }

    @Test fun snapshotSurvivesFileIoAndRejectsAnAccountSwitchBeforeDispatch() = runTest {
        val credentials = Credentials()
        var sent = false
        val client = OkHttpClient.Builder().addInterceptor(TokenInterceptor(credentials, SessionManager()))
            .addInterceptor { sent = true; response(it.request()) }.build()
        withSessionSnapshot(credentials) {
            withContext(Dispatchers.Default) {
                credentials.value = SavedSession("second", "qa-second")
                assertThrows(IOException::class.java) { SessionBoundCallFactory(client, credentials).newCall(request()).execute() }
            }
        }
        assertFalse(sent)
    }

    @Test fun publicReleaseRequestsNeverSendCredentialsOrExpireTheAccount() {
        val credentials = Credentials()
        val session = SessionManager().apply { setSession("first", "user") }
        val client = OkHttpClient.Builder().addInterceptor(TokenInterceptor(credentials, session)).addInterceptor {
            assertNull(it.request().header("Authorization")); assertNull(it.request().header("X-Hisab-Account"))
            response(it.request(), 401)
        }.build()
        val public = Request.Builder().url("https://qa.example.invalid/api/releases/latest").build()
        SessionBoundCallFactory(client, credentials).newCall(public).execute().close()
        assertEquals("first", credentials.getUserId()); assertFalse(session.requiresSignIn.value)
    }

    @Test fun accountOperationRejectsSwitchBeforeDispatchAndRestoresThreadLocal() = runTest {
        val credentials = Credentials()
        var sent = false
        val client = OkHttpClient.Builder().addInterceptor(TokenInterceptor(credentials, SessionManager()))
            .addInterceptor { sent = true; response(it.request()) }.build()
        withContext(AccountOperation("first")) {
            assertEquals("first", expectedRequestAccount.get())
            credentials.value = SavedSession("second", "qa-second")
            assertThrows(IOException::class.java) { SessionBoundCallFactory(client, credentials).newCall(request()).execute() }
        }
        assertNull(expectedRequestAccount.get())
        assertFalse(sent)
    }
}

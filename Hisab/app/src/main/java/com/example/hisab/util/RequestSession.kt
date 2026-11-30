package com.example.hisab.util

import kotlinx.coroutines.ThreadContextElement
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

internal data class RequestSession(val session: SavedSession?)
internal val activeRequestSession = ThreadLocal<RequestSession?>()
internal val expectedRequestAccount = ThreadLocal<String?>()

internal class AccountOperation(private val owner: String) : ThreadContextElement<String?>,
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AccountOperation>
    override fun updateThreadContext(context: CoroutineContext): String? = expectedRequestAccount.get().also { expectedRequestAccount.set(owner) }
    override fun restoreThreadContext(context: CoroutineContext, oldState: String?) { expectedRequestAccount.set(oldState) }
}

private class RequestSessionElement(private val binding: RequestSession) : ThreadContextElement<RequestSession?>,
    AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<RequestSessionElement>
    override fun updateThreadContext(context: CoroutineContext): RequestSession? = activeRequestSession.get().also { activeRequestSession.set(binding) }
    override fun restoreThreadContext(context: CoroutineContext, oldState: RequestSession?) { activeRequestSession.set(oldState) }
}

/** Keep the originating identity across file IO, cache locks and queued HTTP execution. */
internal suspend fun <T> withSessionSnapshot(credentials: SessionCredentials, block: suspend () -> T): T {
    val binding = activeRequestSession.get() ?: RequestSession(credentials.snapshot())
    return withContext(RequestSessionElement(binding)) { block() }
}

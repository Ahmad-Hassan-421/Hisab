package com.hisab.server.plugins

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.utils.io.*
import io.ktor.utils.io.core.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

internal const val MAX_JSON_BODY = 2 * 1024 * 1024
internal const val MAX_MULTIPART_BODY = 6 * 1024 * 1024

private fun ApplicationCall.bodyLimit() = if (request.contentType().match(ContentType.MultiPart.FormData))
    MAX_MULTIPART_BODY else MAX_JSON_BODY

/** Bound the complete request, including chunked uploads and discarded multipart fields. */
fun Application.configureRequestLimits() {
    val writes = Semaphore(8)
    val uploads = Semaphore(2)
    intercept(ApplicationCallPipeline.Plugins) {
        if (call.request.httpMethod in setOf(HttpMethod.Get, HttpMethod.Head, HttpMethod.Options)) return@intercept
        val limit = call.bodyLimit()
        if ((call.request.contentLength() ?: 0) > limit) throw RequestFailure(HttpStatusCode.PayloadTooLarge, "Request is too large")
        val gate = if (limit == MAX_MULTIPART_BODY) uploads else writes
        gate.withPermit { proceed() }
    }
    // Ktor 2's receive pipeline starts with the raw ByteReadChannel, before JSON/multipart transforms.
    receivePipeline.intercept(ApplicationReceivePipeline.Before) {
        val channel = subject as? ByteReadChannel ?: return@intercept
        val limit = context.bodyLimit()
        val bytes = channel.readRemaining(limit.toLong() + 1).use { it.readBytes() }
        if (bytes.size > limit) {
            channel.cancel()
            throw RequestFailure(HttpStatusCode.PayloadTooLarge, "Request is too large")
        }
        proceedWith(ByteReadChannel(bytes))
    }
}

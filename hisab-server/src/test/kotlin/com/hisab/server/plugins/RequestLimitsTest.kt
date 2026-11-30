package com.hisab.server.plugins

import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.http.content.OutgoingContent
import io.ktor.server.application.*
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.testing.testApplication
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import org.junit.Assert.assertEquals
import org.junit.Test

class RequestLimitsTest {
    @Test fun capsKnownAndChunkedBodiesBeforeTransformingThem() = testApplication {
        environment { config = MapApplicationConfig() }
        application {
            configureErrors(); configureRequestLimits(); configureSerialization()
            routing { post("/body") { call.respondText(call.receiveText().length.toString()) } }
        }
        assertEquals(HttpStatusCode.OK, client.post("/body") { setBody("x".repeat(MAX_JSON_BODY)) }.status)
        assertEquals(HttpStatusCode.PayloadTooLarge, client.post("/body") { setBody("x".repeat(MAX_JSON_BODY + 1)) }.status)
        val chunked = object : OutgoingContent.ReadChannelContent() {
            override val contentType = ContentType.Application.Json
            override fun readFrom() = ByteReadChannel(ByteArray(MAX_JSON_BODY + 1) { 32 })
        }
        assertEquals(HttpStatusCode.PayloadTooLarge, client.post("/body") { setBody(chunked) }.status)
        assertEquals(HttpStatusCode.PayloadTooLarge, client.post("/body") {
            contentType(ContentType.MultiPart.FormData.withParameter("boundary", "qa"))
            setBody(ByteArray(MAX_MULTIPART_BODY + 1))
        }.status)
    }

    @Test fun uploadConcurrencyDoesNotQueuePublicHealthBehindUploads() = testApplication {
        environment { config = MapApplicationConfig() }
        val started = Channel<Unit>(Channel.UNLIMITED)
        val release = CompletableDeferred<Unit>()
        application {
            configureErrors(); configureRequestLimits(); configureSerialization()
            routing {
                post("/upload") { call.receiveText(); started.send(Unit); release.await(); call.respondText("ok") }
                get("/health") { call.respondText("ok") }
            }
        }
        coroutineScope {
            val pending = List(2) { async { client.post("/upload") {
                contentType(ContentType.MultiPart.FormData.withParameter("boundary", "qa")); setBody("data")
            } } }
            try {
                withTimeout(5000) { repeat(2) { started.receive() } }
                assertEquals(HttpStatusCode.OK, withTimeout(2000) { client.get("/health") }.status)
            } finally { release.complete(Unit) }
            pending.awaitAll().forEach { assertEquals(HttpStatusCode.OK, it.status) }
        }
    }
}

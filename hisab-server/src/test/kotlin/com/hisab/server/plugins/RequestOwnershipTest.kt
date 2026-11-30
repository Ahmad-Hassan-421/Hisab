package com.hisab.server.plugins

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import io.ktor.client.request.*
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.config.MapApplicationConfig
import io.ktor.server.response.*
import io.ktor.server.routing.*
import io.ktor.server.testing.testApplication
import org.junit.Assert.assertEquals
import org.junit.Test

class RequestOwnershipTest {
    @Test fun rejectsAnotherAccountBeforeMutationAndPreservesOlderClientsWithoutTheHeader() = testApplication {
        environment { config = MapApplicationConfig() }
        val algorithm = Algorithm.HMAC256("qa-only-signing-key")
        val token = JWT.create().withClaim("userId", "first").sign(algorithm)
        var writes = 0
        application {
            configureErrors(); configureSerialization()
            install(Authentication) { jwt("qa") {
                verifier(JWT.require(algorithm).build()); validate { JWTPrincipal(it.payload) }
            } }
            routing { accountAuthenticated("qa") { post("/write") { writes++; call.respondText("ok") } } }
        }
        assertEquals(HttpStatusCode.Conflict, client.post("/write") {
            bearerAuth(token); header("X-Hisab-Account", "second")
        }.status)
        assertEquals(0, writes)
        assertEquals(HttpStatusCode.OK, client.post("/write") { bearerAuth(token); header("X-Hisab-Account", "first") }.status)
        assertEquals(HttpStatusCode.OK, client.post("/write") { bearerAuth(token) }.status)
        assertEquals(2, writes)
    }
}

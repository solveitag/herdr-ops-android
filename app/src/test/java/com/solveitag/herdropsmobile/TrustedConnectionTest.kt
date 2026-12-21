package com.solveitag.herdropsmobile

import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.security.MessageDigest
import java.net.ServerSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TrustedConnectionTest {
    private val key = "ab".repeat(32)
    private val client = "11".repeat(32)
    private val server = "22".repeat(32)
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }

    @Test fun protocolMatchesBridgeVectors() {
        assertEquals("5a2234f26771ce9c453e7c00accac67c93d1ec1b45bd5058506ab86f4359ab62",
            trustMac(key, "host", client, server).hex())
        assertEquals("7a0cd27ff9206588187e64a7b6ea6dce24c7c2c185e37b5ce4d94b4756d3f4c1",
            trustMac(key, "enrolled-key", client, server).hex())
        assertFalse(trustProofMatches(trustMac(key, "host", client, server), "00".repeat(32)))
        assertFalse(trustProofMatches(trustMac(key, "host", client, server), "invalid"))
    }

    @Test fun rejectedReadRenewsOnce(): Unit = runBlocking {
        var sessions = 0
        val trust = TrustedConnection(18765, key) { _, route, body ->
            val nonce = body.getString("client")
            when (route) {
                "challenge" -> JSONObject().put("server", server).put("proof", trustMac(key, "host", nonce, server).hex())
                "session" -> {
                    sessions++
                    assertTrue(trustProofMatches(trustMac(key, "device", nonce, server), body.getString("proof")))
                    JSONObject().put("proof", trustMac(key, "accepted", nonce, server).hex())
                }
                else -> error("Unexpected route")
            }
        }
        val before = trust.sessionToken()
        var reads = 0
        val (after, value) = trust.read {
            reads++
            if (it == before) throw PairingException()
            "fresh"
        }
        assertNotEquals(before, after)
        assertEquals("fresh", value)
        assertEquals(2, sessions)
        assertEquals(2, reads)
        assertEquals(after, trust.sessionToken())
    }

    @Test fun wrongHostNeverReceivesDeviceProof(): Unit = runBlocking {
        var calls = 0
        val trust = TrustedConnection(18765, key) { _, route, _ ->
            calls++
            assertEquals("challenge", route)
            JSONObject().put("server", server).put("proof", "00".repeat(32))
        }
        try { trust.sessionToken(); fail("Wrong host accepted") }
        catch (_: TrustRejectedException) { assertEquals(1, calls) }
    }

    private val code = "A".repeat(32)
    private val verifier = MessageDigest.getInstance("SHA-256").digest(code.toByteArray(Charsets.US_ASCII)).hex()

    @Test fun enrollmentSavesBeforeAnySessionRequest(): Unit = runBlocking {
        val routes = mutableListOf<String>()
        var expectedKey = ""
        val connection = TrustedConnection.enroll(18765, code) { _, route, body ->
            routes += route
            val nonce = body.getString("client")
            when (route) {
                "enroll-challenge" -> JSONObject().put("server", server).put("proof", trustMac(verifier, "enroll-host", nonce, server).hex())
                "enroll" -> {
                    assertTrue(trustProofMatches(trustMac(verifier, "enroll-device", nonce, server), body.getString("proof")))
                    expectedKey = trustMac(verifier, "enrolled-key", nonce, server).hex()
                    JSONObject().put("proof", trustMac(verifier, "enrolled", nonce, server).hex())
                }
                else -> error("Unexpected session request before secure storage")
            }
        }
        assertEquals(expectedKey, connection.secretForStorage())
        assertEquals(listOf("enroll-challenge", "enroll"), routes)
    }

    @Test fun challengeRejectHasFixedStageAndStatus(): Unit = runBlocking {
        try {
            TrustedConnection.enroll(18765, code) { _, _, _ -> throw TrustUnavailableException(400) }
            fail("Unexpected pairing success")
        } catch (e: EnrollmentException) {
            assertEquals(EnrollmentStage.CHALLENGE, e.stage)
            assertEquals(EnrollmentProblem.REQUEST_REJECTED, e.problem)
            assertEquals(400, e.httpStatus ?: -1)
            assertFalse(e.displayMessage().contains(code))
        }
    }

    @Test fun wrongCodeDoesNotSendEnrollmentProof(): Unit = runBlocking {
        var calls = 0
        try {
            TrustedConnection.enroll(18765, code) { _, route, _ ->
                calls++
                assertEquals("enroll-challenge", route)
                JSONObject().put("server", server).put("proof", "00".repeat(32))
            }
            fail("Unexpected pairing success")
        } catch (e: EnrollmentException) {
            assertEquals(EnrollmentStage.HOST_PROOF, e.stage)
            assertEquals(EnrollmentProblem.HOST_PROOF, e.problem)
            assertEquals(1, calls)
        }
    }

    @Test fun lostEnrollmentReplyRecoversWithoutReplay(): Unit = runBlocking {
        val routes = mutableListOf<String>()
        var derivedKey = ""
        val connection = TrustedConnection.enroll(18765, code) { _, route, body ->
            routes += route
            val nonce = body.getString("client")
            when (route) {
                "enroll-challenge" -> JSONObject().put("server", server).put("proof", trustMac(verifier, "enroll-host", nonce, server).hex())
                "enroll" -> {
                    derivedKey = trustMac(verifier, "enrolled-key", nonce, server).hex()
                    throw IOException("Synthetic lost reply")
                }
                "challenge" -> JSONObject().put("server", server).put("proof", trustMac(derivedKey, "host", nonce, server).hex())
                "session" -> JSONObject().put("proof", trustMac(derivedKey, "accepted", nonce, server).hex())
                else -> error("Unexpected route")
            }
        }
        assertEquals(derivedKey, connection.secretForStorage())
        assertEquals(listOf("enroll-challenge", "enroll", "challenge", "session"), routes)
    }

    @Test fun finishDisconnectUsesOneFreshChallenge(): Unit = runBlocking {
        val routes = mutableListOf<String>()
        val clients = mutableListOf<String>()
        val proofs = mutableListOf<String>()
        var expectedKey = ""
        var activeServer = server
        val connection = TrustedConnection.enroll(18765, code) { _, route, body ->
            routes += route
            val nonce = body.getString("client")
            when (route) {
                "enroll-challenge" -> {
                    clients += nonce
                    activeServer = if (clients.size == 1) server else "33".repeat(32)
                    JSONObject().put("server", activeServer).put("proof", trustMac(verifier, "enroll-host", nonce, activeServer).hex())
                }
                "enroll" -> {
                    assertEquals(clients.last(), nonce)
                    assertEquals(activeServer, body.getString("server"))
                    val proof = body.getString("proof")
                    assertTrue(trustProofMatches(trustMac(verifier, "enroll-device", nonce, activeServer), proof))
                    proofs += proof
                    if (proofs.size == 1) throw IOException("Synthetic disconnect before commit")
                    expectedKey = trustMac(verifier, "enrolled-key", nonce, activeServer).hex()
                    JSONObject().put("proof", trustMac(verifier, "enrolled", nonce, activeServer).hex())
                }
                "challenge" -> throw TrustRejectedException()
                else -> error("Unexpected route")
            }
        }
        assertEquals(listOf("enroll-challenge", "enroll", "challenge", "enroll-challenge", "enroll"), routes)
        assertEquals(2, clients.distinct().size)
        assertEquals(2, proofs.distinct().size)
        assertEquals(expectedKey, connection.secretForStorage())
    }

    @Test fun repeatedFinishDisconnectStopsAfterOneFreshAttempt(): Unit = runBlocking {
        val routes = mutableListOf<String>()
        try {
            TrustedConnection.enroll(18765, code) { _, route, body ->
                routes += route
                when (route) {
                    "enroll-challenge" -> JSONObject().put("server", server)
                        .put("proof", trustMac(verifier, "enroll-host", body.getString("client"), server).hex())
                    "enroll" -> throw IOException("Synthetic disconnect")
                    "challenge" -> throw TrustRejectedException()
                    else -> error("Unexpected route")
                }
            }
            fail("Unexpected success")
        } catch (e: EnrollmentException) {
            assertEquals(EnrollmentStage.FINISH, e.stage)
            assertEquals(EnrollmentProblem.CONNECTION, e.problem)
        }
        assertEquals(listOf("enroll-challenge", "enroll", "challenge", "enroll-challenge", "enroll", "challenge"), routes)
    }

    @Test fun consumedCodeCannotReplayEnrollment(): Unit = runBlocking {
        val routes = mutableListOf<String>()
        var consumed = false
        try {
            TrustedConnection.enroll(18765, code) { _, route, body ->
                routes += route
                when (route) {
                    "enroll-challenge" -> {
                        if (consumed) throw TrustRejectedException()
                        JSONObject().put("server", server)
                            .put("proof", trustMac(verifier, "enroll-host", body.getString("client"), server).hex())
                    }
                    "enroll" -> {
                        consumed = true
                        throw IOException("Synthetic lost reply after commit")
                    }
                    "challenge" -> throw IOException("Synthetic session recovery unavailable")
                    else -> error("Unexpected route")
                }
            }
            fail("Unexpected success")
        } catch (e: EnrollmentException) {
            assertEquals(EnrollmentStage.FINISH, e.stage)
            assertEquals(EnrollmentProblem.CONNECTION, e.problem)
        }
        assertEquals(listOf("enroll-challenge", "enroll", "challenge", "enroll-challenge"), routes)
    }

    @Test fun rejectedFinishDoesNotRetry(): Unit = runBlocking {
        val routes = mutableListOf<String>()
        try {
            TrustedConnection.enroll(18765, code) { _, route, body ->
                routes += route
                when (route) {
                    "enroll-challenge" -> JSONObject().put("server", server)
                        .put("proof", trustMac(verifier, "enroll-host", body.getString("client"), server).hex())
                    "enroll" -> throw TrustRejectedException()
                    else -> error("Unexpected route")
                }
            }
            fail("Unexpected success")
        } catch (e: EnrollmentException) {
            assertEquals(EnrollmentStage.FINISH, e.stage)
            assertEquals(401, e.httpStatus ?: -1)
        }
        assertEquals(listOf("enroll-challenge", "enroll"), routes)
    }

    @Test fun enrollmentOverRealLocalHttp(): Unit = runBlocking {
        val host = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
        host.soTimeout = 10000
        val routes = java.util.Collections.synchronizedList(mutableListOf<String>())
        val threadFailure = AtomicReference<Throwable?>(null)
        val worker = Thread {
            try {
                repeat(2) {
                    host.accept().use { socket ->
                        socket.soTimeout = 10000
                        val input = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
                        val request = (input.readLine() ?: error("Missing request")).split(" ")
                        check(request[0] == "POST")
                        val route = request[1].substringAfterLast('/')
                        routes.add(route)
                        val headers = mutableMapOf<String, String>()
                        while (true) {
                            val line = input.readLine() ?: error("Incomplete request")
                            if (line.isEmpty()) break
                            headers[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim()
                        }
                        check(headers["content-type"] == "application/json")
                        check(headers["connection"]?.lowercase() == "close")
                        val length = headers.getValue("content-length").toInt()
                        check(length in 1..512)
                        val chars = CharArray(length)
                        var offset = 0
                        while (offset < length) {
                            val n = input.read(chars, offset, length - offset)
                            check(n > 0)
                            offset += n
                        }
                        val incoming = JSONObject(String(chars))
                        val nonce = incoming.getString("client")
                        val output = when (route) {
                            "enroll-challenge" -> JSONObject().put("server", server).put("proof", trustMac(verifier, "enroll-host", nonce, server).hex())
                            "enroll" -> {
                                check(trustProofMatches(trustMac(verifier, "enroll-device", nonce, server), incoming.getString("proof")))
                                JSONObject().put("proof", trustMac(verifier, "enrolled", nonce, server).hex())
                            }
                            else -> error("Unexpected route")
                        }.toString().toByteArray(Charsets.UTF_8)
                        socket.getOutputStream().apply {
                            write("HTTP/1.0 200 OK\r\nContent-Type: application/json\r\nContent-Length: ${output.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
                            write(output)
                            flush()
                        }
                    }
                }
            } catch (failure: Throwable) { threadFailure.set(failure) }
        }.apply { isDaemon = true; start() }
        try {
            val connection = TrustedConnection.enroll(host.localPort, code)
            assertEquals(host.localPort, connection.port)
            assertEquals(listOf("enroll-challenge", "enroll"), routes.toList())
        } finally {
            host.close()
            worker.join(5000)
        }
        assertFalse(worker.isAlive)
        val failure = threadFailure.get()
        if (failure != null) throw AssertionError("Local HTTP fixture failed", failure)
    }
}

package com.solveitag.herdropsmobile

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.EOFException
import java.net.ConnectException
import java.net.ProtocolException
import java.net.SocketException
import java.net.SocketTimeoutException
import kotlinx.coroutines.CancellationException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

private val hex64 = Regex("[a-f0-9]{64}")
private val code32 = Regex("[A-Za-z0-9_-]{32}")
private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }
private fun String.unhex(): ByteArray {
    require(hex64.matches(this))
    return chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
private fun nonce() = ByteArray(32).also { SecureRandom().nextBytes(it) }.hex()

internal fun trustMac(key: String, purpose: String, client: String, server: String): ByteArray =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(key.unhex(), "HmacSHA256"))
        doFinal("herdr-mobile-v1:$purpose:$client:$server".toByteArray(Charsets.US_ASCII))
    }

internal fun trustProofMatches(expected: ByteArray, proof: String): Boolean =
    hex64.matches(proof) && MessageDigest.isEqual(expected, proof.unhex())

class TrustRejectedException : Exception()
class TrustUnavailableException(val httpStatus: Int? = null) : Exception()
class PairingResponseException : Exception()

// Fixed categories only. Never expose platform exception text, which can
// contain request or credential data.
internal enum class PairingIoPhase(val label: String) {
    SEND("sending request"),
    HEADERS("waiting for response"),
    BODY("reading response")
}
internal enum class PairingIoKind(val label: String) {
    TIMEOUT("timeout"), REFUSED("connection refused"), CLOSED("connection closed"),
    SOCKET("socket error"), PROTOCOL("HTTP protocol error"), OTHER("I/O error")
}
internal class PairingIoException(val phase: PairingIoPhase, val kind: PairingIoKind) : IOException()

internal enum class EnrollmentStage(val label: String) {
    CHALLENGE("Enrollment challenge"),
    HOST_PROOF("Verify bridge"),
    FINISH("Complete enrollment"),
    STORAGE("Save trusted phone")
}

internal enum class EnrollmentProblem {
    FORMAT, REJECTED, WRONG_BRIDGE, REQUEST_REJECTED, CONNECTION, TIMEOUT, ANDROID_PERMISSION, RESPONSE, HOST_PROOF, FINISH_PROOF, STORAGE, UNKNOWN
}

// Only fixed public categories and HTTP status are exposed; never include
// remote response text, exception arguments, nonces or credentials.
internal class EnrollmentException(val stage: EnrollmentStage, val problem: EnrollmentProblem, val httpStatus: Int? = null,
    private val transport: String? = null) : Exception() {
    fun displayMessage(): String {
        val detail = when (problem) {
            EnrollmentProblem.FORMAT -> "The code must contain exactly 32 characters."
            EnrollmentProblem.REJECTED -> if (stage == EnrollmentStage.CHALLENGE)
                "The bridge has no active enrollment code. Generate a fresh code." else
                "The bridge rejected enrollment. The code or challenge may have expired."
            EnrollmentProblem.WRONG_BRIDGE -> "This port is not serving trusted-device pairing."
            EnrollmentProblem.REQUEST_REJECTED -> "The bridge rejected the pairing request."
            EnrollmentProblem.CONNECTION -> "Could not reach or communicate with the local forward."
            EnrollmentProblem.TIMEOUT -> "The bridge did not respond in time. Check the forward."
            EnrollmentProblem.ANDROID_PERMISSION -> "Android denied the connection."
            EnrollmentProblem.RESPONSE -> "The bridge response did not match the pairing protocol."
            EnrollmentProblem.HOST_PROOF -> "The bridge could not prove it knows this code. Check the complete code and the intended forward."
            EnrollmentProblem.FINISH_PROOF -> "The enrollment reply could not be verified. Check bridge pairing status before retrying."
            EnrollmentProblem.STORAGE -> "The bridge enrolled the phone, but Android could not securely save its credential."
            EnrollmentProblem.UNKNOWN -> "Pairing failed at this step."
        }
        val status = httpStatus?.let { " (HTTP $it)" }.orEmpty()
        val step = transport?.let { " ($it)" }.orEmpty()
        return "${stage.label}: $detail$status$step"
    }
}

private suspend fun enrollmentStep(stage: EnrollmentStage, action: suspend () -> JSONObject): JSONObject =
    try { action() } catch (e: CancellationException) { throw e }
    catch (_: TrustRejectedException) { throw EnrollmentException(stage, EnrollmentProblem.REJECTED, 401) }
    catch (e: TrustUnavailableException) {
        val status = e.httpStatus
        val problem = if (status == 404 || status == 405 || (status != null && status in 300..399))
            EnrollmentProblem.WRONG_BRIDGE else EnrollmentProblem.REQUEST_REJECTED
        throw EnrollmentException(stage, problem, status)
    }
    catch (e: PairingIoException) {
        val problem = if (e.kind == PairingIoKind.TIMEOUT) EnrollmentProblem.TIMEOUT else EnrollmentProblem.CONNECTION
        throw EnrollmentException(stage, problem, transport = "${e.phase.label}: ${e.kind.label}")
    }
    catch (_: SocketTimeoutException) { throw EnrollmentException(stage, EnrollmentProblem.TIMEOUT) }
    catch (_: ConnectException) { throw EnrollmentException(stage, EnrollmentProblem.CONNECTION) }
    catch (_: SecurityException) { throw EnrollmentException(stage, EnrollmentProblem.ANDROID_PERMISSION) }
    catch (_: IOException) { throw EnrollmentException(stage, EnrollmentProblem.CONNECTION) }
    catch (_: PairingResponseException) { throw EnrollmentException(stage, EnrollmentProblem.RESPONSE) }
    catch (_: Exception) { throw EnrollmentException(stage, EnrollmentProblem.UNKNOWN) }


private suspend fun pairingPost(port: Int, route: String, body: JSONObject): JSONObject = withContext(Dispatchers.IO) {
    require(port in 1024..65535 && route in setOf("enroll-challenge", "enroll", "challenge", "session"))
    val conn = URL("http://127.0.0.1:$port/v1/pair/$route").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    var phase = PairingIoPhase.SEND
    try {
        conn.requestMethod = "POST"
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.connectTimeout = 4000
        conn.readTimeout = 12000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        // Python's bridge serves HTTP/1.0 and closes after every reply.
        // Do not pool or reuse an SSH forwarding channel for the next POST.
        conn.setRequestProperty("Connection", "close")
        val raw = body.toString().toByteArray(Charsets.UTF_8)
        conn.setFixedLengthStreamingMode(raw.size)
        conn.outputStream.use { it.write(raw) }
        phase = PairingIoPhase.HEADERS
        when (val status = conn.responseCode) {
            401 -> throw TrustRejectedException()
            200 -> Unit
            else -> throw TrustUnavailableException(status)
        }
        if (conn.contentType?.substringBefore(';')?.trim()?.equals("application/json", ignoreCase = true) != true)
            throw PairingResponseException()
        phase = PairingIoPhase.BODY
        val bytes = ByteArrayOutputStream()
        conn.inputStream.use { input ->
            val buffer = ByteArray(256)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                if (bytes.size() + n > 512) throw PairingResponseException()
                bytes.write(buffer, 0, n)
            }
        }
        try { JSONObject(bytes.toString(Charsets.UTF_8.name())) } catch (_: org.json.JSONException) { throw PairingResponseException() }
    } catch (e: IOException) {
        val kind = when (e) {
            is SocketTimeoutException -> PairingIoKind.TIMEOUT
            is ConnectException -> PairingIoKind.REFUSED
            is EOFException -> PairingIoKind.CLOSED
            is ProtocolException -> PairingIoKind.PROTOCOL
            is SocketException -> PairingIoKind.SOCKET
            else -> PairingIoKind.OTHER
        }
        throw PairingIoException(phase, kind)
    } finally { conn.disconnect() }
}

// Only this object's device credential is persistent, not the session token,
// snapshots, terminal content or background-monitor state.
class TrustedConnection(val port: Int, private val key: String,
    private val exchange: suspend (Int, String, JSONObject) -> JSONObject = ::pairingPost) {
    private val lock = Mutex()
    private var token: String? = null
    internal fun secretForStorage(): String = key
    internal fun viewPreferencesScope(scopeDigest: String): String = trustMac(key, "local-view-preferences", port.toString(), scopeDigest).hex()

    suspend fun sessionToken(): String = lock.withLock {
        token?.let { return@withLock it }
        val client = nonce()
        val challenge = exchange(port, "challenge", JSONObject().put("client", client))
        val server = challenge.optString("server")
        if (!hex64.matches(server) || !trustProofMatches(trustMac(key, "host", client, server), challenge.optString("proof")))
            throw TrustRejectedException()
        val reply = exchange(port, "session", JSONObject().put("client", client).put("server", server)
            .put("proof", trustMac(key, "device", client, server).hex()))
        if (!trustProofMatches(trustMac(key, "accepted", client, server), reply.optString("proof"))) throw TrustRejectedException()
        java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(trustMac(key, "session", client, server).copyOf(24))
            .also { token = it }
    }

    // Read-only operations may retry once after a rejected short-lived session.
    // Never wrap approval submissions or terminal requests in this helper.
    suspend fun <T> read(fetch: suspend (String) -> T): Pair<String, T> {
        val first = sessionToken()
        try { return first to fetch(first) }
        catch (_: PairingException) { invalidate(first) }
        val next = sessionToken()
        try { return next to fetch(next) }
        catch (e: PairingException) { invalidate(next); throw TrustRejectedException() }
    }

    suspend fun invalidate(rejected: String) = lock.withLock {
        if (token == rejected) token = null
    }

    companion object {
        suspend fun enroll(port: Int, code: String,
            exchange: suspend (Int, String, JSONObject) -> JSONObject = ::pairingPost): TrustedConnection {
            if (!code32.matches(code)) throw EnrollmentException(EnrollmentStage.CHALLENGE, EnrollmentProblem.FORMAT)
            val verifier = MessageDigest.getInstance("SHA-256").digest(code.toByteArray(Charsets.US_ASCII)).hex()
            return enrollAttempt(port, verifier, exchange, allowFreshAttempt = true)
        }

        private suspend fun enrollAttempt(port: Int, verifier: String,
            exchange: suspend (Int, String, JSONObject) -> JSONObject,
            allowFreshAttempt: Boolean): TrustedConnection {
            val client = nonce()
            val challenge = enrollmentStep(EnrollmentStage.CHALLENGE) {
                exchange(port, "enroll-challenge", JSONObject().put("client", client))
            }
            val server = challenge.optString("server")
            val proof = challenge.optString("proof")
            if (!hex64.matches(server) || !hex64.matches(proof))
                throw EnrollmentException(EnrollmentStage.HOST_PROOF, EnrollmentProblem.RESPONSE)
            if (!trustProofMatches(trustMac(verifier, "enroll-host", client, server), proof))
                throw EnrollmentException(EnrollmentStage.HOST_PROOF, EnrollmentProblem.HOST_PROOF)
            val key = trustMac(verifier, "enrolled-key", client, server).hex()
            val connection = TrustedConnection(port, key, exchange)
            val result = try {
                enrollmentStep(EnrollmentStage.FINISH) {
                    exchange(port, "enroll", JSONObject().put("client", client).put("server", server)
                        .put("proof", trustMac(verifier, "enroll-device", client, server).hex()))
                }
            } catch (e: EnrollmentException) {
                // A transport error after the server commits enrollment can leave
                // the code consumed. Prove the new trust once rather than replaying
                // enrollment or discarding the derived key on a lost response.
                if (e.problem in setOf(EnrollmentProblem.CONNECTION, EnrollmentProblem.TIMEOUT, EnrollmentProblem.RESPONSE)) {
                    try { connection.sessionToken(); return connection }
                    catch (cancel: CancellationException) { throw cancel }
                    catch (_: Exception) {
                        // A fresh challenge is non-mutating. If the first finish
                        // committed, the one-time code has already been consumed
                        // and the bridge rejects it. Never resend the same proof.
                        if (allowFreshAttempt) {
                            delay(250)
                            try { return enrollAttempt(port, verifier, exchange, allowFreshAttempt = false) }
                            catch (retry: EnrollmentException) {
                                if (retry.stage == EnrollmentStage.CHALLENGE && retry.problem == EnrollmentProblem.REJECTED)
                                    throw e
                                throw retry
                            }
                        }
                    }
                }
                throw e
            }
            if (!trustProofMatches(trustMac(verifier, "enrolled", client, server), result.optString("proof")))
                throw EnrollmentException(EnrollmentStage.FINISH, EnrollmentProblem.FINISH_PROOF)
            // Persist verified enrollment first. The foreground loop establishes
            // and renews the session independently, even if the bridge drops now.
            return connection
        }
    }
}

// Android Keystore holds the non-exportable AES key; app-private preferences
// hold authenticated ciphertext only. Port is bound as associated data.
class TrustedConnectionStore(context: Context) {
    private val prefs = context.getSharedPreferences("trusted_connection_v1", Context.MODE_PRIVATE)
    private val alias = "engineering_ops_trusted_connection_v1"
    private fun keystore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    private fun encryptionKey(create: Boolean): SecretKey {
        val store = keystore()
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        check(create)
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build())
            generateKey()
        }
    }
    fun hasRecord(): Boolean = prefs.contains("record")
    fun load(): TrustedConnection? = try {
        val raw = prefs.getString("record", null)
        if (raw == null) null else {
            val record = JSONObject(raw)
            val port = record.getInt("port")
            require(port in 1024..65535)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey(false), GCMParameterSpec(128, Base64.decode(record.getString("iv"), Base64.NO_WRAP)))
            cipher.updateAAD("herdr-mobile-v1:$port".toByteArray(Charsets.US_ASCII))
            val secret = cipher.doFinal(Base64.decode(record.getString("ciphertext"), Base64.NO_WRAP)).toString(Charsets.US_ASCII)
            require(hex64.matches(secret))
            TrustedConnection(port, secret)
        }
    } catch (_: Exception) { null }
    fun save(connection: TrustedConnection) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey(true))
        cipher.updateAAD("herdr-mobile-v1:${connection.port}".toByteArray(Charsets.US_ASCII))
        val raw = cipher.doFinal(connection.secretForStorage().toByteArray(Charsets.US_ASCII))
        val record = JSONObject().put("port", connection.port)
            .put("iv", Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
            .put("ciphertext", Base64.encodeToString(raw, Base64.NO_WRAP))
        check(prefs.edit().putString("record", record.toString()).commit())
    }
    fun forget() {
        // Delete the encryption key even if a preference write fails.
        keystore().deleteEntry(alias)
        check(prefs.edit().clear().commit())
    }
}

package com.solveitag.herdropsmobile

import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class PairingException : Exception()
private const val MAX_BYTES = 4 * 1024 * 1024

class AlertsUnavailableException : Exception()

suspend fun fetchSnapshot(port: Int, key: String): Snapshot = withContext(Dispatchers.IO) {
    try {
        parseSnapshot(fetchJson(port, key, "/v1/snapshot", MAX_BYTES))
    } catch (e: CancellationException) { throw e }
    catch (e: PairingException) { throw e }
    catch (e: SnapshotConnectionException) { throw e }
    catch (e: Exception) { throw SnapshotConnectionException(classifySnapshotFailure(e), SnapshotStage.VALIDATION) }
}

suspend fun fetchAlerts(port: Int, key: String): AlertFeed = withContext(Dispatchers.IO) {
    parseAlertFeed(fetchJson(port, key, "/v1/alerts", 1024 * 1024))
}

suspend fun fetchTerminal(port: Int, key: String, ref: String): TerminalScreen {
    require(validTerminalRef(ref))
    return parseTerminalScreen(fetchJson(port, key, "/v1/terminal/$ref", 256 * 1024), ref)
}

private suspend fun fetchJson(port: Int, key: String, path: String, maxBytes: Int): String = withContext(Dispatchers.IO) {
    require(port in 1024..65535 && Regex("[A-Za-z0-9_-]{32}").matches(key))
    val conn = URL("http://127.0.0.1:$port$path").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    var stage = SnapshotStage.RESPONSE
    try {
        conn.requestMethod = "GET"
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.connectTimeout = 4000
        conn.readTimeout = if (path.startsWith("/v1/terminal/")) 20000 else 12000
        conn.setRequestProperty("Accept", "application/json")
        // A read on a fresh forwarding channel avoids stale pooled tunnel sockets.
        conn.setRequestProperty("Connection", "close")
        conn.setRequestProperty("Authorization", "Bearer $key")
        if (conn.responseCode == 401) throw PairingException()
        if (path == "/v1/alerts" && conn.responseCode == 404) throw AlertsUnavailableException()
        if (path == "/v1/snapshot" && conn.responseCode != 200)
            throw SnapshotConnectionException(snapshotHttpFailure(conn.responseCode))
        check(conn.responseCode == 200)
        stage = SnapshotStage.BODY
        check(conn.contentType?.startsWith("application/json") == true)
        val bytes = ByteArrayOutputStream()
        conn.inputStream.use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                check(bytes.size() + n <= maxBytes)
                bytes.write(buffer, 0, n)
            }
        }
        bytes.toString(Charsets.UTF_8.name())
    } catch (e: CancellationException) { throw e }
    catch (e: PairingException) { throw e }
    catch (e: SnapshotConnectionException) { throw e }
    catch (e: Exception) {
        if (path == "/v1/snapshot") throw SnapshotConnectionException(classifySnapshotFailure(e), stage)
        throw e
    } finally { conn.disconnect() }
}

class ApprovalExpiredException : Exception()

suspend fun respondApproval(port: Int, key: String, id: String, decision: String) = withContext(Dispatchers.IO) {
    require(port in 1024..65535 && Regex("[A-Za-z0-9_-]{32}").matches(key))
    require(Regex("[A-Za-z0-9_-]{32}").matches(id) && decision in setOf("allow", "deny"))
    val conn = URL("http://127.0.0.1:$port/v1/approvals/respond").openConnection(Proxy.NO_PROXY) as HttpURLConnection
    try {
        conn.requestMethod = "POST"
        conn.instanceFollowRedirects = false
        conn.useCaches = false
        conn.connectTimeout = 4000
        conn.readTimeout = 12000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Authorization", "Bearer $key")
        val body = org.json.JSONObject().put("id", id).put("decision", decision).toString().toByteArray(Charsets.UTF_8)
        conn.setFixedLengthStreamingMode(body.size)
        conn.outputStream.use { it.write(body) }
        when (conn.responseCode) {
            401 -> throw PairingException()
            409 -> throw ApprovalExpiredException()
            200 -> Unit
            else -> error("Decision not accepted")
        }
        check(conn.contentType?.startsWith("application/json") == true)
        val raw = conn.inputStream.use { input ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(256)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                check(bytes.size() + n <= 512)
                bytes.write(buffer, 0, n)
            }
            bytes.toByteArray()
        }
        check(org.json.JSONObject(raw.toString(Charsets.UTF_8)).getString("status") == "submitted")
    } finally { conn.disconnect() }
}

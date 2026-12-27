package com.solveitag.herdropsmobile

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

internal const val VIEW_PREFS = "engineering_ops_view_preferences"
internal val feedbackLinks = listOf(
    "Report a bug or suggest an idea (Android)" to "https://github.com/solveitag/herdr-ops-android/issues/new",
    "Browse Android feedback" to "https://github.com/solveitag/herdr-ops-android/issues",
    "Community discussions" to "https://github.com/solveitag/herdr-ops-desktop/discussions"
)

internal fun viewScope(trust: TrustedConnection?, data: Snapshot?): String? {
    if (trust == null || data == null || data.demo) return null
    // Keyed, domain-separated scope fingerprint, not the pairing secret or a bearer token.
    val scope = JSONArray(data.projects.sorted()).toString() + "|" + (data.githubProject ?: "")
    val digest = MessageDigest.getInstance("SHA-256").digest(scope.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    return trust.viewPreferencesScope(digest)
}

internal class ViewPreferences(context: Context) {
    private val store = context.getSharedPreferences(VIEW_PREFS, Context.MODE_PRIVATE)
    fun read(scope: String?, slot: Int): SavedView? {
        if (scope == null || slot !in 0..2) return null
        return runCatching {
            val value = JSONObject(store.getString("slot_$slot", null) ?: return null)
            if (value.getString("scope") != scope) return null
            val labels = value.getJSONArray("labels")
            require(labels.length() <= 100)
            SavedView(value.getString("project"), value.getString("lane"),
                LabelSelection((0 until labels.length()).map { labels.getString(it) }.toSet(), value.getBoolean("matchAll")),
                value.getString("pr"))
        }.getOrNull()
    }
    fun save(scope: String?, slot: Int, value: SavedView, data: Snapshot): Boolean {
        if (scope == null || slot !in 0..2 || !validSavedView(value, data)) return false
        val payload = JSONObject().put("scope", scope).put("project", value.project).put("lane", value.lane)
            .put("labels", JSONArray(value.labels.keys.sorted())).put("matchAll", value.labels.matchAll).put("pr", value.prFilter)
        return runCatching { store.edit().putString("slot_$slot", payload.toString()).commit() }.getOrDefault(false)
    }
    fun clear(slot: Int): Boolean = slot in 0..2 && runCatching { store.edit().remove("slot_$slot").commit() }.getOrDefault(false)
    fun forgetViews() { store.edit().remove("slot_0").remove("slot_1").remove("slot_2").apply() }
    fun alerts(): NotificationPreferences = NotificationPreferences(
        store.getBoolean("notify_ci", true), store.getBoolean("notify_pr", true), store.getBoolean("notify_decisions", true))
    fun saveAlerts(prefs: NotificationPreferences): Boolean = runCatching {
        store.edit().putBoolean("notify_ci", prefs.ci).putBoolean("notify_pr", prefs.pr)
            .putBoolean("notify_decisions", prefs.decisions).commit()
    }.getOrDefault(false)
}

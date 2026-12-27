package com.solveitag.herdropsmobile

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*

private const val MONITOR_CHANNEL = "alert_monitor"
private const val ALERT_CHANNEL = "engineering_alerts"
private const val MONITOR_ID = 1001
private const val ALERT_ID = 1002
const val OPEN_ALERTS = "com.solveitag.herdropsmobile.OPEN_ALERTS"
const val OPEN_ALERT_EVENT = "com.solveitag.herdropsmobile.OPEN_ALERT_EVENT"

// Non-persistent same-process session, never passed to an Intent or notification.
class MonitorSession(val port: Int, val key: String, val trusted: TrustedConnection? = null) {
    fun matches(port: Int, key: String?, trust: TrustedConnection?): Boolean =
        this.port == port && if (trusted != null || trust != null) trusted === trust else this.key == key
}

// Current notification target, in memory only. No intent extras.
class AlertNotice(val session: MonitorSession, val ids: Set<String>)

object AlertMonitoring {
    private var notice: AlertNotice? = null
    fun rememberNotice(config: MonitorSession, ids: Set<String>) {
        if (session === config && !visible) notice = AlertNotice(config, ids.toSet())
    }
    fun takeNotice(): AlertNotice? = notice.also { notice = null }?.takeIf { it.session === session }
    fun clearNotice(config: MonitorSession) { if (notice?.session === config) notice = null }

    var session by mutableStateOf<MonitorSession?>(null)
        private set
    var status by mutableStateOf("Off")
        private set
    var visible = false
        private set

    fun permissionGranted(context: Context): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return manager.areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
    }

    fun foreground(context: Context, active: Boolean) {
        visible = active
        if (!active) notice = null
        if (active) context.getSystemService(NotificationManager::class.java).cancel(ALERT_ID)
    }

    fun start(context: Context, port: Int, key: String, trusted: TrustedConnection? = null) {
        if (session != null || !visible || !permissionGranted(context)) return
        val next = MonitorSession(port, key, trusted)
        session = next
        status = "Starting"
        try {
            context.startForegroundService(Intent(context, AlertMonitorService::class.java))
        } catch (_: Exception) {
            finish(next, "Could not start background alerts")
        }
    }

    fun stop(context: Context) {
        session = null
        notice = null
        status = "Off"
        context.stopService(Intent(context, AlertMonitorService::class.java))
        context.getSystemService(NotificationManager::class.java).cancel(ALERT_ID)
    }

    fun update(config: MonitorSession, message: String) {
        if (session === config) status = message
    }

    fun finish(config: MonitorSession, message: String) {
        if (session === config) {
            clearNotice(config)
            session = null
            status = message
        }
    }
}

class AlertMonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var work: Job? = null
    private var config: MonitorSession? = null
    private val manager by lazy { getSystemService(NotificationManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun channels() {
        manager.createNotificationChannel(NotificationChannel(MONITOR_CHANNEL, "Background monitoring", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel(ALERT_CHANNEL, "Engineering alerts", NotificationManager.IMPORTANCE_HIGH))
    }

    private fun openAlerts(event: Boolean = false): PendingIntent = PendingIntent.getActivity(this, if (event) 1 else 0,
        Intent(this, MainActivity::class.java).setAction(if (event) OPEN_ALERT_EVENT else OPEN_ALERTS)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    private fun ongoing(message: String): Notification =
        Notification.Builder(this, MONITOR_CHANNEL)
            .setSmallIcon(R.drawable.ic_nav_alerts)
            .setContentTitle("Engineering Ops monitoring")
            .setContentText(message)
            .setContentIntent(openAlerts())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .build()

    private fun alert(events: List<AlertEvent>): Notification {
        val publicVersion = Notification.Builder(this, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_nav_alerts)
            .setContentTitle("Engineering Ops")
            .setContentText("New alert")
            .build()
        return Notification.Builder(this, ALERT_CHANNEL)
            .setSmallIcon(R.drawable.ic_nav_alerts)
            .setContentTitle(alertTitle(events))
            .setContentText("Open Engineering Ops to review.")
            .setContentIntent(openAlerts(event = true))
            .setAutoCancel(true)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(publicVersion)
            .build()
    }

    @SuppressLint("MissingPermission")
    private fun publish(id: Int, notification: Notification) {
        // The user may revoke notification permission between polls.
        if (AlertMonitoring.permissionGranted(this)) {
            try { manager.notify(id, notification) } catch (_: SecurityException) { }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val next = AlertMonitoring.session
        if (next == null || !AlertMonitoring.permissionGranted(this)) {
            next?.let { AlertMonitoring.finish(it, "Notifications disabled") }
            stopSelf()
            return START_NOT_STICKY
        }
        work?.cancel()
        config = next
        try {
            channels()
            val notice = ongoing("Monitoring while the app is in the background")
            if (Build.VERSION.SDK_INT >= 29) startForeground(MONITOR_ID, notice, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            else startForeground(MONITOR_ID, notice)
        } catch (_: Exception) {
            AlertMonitoring.finish(next, "Could not start background alerts")
            stopSelf()
            return START_NOT_STICKY
        }
        AlertMonitoring.update(next, "Monitoring")
        val tracker = AlertTracker()
        val preferences = ViewPreferences(this)
        work = scope.launch {
            var lastStatus = "Monitoring"
            var shownIds = emptySet<String>()
            fun status(message: String) {
                AlertMonitoring.update(next, message)
                if (lastStatus != message) {
                    lastStatus = message
                    publish(MONITOR_ID, ongoing(message))
                }
            }
            while (isActive && AlertMonitoring.session === next) {
                if (!AlertMonitoring.permissionGranted(this@AlertMonitorService)) {
                    end("Notifications disabled")
                    return@launch
                }
                if (!AlertMonitoring.visible) {
                    try {
                        val feed = next.trusted?.read { fetchAlerts(next.port, it) }?.second ?: fetchAlerts(next.port, next.key)
                        ensureActive()
                        if (AlertMonitoring.session !== next) return@launch
                        if (feed.demo) {
                            end("Background alerts unavailable in demo")
                            return@launch
                        }
                        if (!AlertMonitoring.visible) {
                            val fresh = notificationEvents(tracker.observe(feed), preferences.alerts())
                            status(if (feed.currentSources.size == 3) "Monitoring" else "Monitoring · Partial sync")
                            if (fresh.isNotEmpty()) {
                                shownIds = fresh.map { it.id }.toSet()
                                AlertMonitoring.rememberNotice(next, shownIds)
                                publish(ALERT_ID, alert(fresh))
                            } else if (notificationEvents(feed.events, preferences.alerts()).none { it.id in shownIds }) {
                                manager.cancel(ALERT_ID)
                                AlertMonitoring.clearNotice(next)
                                shownIds = emptySet()
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: PairingException) {
                        end("Pairing expired. Reconnect to monitor.")
                        return@launch
                    } catch (_: AlertsUnavailableException) {
                        end("Update the desktop bridge to enable alerts.")
                        return@launch
                    } catch (_: Exception) {
                        // Retain the deduplication baseline across transient failures.
                        manager.cancel(ALERT_ID)
                        AlertMonitoring.clearNotice(next)
                        shownIds = emptySet()
                        status("Waiting for the desktop connection")
                    }
                }
                delay(10_000)
            }
        }
        return START_NOT_STICKY
    }

    private fun end(message: String) {
        config?.let { AlertMonitoring.finish(it, message) }
        stopSelf()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        end("Android paused monitoring. Enable again in the app.")
    }

    override fun onDestroy() {
        scope.cancel()
        config?.let { AlertMonitoring.finish(it, "Off") }
        manager.cancel(ALERT_ID)
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}

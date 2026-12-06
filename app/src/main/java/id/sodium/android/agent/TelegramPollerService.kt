package id.sodium.android.agent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import id.sodium.android.R
import id.sodium.android.SodiumApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Telegram long-poller as a foreground service — the Android port of
 * desktop's `spawn_telegram_poller` (`agent.rs`).
 *
 * - Polls `getUpdates` (20s long-poll) while the agent is enabled
 *   and a bot token is set; stops itself when either goes away.
 * - Single allowed chat: the owner chat binds on the first `/start`
 *   from that chat; messages from any other chat are ignored.
 * - YA / TIDAK answers a pending confirmation (two-path, desktop §9).
 * - NEVER executes while the app is PIN-locked, and never runs a
 *   task when the engine has no tool host (e.g. service restarted
 *   without the UI) — fail closed, not open.
 * - The service only starts when the user enables the agent with a
 *   token in Settings → Agent; there is no boot receiver, so after
 *   a reboot the user opens the app once to resume polling.
 */
class TelegramPollerService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var pollJob: kotlinx.coroutines.Job? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(NOTIFICATION_ID, buildNotification())
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (pollJob == null) {
            pollJob = scope.launch { pollLoop() }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        pollJob?.cancel()
        pollJob = null
        scope.cancel()
        super.onDestroy()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Sodium Agent", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Agent Telegram aktif dan menunggu pesan"
                },
            )
        }
    }

    private fun buildNotification(): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("Sodium Agent aktif")
            .setContentText("Menunggu pesan Telegram")
            .setSmallIcon(R.mipmap.ic_launcher)
            .setOngoing(true)
            .build()
    }

    private suspend fun pollLoop() {
        val app = application as SodiumApplication
        val engine = app.agentEngine
        val repository = app.settingsRepository
        var offset = repository.tgOffset.first()
        while (true) {
            val config = try {
                engine.configSnapshot()
            } catch (_: Exception) {
                delay(5_000)
                continue
            }
            if (!config.enabled || config.tgToken.isBlank()) {
                // Token removed / agent disabled while running.
                stopSelf()
                return
            }
            val host = engine.toolHost
            if (host == null || host.isLocked()) {
                // Fail closed: no host, or the app is PIN-locked.
                delay(2_000)
                continue
            }
            val updates = try {
                withContext(Dispatchers.IO) {
                    TelegramApi.getUpdates(config.tgToken, offset)
                }
            } catch (_: Exception) {
                delay(5_000)
                continue
            }
            for (update in updates) {
                if (update.updateId >= offset) {
                    offset = update.updateId + 1
                    repository.setTgOffset(offset)
                }
                val text = update.text?.trim().orEmpty()
                if (text.isEmpty()) continue
                val boundChatId = config.tgChatId
                if (boundChatId == null) {
                    // First contact binds the owner chat.
                    if (text == "/start") {
                        repository.setAgentTgChatId(update.chatId.toString())
                        try {
                            withContext(Dispatchers.IO) {
                                TelegramApi.sendMessage(
                                    config.tgToken,
                                    update.chatId,
                                    "Sodium Agent terhubung. Chat ini sekarang menjadi chat pemilik — hanya chat ini yang dijawab.",
                                )
                            }
                        } catch (_: Exception) {
                            // Binding is stored; the greeting is best-effort.
                        }
                    }
                    continue
                }
                if (update.chatId != boundChatId) continue
                // YA / TIDAK answers a pending confirmation first.
                val pending = engine.pendingConfirm.value
                val answer = TelegramApi.parseConfirmAnswer(text)
                if (pending != null && answer != null) {
                    engine.answerConfirm(pending.id, answer)
                    continue
                }
                engine.send(text, "telegram")
            }
        }
    }

    companion object {
        const val CHANNEL_ID = "sodium_agent"
        const val NOTIFICATION_ID = 1
    }
}

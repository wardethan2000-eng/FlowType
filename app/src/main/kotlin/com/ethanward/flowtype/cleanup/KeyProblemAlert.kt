package com.ethanward.flowtype.cleanup

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import com.ethanward.flowtype.R
import com.ethanward.flowtype.ui.CleanupSettingsActivity

/**
 * Alerts the user once a day while the saved AI cleanup key is failing,
 * so a rejected or exhausted key isn't left unnoticed for days.
 */
object KeyProblemAlert {
    const val CHANNEL_ID = "cleanup_alerts"
    const val NOTIFICATION_ID = 1001
    const val COOLDOWN_MS = 24 * 60 * 60 * 1000L

    /**
     * True when a new problem appeared or at least [COOLDOWN_MS] has passed
     * since the last alert for the current problem.
     */
    fun shouldNotify(
        previousProblem: String?,
        newProblem: String,
        lastNotifiedAtMs: Long,
        nowMs: Long,
    ): Boolean =
        previousProblem != newProblem ||
            lastNotifiedAtMs <= 0L ||
            nowMs - lastNotifiedAtMs >= COOLDOWN_MS

    fun message(reason: Cleaner.Reason, provider: String): String = when (reason) {
        Cleaner.Reason.KEY_REJECTED -> "$provider didn't accept your key, so this was typed without AI cleanup"
        Cleaner.Reason.NO_CREDIT -> "Your $provider account is out of credit, so this was typed without AI cleanup"
        else -> "Your key can't use the cleanup model, so this was typed without AI cleanup"
    }

    fun show(context: Context, reason: Cleaner.Reason, provider: String): Boolean {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return false
        }
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        ensureChannel(manager)
        val body = "${message(reason, provider)}. Tap to fix."
        val intent = Intent(context, CleanupSettingsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_ID,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle("AI cleanup key isn't working")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
        return true
    }

    fun cancel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "AI cleanup alerts",
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = "Warns when your AI cleanup API key stops working"
        }
        manager.createNotificationChannel(channel)
    }
}

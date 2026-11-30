package com.battlesbudz.jarvis.v2.actions

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

/** An optional user shortcut, never a prerequisite for a background tool dispatch. */
object AppLaunchNotification {
    fun offer(context: Context, intent: Intent, label: String): ExecutionResult {
        val manager = context.getSystemService(NotificationManager::class.java)
        if ((Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ||
            !manager.areNotificationsEnabled()) {
            return ExecutionResult(false, "Je n’ai pas ouvert $label. Affichez Jarvis au premier plan et réessayez, ou activez les notifications de Jarvis pour disposer d’un raccourci d’ouverture.")
        }
        return runCatching {
            val channel = "jarvis_app_launch"
            manager.createNotificationChannel(NotificationChannel(channel, "Ouverture d’applications demandées", NotificationManager.IMPORTANCE_DEFAULT))
            if (manager.getNotificationChannel(channel).importance == NotificationManager.IMPORTANCE_NONE) {
                return ExecutionResult(false, "Je n’ai pas ouvert $label. Activez les notifications d’ouverture d’applications de Jarvis, ou revenez dans Jarvis et réessayez.")
            }
            val pending = PendingIntent.getActivity(context, 482,
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            manager.notify(482, Notification.Builder(context, channel)
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setContentTitle("Ouvrir $label")
                .setContentText("Appuyez pour ouvrir l’application demandée.")
                .setContentIntent(pending).setAutoCancel(true).setTimeoutAfter(60_000).build())
            ExecutionResult(false, "J’ai affiché une notification pour ouvrir $label. Appuyez dessus pour lancer l’application.")
        }.getOrElse { ExecutionResult(false, "Je n’ai pas pu afficher le raccourci vers $label. Revenez dans Jarvis et réessayez.") }
    }
}

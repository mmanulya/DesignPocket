package com.designpocket.app.work

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.*
import com.designpocket.app.R
import com.designpocket.app.data.PocketRepository
import com.designpocket.app.ui.MainActivity
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import java.util.concurrent.TimeUnit

object Notifications {

    // Создание каналов для напоминаний и push-уведомлений
    fun channels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)

        manager.createNotificationChannel(
            NotificationChannel(
                "pocket_reminders",
                context.getString(R.string.reminders),
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )

        manager.createNotificationChannel(
            NotificationChannel(
                "pocket_news",
                context.getString(R.string.news),
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    // Проверка системного разрешения на уведомления
    fun permitted(context: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) == PackageManager.PERMISSION_GRANTED) &&
                context.getSystemService(NotificationManager::class.java)
                    .areNotificationsEnabled()

    fun show(
        context: Context,
        id: Int,
        channel: String,
        title: String,
        message: String
    ) {
        if (!permitted(context)) return

        val pending = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title)
            .setContentText(message)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()

        context.getSystemService(NotificationManager::class.java)
            .notify(id, notification)
    }

    // Планирование напоминания на выбранное пользователем время
    fun schedule(context: Context, id: String, time: Long) {
        val request = OneTimeWorkRequestBuilder<ReminderWorker>()
            .setInputData(workDataOf("id" to id))
            .setInitialDelay(
                (time - System.currentTimeMillis()).coerceAtLeast(0),
                TimeUnit.MILLISECONDS
            )
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "reminder_$id",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    // Запуск синхронизации при наличии подключения к интернету
    fun sync(context: Context, uid: String) {
        if (uid == "guest") return

        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .addTag("pocket_sync")
            .setInputData(workDataOf("uid" to uid))
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "sync_$uid",
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request
        )
    }
}

// Фоновая задача для локальных напоминаний
class ReminderWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val repo = PocketRepository(applicationContext)
        val id = inputData.getString("id") ?: return Result.failure()
        val reminder = repo.dao.reminder(id) ?: return Result.success()

        if (reminder.owner == repo.owner &&
            repo.prefs.getBoolean("notifications", true) &&
            repo.prefs.getBoolean("reminders", true)
        ) {
            Notifications.show(
                applicationContext,
                id.hashCode(),
                "pocket_reminders",
                applicationContext.getString(R.string.app_name),
                reminder.title
            )
        }

        repo.dao.deleteReminder(id)

        return Result.success()
    }
}

// Фоновая синхронизация данных пользователя
class SyncWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val repo = PocketRepository(applicationContext)
        val uid = inputData.getString("uid") ?: return Result.failure()

        if (repo.auth?.currentUser?.uid != uid) {
            return Result.success()
        }

        return try {
            repo.sync(uid)
            Result.success()
        } catch (e: Exception) {
            // Повторная попытка при ошибке синхронизации
            if (runAttemptCount < 5) {
                Result.retry()
            } else {
                Result.failure()
            }
        }
    }
}

// Получение push-уведомлений через Firebase
class PocketMessagingService : FirebaseMessagingService() {

    override fun onMessageReceived(message: RemoteMessage) {
        val prefs = getSharedPreferences("pocket", MODE_PRIVATE)
        val category = message.data["category"] ?: "news"

        // Учитываем настройки выбранной категории уведомлений
        if (!prefs.getBoolean("notifications", true) ||
            !prefs.getBoolean(category, false)
        ) {
            return
        }

        Notifications.show(
            this,
            System.currentTimeMillis().toInt(),
            "pocket_news",
            message.data["title"]
                ?: message.notification?.title
                ?: getString(R.string.app_name),
            message.data["body"]
                ?: message.notification?.body
                ?: getString(R.string.news)
        )
    }
}
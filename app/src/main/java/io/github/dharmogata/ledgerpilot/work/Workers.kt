package io.github.dharmogata.ledgerpilot.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.dharmogata.ledgerpilot.LedgerPilotApp
import io.github.dharmogata.ledgerpilot.MainActivity
import io.github.dharmogata.ledgerpilot.R
import io.github.dharmogata.ledgerpilot.data.local.AppDatabase
import io.github.dharmogata.ledgerpilot.data.remote.LedgerApi
import io.github.dharmogata.ledgerpilot.data.remote.RenewalRequest
import io.github.dharmogata.ledgerpilot.data.remote.apiCall
import io.github.dharmogata.ledgerpilot.data.remote.failure
import io.github.dharmogata.ledgerpilot.data.toEntity
import io.github.dharmogata.ledgerpilot.domain.OutboxState
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * Sends queued renewals. Each carries its own idempotency key, so a request that timed out after
 * the server charged the card is answered from the server's record on retry, not charged again.
 */
class RenewalSync(private val db: AppDatabase, private val api: LedgerApi) {
    enum class Outcome { DONE, RETRY }

    suspend fun runOnce(): Outcome {
        var retry = false
        for (item in db.outbox().sendable()) {
            val attempts = item.attempts + 1
            db.outbox().update(item.id, OutboxState.SENDING, attempts, null)
            apiCall { api.renew(item.policyId, item.idempotencyKey, RenewalRequest(item.premiumWon)) }
                .onSuccess { dto ->
                    db.policies().upsert(listOf(dto.toEntity()))
                    db.outbox().update(item.id, OutboxState.DONE, attempts, null)
                }
                .onFailure { e ->
                    val f = e.failure
                    if (f.retryable) {
                        db.outbox().update(item.id, OutboxState.QUEUED, attempts, f.message)
                        retry = true
                    } else {
                        db.outbox().update(item.id, OutboxState.FAILED, attempts, f.message)
                    }
                }
        }
        return if (retry) Outcome.RETRY else Outcome.DONE
    }
}

class RenewalSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as LedgerPilotApp).container
        return when (RenewalSync(c.db, c.api).runOnce()) {
            RenewalSync.Outcome.DONE -> Result.success()
            RenewalSync.Outcome.RETRY -> if (runAttemptCount < 8) Result.retry() else Result.success()
        }
    }
}

/** Days before the end date on which a policy that does not renew by itself gets a reminder. */
val REMINDER_DAYS = setOf(14L, 7L, 3L, 1L, 0L)

class RenewalReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as LedgerPilotApp).container
        if (!c.settings.remindersEnabled.value) return Result.success()
        val today = LocalDate.now(c.clock)
        val open = c.db.outbox().sendable().map { it.policyId }.toSet()
        c.db.policies().all().map { it.toDomain() }
            .filter { !it.autoRenew && it.id !in open && it.daysLeft(today) in REMINDER_DAYS }
            .forEach { p ->
                val days = p.daysLeft(today)
                Notifications.show(
                    applicationContext, p.id.hashCode(),
                    if (days == 0L) "${p.product} ends today" else "${p.product} ends in $days days",
                    "Renew to keep your cover. Tap to review.",
                    Uri.parse("ledgerpilot://policy/${p.id}"),
                )
            }
        return Result.success()
    }
}

object Notifications {
    private const val CHANNEL = "renewals"

    fun createChannel(context: Context) {
        val ch = NotificationChannel(CHANNEL, context.getString(R.string.channel_renewals), NotificationManager.IMPORTANCE_DEFAULT)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    fun canPost(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun show(context: Context, id: Int, title: String, text: String, deepLink: Uri) {
        if (!canPost(context)) return
        val intent = Intent(Intent.ACTION_VIEW, deepLink, context, MainActivity::class.java)
        val pi = PendingIntent.getActivity(context, id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        @Suppress("MissingPermission") // checked by canPost
        NotificationManagerCompat.from(context).notify(id, n)
    }
}

class WorkScheduler(private val context: Context) {
    fun syncRenewals() {
        val req = OneTimeWorkRequestBuilder<RenewalSyncWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 10, TimeUnit.SECONDS)
            .build()
        // APPEND_OR_REPLACE: a renewal queued while a sync runs still gets its own pass afterwards.
        WorkManager.getInstance(context).enqueueUniqueWork("renewal-sync", ExistingWorkPolicy.APPEND_OR_REPLACE, req)
    }

    /** Runs the reminder check once now, so the user can see what a reminder looks like. */
    fun remindNow() {
        WorkManager.getInstance(context).enqueue(OneTimeWorkRequestBuilder<RenewalReminderWorker>().build())
    }

    fun cancelReminders() {
        WorkManager.getInstance(context).cancelUniqueWork("renewal-reminders")
    }

    fun scheduleReminders() {
        val req = PeriodicWorkRequestBuilder<RenewalReminderWorker>(1, TimeUnit.DAYS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("renewal-reminders", ExistingPeriodicWorkPolicy.KEEP, req)
    }
}

package io.github.h4ndbask3t.healthconnectbridge

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.app.Notification
import androidx.health.connect.client.HealthConnectClient
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Periodic background sync: active inbox sources (OneDrive / Google Drive / local folder / Dropbox / web URL) → Health Connect.
 * Health Connect allows background WRITES with the normal write permission (no extra permission;
 * READ_HEALTH_DATA_IN_BACKGROUND is only for reads, which this app never does).
 */
class SyncWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val ctx = applicationContext
        val stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("MMM d HH:mm"))
        fun status(s: String) = Prefs.setLastStatus(ctx, "$stamp: $s")

        if (HealthConnectClient.getSdkStatus(ctx) != HealthConnectClient.SDK_AVAILABLE) {
            status("Health Connect unavailable"); return Result.success()
        }
        if (!runCatching { HcWriter.granted(ctx) }.getOrDefault(false)) {
            status("Nutrition permission missing. Open the app."); return Result.success()
        }
        val active = Prefs.activeSources(ctx)
        if (active.isEmpty()) {
            status("No inbox source selected (links still work)."); return Result.success()
        }

        val today = LocalDate.now()
        val seen = Prefs.seenETags(ctx)
        val candidates = ArrayList<Candidate>()
        val notes = ArrayList<String>()
        val problems = ArrayList<String>()   // files that don't match the spec: shown prominently in the app
        var retry = false

        // 1. Collect new/changed day files from every active source. One failing source doesn't block the others.
        for (id in active.sortedBy { it.ordinal }) {
            val src = Sources.create(ctx, id)
            try {
                for (f in Inbox.plan(src.list(), Inbox.seenFor(seen, id), today)) {
                    try {
                        candidates += Candidate(id, f, Inbox.parse(f, src.read(f)))
                    } catch (e: IOException) {
                        throw e                                   // network: give up on this source this run
                    } catch (e: ValidationException) {
                        problems += "${id.label}/${f.name}: ${e.issues.take(4).joinToString("; ")}"   // bad file, not marked seen
                    } catch (e: Exception) {
                        problems += "${id.label}/${f.name}: ${e.javaClass.simpleName}: ${e.message}"
                    }
                }
            } catch (e: SourceNotReady) {
                notes += "${id.label}: ${e.message}"
            } catch (e: HttpError) {
                notes += "${id.label} ${e.message}"
                if (!e.isAuth) retry = true
            } catch (e: IOException) {
                notes += "${id.label} network: ${e.message}"; retry = true
            } catch (e: ValidationException) {
                problems += "${id.label}: ${e.issues.take(4).joinToString("; ")}"
            } catch (e: Exception) {
                notes += "${id.label}: ${e.javaClass.simpleName}: ${e.message}"
            }
        }

        // 2. One winner per date (highest v), written only if newer than what's already in Health Connect.
        val logged = ArrayList<String>()
        try {
            for (c in Inbox.pickLatest(candidates)) {
                val key = c.day.date.toString()
                if (c.day.version > Prefs.writtenVersion(ctx, key)) {
                    HcWriter.write(ctx, c.day)
                    Prefs.setWrittenVersion(ctx, key, c.day.version)
                    logged += "$key · ${c.day.meals.sumOf { it.kcal }.toLong()} kcal" +
                        if (active.size > 1) " (${c.source.label})" else ""
                }
            }
        } catch (e: Exception) {
            status("Health Connect write failed: ${e.javaClass.simpleName}: ${e.message}"); return Result.retry()
        }
        // 3. Only now mark every parsed file seen (losers too: their content is older or equal).
        Prefs.markSeen(ctx, candidates.associate { Inbox.seenKey(it.source, it.file.name) to it.file.eTag }, today)

        Prefs.setLastProblems(ctx, problems.takeIf { it.isNotEmpty() }?.joinToString("\n") { "• $it" })
        notes += problems.map { "Invalid $it" }
        if (logged.isNotEmpty()) notify(ctx, logged)
        val head = if (logged.isEmpty()) "Up to date" else "Logged ${logged.joinToString("; ")}"
        status(if (notes.isEmpty()) head else "$head. ${notes.joinToString("; ")}")
        return if (retry && logged.isEmpty()) Result.retry() else Result.success()
    }

    private fun notify(ctx: Context, lines: List<String>) {
        if (ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("hcbridge_sync", "Health Connect sync", NotificationManager.IMPORTANCE_LOW))
        nm.notify(1, Notification.Builder(ctx, "hcbridge_sync")
            .setSmallIcon(R.drawable.ic_stat_bridge)
            .setContentTitle("Logged to Health Connect")
            .setContentText(lines.joinToString("; "))
            .setAutoCancel(true)
            .build())
    }

    companion object {
        /** Network is only required when a cloud source is active (a local folder works offline). */
        private fun constraints(ctx: Context) = Constraints.Builder().setRequiredNetworkType(
            if (SourceConfig.needsNetwork(Prefs.activeSources(ctx))) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED
        ).build()

        /** (Re)schedules the periodic sync. UPDATE keeps the schedule but applies a new interval. */
        fun schedule(ctx: Context) {
            cancelLegacy(ctx)
            val h = Prefs.intervalHours(ctx)
            val req = PeriodicWorkRequestBuilder<SyncWorker>(h, TimeUnit.HOURS, 15, TimeUnit.MINUTES)
                .setConstraints(constraints(ctx))
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(ctx).enqueueUniquePeriodicWork(Config.WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
        }

        fun syncNow(ctx: Context) {
            val req = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints(ctx))
                .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                .build()
            WorkManager.getInstance(ctx).enqueueUniqueWork("${Config.WORK_NAME}-now", ExistingWorkPolicy.REPLACE, req)
        }

        /** An older build of a fork may have used another job name (bridge.legacy.workName); drop it once. */
        fun cancelLegacy(ctx: Context) {
            val legacy = BuildConfig.LEGACY_WORK_NAME
            if (legacy.isNotEmpty() && legacy != Config.WORK_NAME) WorkManager.getInstance(ctx).cancelUniqueWork(legacy)
        }

        fun cancel(ctx: Context) = WorkManager.getInstance(ctx).cancelUniqueWork(Config.WORK_NAME)
    }
}

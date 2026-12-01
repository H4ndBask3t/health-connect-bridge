package io.github.h4ndbask3t.healthconnectbridge

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.MealType
import androidx.health.connect.client.records.NutritionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Mass
import java.time.LocalDateTime
import java.time.ZoneId

object HcWriter {
    /** Write-only: the app never reads health data. */
    val PERMS: Set<String> = setOf(HealthPermission.getWritePermission(NutritionRecord::class))

    fun sdkStatus(ctx: Context): Int = HealthConnectClient.getSdkStatus(ctx)

    suspend fun granted(ctx: Context): Boolean =
        HealthConnectClient.getOrCreate(ctx).permissionController
            .getGrantedPermissions().containsAll(PERMS)

    fun buildRecords(day: Day, zone: ZoneId = ZoneId.systemDefault()): List<NutritionRecord> =
        day.meals.map { m ->
            val start = LocalDateTime.of(day.date, Payload.timeFor(m)).atZone(zone)
            val end = start.plusMinutes(30)
            NutritionRecord(
                startTime = start.toInstant(), startZoneOffset = start.offset,
                endTime = end.toInstant(), endZoneOffset = end.offset,
                energy = Energy.kilocalories(m.kcal),
                protein = m.proteinG?.let { Mass.grams(it) },
                totalCarbohydrate = m.carbsG?.let { Mass.grams(it) },
                totalFat = m.fatG?.let { Mass.grams(it) },
                dietaryFiber = m.fiberG?.let { Mass.grams(it) },
                sodium = m.sodiumMg?.let { Mass.milligrams(it) },
                sugar = m.sugarG?.let { Mass.grams(it) },
                name = m.name,
                mealType = when (m.type) {
                    "breakfast" -> MealType.MEAL_TYPE_BREAKFAST
                    "lunch" -> MealType.MEAL_TYPE_LUNCH
                    "dinner" -> MealType.MEAL_TYPE_DINNER
                    else -> MealType.MEAL_TYPE_SNACK
                },
                metadata = Metadata.manualEntry(
                    clientRecordId = Payload.clientId(day.date, m.type, m.idx),
                    clientRecordVersion = day.version,
                ),
            )
        }

    /**
     * Upserts the day (same clientRecordId + higher version = update in place), then deletes any
     * record written by this app for that date that is no longer in the payload. Needs only WRITE_NUTRITION:
     * apps may delete their own records by clientRecordId; unknown ids are ignored.
     */
    suspend fun write(ctx: Context, day: Day): Int {
        val client = HealthConnectClient.getOrCreate(ctx)
        val records = buildRecords(day)
        client.insertRecords(records)
        val keep = records.mapNotNull { it.metadata.clientRecordId }.toSet()
        val stale = Payload.allIds(day.date).filterNot { it in keep }
        // Best effort: a failed cleanup must not mask a successful write.
        runCatching { client.deleteRecords(NutritionRecord::class, emptyList(), stale) }
        return records.size
    }
}

package com.aquarium.co2tracker.data

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.aquarium.co2tracker.domain.*
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

class Co2Repository(
  context: Context,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val dbHelper: Co2DatabaseHelper = Co2DatabaseHelper.getInstance(context)
) {

  private val _projectionFlow = MutableStateFlow<CylinderProjection?>(null)
  val projectionFlow: StateFlow<CylinderProjection?> = _projectionFlow.asStateFlow()

  suspend fun initialize() {
    refreshProjection()
  }

  suspend fun refreshProjection(): CylinderProjection? = withContext(ioDispatcher) {
    val config = getSelectedConfigInternal()
    if (config == null) {
      _projectionFlow.value = null
      return@withContext null
    }
    val events = getEventsInternal(config.id)
    val projection = Co2PhysicsEngine.evaluateLedger(config, events)
    _projectionFlow.value = projection
    projection
  }

  suspend fun getAllProjections(nowMillis: Long = System.currentTimeMillis()): List<CylinderProjection> =
    withContext(ioDispatcher) {
      getAllConfigsInternal().map { cfg ->
        val events = getEventsInternal(cfg.id)
        Co2PhysicsEngine.evaluateLedger(cfg, events, nowMillis)
      }
    }

  suspend fun getConfig(): CylinderConfig? = withContext(ioDispatcher) {
    getSelectedConfigInternal()
  }

  suspend fun getAllConfigs(): List<CylinderConfig> = withContext(ioDispatcher) {
    getAllConfigsInternal()
  }

  suspend fun getEvents(): List<LedgerEvent> = withContext(ioDispatcher) {
    val cfg = getSelectedConfigInternal() ?: return@withContext emptyList()
    getEventsInternal(cfg.id)
  }

  suspend fun getRefillArchive(): List<RefillArchiveEntry> = withContext(ioDispatcher) {
    getArchiveInternal()
  }

  suspend fun deleteArchiveEntry(entryId: Long): List<RefillArchiveEntry> = withContext(ioDispatcher) {
    dbHelper.writableDatabase.delete("refill_archive", "id = ?", arrayOf(entryId.toString()))
    getArchiveInternal()
  }

  suspend fun saveConfig(config: CylinderConfig): CylinderProjection? = withContext(ioDispatcher) {
    val clean = sanitizeConfig(config)
    if (!clean.isConfigured) {
      return@withContext refreshProjection()
    }
    val db = dbHelper.writableDatabase
    db.beginTransaction()
    try {
      db.insertWithOnConflict("cylinder_config", null, configToContentValues(clean), SQLiteDatabase.CONFLICT_REPLACE)
      val setupCv = ContentValues().apply {
        put("bps", clean.startingBps)
        put("solenoid_start_min", clean.solenoidStartMinutes)
        put("solenoid_end_min", clean.solenoidEndMinutes)
      }
      val updatedRows = db.update(
        "ledger_events",
        setupCv,
        "cylinder_id = ? AND event_type = ?",
        arrayOf(clean.id.toString(), LedgerEventType.SETUP.name)
      )
      if (updatedRows == 0) {
        insertSetupEvent(db, clean)
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    refreshProjection()
  }

  suspend fun selectCylinder(cylinderId: Long): CylinderProjection? = withContext(ioDispatcher) {
    val db = dbHelper.writableDatabase
    db.beginTransaction()
    try {
      val target = getConfigByIdInternal(db, cylinderId)
      if (target != null) {
        val clearCv = ContentValues().apply { put("is_selected", 0) }
        db.update("cylinder_config", clearCv, null, null)
        val selectCv = ContentValues().apply { put("is_selected", 1) }
        db.update("cylinder_config", selectCv, "id = ?", arrayOf(cylinderId.toString()))
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    refreshProjection()
  }

  suspend fun addNewCylinder(
    config: CylinderConfig,
    selectImmediately: Boolean = true
  ): CylinderProjection = withContext(ioDispatcher) {
    val clean = sanitizeConfig(config)
    require(clean.isConfigured) { "Cylinder weights must be finite with full gross weight exceeding effective tare weight" }
    val db = dbHelper.writableDatabase
    lateinit var finalConfig: CylinderConfig
    db.beginTransaction()
    try {
      val existingCount = getAllConfigsInternal(db).size
      val nextId = getNextCylinderIdInternal(db)
      val shouldSelect = selectImmediately || existingCount == 0
      finalConfig = sanitizeConfig(
        clean.copy(
          id = nextId,
          isSelected = shouldSelect
        )
      )
      if (shouldSelect) {
        val clearCv = ContentValues().apply { put("is_selected", 0) }
        db.update("cylinder_config", clearCv, null, null)
      }
      db.insertWithOnConflict("cylinder_config", null, configToContentValues(finalConfig), SQLiteDatabase.CONFLICT_REPLACE)
      insertSetupEvent(db, finalConfig)
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    val selected = refreshProjection()
    if (finalConfig.isSelected && selected != null) {
      selected
    } else {
      Co2PhysicsEngine.evaluateLedger(finalConfig, getEventsInternal(finalConfig.id))
    }
  }

  suspend fun resetCylinder(
    newConfig: CylinderConfig,
    archivePrevious: Boolean = true
  ): CylinderProjection = withContext(ioDispatcher) {
    val clean = sanitizeConfig(newConfig)
    require(clean.isConfigured) { "Cylinder weights must be finite with full gross weight exceeding effective tare weight" }
    val db = dbHelper.writableDatabase
    val now = System.currentTimeMillis()
    lateinit var finalConfig: CylinderConfig

    db.beginTransaction()
    try {
      val existing = getConfigByIdInternal(db, clean.id) ?: getSelectedConfigInternal(db)
      val existingProjection = existing?.let {
        Co2PhysicsEngine.evaluateLedger(it, getEventsInternal(db, it.id), now)
      }

      // Archive previous fill cycle ONLY when the outgoing bottle was ACTIVE and meaningful usage elapsed
      if (
        archivePrevious &&
        existing != null &&
        existing.bottleStatus == BottleStatus.ACTIVE &&
        existingProjection != null
      ) {
        val elapsedHours = (now - existing.setupTimestampMillis) / Co2PhysicsEngine.MILLIS_PER_HOUR
        if (elapsedHours >= 1.0 || existingProjection.totalConsumedGrams >= 5.0) {
          insertArchiveEntryInternal(
            db = db,
            projection = existingProjection,
            endedAtMillis = now,
            refillCost = existing.lastRefillCost,
            note = "Refilled cylinder"
          )
        }
      }

      val targetId = existing?.id ?: clean.id.coerceAtLeast(1L)
      val targetStatus = if (clean.bottleStatus == BottleStatus.READY) BottleStatus.READY else BottleStatus.ACTIVE
      finalConfig = sanitizeConfig(
        clean.copy(
          id = targetId,
          bottleStatus = targetStatus,
          isSelected = true,
          pausedSinceMillis = null
        )
      )

      // Ensure selected
      val clearCv = ContentValues().apply { put("is_selected", 0) }
      db.update("cylinder_config", clearCv, null, null)

      db.insertWithOnConflict("cylinder_config", null, configToContentValues(finalConfig), SQLiteDatabase.CONFLICT_REPLACE)

      // Clear old ledger events for this cylinder
      db.delete("ledger_events", "cylinder_id = ?", arrayOf(finalConfig.id.toString()))

      // Add fresh initial setup event
      val setupNote = if (targetStatus == BottleStatus.READY) {
        "Cylinder prepared — ready to activate (${finalConfig.initialNetCo2Grams.roundToInt()}g net CO2)"
      } else {
        null
      }
      insertSetupEvent(db, finalConfig, setupNote)

      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    refreshProjection() ?: throw IllegalStateException("Failed to calculate projection after cylinder setup")
  }

  /**
   * Activates a prepared READY cylinder onto the tank, resetting its start clock to [nowMillis]
   * while preserving any schedule/BPS tweaks made before activation. Does not touch other bottles.
   */
  suspend fun activateCylinder(
    cylinderId: Long,
    startingBps: Double? = null,
    nowMillis: Long = System.currentTimeMillis()
  ): CylinderProjection? = withContext(ioDispatcher) {
    val db = dbHelper.writableDatabase
    db.beginTransaction()
    try {
      val target = getConfigByIdInternal(db, cylinderId)
      if (target != null && target.bottleStatus == BottleStatus.READY) {
        val preProj = Co2PhysicsEngine.evaluateLedger(target, getEventsInternal(db, target.id), nowMillis)
        val resolvedBps = startingBps
          ?.takeIf { it.isFinite() && it in 0.0..Co2InputValidator.MAX_BPS }
          ?: preProj.currentBps

        val clearCv = ContentValues().apply { put("is_selected", 0) }
        db.update("cylinder_config", clearCv, null, null)

        val activated = sanitizeConfig(
          target.copy(
            bottleStatus = BottleStatus.ACTIVE,
            isSelected = true,
            pausedSinceMillis = null,
            setupTimestampMillis = nowMillis,
            startingBps = resolvedBps,
            solenoidStartMinutes = preProj.currentStartMinutes,
            solenoidEndMinutes = preProj.currentEndMinutes
          )
        )
        db.insertWithOnConflict("cylinder_config", null, configToContentValues(activated), SQLiteDatabase.CONFLICT_REPLACE)
        db.delete("ledger_events", "cylinder_id = ?", arrayOf(activated.id.toString()))
        insertSetupEvent(db, activated, "Activated on tank (${activated.initialNetCo2Grams.roundToInt()}g net CO2)")
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    refreshProjection()
  }

  /**
   * One-tap bottle swap: archives the currently active bottle, marks it NEEDS_REFILL,
   * activates the chosen full spare bottle (optionally carrying proven scale calibration),
   * and switches the dashboard to the newly connected bottle.
   */
  suspend fun swapToSpareBottle(
    spareCylinderId: Long,
    carryCalibrationFromCurrent: Boolean = true
  ): CylinderProjection? = withContext(ioDispatcher) {
    val db = dbHelper.writableDatabase
    val now = System.currentTimeMillis()

    db.beginTransaction()
    try {
      val allConfigs = getAllConfigsInternal(db)
      val current = allConfigs.firstOrNull { it.isSelected } ?: allConfigs.firstOrNull()
      val spare = getConfigByIdInternal(db, spareCylinderId)
      if (spare != null && spare.bottleStatus == BottleStatus.SPARE_FULL) {
        val outgoing = when {
          current != null && current.bottleStatus == BottleStatus.ACTIVE -> current
          else -> allConfigs.singleOrNull { it.bottleStatus == BottleStatus.ACTIVE }
        }
        val outgoingProj = outgoing?.let {
          Co2PhysicsEngine.evaluateLedger(it, getEventsInternal(db, it.id), now)
        }
        val carriedCoeff = if (
          carryCalibrationFromCurrent &&
          outgoingProj?.isScaleCalibrated == true &&
          !outgoingProj.possibleLeakDetected
        ) {
          outgoingProj.activeGramsPerBubble
        } else {
          spare.carriedGramsPerBubble
        }

        // Clear selection across all rows first so at most one cylinder is ever selected
        val clearCv = ContentValues().apply { put("is_selected", 0) }
        db.update("cylinder_config", clearCv, null, null)

        // 1. Archive & mark outgoing active bottle NEEDS_REFILL
        if (outgoing != null && outgoingProj != null) {
          val elapsedHours = (now - outgoing.setupTimestampMillis) / Co2PhysicsEngine.MILLIS_PER_HOUR
          if (elapsedHours >= 1.0 || outgoingProj.totalConsumedGrams >= 5.0) {
            insertArchiveEntryInternal(
              db = db,
              projection = outgoingProj,
              endedAtMillis = now,
              refillCost = outgoing.lastRefillCost,
              note = "Swapped out for ${spare.cylinderName}"
            )
          }
          val outgoingUpdated = sanitizeConfig(
            outgoing.copy(
              bottleStatus = BottleStatus.NEEDS_REFILL,
              isSelected = false,
              pausedSinceMillis = null
            )
          )
          db.insertWithOnConflict("cylinder_config", null, configToContentValues(outgoingUpdated), SQLiteDatabase.CONFLICT_REPLACE)
        }

        // 2. Activate spare bottle with current tank BPS/schedule & optional carried calibration
        val activatedSpare = sanitizeConfig(
          spare.copy(
            bottleStatus = BottleStatus.ACTIVE,
            isSelected = true,
            pausedSinceMillis = null,
            setupTimestampMillis = now,
            startingBps = outgoingProj?.currentBps ?: spare.startingBps,
            solenoidStartMinutes = outgoingProj?.currentStartMinutes ?: spare.solenoidStartMinutes,
            solenoidEndMinutes = outgoingProj?.currentEndMinutes ?: spare.solenoidEndMinutes,
            carriedGramsPerBubble = carriedCoeff
          )
        )
        db.insertWithOnConflict("cylinder_config", null, configToContentValues(activatedSpare), SQLiteDatabase.CONFLICT_REPLACE)
        db.delete("ledger_events", "cylinder_id = ?", arrayOf(activatedSpare.id.toString()))
        insertSetupEvent(db, activatedSpare, "Swapped spare bottle onto tank (${activatedSpare.initialNetCo2Grams.roundToInt()}g net CO2)")
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    refreshProjection()
  }

  /**
   * Marks an empty/needs-refill spare bottle as refilled and ready in storage.
   */
  suspend fun markBottleRefilledAsSpare(
    cylinderId: Long,
    newFullGrossGrams: Double? = null,
    refillCost: Double? = null
  ): CylinderProjection? = withContext(ioDispatcher) {
    val db = dbHelper.writableDatabase
    val now = System.currentTimeMillis()
    db.beginTransaction()
    try {
      val target = getConfigByIdInternal(db, cylinderId)
      if (target != null) {
        val updatedGross = newFullGrossGrams
          ?.takeIf {
            it.isFinite() &&
              it > target.effectiveTareWeightGrams &&
              it <= Co2InputValidator.MAX_FULL_GROSS_WEIGHT_GRAMS
          }
          ?: target.fullGrossWeightGrams
        val sanitizedCost = refillCost
          ?.takeIf { it.isFinite() && it > 0.0 && it <= Co2InputValidator.MAX_REFILL_COST }
          ?: target.lastRefillCost
        val updated = sanitizeConfig(
          target.copy(
            fullGrossWeightGrams = updatedGross,
            bottleStatus = BottleStatus.SPARE_FULL,
            pausedSinceMillis = null,
            setupTimestampMillis = now,
            lastRefillCost = sanitizedCost
          )
        )
        db.insertWithOnConflict("cylinder_config", null, configToContentValues(updated), SQLiteDatabase.CONFLICT_REPLACE)
        db.delete("ledger_events", "cylinder_id = ?", arrayOf(updated.id.toString()))
        insertSetupEvent(db, updated, "Refilled spare ready (${updated.initialNetCo2Grams.roundToInt()}g net CO2)")
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    refreshProjection()
  }

  suspend fun deleteCylinder(cylinderId: Long): CylinderProjection? = withContext(ioDispatcher) {
    val db = dbHelper.writableDatabase
    db.beginTransaction()
    try {
      val all = getAllConfigsInternal(db)
      if (all.size > 1) {
        db.delete("ledger_events", "cylinder_id = ?", arrayOf(cylinderId.toString()))
        db.delete("cylinder_config", "id = ?", arrayOf(cylinderId.toString()))
        val remaining = getAllConfigsInternal(db)
        if (remaining.none { it.isSelected } && remaining.isNotEmpty()) {
          val nextSelected = remaining.firstOrNull { it.bottleStatus == BottleStatus.ACTIVE } ?: remaining.first()
          val cv = ContentValues().apply { put("is_selected", 1) }
          db.update("cylinder_config", cv, "id = ?", arrayOf(nextSelected.id.toString()))
        }
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    refreshProjection()
  }

  /**
   * One-tap live Pause / Resume for outages and tank maintenance.
   * On resume, calculates only the active solenoid hours actually missed during the pause
   * and logs a single exact DOWNTIME_OVERRIDE entry automatically.
   */
  suspend fun toggleLivePause(nowMillis: Long = System.currentTimeMillis()): Pair<CylinderProjection?, String> =
    withContext(ioDispatcher) {
      val db = dbHelper.writableDatabase
      var msg = ""
      var hasConfig = true
      db.beginTransaction()
      try {
        val config = getSelectedConfigInternal(db)
        if (config == null) {
          hasConfig = false
          msg = "No cylinder configured"
          db.setTransactionSuccessful()
        } else if (config.bottleStatus != BottleStatus.ACTIVE) {
          msg = "Only active tank bottles can be paused"
          db.setTransactionSuccessful()
        } else {
          val events = getEventsInternal(db, config.id)
          val currentProj = Co2PhysicsEngine.evaluateLedger(config, events, nowMillis)
          val pauseStart = config.pausedSinceMillis

          if (pauseStart == null) {
            val safePauseTs = max(nowMillis, events.lastOrNull()?.timestampMillis ?: nowMillis)
            val pausedCfg = sanitizeConfig(config.copy(pausedSinceMillis = safePauseTs))
            db.insertWithOnConflict("cylinder_config", null, configToContentValues(pausedCfg), SQLiteDatabase.CONFLICT_REPLACE)
            msg = "CO2 paused — active downtime is being tracked automatically"
            db.setTransactionSuccessful()
          } else {
            val missedHours = currentProj.pausedMissedSolenoidHours
            val resumedCfg = sanitizeConfig(config.copy(pausedSinceMillis = null))
            val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())
            val windowStr = "${timeFmt.format(Date(pauseStart))}–${timeFmt.format(Date(nowMillis))}"

            db.insertWithOnConflict("cylinder_config", null, configToContentValues(resumedCfg), SQLiteDatabase.CONFLICT_REPLACE)
            if (missedHours >= 1e-4) {
              val eventTs = max(nowMillis, max(config.setupTimestampMillis, events.lastOrNull()?.timestampMillis ?: nowMillis))
              val preciseHours = (missedHours * 10_000.0).roundToLong() / 10_000.0
              val cv = ContentValues().apply {
                put("cylinder_id", config.id)
                put("timestamp_millis", eventTs)
                put("event_type", LedgerEventType.DOWNTIME_OVERRIDE.name)
                put("bps", currentProj.currentBps)
                put("solenoid_start_min", currentProj.currentStartMinutes)
                put("solenoid_end_min", currentProj.currentEndMinutes)
                put("downtime_hours_delta", -preciseHours)
                putNull("scale_weight")
                put("note", "Live pause ($windowStr)")
                putNull("drop_checker_status")
              }
              db.insert("ledger_events", null, cv)
            }
            msg = when {
              missedHours >= 0.01 -> String.format(Locale.US, "CO2 resumed — logged %.2f missed active hrs", missedHours)
              missedHours >= 1e-4 -> "CO2 resumed — logged <0.01 missed active hrs"
              else -> "CO2 resumed (solenoid was off-cycle during pause)"
            }
            db.setTransactionSuccessful()
          }
        }
      } finally {
        db.endTransaction()
      }
      val updated = if (hasConfig) refreshProjection() else null
      updated to msg
    }

  suspend fun addEvent(
    eventType: LedgerEventType,
    bps: Double,
    solenoidStartMinutes: Int,
    solenoidEndMinutes: Int,
    downtimeHoursDelta: Double = 0.0,
    scaleWeightGrams: Double? = null,
    note: String = "",
    timestampMillis: Long = System.currentTimeMillis(),
    dropCheckerStatus: DropCheckerStatus? = null
  ): CylinderProjection? = withContext(ioDispatcher) {
    val cleanBps = bps.takeIf { it.isFinite() }?.coerceIn(0.0, Co2InputValidator.MAX_BPS) ?: 0.0
    val cleanStartMin = normalizeMinuteOfDay(solenoidStartMinutes)
    val cleanEndMin = normalizeMinuteOfDay(solenoidEndMinutes)

    if (eventType == LedgerEventType.SCALE_CALIBRATION &&
      (scaleWeightGrams == null ||
        !scaleWeightGrams.isFinite() ||
        scaleWeightGrams < 0.0 ||
        scaleWeightGrams > Co2InputValidator.MAX_FULL_GROSS_WEIGHT_GRAMS)
    ) {
      return@withContext refreshProjection()
    }
    if (eventType == LedgerEventType.DOWNTIME_OVERRIDE &&
      (!downtimeHoursDelta.isFinite() ||
        downtimeHoursDelta == 0.0 ||
        abs(downtimeHoursDelta) > Co2InputValidator.MAX_DOWNTIME_HOURS_ABS)
    ) {
      return@withContext refreshProjection()
    }
    val cleanScaleWeight = scaleWeightGrams?.takeIf {
      it.isFinite() && it in 0.0..Co2InputValidator.MAX_FULL_GROSS_WEIGHT_GRAMS
    }
    val cleanDelta = downtimeHoursDelta.takeIf { it.isFinite() }
      ?.coerceIn(-Co2InputValidator.MAX_DOWNTIME_HOURS_ABS, Co2InputValidator.MAX_DOWNTIME_HOURS_ABS)
      ?: 0.0

    val db = dbHelper.writableDatabase
    db.beginTransaction()
    try {
      val config = getSelectedConfigInternal(db)
      if (config != null) {
        val eventTs = max(timestampMillis, config.setupTimestampMillis)
        val pausedSince = config.pausedSinceMillis
        if (config.bottleStatus == BottleStatus.ACTIVE && pausedSince != null && eventTs > pausedSince) {
          val existingEvents = getEventsInternal(db, config.id)
          val projAtEvent = Co2PhysicsEngine.evaluateLedger(config, existingEvents, eventTs)
          val missedHours = projAtEvent.pausedMissedSolenoidHours
          if (missedHours >= 1e-4) {
            val preciseHours = (missedHours * 10_000.0).roundToLong() / 10_000.0
            val flushCv = ContentValues().apply {
              put("cylinder_id", config.id)
              put("timestamp_millis", eventTs)
              put("event_type", LedgerEventType.DOWNTIME_OVERRIDE.name)
              put("bps", projAtEvent.currentBps)
              put("solenoid_start_min", projAtEvent.currentStartMinutes)
              put("solenoid_end_min", projAtEvent.currentEndMinutes)
              put("downtime_hours_delta", -preciseHours)
              putNull("scale_weight")
              put("note", "Paused segment auto-logged before ${eventType.displayTitle}")
              putNull("drop_checker_status")
            }
            db.insert("ledger_events", null, flushCv)
            val advancePauseCv = ContentValues().apply {
              put("paused_since_millis", eventTs)
            }
            db.update("cylinder_config", advancePauseCv, "id = ?", arrayOf(config.id.toString()))
          }
        }

        val cv = ContentValues().apply {
          put("cylinder_id", config.id)
          put("timestamp_millis", eventTs)
          put("event_type", eventType.name)
          put("bps", cleanBps)
          put("solenoid_start_min", cleanStartMin)
          put("solenoid_end_min", cleanEndMin)
          put("downtime_hours_delta", cleanDelta)
          if (cleanScaleWeight != null) {
            put("scale_weight", cleanScaleWeight)
          } else {
            putNull("scale_weight")
          }
          put("note", note)
          if (dropCheckerStatus != null) {
            put("drop_checker_status", dropCheckerStatus.name)
          } else {
            putNull("drop_checker_status")
          }
        }
        db.insert("ledger_events", null, cv)
      }
      db.setTransactionSuccessful()
    } finally {
      db.endTransaction()
    }
    refreshProjection()
  }

  suspend fun deleteEvent(eventId: Long): CylinderProjection? = withContext(ioDispatcher) {
    val db = dbHelper.writableDatabase
    db.delete(
      "ledger_events",
      "id = ? AND event_type != ?",
      arrayOf(eventId.toString(), LedgerEventType.SETUP.name)
    )
    refreshProjection()
  }

  private fun insertSetupEvent(
    db: SQLiteDatabase,
    config: CylinderConfig,
    customNote: String? = null
  ) {
    val setupCv = ContentValues().apply {
      put("cylinder_id", config.id)
      put("timestamp_millis", config.setupTimestampMillis)
      put("event_type", LedgerEventType.SETUP.name)
      put("bps", config.startingBps)
      put("solenoid_start_min", config.solenoidStartMinutes)
      put("solenoid_end_min", config.solenoidEndMinutes)
      put("downtime_hours_delta", 0.0)
      putNull("scale_weight")
      put("note", customNote ?: "Initial cylinder refill (${config.initialNetCo2Grams.roundToInt()}g net CO2)")
      putNull("drop_checker_status")
    }
    db.insert("ledger_events", null, setupCv)
  }

  private fun insertArchiveEntryInternal(
    db: SQLiteDatabase,
    projection: CylinderProjection,
    endedAtMillis: Long,
    refillCost: Double?,
    note: String
  ) {
    val durationDays = ((endedAtMillis - projection.config.setupTimestampMillis) / Co2PhysicsEngine.MILLIS_PER_DAY)
      .coerceAtLeast(0.01)
    val consumed = projection.totalConsumedGrams.coerceAtLeast(0.0)
    val avgDaily = consumed / durationDays
    val cv = ContentValues().apply {
      put("cylinder_id", projection.config.id)
      put("cylinder_name", projection.config.cylinderName)
      put("started_at_millis", projection.config.setupTimestampMillis)
      put("ended_at_millis", endedAtMillis)
      put("initial_net_grams", projection.config.initialNetCo2Grams)
      put("consumed_grams", consumed)
      put("duration_days", durationDays)
      put("avg_daily_burn_grams", avgDaily)
      val isDirectCleanCalibration = projection.isScaleCalibrated &&
        !projection.isUsingCarriedCalibration &&
        !projection.possibleLeakDetected
      if (isDirectCleanCalibration) {
        put("calibrated_grams_per_bubble", projection.activeGramsPerBubble)
      } else {
        putNull("calibrated_grams_per_bubble")
      }
      put("was_calibrated", if (isDirectCleanCalibration) 1 else 0)
      if (refillCost != null && refillCost > 0.0) {
        put("refill_cost", refillCost)
      } else {
        putNull("refill_cost")
      }
      put("note", note)
    }
    db.insert("refill_archive", null, cv)
  }

  private fun getNextCylinderIdInternal(db: SQLiteDatabase): Long {
    db.rawQuery("SELECT COALESCE(MAX(id), 0) + 1 FROM cylinder_config", null).use { cursor ->
      if (cursor.moveToFirst()) return cursor.getLong(0).coerceAtLeast(1L)
    }
    return 1L
  }

  private fun configToContentValues(config: CylinderConfig): ContentValues = ContentValues().apply {
    put("id", config.id)
    put("cylinder_name", config.cylinderName)
    put("tare_weight", config.tareWeightGrams)
    put("full_gross_weight", config.fullGrossWeightGrams)
    put("include_regulator", if (config.includeRegulatorWeight) 1 else 0)
    put("regulator_weight", config.regulatorWeightGrams)
    put("working_pressure_value", config.workingPressureValue)
    put("working_pressure_unit", config.workingPressureUnit.name)
    put("fluid_type", config.fluidType.name)
    put("elevation_meters", config.elevationMeters)
    put("atmospheric_pressure_kpa", config.atmosphericPressureKpa)
    put("solenoid_start_min", config.solenoidStartMinutes)
    put("solenoid_end_min", config.solenoidEndMinutes)
    put("starting_bps", config.startingBps)
    put("danger_threshold_pct", config.dangerThresholdPercent)
    put("notification_lead_time_days", config.notificationLeadTimeDays)
    put("setup_timestamp", config.setupTimestampMillis)
    put("bottle_status", config.bottleStatus.name)
    put("is_selected", if (config.isSelected) 1 else 0)
    if (config.pausedSinceMillis != null) {
      put("paused_since_millis", config.pausedSinceMillis)
    } else {
      putNull("paused_since_millis")
    }
    if (config.carriedGramsPerBubble != null) {
      put("carried_grams_per_bubble", config.carriedGramsPerBubble)
    } else {
      putNull("carried_grams_per_bubble")
    }
    put("refill_shop_days_mask", config.refillShopDaysMask)
    put("refill_shop_name", config.refillShopName)
    if (config.lastRefillCost != null && config.lastRefillCost > 0.0) {
      put("last_refill_cost", config.lastRefillCost)
    } else {
      putNull("last_refill_cost")
    }
  }

  private fun normalizeMinuteOfDay(minutes: Int): Int = ((minutes % 1440) + 1440) % 1440

  private fun sanitizeConfig(config: CylinderConfig): CylinderConfig {
    val cleanName = config.cylinderName.trim().ifBlank { "Primary CO2 Cylinder" }
    val cleanTare = config.tareWeightGrams.takeIf {
      it.isFinite() && it in 0.0..Co2InputValidator.MAX_TARE_WEIGHT_GRAMS
    } ?: 0.0
    val cleanGross = config.fullGrossWeightGrams.takeIf {
      it.isFinite() && it in 0.0..Co2InputValidator.MAX_FULL_GROSS_WEIGHT_GRAMS
    } ?: 0.0
    val cleanReg = config.regulatorWeightGrams.takeIf {
      it.isFinite() && it in 0.0..Co2InputValidator.MAX_REGULATOR_WEIGHT_GRAMS
    } ?: 0.0
    val maxPressure = if (config.workingPressureUnit == PressureUnit.BAR) {
      Co2InputValidator.MAX_WORKING_PRESSURE_BAR
    } else {
      Co2InputValidator.MAX_WORKING_PRESSURE_PSI
    }
    val cleanWorking = config.workingPressureValue.takeIf { it.isFinite() }
      ?.coerceIn(0.0, maxPressure) ?: 0.0
    val cleanElevation = config.elevationMeters.takeIf { it.isFinite() }
      ?.coerceIn(Co2InputValidator.MIN_ELEVATION_METERS, Co2InputValidator.MAX_ELEVATION_METERS) ?: 0.0
    val cleanAtm = config.atmosphericPressureKpa.takeIf { it.isFinite() }?.coerceIn(30.0, 120.0) ?: 101.3
    val cleanStartMin = normalizeMinuteOfDay(config.solenoidStartMinutes)
    val cleanEndMin = normalizeMinuteOfDay(config.solenoidEndMinutes)
    val cleanBps = config.startingBps.takeIf { it.isFinite() }
      ?.coerceIn(0.0, Co2InputValidator.MAX_BPS) ?: 0.0
    val cleanDanger = config.dangerThresholdPercent.takeIf { it.isFinite() }
      ?.coerceIn(0.0, Co2InputValidator.MAX_DANGER_THRESHOLD_PERCENT) ?: 10.0
    val cleanLead = config.notificationLeadTimeDays.coerceIn(0, Co2InputValidator.MAX_LEAD_TIME_DAYS)
    val cleanMask = (config.refillShopDaysMask and CylinderConfig.ALL_DAYS_MASK).let {
      if (it == 0) CylinderConfig.ALL_DAYS_MASK else it
    }
    val cleanCarried = config.carriedGramsPerBubble?.takeIf {
      it.isFinite() &&
        it in Co2PhysicsEngine.MIN_CALIBRATED_GRAMS_PER_BUBBLE..Co2PhysicsEngine.MAX_CALIBRATED_GRAMS_PER_BUBBLE
    }
    val cleanPaused = if (config.bottleStatus == BottleStatus.ACTIVE) config.pausedSinceMillis else null
    val cleanCost = config.lastRefillCost?.takeIf {
      it.isFinite() && it > 0.0 && it <= Co2InputValidator.MAX_REFILL_COST
    }

    return config.copy(
      cylinderName = cleanName,
      tareWeightGrams = cleanTare,
      fullGrossWeightGrams = cleanGross,
      regulatorWeightGrams = cleanReg,
      workingPressureValue = cleanWorking,
      elevationMeters = cleanElevation,
      atmosphericPressureKpa = cleanAtm,
      solenoidStartMinutes = cleanStartMin,
      solenoidEndMinutes = cleanEndMin,
      startingBps = cleanBps,
      dangerThresholdPercent = cleanDanger,
      notificationLeadTimeDays = cleanLead,
      pausedSinceMillis = cleanPaused,
      carriedGramsPerBubble = cleanCarried,
      refillShopDaysMask = cleanMask,
      refillShopName = config.refillShopName.trim(),
      lastRefillCost = cleanCost
    )
  }

  private fun cursorToConfig(it: Cursor): CylinderConfig {
    val workingUnitName = it.getString(it.getColumnIndexOrThrow("working_pressure_unit"))
    val fluidName = it.getString(it.getColumnIndexOrThrow("fluid_type"))
    val statusIdx = it.getColumnIndex("bottle_status")
    val statusStr = if (statusIdx >= 0 && !it.isNull(statusIdx)) it.getString(statusIdx) else BottleStatus.ACTIVE.name
    val selectedIdx = it.getColumnIndex("is_selected")
    val isSelected = if (selectedIdx >= 0 && !it.isNull(selectedIdx)) it.getInt(selectedIdx) == 1 else true
    val pausedIdx = it.getColumnIndex("paused_since_millis")
    val pausedSince = if (pausedIdx >= 0 && !it.isNull(pausedIdx)) it.getLong(pausedIdx) else null
    val carriedIdx = it.getColumnIndex("carried_grams_per_bubble")
    val carriedCoeff = if (carriedIdx >= 0 && !it.isNull(carriedIdx)) it.getDouble(carriedIdx) else null
    val shopDaysIdx = it.getColumnIndex("refill_shop_days_mask")
    val shopDaysMask = if (shopDaysIdx >= 0 && !it.isNull(shopDaysIdx)) it.getInt(shopDaysIdx) else CylinderConfig.ALL_DAYS_MASK
    val shopNameIdx = it.getColumnIndex("refill_shop_name")
    val shopName = if (shopNameIdx >= 0 && !it.isNull(shopNameIdx)) it.getString(shopNameIdx) else ""
    val costIdx = it.getColumnIndex("last_refill_cost")
    val lastCost = if (costIdx >= 0 && !it.isNull(costIdx)) it.getDouble(costIdx) else null

    return sanitizeConfig(
      CylinderConfig(
        id = it.getLong(it.getColumnIndexOrThrow("id")),
        cylinderName = it.getString(it.getColumnIndexOrThrow("cylinder_name")),
        tareWeightGrams = it.getDouble(it.getColumnIndexOrThrow("tare_weight")),
        fullGrossWeightGrams = it.getDouble(it.getColumnIndexOrThrow("full_gross_weight")),
        includeRegulatorWeight = it.getInt(it.getColumnIndexOrThrow("include_regulator")) == 1,
        regulatorWeightGrams = it.getDouble(it.getColumnIndexOrThrow("regulator_weight")),
        workingPressureValue = it.getDouble(it.getColumnIndexOrThrow("working_pressure_value")),
        workingPressureUnit = runCatching { PressureUnit.valueOf(workingUnitName) }.getOrDefault(PressureUnit.BAR),
        fluidType = runCatching { FluidType.valueOf(fluidName) }.getOrDefault(FluidType.WATER),
        elevationMeters = it.getDouble(it.getColumnIndexOrThrow("elevation_meters")),
        atmosphericPressureKpa = it.getDouble(it.getColumnIndexOrThrow("atmospheric_pressure_kpa")),
        solenoidStartMinutes = it.getInt(it.getColumnIndexOrThrow("solenoid_start_min")),
        solenoidEndMinutes = it.getInt(it.getColumnIndexOrThrow("solenoid_end_min")),
        startingBps = it.getDouble(it.getColumnIndexOrThrow("starting_bps")),
        dangerThresholdPercent = it.getDouble(it.getColumnIndexOrThrow("danger_threshold_pct")),
        notificationLeadTimeDays = it.getInt(it.getColumnIndexOrThrow("notification_lead_time_days")),
        setupTimestampMillis = it.getLong(it.getColumnIndexOrThrow("setup_timestamp")),
        bottleStatus = runCatching { BottleStatus.valueOf(statusStr) }.getOrDefault(BottleStatus.ACTIVE),
        isSelected = isSelected,
        pausedSinceMillis = pausedSince,
        carriedGramsPerBubble = carriedCoeff,
        refillShopDaysMask = shopDaysMask,
        refillShopName = shopName,
        lastRefillCost = lastCost
      )
    )
  }

  private fun getAllConfigsInternal(db: SQLiteDatabase = dbHelper.readableDatabase): List<CylinderConfig> {
    val list = mutableListOf<CylinderConfig>()
    db.query("cylinder_config", null, null, null, null, null, "is_selected DESC, id ASC").use { cursor ->
      while (cursor.moveToNext()) {
        val cfg = cursorToConfig(cursor)
        if (cfg.isConfigured) list.add(cfg)
      }
    }
    return list
  }

  private fun getSelectedConfigInternal(db: SQLiteDatabase = dbHelper.readableDatabase): CylinderConfig? {
    val all = getAllConfigsInternal(db)
    return all.firstOrNull { it.isSelected } ?: all.firstOrNull()
  }

  private fun getConfigByIdInternal(db: SQLiteDatabase, id: Long): CylinderConfig? {
    db.query("cylinder_config", null, "id = ?", arrayOf(id.toString()), null, null, null, "1").use { cursor ->
      if (cursor.moveToFirst()) {
        val cfg = cursorToConfig(cursor)
        if (cfg.isConfigured) return cfg
      }
    }
    return null
  }

  private fun getEventsInternal(db: SQLiteDatabase, cylinderId: Long): List<LedgerEvent> {
    val events = mutableListOf<LedgerEvent>()
    val cursor = db.query(
      "ledger_events",
      null,
      "cylinder_id = ?",
      arrayOf(cylinderId.toString()),
      null,
      null,
      "timestamp_millis ASC, id ASC"
    )
    cursor.use {
      while (it.moveToNext()) {
        val typeStr = it.getString(it.getColumnIndexOrThrow("event_type"))
        val eventType = runCatching { LedgerEventType.valueOf(typeStr) }.getOrNull() ?: continue
        val scaleWeightIndex = it.getColumnIndexOrThrow("scale_weight")
        val scaleWeight = if (it.isNull(scaleWeightIndex)) {
          null
        } else {
          it.getDouble(scaleWeightIndex).takeIf { w ->
            w.isFinite() && w in 0.0..Co2InputValidator.MAX_FULL_GROSS_WEIGHT_GRAMS
          }
        }
        val dcIdx = it.getColumnIndex("drop_checker_status")
        val dcStatus = if (dcIdx >= 0 && !it.isNull(dcIdx)) {
          runCatching { DropCheckerStatus.valueOf(it.getString(dcIdx)) }.getOrNull()
        } else {
          null
        }
        val bps = it.getDouble(it.getColumnIndexOrThrow("bps")).takeIf { v ->
          v.isFinite() && v in 0.0..Co2InputValidator.MAX_BPS
        } ?: 0.0
        val downtimeDelta = it.getDouble(it.getColumnIndexOrThrow("downtime_hours_delta")).takeIf { v ->
          v.isFinite()
        }?.coerceIn(-Co2InputValidator.MAX_DOWNTIME_HOURS_ABS, Co2InputValidator.MAX_DOWNTIME_HOURS_ABS) ?: 0.0

        events.add(
          LedgerEvent(
            id = it.getLong(it.getColumnIndexOrThrow("id")),
            cylinderId = it.getLong(it.getColumnIndexOrThrow("cylinder_id")),
            timestampMillis = it.getLong(it.getColumnIndexOrThrow("timestamp_millis")),
            eventType = eventType,
            bps = bps,
            solenoidStartMinutes = normalizeMinuteOfDay(it.getInt(it.getColumnIndexOrThrow("solenoid_start_min"))),
            solenoidEndMinutes = normalizeMinuteOfDay(it.getInt(it.getColumnIndexOrThrow("solenoid_end_min"))),
            downtimeHoursDelta = downtimeDelta,
            scaleWeightGrams = scaleWeight,
            note = it.getString(it.getColumnIndexOrThrow("note")).orEmpty(),
            dropCheckerStatus = dcStatus
          )
        )
      }
    }
    return events
  }

  private fun getEventsInternal(cylinderId: Long): List<LedgerEvent> =
    getEventsInternal(dbHelper.readableDatabase, cylinderId)

  private fun getArchiveInternal(): List<RefillArchiveEntry> {
    val db = dbHelper.readableDatabase
    val entries = mutableListOf<RefillArchiveEntry>()
    db.query("refill_archive", null, null, null, null, null, "ended_at_millis DESC, id DESC").use { it ->
      while (it.moveToNext()) {
        val coeffIdx = it.getColumnIndexOrThrow("calibrated_grams_per_bubble")
        val costIdx = it.getColumnIndexOrThrow("refill_cost")
        val rawInitial = it.getDouble(it.getColumnIndexOrThrow("initial_net_grams"))
        val rawConsumed = it.getDouble(it.getColumnIndexOrThrow("consumed_grams"))
        val rawDuration = it.getDouble(it.getColumnIndexOrThrow("duration_days"))
        val rawAvgDaily = it.getDouble(it.getColumnIndexOrThrow("avg_daily_burn_grams"))
        val rawCoeff = if (it.isNull(coeffIdx)) null else it.getDouble(coeffIdx)
        val rawCost = if (it.isNull(costIdx)) null else it.getDouble(costIdx)
        entries.add(
          RefillArchiveEntry(
            id = it.getLong(it.getColumnIndexOrThrow("id")),
            cylinderId = it.getLong(it.getColumnIndexOrThrow("cylinder_id")),
            cylinderName = it.getString(it.getColumnIndexOrThrow("cylinder_name")).orEmpty(),
            startedAtMillis = it.getLong(it.getColumnIndexOrThrow("started_at_millis")),
            endedAtMillis = it.getLong(it.getColumnIndexOrThrow("ended_at_millis")),
            initialNetGrams = rawInitial.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0,
            consumedGrams = rawConsumed.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0,
            durationDays = rawDuration.takeIf { v -> v.isFinite() && v >= 0.01 } ?: 0.01,
            avgDailyBurnGrams = rawAvgDaily.takeIf { v -> v.isFinite() && v >= 0.0 } ?: 0.0,
            calibratedGramsPerBubble = rawCoeff?.takeIf { v -> v.isFinite() && v > 0.0 },
            wasCalibrated = it.getInt(it.getColumnIndexOrThrow("was_calibrated")) == 1,
            refillCost = rawCost?.takeIf { v -> v.isFinite() && v > 0.0 },
            note = it.getString(it.getColumnIndexOrThrow("note")).orEmpty()
          )
        )
      }
    }
    return entries
  }
}

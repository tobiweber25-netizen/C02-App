package com.aquarium.co2tracker.data

import android.app.Application
import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.CylinderConfig
import com.aquarium.co2tracker.domain.DropCheckerStatus
import com.aquarium.co2tracker.domain.FluidType
import com.aquarium.co2tracker.domain.LedgerEventType
import com.aquarium.co2tracker.domain.PressureUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class Co2RepositoryIntegrityTest {

  private lateinit var context: Application
  private lateinit var repo: Co2Repository

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    Co2DatabaseHelper.resetInstanceForTests()
    context.deleteDatabase(Co2DatabaseHelper.DATABASE_NAME)
    repo = Co2Repository(context, Dispatchers.Unconfined)
  }

  @After
  fun tearDown() {
    Co2DatabaseHelper.resetInstanceForTests()
    context.deleteDatabase(Co2DatabaseHelper.DATABASE_NAME)
  }

  private fun baseConfig(
    name: String = "ADA 90P",
    status: BottleStatus = BottleStatus.ACTIVE,
    setupMillis: Long = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30)
  ) = CylinderConfig(
    cylinderName = name,
    tareWeightGrams = 3350.0,
    fullGrossWeightGrams = 5450.0, // 3350 + 600 + 1500g net
    includeRegulatorWeight = true,
    regulatorWeightGrams = 600.0,
    workingPressureValue = 36.25,
    workingPressureUnit = PressureUnit.PSI,
    fluidType = FluidType.MINERAL_OIL,
    elevationMeters = 1700.0,
    atmosphericPressureKpa = 83.0,
    solenoidStartMinutes = 10 * 60 + 30,
    solenoidEndMinutes = 18 * 60,
    startingBps = 1.5,
    dangerThresholdPercent = 12.0,
    notificationLeadTimeDays = 7,
    setupTimestampMillis = setupMillis,
    bottleStatus = status,
    refillShopDaysMask = CylinderConfig.WEEKDAYS_MASK,
    refillShopName = "Metro Gas",
    lastRefillCost = 180.0
  )

  @Test
  fun saveEditAndReloadPreservesAllFieldsAndRejectsInvalidConfigs() = runBlocking {
    val saved = repo.addNewCylinder(baseConfig())
    val reloaded = repo.getConfig()!!

    assertEquals("ADA 90P", reloaded.cylinderName)
    assertEquals(3350.0, reloaded.tareWeightGrams, 1e-6)
    assertEquals(5450.0, reloaded.fullGrossWeightGrams, 1e-6)
    assertTrue(reloaded.includeRegulatorWeight)
    assertEquals(600.0, reloaded.regulatorWeightGrams, 1e-6)
    assertEquals(36.25, reloaded.workingPressureValue, 1e-6)
    assertEquals(PressureUnit.PSI, reloaded.workingPressureUnit)
    assertEquals(FluidType.MINERAL_OIL, reloaded.fluidType)
    assertEquals(1700.0, reloaded.elevationMeters, 1e-6)
    assertEquals(83.0, reloaded.atmosphericPressureKpa, 1e-6)
    assertEquals(10 * 60 + 30, reloaded.solenoidStartMinutes)
    assertEquals(18 * 60, reloaded.solenoidEndMinutes)
    assertEquals(1.5, reloaded.startingBps, 1e-6)
    assertEquals(12.0, reloaded.dangerThresholdPercent, 1e-6)
    assertEquals(7, reloaded.notificationLeadTimeDays)
    assertEquals(CylinderConfig.WEEKDAYS_MASK, reloaded.refillShopDaysMask)
    assertEquals("Metro Gas", reloaded.refillShopName)
    assertEquals(180.0, reloaded.lastRefillCost!!, 1e-6)

    // Log a BPS event, then edit settings -> history MUST be preserved
    repo.addEvent(LedgerEventType.BPS_CHANGE, 2.0, 630, 1080, dropCheckerStatus = DropCheckerStatus.OPTIMAL_GREEN)
    repo.saveConfig(reloaded.copy(cylinderName = "ADA 90P Edited", refillShopName = "City Gas"))
    assertEquals("ADA 90P Edited", repo.getConfig()!!.cylinderName)
    assertEquals("City Gas", repo.getConfig()!!.refillShopName)
    assertEquals(2, repo.getEvents().size)

    // Invalid/NaN/unconfigured saveConfig must be ignored without corrupting existing row
    val invalidSave = repo.saveConfig(reloaded.copy(tareWeightGrams = Double.NaN, fullGrossWeightGrams = 100.0))
    assertNotNull(invalidSave)
    assertEquals("ADA 90P Edited", repo.getConfig()!!.cylinderName)
    assertEquals(saved.config.id, invalidSave!!.config.id)
    assertEquals(3350.0, repo.getConfig()!!.tareWeightGrams, 1e-6)

    // Missing SETUP row gets auto-recreated on saveConfig
    val db = Co2DatabaseHelper.getInstance(context).writableDatabase
    db.delete("ledger_events", "event_type = ?", arrayOf(LedgerEventType.SETUP.name))
    repo.saveConfig(repo.getConfig()!!)
    assertTrue(repo.getEvents().any { it.eventType == LedgerEventType.SETUP })
  }

  @Test
  fun eventHistoryDropCheckerChronologyAndSetupDeletionProtection() = runBlocking {
    val setup = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(20)
    repo.addNewCylinder(baseConfig(setupMillis = setup))

    repo.addEvent(LedgerEventType.BPS_CHANGE, 2.0, 630, 1080, timestampMillis = setup + 10_000L, dropCheckerStatus = DropCheckerStatus.LOW_BLUE)
    repo.addEvent(LedgerEventType.SCHEDULE_CHANGE, 2.0, 600, 1140, timestampMillis = setup + 20_000L)
    repo.addEvent(LedgerEventType.DOWNTIME_OVERRIDE, 2.0, 600, 1140, downtimeHoursDelta = -5.0, timestampMillis = setup + 30_000L)
    repo.addEvent(LedgerEventType.SCALE_CALIBRATION, 2.0, 600, 1140, scaleWeightGrams = 5300.0, timestampMillis = setup + 40_000L)
    repo.addEvent(LedgerEventType.BPS_CHANGE, 1.8, 600, 1140, timestampMillis = setup + 50_000L, dropCheckerStatus = DropCheckerStatus.HIGH_YELLOW)

    // Event before setup is clamped to setupTimestampMillis
    repo.addEvent(LedgerEventType.BPS_CHANGE, 1.6, 600, 1140, timestampMillis = setup - 99_999L, dropCheckerStatus = null)

    // Invalid scale calibration / NaN downtime are ignored cleanly
    val countBeforeBad = repo.getEvents().size
    repo.addEvent(LedgerEventType.SCALE_CALIBRATION, 1.6, 600, 1140, scaleWeightGrams = Double.NaN)
    repo.addEvent(LedgerEventType.DOWNTIME_OVERRIDE, 1.6, 600, 1140, downtimeHoursDelta = Double.POSITIVE_INFINITY)
    assertEquals(countBeforeBad, repo.getEvents().size)

    val events = repo.getEvents()
    assertTrue("Events must remain chronologically ordered", events.zipWithNext().all { (a, b) -> a.timestampMillis <= b.timestampMillis })
    assertTrue(events.any { it.dropCheckerStatus == DropCheckerStatus.LOW_BLUE })
    assertTrue(events.any { it.dropCheckerStatus == DropCheckerStatus.HIGH_YELLOW })

    // Deleting SETUP must be blocked
    val setupEvent = events.first { it.eventType == LedgerEventType.SETUP }
    repo.deleteEvent(setupEvent.id)
    assertTrue(repo.getEvents().any { it.id == setupEvent.id })

    // Deleting a non-setup event recalculates timeline
    val scaleEvent = events.first { it.eventType == LedgerEventType.SCALE_CALIBRATION }
    repo.deleteEvent(scaleEvent.id)
    assertFalse(repo.getEvents().any { it.id == scaleEvent.id })
  }

  @Test
  fun livePauseAndResumeDoesNotDoubleLogDowntimeOrResetTimerDuringOffHours() = runBlocking {
    val zone = ZoneId.systemDefault()
    val setup = ZonedDateTime.of(LocalDateTime.of(2026, 5, 1, 9, 0), zone).toInstant().toEpochMilli()
    val pauseAtNoon = ZonedDateTime.of(LocalDateTime.of(2026, 5, 1, 12, 0), zone).toInstant().toEpochMilli()
    val resumeAt3Pm = ZonedDateTime.of(LocalDateTime.of(2026, 5, 1, 15, 0), zone).toInstant().toEpochMilli()

    repo.addNewCylinder(baseConfig(setupMillis = setup))
    // Pause during active solenoid window (10:30 - 18:00)
    val (pausedProj, _) = repo.toggleLivePause(pauseAtNoon)
    assertTrue(pausedProj!!.isPaused)

    // Resume logs exactly 1 DOWNTIME_OVERRIDE (-3.0h)
    val (resumedProj, _) = repo.toggleLivePause(resumeAt3Pm)
    assertFalse(resumedProj!!.isPaused)
    val overrides = repo.getEvents().filter { it.eventType == LedgerEventType.DOWNTIME_OVERRIDE }
    assertEquals(1, overrides.size)
    assertEquals(-3.0, overrides.first().downtimeHoursDelta, 0.01)

    // Second pause during OFF-hours: logging an event while still off-cycle must NOT reset pausedSinceMillis
    val offHoursPause = ZonedDateTime.of(LocalDateTime.of(2026, 5, 1, 20, 0), zone).toInstant().toEpochMilli()
    val offHoursEvent = ZonedDateTime.of(LocalDateTime.of(2026, 5, 1, 21, 0), zone).toInstant().toEpochMilli()
    repo.toggleLivePause(offHoursPause)
    assertEquals(offHoursPause, repo.getConfig()!!.pausedSinceMillis)
    repo.addEvent(LedgerEventType.BPS_CHANGE, 1.6, 630, 1080, timestampMillis = offHoursEvent)
    assertEquals(
      "Off-hours mid-pause event must not reset 18h pause timer",
      offHoursPause,
      repo.getConfig()!!.pausedSinceMillis
    )
  }

  @Test
  fun fleetSwappingArchivingMarkingRefilledAndDeletingLastBottleWorkSafely() = runBlocking {
    val setup = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30)
    val primary = repo.addNewCylinder(baseConfig(name = "Primary", status = BottleStatus.ACTIVE, setupMillis = setup))
    // Calibrate primary cleanly (30 days * 7.5h * 3600 * 1.5 = 1,215,000 bubbles)
    // Use ~0.0002 g/bubble => ~243g consumed => scale = 5450 - 243 = 5207g
    repo.addEvent(
      LedgerEventType.SCALE_CALIBRATION,
      1.5,
      630,
      1080,
      scaleWeightGrams = 5207.0,
      timestampMillis = System.currentTimeMillis() - TimeUnit.HOURS.toMillis(2)
    )
    val calibratedPrimary = repo.refreshProjection()!!
    assertTrue(calibratedPrimary.isScaleCalibrated)

    // Add full spare without switching to it immediately
    val spare = repo.addNewCylinder(
      baseConfig(name = "Spare Tank", status = BottleStatus.SPARE_FULL, setupMillis = System.currentTimeMillis()),
      selectImmediately = false
    )
    assertEquals(primary.config.id, repo.getConfig()!!.id)

    // View the spare first, then swap it onto the tank -> must STILL archive & mark Primary as NEEDS_REFILL!
    repo.selectCylinder(spare.config.id)
    val activeSwap = repo.swapToSpareBottle(spare.config.id, carryCalibrationFromCurrent = true)!!
    assertEquals(spare.config.id, activeSwap.config.id)
    assertEquals(BottleStatus.ACTIVE, activeSwap.config.bottleStatus)
    assertTrue(
      "Should carry calibration from calibrated primary (primaryCal=${calibratedPrimary.isScaleCalibrated}, leak=${calibratedPrimary.possibleLeakDetected}, coeff=${calibratedPrimary.activeGramsPerBubble}, carried=${activeSwap.config.carriedGramsPerBubble})",
      activeSwap.isUsingCarriedCalibration
    )

    val allAfter = repo.getAllConfigs()
    assertEquals(1, allAfter.count { it.isSelected })
    val primaryAfter = allAfter.first { it.id == primary.config.id }
    val spareAfter = allAfter.first { it.id == spare.config.id }
    assertEquals(BottleStatus.NEEDS_REFILL, primaryAfter.bottleStatus)

    // Attempting to swap a NEEDS_REFILL bottle (not SPARE_FULL) must be ignored
    val rejectedSwap = repo.swapToSpareBottle(primaryAfter.id, carryCalibrationFromCurrent = true)!!
    assertEquals(spareAfter.id, rejectedSwap.config.id)
    assertEquals(BottleStatus.NEEDS_REFILL, repo.getAllConfigs().first { it.id == primaryAfter.id }.bottleStatus)

    // Archive created with clean direct calibration
    val archive = repo.getRefillArchive()
    assertEquals(1, archive.size)
    assertTrue(archive.first().wasCalibrated)
    assertNotNull(archive.first().calibratedGramsPerBubble)

    // Resetting a NEEDS_REFILL bottle must NOT create a duplicate archive entry
    repo.selectCylinder(primary.config.id)
    repo.resetCylinder(baseConfig(name = "Primary Refilled", setupMillis = System.currentTimeMillis()).copy(id = primary.config.id))
    assertEquals("Resetting NEEDS_REFILL bottle must not duplicate archive", 1, repo.getRefillArchive().size)

    // Mark spare refilled transitions back to SPARE_FULL
    repo.markBottleRefilledAsSpare(spareAfter.id, newFullGrossGrams = 5500.0, refillCost = 200.0)
    val markedSpare = repo.getAllConfigs().first { it.id == spareAfter.id }
    assertEquals(BottleStatus.SPARE_FULL, markedSpare.bottleStatus)
    assertEquals(5500.0, markedSpare.fullGrossWeightGrams, 1e-6)
    assertEquals(200.0, markedSpare.lastRefillCost!!, 1e-6)

    // selectCylinder with nonexistent ID keeps current selection intact
    repo.selectCylinder(9999L)
    assertEquals(1, repo.getAllConfigs().count { it.isSelected })

    // Deleting spare succeeds; deleting the LAST remaining bottle clears the fleet cleanly
    repo.deleteCylinder(spareAfter.id)
    assertEquals(1, repo.getAllConfigs().size)
    val afterLastDelete = repo.deleteCylinder(primary.config.id)
    assertNull("Projection should be null after deleting last remaining cylinder", afterLastDelete)
    assertTrue("Fleet should be empty after deleting last remaining cylinder", repo.getAllConfigs().isEmpty())

    // Delete archive entry works
    repo.deleteArchiveEntry(archive.first().id)
    assertTrue(repo.getRefillArchive().isEmpty())
  }

  @Test
  fun readyCylinderHoldsGasAndActivatesCleanlyWithoutDisturbingOtherTanks() = runBlocking {
    val existingSetup = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(15)
    val activeTank = repo.addNewCylinder(baseConfig(name = "Existing Active", status = BottleStatus.ACTIVE, setupMillis = existingSetup))

    // Resetting an unconfigured/ready bottle preserves READY with 0g consumed and no archive entry
    val readySetup = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(5)
    val readyTarget = repo.addNewCylinder(
      baseConfig(name = "New Setup Tank", status = BottleStatus.READY, setupMillis = readySetup),
      selectImmediately = true
    )
    val resetReady = repo.resetCylinder(
      baseConfig(name = "New Setup Tank", status = BottleStatus.READY, setupMillis = readySetup).copy(id = readyTarget.config.id),
      archivePrevious = true
    )
    assertEquals(BottleStatus.READY, resetReady.config.bottleStatus)
    assertEquals(0.0, resetReady.totalConsumedGrams, 1e-6)
    assertFalse(resetReady.hasActiveBurn)
    assertTrue(repo.getRefillArchive().isEmpty())

    // Update solenoid schedule while READY — must be preserved when activating
    repo.addEvent(
      LedgerEventType.SCHEDULE_CHANGE,
      bps = 1.5,
      solenoidStartMinutes = 9 * 60,
      solenoidEndMinutes = 17 * 60,
      timestampMillis = readySetup + TimeUnit.DAYS.toMillis(1)
    )

    // Activate with custom BPS at a fresh timestamp (slightly in the past so follow-up events are not future-filtered)
    val activateTs = System.currentTimeMillis() - 10_000L
    val activated = repo.activateCylinder(readyTarget.config.id, startingBps = 2.2, nowMillis = activateTs)!!
    assertEquals(BottleStatus.ACTIVE, activated.config.bottleStatus)
    assertEquals(activateTs, activated.config.setupTimestampMillis)
    assertEquals(2.2, activated.currentBps, 1e-6)
    assertEquals(9 * 60, activated.currentStartMinutes)
    assertEquals(17 * 60, activated.currentEndMinutes)
    assertEquals(1, repo.getEvents().size)
    assertEquals(LedgerEventType.SETUP, repo.getEvents().first().eventType)
    assertEquals(activateTs, repo.getEvents().first().timestampMillis)

    // Existing ACTIVE tank in fleet must remain untouched and ACTIVE
    val otherAfter = repo.getAllConfigs().first { it.id == activeTank.config.id }
    assertEquals(BottleStatus.ACTIVE, otherAfter.bottleStatus)
    assertEquals(existingSetup, otherAfter.setupTimestampMillis)

    // Activate at 0.0 BPS works and allows tuning BPS afterward
    val zeroBpsReady = repo.addNewCylinder(
      baseConfig(name = "Zero BPS Ready", status = BottleStatus.READY, setupMillis = readySetup),
      selectImmediately = true
    )
    val zeroActivated = repo.activateCylinder(zeroBpsReady.config.id, startingBps = 0.0, nowMillis = activateTs + 1000L)!!
    assertEquals(BottleStatus.ACTIVE, zeroActivated.config.bottleStatus)
    assertEquals(0.0, zeroActivated.currentBps, 1e-6)
    assertFalse(zeroActivated.hasActiveBurn)
    repo.addEvent(
      LedgerEventType.BPS_CHANGE,
      bps = 1.8,
      solenoidStartMinutes = zeroActivated.currentStartMinutes,
      solenoidEndMinutes = zeroActivated.currentEndMinutes,
      timestampMillis = activateTs + 2000L
    )
    val afterTune = repo.refreshProjection()!!
    assertEquals(1.8, afterTune.currentBps, 1e-6)
    assertTrue(afterTune.hasActiveBurn)

    // Calling activateCylinder on non-READY bottles (ACTIVE, SPARE_FULL, NEEDS_REFILL) is ignored
    val spare = repo.addNewCylinder(
      baseConfig(name = "Spare", status = BottleStatus.SPARE_FULL, setupMillis = readySetup),
      selectImmediately = false
    )
    val refill = repo.addNewCylinder(
      baseConfig(name = "Empty", status = BottleStatus.NEEDS_REFILL, setupMillis = readySetup),
      selectImmediately = false
    )
    repo.activateCylinder(activeTank.config.id, startingBps = 9.0, nowMillis = activateTs + 5000L)
    repo.activateCylinder(spare.config.id, startingBps = 9.0, nowMillis = activateTs + 5000L)
    repo.activateCylinder(refill.config.id, startingBps = 9.0, nowMillis = activateTs + 5000L)
    val allFinal = repo.getAllConfigs()
    assertEquals(1.5, allFinal.first { it.id == activeTank.config.id }.startingBps, 1e-6)
    assertEquals(BottleStatus.SPARE_FULL, allFinal.first { it.id == spare.config.id }.bottleStatus)
    assertEquals(BottleStatus.NEEDS_REFILL, allFinal.first { it.id == refill.config.id }.bottleStatus)
  }

  @Test
  fun corruptSqliteRowsAndV2ToV4MigrationRecoverCleanly() = runBlocking {
    // Manually create a v2 database, insert a cylinder + event, then upgrade via Co2DatabaseHelper (v4)
    Co2DatabaseHelper.resetInstanceForTests()
    context.deleteDatabase(Co2DatabaseHelper.DATABASE_NAME)
    val dbFile = context.getDatabasePath(Co2DatabaseHelper.DATABASE_NAME)
    dbFile.parentFile?.mkdirs()

    val legacyDb = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
    legacyDb.execSQL(
      """
      CREATE TABLE cylinder_config (
        id INTEGER PRIMARY KEY,
        cylinder_name TEXT NOT NULL,
        tare_weight REAL NOT NULL,
        full_gross_weight REAL NOT NULL,
        include_regulator INTEGER NOT NULL,
        regulator_weight REAL NOT NULL,
        working_pressure_value REAL NOT NULL,
        working_pressure_unit TEXT NOT NULL,
        fluid_type TEXT NOT NULL,
        elevation_meters REAL NOT NULL,
        atmospheric_pressure_kpa REAL NOT NULL,
        solenoid_start_min INTEGER NOT NULL,
        solenoid_end_min INTEGER NOT NULL,
        starting_bps REAL NOT NULL,
        danger_threshold_pct REAL NOT NULL,
        notification_lead_time_days INTEGER NOT NULL,
        setup_timestamp INTEGER NOT NULL
      )
      """.trimIndent()
    )
    legacyDb.execSQL(
      """
      CREATE TABLE ledger_events (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        cylinder_id INTEGER NOT NULL,
        timestamp_millis INTEGER NOT NULL,
        event_type TEXT NOT NULL,
        bps REAL NOT NULL,
        solenoid_start_min INTEGER NOT NULL,
        solenoid_end_min INTEGER NOT NULL,
        downtime_hours_delta REAL NOT NULL,
        scale_weight REAL,
        note TEXT NOT NULL
      )
      """.trimIndent()
    )
    val setup = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(5)
    legacyDb.insert("cylinder_config", null, ContentValues().apply {
      put("id", 1L)
      put("cylinder_name", "Legacy Tank")
      put("tare_weight", 3000.0)
      put("full_gross_weight", 4500.0)
      put("include_regulator", 0)
      put("regulator_weight", 0.0)
      put("working_pressure_value", 2.5)
      put("working_pressure_unit", "UNKNOWN_UNIT")
      put("fluid_type", "UNKNOWN_FLUID")
      put("elevation_meters", 0.0)
      put("atmospheric_pressure_kpa", 101.3)
      put("solenoid_start_min", 600)
      put("solenoid_end_min", 1080)
      put("starting_bps", 1.5)
      put("danger_threshold_pct", 10.0)
      put("notification_lead_time_days", 5)
      put("setup_timestamp", setup)
    })
    legacyDb.insert("ledger_events", null, ContentValues().apply {
      put("cylinder_id", 1L)
      put("timestamp_millis", setup)
      put("event_type", "SETUP")
      put("bps", 1.5)
      put("solenoid_start_min", 600)
      put("solenoid_end_min", 1080)
      put("downtime_hours_delta", 0.0)
      put("note", "Legacy setup")
    })
    // Orphaned event pointing to deleted cylinder 99
    legacyDb.insert("ledger_events", null, ContentValues().apply {
      put("cylinder_id", 99L)
      put("timestamp_millis", setup)
      put("event_type", "BPS_CHANGE")
      put("bps", 2.0)
      put("solenoid_start_min", 600)
      put("solenoid_end_min", 1080)
      put("downtime_hours_delta", 0.0)
      put("note", "Orphan")
    })
    // Corrupt unknown event_type row
    legacyDb.insert("ledger_events", null, ContentValues().apply {
      put("cylinder_id", 1L)
      put("timestamp_millis", setup + 10_000L)
      put("event_type", "CORRUPT_FUTURE_TYPE")
      put("bps", 99.0)
      put("solenoid_start_min", 600)
      put("solenoid_end_min", 1080)
      put("downtime_hours_delta", 0.0)
      put("note", "Corrupt")
    })
    legacyDb.version = 2
    legacyDb.close()

    // Open with new repository -> migrates v2 -> v3 -> v4 non-destructively!
    val migratedRepo = Co2Repository(context, Dispatchers.Unconfined)
    val migrated = migratedRepo.getConfig()!!
    assertEquals("Legacy Tank", migrated.cylinderName)
    assertEquals(PressureUnit.BAR, migrated.workingPressureUnit)
    assertEquals(FluidType.WATER, migrated.fluidType)
    assertEquals(CylinderConfig.ALL_DAYS_MASK, migrated.refillShopDaysMask)
    assertEquals(BottleStatus.ACTIVE, migrated.bottleStatus)
    assertTrue(migrated.isSelected)

    // Unknown event_type skipped safely (BPS remains 1.5, not mutated to 99.0!)
    val migratedProj = migratedRepo.refreshProjection()!!
    assertEquals(1.5, migratedProj.currentBps, 1e-6)
    assertEquals(1, migratedRepo.getEvents().size)

    // Verify orphan row was deleted during v4 upgrade
    val checkDb = Co2DatabaseHelper.getInstance(context).readableDatabase
    checkDb.rawQuery("SELECT COUNT(*) FROM ledger_events WHERE cylinder_id = 99", null).use { c ->
      c.moveToFirst()
      assertEquals(0, c.getInt(0))
    }
  }
}

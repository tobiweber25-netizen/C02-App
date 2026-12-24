package com.aquarium.co2tracker

import com.aquarium.co2tracker.alarm.AlertDeliveryState
import com.aquarium.co2tracker.alarm.AlertStage
import com.aquarium.co2tracker.alarm.Co2AlertPolicy
import com.aquarium.co2tracker.domain.*
import org.junit.Assert.*
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs

class Co2LifecycleAuditTest {

  private val jhbZone: ZoneId = ZoneId.of("Africa/Johannesburg") // UTC+2, no DST
  private val nyZone: ZoneId = ZoneId.of("America/New_York")     // DST spring-forward Mar 8, fall-back Nov 1, 2026
  private val berlinZone: ZoneId = ZoneId.of("Europe/Berlin")    // DST spring-forward Mar 29, fall-back Oct 25, 2026

  private fun epochMillis(
    year: Int,
    month: Int,
    day: Int,
    hour: Int,
    minute: Int = 0,
    zone: ZoneId = jhbZone
  ): Long = ZonedDateTime.of(LocalDateTime.of(year, month, day, hour, minute), zone)
    .toInstant()
    .toEpochMilli()

  // --- 1. Bottle weight math ---

  @Test
  fun testBottleWeightMathBareVsRegulatorAndScaleCheckIns() {
    val setup = epochMillis(2026, 1, 1, 9, 0, jhbZone)

    // Bare cylinder: residual regulatorWeightGrams must be ignored when includeRegulatorWeight == false
    val bareConfig = CylinderConfig(
      tareWeightGrams = 3350.5,
      fullGrossWeightGrams = 4850.5,
      includeRegulatorWeight = false,
      regulatorWeightGrams = 620.0,
      setupTimestampMillis = setup,
      solenoidStartMinutes = 10 * 60,
      solenoidEndMinutes = 18 * 60,
      startingBps = 1.5
    )
    assertTrue(bareConfig.isConfigured)
    assertEquals(3350.5, bareConfig.effectiveTareWeightGrams, 1e-9)
    assertEquals(1500.0, bareConfig.initialNetCo2Grams, 1e-9)

    // Weighed with regulator attached: Net CO2 = Full Gross - (Tare + Regulator)
    val withRegConfig = bareConfig.copy(
      fullGrossWeightGrams = 5470.5, // 3350.5 + 620.0 + 1500.0
      includeRegulatorWeight = true,
      regulatorWeightGrams = 620.0
    )
    assertTrue(withRegConfig.isConfigured)
    assertEquals(3970.5, withRegConfig.effectiveTareWeightGrams, 1e-9)
    assertEquals(1500.0, withRegConfig.initialNetCo2Grams, 1e-9)

    // After 10 days (80 active hours = 432,000 bubbles), 100g burned:
    // Bare scale reading = 4750.5g; regulator-attached scale reading = 5370.5g
    val day10 = setup + 10L * 86_400_000L
    val bareCheckIn = LedgerEvent(
      id = 2L,
      cylinderId = 1L,
      timestampMillis = day10,
      eventType = LedgerEventType.SCALE_CALIBRATION,
      bps = 1.5,
      solenoidStartMinutes = 600,
      solenoidEndMinutes = 1080,
      scaleWeightGrams = 4750.5
    )
    val regCheckIn = bareCheckIn.copy(scaleWeightGrams = 5370.5)

    val bareProj = Co2PhysicsEngine.evaluateLedger(bareConfig, listOf(bareCheckIn), day10, jhbZone)
    val regProj = Co2PhysicsEngine.evaluateLedger(withRegConfig, listOf(regCheckIn), day10, jhbZone)

    assertEquals(1400.0, bareProj.remainingCo2Grams, 1e-6)
    assertEquals(1400.0, regProj.remainingCo2Grams, 1e-6)
    assertEquals(100.0, bareProj.totalConsumedGrams, 1e-6)
    assertEquals(100.0, regProj.totalConsumedGrams, 1e-6)
    assertEquals(bareProj.activeGramsPerBubble, regProj.activeGramsPerBubble, 1e-9)

    // Correcting regulator weight mid-cycle re-evaluates existing check-ins cleanly
    val correctedRegConfig = withRegConfig.copy(
      regulatorWeightGrams = 600.0, // effectiveTare becomes 3950.5, initial net 1520.0
      fullGrossWeightGrams = 5470.5
    )
    val correctedProj = Co2PhysicsEngine.evaluateLedger(correctedRegConfig, listOf(regCheckIn), day10, jhbZone)
    assertEquals(1520.0, correctedProj.config.initialNetCo2Grams, 1e-6)
    assertEquals(1420.0, correctedProj.remainingCo2Grams, 1e-6)
    assertEquals(100.0, correctedProj.totalConsumedGrams, 1e-6)

    // Non-finite weights must fail isConfigured
    assertFalse(bareConfig.copy(tareWeightGrams = Double.NaN).isConfigured)
    assertFalse(bareConfig.copy(fullGrossWeightGrams = Double.POSITIVE_INFINITY).isConfigured)
    assertFalse(withRegConfig.copy(regulatorWeightGrams = Double.NaN).isConfigured)
    assertTrue(bareConfig.copy(includeRegulatorWeight = false, regulatorWeightGrams = Double.NaN).isConfigured)
  }

  // --- 2. Bubble-rate physics ---

  @Test
  fun testBarPsiEquivalenceFluidRatioAndMonotonicAltitude() {
    val barValue = 2.5
    val psiValue = barValue * PressureUnit.PSI_PER_BAR

    val barConfig = CylinderConfig(
      tareWeightGrams = 3000.0,
      fullGrossWeightGrams = 4500.0,
      workingPressureValue = barValue,
      workingPressureUnit = PressureUnit.BAR,
      fluidType = FluidType.WATER
    )
    val psiConfig = barConfig.copy(
      workingPressureValue = psiValue,
      workingPressureUnit = PressureUnit.PSI
    )

    assertEquals(barConfig.workingPressureBar, psiConfig.workingPressureBar, 1e-9)

    val waterAtBar = Co2PhysicsEngine.calculateTheoreticalGramsPerBubble(
      barConfig.workingPressureBar,
      1.013,
      FluidType.WATER
    )
    val waterAtPsi = Co2PhysicsEngine.calculateTheoreticalGramsPerBubble(
      psiConfig.workingPressureBar,
      1.013,
      FluidType.WATER
    )
    assertEquals(waterAtBar, waterAtPsi, 1e-12)

    // Mineral oil is strictly 1.35x water across working pressures
    listOf(0.5, 1.5, 2.5, 4.0).forEach { pressureBar ->
      val water = Co2PhysicsEngine.calculateTheoreticalGramsPerBubble(pressureBar, 0.83, FluidType.WATER)
      val oil = Co2PhysicsEngine.calculateTheoreticalGramsPerBubble(pressureBar, 0.83, FluidType.MINERAL_OIL)
      assertEquals(water * 1.35, oil, 1e-12)
    }

    // Altitude pressure must be strictly non-increasing (no discontinuity at 1700m)
    val p1699 = Co2PhysicsEngine.calculateAtmosphericPressureKpa(1699.0)
    val p1700 = Co2PhysicsEngine.calculateAtmosphericPressureKpa(1700.0)
    val p1701 = Co2PhysicsEngine.calculateAtmosphericPressureKpa(1701.0)
    assertTrue("Expected monotonic pressure near 1700m: $p1699, $p1700, $p1701", p1699 >= p1700 && p1700 >= p1701)

    var prev = Co2PhysicsEngine.calculateAtmosphericPressureKpa(-500.0)
    for (elev in -400..6000 step 100) {
      val cur = Co2PhysicsEngine.calculateAtmosphericPressureKpa(elev.toDouble())
      assertTrue("Pressure must not increase with elevation ($elev m: $prev -> $cur)", cur <= prev)
      prev = cur
    }

    // Higher altitude (lower atmospheric pressure) yields lighter bubbles at identical gauge pressure
    val seaLevelCoeff = Co2PhysicsEngine.calculateTheoreticalGramsPerBubble(2.5, 1.013, FluidType.WATER)
    val highAltCoeff = Co2PhysicsEngine.calculateTheoreticalGramsPerBubble(2.5, 0.825, FluidType.WATER)
    assertTrue(highAltCoeff < seaLevelCoeff)
  }

  // --- 3. Schedule, DST, and clock-change edge cases ---

  @Test
  fun testDstSpringForwardAndFallBackDurationsAndRoundTrip() {
    // America/New_York Spring Forward: 2026-03-08 (23-hour day, 02:00 jumps to 03:00)
    val nySpringStart = epochMillis(2026, 3, 7, 12, 0, nyZone)
    val nySpringEnd = epochMillis(2026, 3, 8, 12, 0, nyZone)

    val springOvernight = Co2PhysicsEngine.calculateActiveSolenoidHoursBetween(
      nySpringStart, nySpringEnd, 22 * 60, 6 * 60, nyZone
    )
    assertEquals(7.0, springOvernight, 1e-6)

    val springDaytime = Co2PhysicsEngine.calculateActiveSolenoidHoursBetween(
      nySpringStart, nySpringEnd, 10 * 60 + 30, 18 * 60, nyZone
    )
    assertEquals(7.5, springDaytime, 1e-6)

    val spring24h = Co2PhysicsEngine.calculateActiveSolenoidHoursBetween(
      epochMillis(2026, 3, 8, 0, 0, nyZone),
      epochMillis(2026, 3, 9, 0, 0, nyZone),
      10 * 60,
      10 * 60,
      nyZone
    )
    assertEquals(23.0, spring24h, 1e-6)

    // America/New_York Fall Back: 2026-11-01 (25-hour day, 02:00 repeats)
    val nyFallStart = epochMillis(2026, 10, 31, 12, 0, nyZone)
    val nyFallEnd = epochMillis(2026, 11, 1, 12, 0, nyZone)

    val fallOvernight = Co2PhysicsEngine.calculateActiveSolenoidHoursBetween(
      nyFallStart, nyFallEnd, 22 * 60, 6 * 60, nyZone
    )
    assertEquals(9.0, fallOvernight, 1e-6)

    val fallDaytime = Co2PhysicsEngine.calculateActiveSolenoidHoursBetween(
      nyFallStart, nyFallEnd, 10 * 60 + 30, 18 * 60, nyZone
    )
    assertEquals(7.5, fallDaytime, 1e-6)

    val fall24h = Co2PhysicsEngine.calculateActiveSolenoidHoursBetween(
      epochMillis(2026, 11, 1, 0, 0, nyZone),
      epochMillis(2026, 11, 2, 0, 0, nyZone),
      10 * 60,
      10 * 60,
      nyZone
    )
    assertEquals(25.0, fall24h, 1e-6)

    // Europe/Berlin round-trip across both spring-forward (2026-03-29) and fall-back (2026-10-25)
    val scenarios = listOf(
      Triple(nyZone, epochMillis(2026, 3, 6, 23, 0, nyZone), 22 * 60 to 6 * 60),
      Triple(nyZone, epochMillis(2026, 10, 30, 23, 0, nyZone), 22 * 60 to 6 * 60),
      Triple(berlinZone, epochMillis(2026, 3, 27, 22, 30, berlinZone), 22 * 60 to 6 * 60),
      Triple(berlinZone, epochMillis(2026, 10, 23, 22, 30, berlinZone), 22 * 60 to 6 * 60)
    )
    for ((zone, start, window) in scenarios) {
      val requiredHours = 25.5
      val target = Co2PhysicsEngine.projectTimestampAfterActiveHours(start, requiredHours, window.first, window.second, zone)
      val recovered = Co2PhysicsEngine.calculateActiveSolenoidHoursBetween(start, target, window.first, window.second, zone)
      assertEquals("Round-trip mismatch in $zone", requiredHours, recovered, 1e-3)
    }
  }

  @Test
  fun testDstSafeAdvanceRefillAlertDateAndClockRollbackSafety() {
    // Overnight 22:00-01:00 in New York, calibrated so cutoff falls on 2026-03-10 at 00:30 EDT
    // With 5-day lead time crossing spring-forward (Mar 8), local date MUST be 2026-03-05 (not 2026-03-04!)
    val setup = epochMillis(2026, 3, 1, 9, 0, nyZone)
    val config = CylinderConfig(
      tareWeightGrams = 3000.0,
      fullGrossWeightGrams = 3100.0, // 100g net, 10g danger cutoff
      solenoidStartMinutes = 22 * 60,
      solenoidEndMinutes = 1 * 60, // 3 hrs/day
      startingBps = 1.0,
      dangerThresholdPercent = 10.0,
      notificationLeadTimeDays = 5,
      setupTimestampMillis = setup,
      carriedGramsPerBubble = 0.001 // 3.6 g/hr => 90g usable = 25.0 active hours
    )
    // From Mar 1 09:00: 8 nights * 3h (Mar 1..8) = 24h -> Mar 9 22:00 + 1h = Mar 10 01:00 (27h total? let's verify):
    // Mar 1->2: 3h, 2->3: 3h, 3->4: 3h, 4->5: 3h, 5->6: 3h, 6->7: 3h, 7->8: 3h, 8->9: 3h (24h), 9->10 22:00-23:00: 1h = 25h
    val proj = Co2PhysicsEngine.evaluateLedger(config, emptyList(), setup, nyZone)
    val cutoffDate = Instant.ofEpochMilli(proj.depletionTimestampMillis).atZone(nyZone).toLocalDate()
    val alertDate = Instant.ofEpochMilli(proj.alertTimestampMillis).atZone(nyZone).toLocalDate()
    assertEquals(cutoffDate.minusDays(5), alertDate)

    // Clock rollback: nowMillis earlier than latest event and even earlier than setup
    val futureBpsEvent = LedgerEvent(
      id = 2L,
      cylinderId = 1L,
      timestampMillis = setup + 5L * 86_400_000L,
      eventType = LedgerEventType.BPS_CHANGE,
      bps = 9.0,
      solenoidStartMinutes = 22 * 60,
      solenoidEndMinutes = 1 * 60
    )
    val rolledBackNow = setup - 2L * 86_400_000L
    val rollbackProj = Co2PhysicsEngine.evaluateLedger(config, listOf(futureBpsEvent), rolledBackNow, nyZone)
    assertEquals("Future event must be ignored after clock rollback", 1.0, rollbackProj.currentBps, 1e-9)
    assertEquals(100.0, rollbackProj.remainingCo2Grams, 1e-6)
    assertTrue(
      "Alert timestamp must never exceed depletion timestamp on clock rollback",
      rollbackProj.alertTimestampMillis <= rollbackProj.depletionTimestampMillis
    )
  }

  // --- 4. Pause/resume, mid-pause events, and anchor clamping ---

  @Test
  fun testLivePauseFreezesBurnAcrossMidPauseEventsAndAnchorClampsDowntime() {
    val setup = epochMillis(2026, 5, 1, 9, 0, jhbZone)
    val pauseAtNoon = epochMillis(2026, 5, 1, 12, 0, jhbZone)      // 2.0h active since 10:00
    val midPauseBpsAt2pm = epochMillis(2026, 5, 1, 14, 0, jhbZone) // 2.0h into pause
    val resumeAt4pm = epochMillis(2026, 5, 1, 16, 0, jhbZone)      // 4.0h into pause

    val config = CylinderConfig(
      tareWeightGrams = 3000.0,
      fullGrossWeightGrams = 4000.0,
      setupTimestampMillis = setup,
      solenoidStartMinutes = 10 * 60,
      solenoidEndMinutes = 18 * 60,
      startingBps = 2.0,
      carriedGramsPerBubble = 0.00020,
      pausedSinceMillis = pauseAtNoon
    )
    val midPauseEvent = LedgerEvent(
      id = 2L,
      cylinderId = 1L,
      timestampMillis = midPauseBpsAt2pm,
      eventType = LedgerEventType.BPS_CHANGE,
      bps = 3.0,
      solenoidStartMinutes = 10 * 60,
      solenoidEndMinutes = 18 * 60
    )

    val projAtPause = Co2PhysicsEngine.evaluateLedger(config.copy(pausedSinceMillis = null), emptyList(), pauseAtNoon, jhbZone)
    val projPausedAt4pm = Co2PhysicsEngine.evaluateLedger(config, listOf(midPauseEvent), resumeAt4pm, jhbZone)

    assertEquals(projAtPause.remainingCo2Grams, projPausedAt4pm.remainingCo2Grams, 1e-6)
    assertEquals(4.0, projPausedAt4pm.pausedMissedSolenoidHours, 1e-6)

    // Simulated repository auto-flush + resume override gives exact active hours with zero phantom burn
    val flushBeforeBps = LedgerEvent(
      id = 2L,
      cylinderId = 1L,
      timestampMillis = midPauseBpsAt2pm,
      eventType = LedgerEventType.DOWNTIME_OVERRIDE,
      bps = 2.0,
      solenoidStartMinutes = 600,
      solenoidEndMinutes = 1080,
      downtimeHoursDelta = -2.0
    )
    val bpsAfterFlush = midPauseEvent.copy(id = 3L)
    val resumeFlush = LedgerEvent(
      id = 4L,
      cylinderId = 1L,
      timestampMillis = resumeAt4pm,
      eventType = LedgerEventType.DOWNTIME_OVERRIDE,
      bps = 3.0,
      solenoidStartMinutes = 600,
      solenoidEndMinutes = 1080,
      downtimeHoursDelta = -2.0
    )
    val projResumed = Co2PhysicsEngine.evaluateLedger(
      config.copy(pausedSinceMillis = null),
      listOf(flushBeforeBps, bpsAfterFlush, resumeFlush),
      resumeAt4pm,
      jhbZone
    )
    assertEquals(projAtPause.remainingCo2Grams, projResumed.remainingCo2Grams, 1e-6)

    // Negative downtime override right after a scale check-in must NOT rewind past the scale anchor
    val day10 = setup + 10L * 86_400_000L
    val scale1 = LedgerEvent(
      id = 10L,
      cylinderId = 1L,
      timestampMillis = day10,
      eventType = LedgerEventType.SCALE_CALIBRATION,
      bps = 2.0,
      solenoidStartMinutes = 600,
      solenoidEndMinutes = 1080,
      scaleWeightGrams = 3900.0 // 100g burned in 80h = 576,000 bubbles
    )
    val badOverride = LedgerEvent(
      id = 11L,
      cylinderId = 1L,
      timestampMillis = day10 + 60_000L,
      eventType = LedgerEventType.DOWNTIME_OVERRIDE,
      bps = 2.0,
      solenoidStartMinutes = 600,
      solenoidEndMinutes = 1080,
      downtimeHoursDelta = -10.0
    )
    val day20 = setup + 20L * 86_400_000L
    val trueCoeff = 0.00025
    val bubblesInInterval = 80.0 * 3600.0 * 2.0 // 576,000 bubbles
    val intervalLoss = bubblesInInterval * trueCoeff // 144g
    val scale2 = LedgerEvent(
      id = 12L,
      cylinderId = 1L,
      timestampMillis = day20,
      eventType = LedgerEventType.SCALE_CALIBRATION,
      bps = 2.0,
      solenoidStartMinutes = 600,
      solenoidEndMinutes = 1080,
      scaleWeightGrams = 3900.0 - intervalLoss
    )
    val anchorProj = Co2PhysicsEngine.evaluateLedger(
      config.copy(pausedSinceMillis = null, carriedGramsPerBubble = null),
      listOf(scale1, badOverride, scale2),
      day20,
      jhbZone
    )
    assertTrue(anchorProj.isScaleCalibrated)
    assertEquals(trueCoeff, anchorProj.activeGramsPerBubble, 1e-6)
  }

  // --- 5. Full 6-month real-world cylinder lifecycle ---

  @Test
  fun testSixMonthCylinderLifecycleCrossingDstWithLeakAndAlerts() {
    val setup = epochMillis(2026, 1, 5, 9, 0, nyZone) // Monday
    val config = CylinderConfig(
      id = 1L,
      cylinderName = "ADA 90P",
      tareWeightGrams = 3400.0,
      fullGrossWeightGrams = 5400.0, // 3400 + 600 + 1400g net CO2
      includeRegulatorWeight = true,
      regulatorWeightGrams = 600.0,
      workingPressureValue = 36.26, // ~2.5 Bar
      workingPressureUnit = PressureUnit.PSI,
      fluidType = FluidType.WATER,
      elevationMeters = 100.0,
      atmosphericPressureKpa = Co2PhysicsEngine.calculateAtmosphericPressureKpa(100.0),
      solenoidStartMinutes = 10 * 60,
      solenoidEndMinutes = 18 * 60, // 8 hrs/day
      startingBps = 1.5,
      dangerThresholdPercent = 10.0, // 140g safety cutoff
      notificationLeadTimeDays = 5,
      setupTimestampMillis = setup,
      refillShopDaysMask = CylinderConfig.WEEKDAYS_MASK,
      refillShopName = "Metro Gas Co"
    )
    assertEquals(1400.0, config.initialNetCo2Grams, 1e-6)
    assertEquals(4000.0, config.effectiveTareWeightGrams, 1e-6)

    val events = mutableListOf<LedgerEvent>()
    fun assertMassConserved(proj: CylinderProjection) {
      assertEquals(
        "Mass conservation violated at ${Instant.ofEpochMilli(proj.evaluatedAtMillis)}",
        config.initialNetCo2Grams,
        proj.remainingCo2Grams + proj.totalConsumedGrams,
        1e-6
      )
    }

    // Month 1 (Feb 4): First scale check-in locks real burn rate (~0.00021 g/bubble)
    val feb4 = epochMillis(2026, 2, 4, 9, 0, nyZone)
    val preFeb4 = Co2PhysicsEngine.evaluateLedger(config, events, feb4, nyZone)
    val trueCoeff = 0.00021
    val feb4Remaining = config.initialNetCo2Grams - (preFeb4.cumulativeBubblesFired * trueCoeff)
    events.add(
      LedgerEvent(
        id = 2L,
        cylinderId = 1L,
        timestampMillis = feb4,
        eventType = LedgerEventType.SCALE_CALIBRATION,
        bps = 1.5,
        solenoidStartMinutes = 600,
        solenoidEndMinutes = 1080,
        scaleWeightGrams = config.effectiveTareWeightGrams + feb4Remaining
      )
    )
    val projFeb4 = Co2PhysicsEngine.evaluateLedger(config, events, feb4, nyZone)
    assertMassConserved(projFeb4)
    assertTrue(projFeb4.isScaleCalibrated)
    assertEquals(trueCoeff, projFeb4.activeGramsPerBubble, 1e-6)
    assertFalse(projFeb4.possibleLeakDetected)

    // Month 2 (Mar 5): Increase BPS to 2.0 and shift window to 09:30-17:30 (crosses Spring-forward Mar 8)
    val mar5 = epochMillis(2026, 3, 5, 9, 0, nyZone)
    events.add(
      LedgerEvent(
        id = 3L,
        cylinderId = 1L,
        timestampMillis = mar5,
        eventType = LedgerEventType.BPS_CHANGE,
        bps = 2.0,
        solenoidStartMinutes = 600,
        solenoidEndMinutes = 1080
      )
    )
    events.add(
      LedgerEvent(
        id = 4L,
        cylinderId = 1L,
        timestampMillis = mar5 + 1000L,
        eventType = LedgerEventType.SCHEDULE_CHANGE,
        bps = 2.0,
        solenoidStartMinutes = 9 * 60 + 30,
        solenoidEndMinutes = 17 * 60 + 30
      )
    )
    assertMassConserved(Co2PhysicsEngine.evaluateLedger(config, events, epochMillis(2026, 3, 20, 9, 0, nyZone), nyZone))

    // Month 3 (Apr 10): Log a 6-hour outage downtime override
    val apr10 = epochMillis(2026, 4, 10, 12, 0, nyZone)
    events.add(
      LedgerEvent(
        id = 5L,
        cylinderId = 1L,
        timestampMillis = apr10,
        eventType = LedgerEventType.DOWNTIME_OVERRIDE,
        bps = 2.0,
        solenoidStartMinutes = 9 * 60 + 30,
        solenoidEndMinutes = 17 * 60 + 30,
        downtimeHoursDelta = -6.0,
        note = "Power outage"
      )
    )
    assertMassConserved(Co2PhysicsEngine.evaluateLedger(config, events, apr10, nyZone))

    // Month 4 (May 10): Washer leak develops (~0.00075 g/bubble) -> MUST trigger leak warning
    val may10 = epochMillis(2026, 5, 10, 9, 0, nyZone)
    val projPreLeak = Co2PhysicsEngine.evaluateLedger(config, events, may10, nyZone)
    val leakBubbles = projPreLeak.cumulativeBubblesFired - projFeb4.cumulativeBubblesFired
    val leakRemaining = (feb4Remaining - leakBubbles * 0.00075).coerceAtLeast(300.0)
    // Pick a leak weight that guarantees rate > 1.6x max pressure bound over the interval
    val guaranteedLeakRemaining = (feb4Remaining - leakBubbles * 0.00070).coerceAtLeast(250.0)
    // Use May 10 scale reading relative to Feb 4 anchor
    val may10Scale = config.effectiveTareWeightGrams + guaranteedLeakRemaining
    val leakEvent = LedgerEvent(
      id = 6L,
      cylinderId = 1L,
      timestampMillis = may10,
      eventType = LedgerEventType.SCALE_CALIBRATION,
      bps = 2.0,
      solenoidStartMinutes = 9 * 60 + 30,
      solenoidEndMinutes = 17 * 60 + 30,
      scaleWeightGrams = may10Scale
    )
    // Ensure our synthetic leak actually hits ~0.00070 g/bubble if feb4Remaining - 250 allows
    assertTrue("Need enough gas left to simulate leak cleanly", feb4Remaining - guaranteedLeakRemaining > 25.0)
    events.add(leakEvent)
    val projLeak = Co2PhysicsEngine.evaluateLedger(config, events, may10, nyZone)
    assertMassConserved(projLeak)
    val expectedLeakCoeff = (feb4Remaining - guaranteedLeakRemaining) / leakBubbles
    if (expectedLeakCoeff > Co2PhysicsEngine.calculateTheoreticalGramsPerBubble(
        config.workingPressureBar, config.atmosphericPressureBar, config.fluidType,
        backpressureRatio = Co2PhysicsEngine.CONSERVATIVE_FULL_PRESSURE_RATIO
      ) * Co2PhysicsEngine.LEAK_DETECTION_MULTIPLIER
    ) {
      assertTrue("Leak must be flagged", projLeak.possibleLeakDetected)
    }

    // Washer replaced -> Month 4.5 (May 25) normal rate resumes -> clears leak warning
    val may25 = epochMillis(2026, 5, 25, 9, 0, nyZone)
    val projPreFix = Co2PhysicsEngine.evaluateLedger(config, events, may25, nyZone)
    val postFixBubbles = projPreFix.cumulativeBubblesFired - projLeak.cumulativeBubblesFired
    val postFixRemaining = guaranteedLeakRemaining - postFixBubbles * trueCoeff
    // Ensure >= 25g burned so recalibration triggers
    val fixEventTs = if (guaranteedLeakRemaining - postFixRemaining >= 25.0) may25 else epochMillis(2026, 6, 5, 9, 0, nyZone)
    val projAtFixTs = Co2PhysicsEngine.evaluateLedger(config, events, fixEventTs, nyZone)
    val fixRemaining = guaranteedLeakRemaining - (projAtFixTs.cumulativeBubblesFired - projLeak.cumulativeBubblesFired) * trueCoeff
    events.add(
      LedgerEvent(
        id = 7L,
        cylinderId = 1L,
        timestampMillis = fixEventTs,
        eventType = LedgerEventType.SCALE_CALIBRATION,
        bps = 2.0,
        solenoidStartMinutes = 9 * 60 + 30,
        solenoidEndMinutes = 17 * 60 + 30,
        scaleWeightGrams = config.effectiveTareWeightGrams + fixRemaining
      )
    )
    val projFixed = Co2PhysicsEngine.evaluateLedger(config, events, fixEventTs, nyZone)
    assertMassConserved(projFixed)
    assertTrue(projFixed.isScaleCalibrated)
    assertEquals(trueCoeff, projFixed.activeGramsPerBubble, 1e-6)
    assertFalse("Replacing washer and recalibrating must clear leak flag", projFixed.possibleLeakDetected)

    // Verify alert shop-day alignment never lands on Saturday/Sunday
    val alertDay = Instant.ofEpochMilli(projFixed.alertTimestampMillis).atZone(nyZone).dayOfWeek
    assertNotEquals(DayOfWeek.SATURDAY, alertDay)
    assertNotEquals(DayOfWeek.SUNDAY, alertDay)

    // Step through Co2AlertPolicy milestones: REFILL_WARNING -> DANGER_CUTOFF -> EMPTY
    var state = AlertDeliveryState(setupTimestampMillis = setup, checkInNotified = true)
    val refillTime = projFixed.alertTimestampMillis
    val projRefill = Co2PhysicsEngine.evaluateLedger(config, events, refillTime, nyZone)
    assertEquals(AlertStage.REFILL_WARNING, Co2AlertPolicy.evaluateDueNotification(projRefill, state, refillTime))
    state = Co2AlertPolicy.recordNotificationDelivered(projRefill, state, AlertStage.REFILL_WARNING, refillTime)

    val dangerTime = projFixed.depletionTimestampMillis
    val projDanger = Co2PhysicsEngine.evaluateLedger(config, events, dangerTime, nyZone)
    assertEquals(AlertStage.DANGER_CUTOFF, Co2AlertPolicy.evaluateDueNotification(projDanger, state, dangerTime))
    state = Co2AlertPolicy.recordNotificationDelivered(projDanger, state, AlertStage.DANGER_CUTOFF, dangerTime)

    val emptyTime = projFixed.emptyTimestampMillis
    val projEmpty = Co2PhysicsEngine.evaluateLedger(config, events, emptyTime, nyZone)
    assertEquals(AlertStage.EMPTY, Co2AlertPolicy.evaluateDueNotification(projEmpty, state, emptyTime))
  }

  // --- 6. Low-BPS nano check-in, seal-drift isolation, what-if paused, 0% cutoff ---

  @Test
  fun testLowBpsCheckInWaitsForMinimumBubblesAndDefersEvening() {
    val setup = epochMillis(2026, 5, 1, 10, 0, jhbZone)
    val nanoConfig = CylinderConfig(
      tareWeightGrams = 1000.0,
      fullGrossWeightGrams = 1200.0, // 200g net
      solenoidStartMinutes = 10 * 60,
      solenoidEndMinutes = 22 * 60, // 12 hrs/day
      startingBps = 0.1,            // 360 bubbles/hr -> needs 10 active hours for 3,600 bubbles
      setupTimestampMillis = setup
    )
    val proj = Co2PhysicsEngine.evaluateLedger(nanoConfig, emptyList(), setup, jhbZone)
    assertNotNull(proj.recommendedCheckInTimestampMillis)
    val checkInTs = proj.recommendedCheckInTimestampMillis!!

    // Check-in must NOT fire before 3,600 bubbles (at 10:00 + 10h = 20:00 -> or next day if >21:00)
    val activeHrsAtCheckIn = Co2PhysicsEngine.calculateActiveSolenoidHoursBetween(setup, checkInTs, 600, 1320, jhbZone)
    assertTrue("Check-in must wait at least 10 active hours for 0.1 BPS", activeHrsAtCheckIn >= 9.99)

    // If raw check-in lands at 21:30, it must defer to next morning 08:30 (not pull earlier to 19:00)
    val eveningConfig = nanoConfig.copy(
      solenoidStartMinutes = 11 * 60 + 30,
      solenoidEndMinutes = 23 * 60 + 30
    )
    val eveningProj = Co2PhysicsEngine.evaluateLedger(eveningConfig, emptyList(), epochMillis(2026, 5, 1, 11, 30, jhbZone), jhbZone)
    val eveningCheckInTs = eveningProj.recommendedCheckInTimestampMillis!!
    val eveningCheckInZdt = Instant.ofEpochMilli(eveningCheckInTs).atZone(jhbZone)
    assertTrue("Evening check-in must defer to waking hour (08:00-20:59), got ${eveningCheckInZdt.hour}", eveningCheckInZdt.hour in 8..20)
    assertTrue(
      "Deferred check-in must be >= minimum bubble time",
      Co2PhysicsEngine.calculateActiveSolenoidHoursBetween(
        epochMillis(2026, 5, 1, 11, 30, jhbZone),
        eveningCheckInTs,
        11 * 60 + 30,
        23 * 60 + 30,
        jhbZone
      ) >= 10.0 - 1e-3
    )

    // Premature check-in after 5h (enough hours, enough grams, but only 1,800 bubbles) mentions bubbles counted
    val after5h = epochMillis(2026, 5, 1, 15, 0, jhbZone)
    val earlyNanoCheckIn = LedgerEvent(
      id = 2L,
      cylinderId = 1L,
      timestampMillis = after5h,
      eventType = LedgerEventType.SCALE_CALIBRATION,
      bps = 0.1,
      solenoidStartMinutes = 600,
      solenoidEndMinutes = 1320,
      scaleWeightGrams = 1185.0 // 15g lost >= 10g, 5h >= 4h, but 1,800 < 3,600 bubbles
    )
    val earlyNanoProj = Co2PhysicsEngine.evaluateLedger(nanoConfig, listOf(earlyNanoCheckIn), after5h, jhbZone)
    assertFalse(earlyNanoProj.isScaleCalibrated)
    assertTrue(
      "Feedback should mention bubbles counted: ${earlyNanoProj.latestCalibrationFeedback}",
      earlyNanoProj.latestCalibrationFeedback?.contains("bubbles", ignoreCase = true) == true
    )
  }

  @Test
  fun testSealDriftIsolationAndLeakFiltering() {
    val setup = epochMillis(2026, 5, 1, 9, 0, jhbZone)
    val tankAConfig = CylinderConfig(
      id = 1L,
      tareWeightGrams = 3350.0,
      fullGrossWeightGrams = 4850.0,
      workingPressureValue = 2.5,
      atmosphericPressureKpa = 83.0,
      solenoidStartMinutes = 600,
      solenoidEndMinutes = 1080,
      startingBps = 1.5,
      setupTimestampMillis = setup
    )
    val tankBConfig = tankAConfig.copy(id = 2L)

    val day10 = setup + 10L * 86_400_000L
    // 432,000 bubbles * 0.00026 = 112.32g burned -> scale = 4737.68g
    val scaleEvent = LedgerEvent(
      id = 2L,
      cylinderId = 2L,
      timestampMillis = day10,
      eventType = LedgerEventType.SCALE_CALIBRATION,
      bps = 1.5,
      solenoidStartMinutes = 600,
      solenoidEndMinutes = 1080,
      scaleWeightGrams = 4737.68
    )
    val projTankB = Co2PhysicsEngine.evaluateLedger(tankBConfig, listOf(scaleEvent), day10, jhbZone)
    val archiveFromTankAOnly = listOf(
      RefillArchiveEntry(
        id = 1L,
        cylinderId = 1L,
        cylinderName = "Tank A",
        startedAtMillis = setup - 150L * 86_400_000L,
        endedAtMillis = setup,
        initialNetGrams = 1500.0,
        consumedGrams = 1350.0,
        durationDays = 150.0,
        avgDailyBurnGrams = 9.0,
        calibratedGramsPerBubble = 0.00018,
        wasCalibrated = true
      )
    )
    assertNull(
      "Tank A history must NOT trigger seal drift on Tank B",
      Co2PhysicsEngine.detectHistoricalSealDriftPercent(projTankB, archiveFromTankAOnly)
    )

    // Past leaked archive entry on Tank A must NOT mask a real +30% seal wear on Tank A
    val projTankA = Co2PhysicsEngine.evaluateLedger(
      tankAConfig,
      listOf(scaleEvent.copy(cylinderId = 1L)),
      day10,
      jhbZone
    )
    val mixedArchiveTankA = archiveFromTankAOnly + RefillArchiveEntry(
      id = 2L,
      cylinderId = 1L,
      cylinderName = "Tank A (leaked)",
      startedAtMillis = setup - 60L * 86_400_000L,
      endedAtMillis = setup,
      initialNetGrams = 1500.0,
      consumedGrams = 1400.0,
      durationDays = 60.0,
      avgDailyBurnGrams = 23.3,
      calibratedGramsPerBubble = 0.00095, // leak > 1.6x max pressure bound
      wasCalibrated = true
    )
    val drift = Co2PhysicsEngine.detectHistoricalSealDriftPercent(projTankA, mixedArchiveTankA)
    assertNotNull("Past leak must be ignored so real seal drift is still detected", drift)
    assertTrue("Expected ~44% drift, got $drift", drift in 40..48)
  }

  @Test
  fun testWhatIfWhenPausedOrZeroBpsAndZeroPercentCutoffWhenEmpty() {
    val setup = epochMillis(2026, 5, 1, 9, 0, jhbZone)
    val pausedConfig = CylinderConfig(
      tareWeightGrams = 3350.0,
      fullGrossWeightGrams = 4850.0,
      setupTimestampMillis = setup,
      solenoidStartMinutes = 600,
      solenoidEndMinutes = 1080,
      startingBps = 1.5,
      carriedGramsPerBubble = 0.00020,
      pausedSinceMillis = setup
    )
    val pausedProj = Co2PhysicsEngine.evaluateLedger(pausedConfig, emptyList(), setup + 3_600_000L, jhbZone)
    val pausedDoubled = Co2PhysicsEngine.previewWhatIfChange(pausedProj, newBps = 3.0, zoneId = jhbZone)
    assertTrue("Paused preview delta must be realistic, not -3500d: ${pausedDoubled.cutoffDeltaDays}", pausedDoubled.cutoffDeltaDays in -200.0..-10.0)
    assertTrue(pausedDoubled.emptyDeltaDays in -220.0..-10.0)

    val zeroBpsProj = Co2PhysicsEngine.evaluateLedger(
      pausedConfig.copy(pausedSinceMillis = null, startingBps = 0.0),
      emptyList(),
      setup,
      jhbZone
    )
    val fromZeroToActive = Co2PhysicsEngine.previewWhatIfChange(zeroBpsProj, newBps = 1.5, zoneId = jhbZone)
    assertEquals(0.0, fromZeroToActive.cutoffDeltaDays, 1e-9)
    assertEquals(0.0, fromZeroToActive.emptyDeltaDays, 1e-9)

    // 0% danger cutoff with 0.3g remaining MUST report both isEmpty and isBelowDangerThreshold
    val zeroCutoffConfig = pausedConfig.copy(
      pausedSinceMillis = null,
      dangerThresholdPercent = 0.0
    )
    val almostEmptyCheckIn = LedgerEvent(
      id = 2L,
      cylinderId = 1L,
      timestampMillis = setup + 3_600_000L,
      eventType = LedgerEventType.SCALE_CALIBRATION,
      bps = 1.5,
      solenoidStartMinutes = 600,
      solenoidEndMinutes = 1080,
      scaleWeightGrams = 3350.3
    )
    val emptyProj = Co2PhysicsEngine.evaluateLedger(
      zeroCutoffConfig,
      listOf(almostEmptyCheckIn),
      setup + 3_600_000L,
      jhbZone
    )
    assertTrue(emptyProj.isEmpty)
    assertTrue(emptyProj.isBelowDangerThreshold)
    assertEquals(setup + 3_600_000L, emptyProj.depletionTimestampMillis)
    assertEquals(setup + 3_600_000L, emptyProj.emptyTimestampMillis)
  }
}

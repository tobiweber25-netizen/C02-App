package com.aquarium.co2tracker.alarm

import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.Co2PhysicsEngine
import com.aquarium.co2tracker.domain.CylinderConfig
import com.aquarium.co2tracker.domain.LedgerEvent
import com.aquarium.co2tracker.domain.LedgerEventType
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class Co2AlertPolicyTest {

  private val fixedZone: ZoneId = ZoneId.of("Africa/Johannesburg")

  private fun epochMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
    ZonedDateTime.of(LocalDateTime.of(year, month, day, hour, minute), fixedZone).toInstant().toEpochMilli()

  private fun baseConfig(setupTime: Long, leadDays: Int = 5): CylinderConfig = CylinderConfig(
    tareWeightGrams = 3350.0,
    fullGrossWeightGrams = 4850.0, // 1500g net, 150g danger cutoff (10%)
    workingPressureValue = 2.5,
    atmosphericPressureKpa = 83.0,
    solenoidStartMinutes = 10 * 60 + 30,
    solenoidEndMinutes = 18 * 60, // 7.5 hrs/day
    startingBps = 1.5,
    dangerThresholdPercent = 10.0,
    notificationLeadTimeDays = leadDays,
    setupTimestampMillis = setupTime
  )

  @Test
  fun testFullLifecycleMilestoneProgressionWithoutDuplicateLoops() {
    val setupTime = epochMillis(2026, 5, 1, 9, 0)
    val config = baseConfig(setupTime)
    var state = AlertDeliveryState(setupTimestampMillis = setupTime)

    // 1. Right after setup (uncalibrated): next alarm is CHECK_IN
    val projDay0 = Co2PhysicsEngine.evaluateLedger(config, emptyList(), setupTime, fixedZone)
    val plan0 = Co2AlertPolicy.computeNextAlarmPlan(projDay0, state, setupTime)
    assertNotNull(plan0)
    assertEquals(AlertStage.CHECK_IN, plan0!!.stage)

    // 2. Wakeup 50ms EARLY for CHECK_IN -> must fire CHECK_IN and NOT loop!
    val checkInWake = plan0.triggerAtMillis - 50L
    val projAtCheckIn = Co2PhysicsEngine.evaluateLedger(config, emptyList(), checkInWake, fixedZone)
    val dueCheckIn = Co2AlertPolicy.evaluateDueNotification(projAtCheckIn, state, checkInWake)
    assertEquals(AlertStage.CHECK_IN, dueCheckIn)

    state = Co2AlertPolicy.recordNotificationDelivered(projAtCheckIn, state, dueCheckIn!!, checkInWake)
    // Immediate re-evaluation must NOT double-fire
    assertNull(Co2AlertPolicy.evaluateDueNotification(projAtCheckIn, state, checkInWake + 100L))

    // Next alarm advances to REFILL_WARNING (not CHECK_IN again!)
    val planAfterCheckIn = Co2AlertPolicy.computeNextAlarmPlan(projAtCheckIn, state, checkInWake)
    assertNotNull(planAfterCheckIn)
    assertEquals(AlertStage.REFILL_WARNING, planAfterCheckIn!!.stage)
    assertTrue(planAfterCheckIn.triggerAtMillis > checkInWake)

    // 3. Wakeup at REFILL_WARNING (even 5s early) -> fires REFILL_WARNING, next alarm is DANGER_CUTOFF
    val refillWake = planAfterCheckIn.triggerAtMillis - 5_000L
    val projAtRefill = Co2PhysicsEngine.evaluateLedger(config, emptyList(), refillWake, fixedZone)
    val dueRefill = Co2AlertPolicy.evaluateDueNotification(projAtRefill, state, refillWake)
    assertEquals(AlertStage.REFILL_WARNING, dueRefill)

    state = Co2AlertPolicy.recordNotificationDelivered(projAtRefill, state, dueRefill!!, refillWake)
    // Watchdog running 2 hours later must NOT spam duplicate
    val twoHoursLater = refillWake + 2L * 3_600_000L
    val projTwoHoursLater = Co2PhysicsEngine.evaluateLedger(config, emptyList(), twoHoursLater, fixedZone)
    assertNull(Co2AlertPolicy.evaluateDueNotification(projTwoHoursLater, state, twoHoursLater))

    // Next exact alarm is DANGER_CUTOFF
    val planAfterRefill = Co2AlertPolicy.computeNextAlarmPlan(projAtRefill, state, refillWake)
    assertNotNull(planAfterRefill)
    assertEquals(AlertStage.DANGER_CUTOFF, planAfterRefill!!.stage)

    // 4. Wakeup at DANGER_CUTOFF -> escalates immediately even if within 23h of refill warning
    val dangerWake = planAfterRefill.triggerAtMillis
    val projAtDanger = Co2PhysicsEngine.evaluateLedger(config, emptyList(), dangerWake, fixedZone)
    val dueDanger = Co2AlertPolicy.evaluateDueNotification(projAtDanger, state, dangerWake)
    assertEquals(AlertStage.DANGER_CUTOFF, dueDanger)

    state = Co2AlertPolicy.recordNotificationDelivered(projAtDanger, state, dueDanger!!, dangerWake)
    // Next exact alarm is EMPTY (0g) — NOT cancelled!
    val planAfterDanger = Co2AlertPolicy.computeNextAlarmPlan(projAtDanger, state, dangerWake)
    assertNotNull(planAfterDanger)
    assertEquals(AlertStage.EMPTY, planAfterDanger!!.stage)
    assertTrue(planAfterDanger.triggerAtMillis > dangerWake)

    // 5. Wakeup at EMPTY (0g) -> fires EMPTY and still arms 24h daily follow-up!
    val emptyWake = planAfterDanger.triggerAtMillis
    val projAtEmpty = Co2PhysicsEngine.evaluateLedger(config, emptyList(), emptyWake, fixedZone)
    val dueEmpty = Co2AlertPolicy.evaluateDueNotification(projAtEmpty, state, emptyWake)
    assertEquals(AlertStage.EMPTY, dueEmpty)

    state = Co2AlertPolicy.recordNotificationDelivered(projAtEmpty, state, dueEmpty!!, emptyWake)
    val followUpPlan = Co2AlertPolicy.computeNextAlarmPlan(projAtEmpty, state, emptyWake)
    assertNotNull("Must keep daily follow-up armed after empty until user refills", followUpPlan)
    assertEquals(AlertStage.EMPTY, followUpPlan!!.stage)
    assertEquals(emptyWake + Co2AlertPolicy.DAILY_FOLLOWUP_MILLIS, followUpPlan.triggerAtMillis)
  }

  @Test
  fun testScaleCheckInPushingRefillBackIntoFutureResetsDeliveredWarning() {
    val setupTime = epochMillis(2026, 5, 1, 9, 0)
    val config = baseConfig(setupTime)

    // Advance into conservative refill window (uncalibrated) and deliver REFILL_WARNING
    val initialProj = Co2PhysicsEngine.evaluateLedger(config, emptyList(), setupTime, fixedZone)
    val refillMoment = initialProj.alertTimestampMillis + 3_600_000L
    val projInWindow = Co2PhysicsEngine.evaluateLedger(config, emptyList(), refillMoment, fixedZone)

    var state = AlertDeliveryState(setupTimestampMillis = setupTime, checkInNotified = true)
    assertEquals(AlertStage.REFILL_WARNING, Co2AlertPolicy.evaluateDueNotification(projInWindow, state, refillMoment))
    state = Co2AlertPolicy.recordNotificationDelivered(projInWindow, state, AlertStage.REFILL_WARNING, refillMoment)

    // User weighs bottle and discovers 900g CO2 still left! Refill date moves months ahead.
    val scaleEvent = LedgerEvent(
      id = 2L,
      cylinderId = config.id,
      timestampMillis = refillMoment + 60_000L,
      eventType = LedgerEventType.SCALE_CALIBRATION,
      bps = 1.5,
      solenoidStartMinutes = config.solenoidStartMinutes,
      solenoidEndMinutes = config.solenoidEndMinutes,
      scaleWeightGrams = 3350.0 + 900.0
    )
    val afterWeigh = refillMoment + 60_000L
    val recalibratedProj = Co2PhysicsEngine.evaluateLedger(config, listOf(scaleEvent), afterWeigh, fixedZone)
    assertFalse("Should no longer be in refill window after finding 900g left", recalibratedProj.isInRefillWindow)

    // Policy MUST reset stale REFILL_WARNING flag and re-arm REFILL_WARNING for the new future date!
    val nextPlan = Co2AlertPolicy.computeNextAlarmPlan(recalibratedProj, state, afterWeigh)
    assertNotNull(nextPlan)
    assertEquals(AlertStage.REFILL_WARNING, nextPlan!!.stage)
    assertEquals(recalibratedProj.alertTimestampMillis, nextPlan.triggerAtMillis)
  }

  @Test
  fun testPausedCylinderArmsNoAlarm() {
    val setupTime = epochMillis(2026, 5, 1, 9, 0)
    val pausedConfig = baseConfig(setupTime).copy(startingBps = 0.0)
    val proj = Co2PhysicsEngine.evaluateLedger(pausedConfig, emptyList(), setupTime, fixedZone)
    val plan = Co2AlertPolicy.computeNextAlarmPlan(proj, AlertDeliveryState(setupTime), setupTime)
    assertNull("0 BPS paused cylinder must not schedule bogus 10-year alarm", plan)
  }

  @Test
  fun testNotificationCopyReflectsActualRemainingDaysNotHardcodedLeadTime() {
    val setupTime = epochMillis(2026, 5, 1, 9, 0)
    val config = baseConfig(setupTime, leadDays = 5)
    // Scale-calibrate on day 10 so we have exact calibrated timing
    val day10 = setupTime + 10L * 86_400_000L
    val scaleEvent = LedgerEvent(
      id = 2L,
      cylinderId = config.id,
      timestampMillis = day10,
      eventType = LedgerEventType.SCALE_CALIBRATION,
      bps = 1.5,
      solenoidStartMinutes = config.solenoidStartMinutes,
      solenoidEndMinutes = config.solenoidEndMinutes,
      scaleWeightGrams = 4750.0 // 100g burned in 10 days = 10g/day
    )
    val calibrated = Co2PhysicsEngine.evaluateLedger(config, listOf(scaleEvent), day10, fixedZone)

    // Jump to ~1.5 days before cutoff (should NOT say "5 days remaining"!)
    val nearCutoff = calibrated.depletionTimestampMillis - (36L * 3_600_000L)
    val projNear = Co2PhysicsEngine.evaluateLedger(config, listOf(scaleEvent), nearCutoff, fixedZone)
    val copy = Co2AlertPolicy.buildNotificationCopy(AlertStage.REFILL_WARNING, projNear, "Thu, 17 Sep 2026", "Fri, 02 Oct 2026")

    assertFalse("Title must not hardcode lead time 5 days when <2 days left: ${copy.title}", copy.title.contains("5"))
    assertTrue("Title should reflect ~2 days left: ${copy.title}", copy.title.contains("2 days"))
    assertTrue("Body should include empty date: ${copy.body}", copy.body.contains("Fri, 02 Oct 2026"))
  }

  @Test
  fun testForgottenPauseReminderFiresOnceAfter18Hours() {
    val setupTime = epochMillis(2026, 5, 1, 9, 0)
    val pausedAt = epochMillis(2026, 5, 2, 12, 0)
    val pausedConfig = baseConfig(setupTime).copy(pausedSinceMillis = pausedAt)
    var state = AlertDeliveryState(setupTimestampMillis = setupTime)

    // 1 hour into pause: next alarm is PAUSED_REMINDER at +18h
    val oneHourIn = pausedAt + 3_600_000L
    val proj1h = Co2PhysicsEngine.evaluateLedger(pausedConfig, emptyList(), oneHourIn, fixedZone)
    assertNull(Co2AlertPolicy.evaluateDueNotification(proj1h, state, oneHourIn))
    val plan = Co2AlertPolicy.computeNextAlarmPlan(proj1h, state, oneHourIn)
    assertNotNull(plan)
    assertEquals(AlertStage.PAUSED_REMINDER, plan!!.stage)
    assertEquals(pausedAt + Co2AlertPolicy.PAUSED_REMINDER_DELAY_MILLIS, plan.triggerAtMillis)

    // At +18h: fires PAUSED_REMINDER once, then stays silent until resumed
    val at18h = pausedAt + Co2AlertPolicy.PAUSED_REMINDER_DELAY_MILLIS
    val proj18h = Co2PhysicsEngine.evaluateLedger(pausedConfig, emptyList(), at18h, fixedZone)
    assertEquals(AlertStage.PAUSED_REMINDER, Co2AlertPolicy.evaluateDueNotification(proj18h, state, at18h))

    state = Co2AlertPolicy.recordNotificationDelivered(proj18h, state, AlertStage.PAUSED_REMINDER, at18h)
    assertNull(Co2AlertPolicy.evaluateDueNotification(proj18h, state, at18h + 3_600_000L))
  }

  @Test
  fun testIdleSpareBottlesNeverTriggerAlarms() {
    val setupTime = epochMillis(2026, 5, 1, 9, 0)
    val spareCfg = baseConfig(setupTime).copy(bottleStatus = BottleStatus.SPARE_FULL)
    val spareProj = Co2PhysicsEngine.evaluateLedger(spareCfg, emptyList(), setupTime, fixedZone)
    assertNull(Co2AlertPolicy.computeNextAlarmPlan(spareProj, AlertDeliveryState(setupTime), setupTime))
    assertNull(Co2AlertPolicy.evaluateDueNotification(spareProj, AlertDeliveryState(setupTime), setupTime))

    val readyCfg = baseConfig(setupTime).copy(bottleStatus = BottleStatus.READY)
    val readyProj = Co2PhysicsEngine.evaluateLedger(readyCfg, emptyList(), setupTime, fixedZone)
    assertNull(Co2AlertPolicy.computeNextAlarmPlan(readyProj, AlertDeliveryState(setupTime), setupTime))
    assertNull(Co2AlertPolicy.evaluateDueNotification(readyProj, AlertDeliveryState(setupTime), setupTime))

    val needsRefillCfg = baseConfig(setupTime).copy(bottleStatus = BottleStatus.NEEDS_REFILL)
    val emptyProj = Co2PhysicsEngine.evaluateLedger(needsRefillCfg, emptyList(), setupTime, fixedZone)
    assertNull(Co2AlertPolicy.computeNextAlarmPlan(emptyProj, AlertDeliveryState(setupTime), setupTime))
    assertNull(Co2AlertPolicy.evaluateDueNotification(emptyProj, AlertDeliveryState(setupTime), setupTime))
  }

  @Test
  fun testMultiTankCopyIncludesCylinderNameAndShopNote() {
    val setupTime = epochMillis(2026, 5, 1, 9, 0)
    val config = baseConfig(setupTime).copy(
      cylinderName = "Nano 45P",
      refillShopName = "Joburg Gas Co"
    )
    val proj = Co2PhysicsEngine.evaluateLedger(config, emptyList(), setupTime, fixedZone)
      .copy(alertShiftedForShopDays = true)
    val copy = Co2AlertPolicy.buildNotificationCopy(
      stage = AlertStage.REFILL_WARNING,
      projection = proj,
      cutoffDateStr = "Mon, 10 Aug 2026",
      emptyDateStr = "Thu, 20 Aug 2026",
      includeCylinderName = true
    )
    assertTrue("Multi-tank title should include bottle name", copy.title.startsWith("[Nano 45P] "))
    assertTrue("Body should note shop day shift", copy.body.contains("Joburg Gas Co"))
  }

  @Test
  fun testZeroBpsBottleBelowCutoffOrEmptyNeverTriggersOrArmsAlarm() {
    val setupTime = epochMillis(2026, 5, 1, 9, 0)
    val zeroBpsEmpty = baseConfig(setupTime).copy(startingBps = 0.0)
    val emptyScale = LedgerEvent(
      id = 2L,
      cylinderId = zeroBpsEmpty.id,
      timestampMillis = setupTime + 60_000L,
      eventType = LedgerEventType.SCALE_CALIBRATION,
      bps = 0.0,
      solenoidStartMinutes = zeroBpsEmpty.solenoidStartMinutes,
      solenoidEndMinutes = zeroBpsEmpty.solenoidEndMinutes,
      scaleWeightGrams = zeroBpsEmpty.tareWeightGrams
    )
    val projEmpty = Co2PhysicsEngine.evaluateLedger(zeroBpsEmpty, listOf(emptyScale), setupTime + 120_000L, fixedZone)
    assertTrue(projEmpty.isEmpty)
    assertFalse(projEmpty.hasActiveBurn)
    assertNull(Co2AlertPolicy.evaluateDueNotification(projEmpty, AlertDeliveryState(setupTime), setupTime + 120_000L))
    assertNull(Co2AlertPolicy.computeNextAlarmPlan(projEmpty, AlertDeliveryState(setupTime), setupTime + 120_000L))

    val lowScale = emptyScale.copy(scaleWeightGrams = zeroBpsEmpty.tareWeightGrams + 50.0)
    val projLow = Co2PhysicsEngine.evaluateLedger(zeroBpsEmpty, listOf(lowScale), setupTime + 120_000L, fixedZone)
    assertTrue(projLow.isBelowDangerThreshold)
    assertNull(Co2AlertPolicy.evaluateDueNotification(projLow, AlertDeliveryState(setupTime), setupTime + 120_000L))
    assertNull(Co2AlertPolicy.computeNextAlarmPlan(projLow, AlertDeliveryState(setupTime), setupTime + 120_000L))
  }

  @Test
  fun testLivePausedEmptyBottleAndClockRollbackStayPausedAndSilent() {
    val setupTime = epochMillis(2026, 5, 1, 9, 0)
    val pausedAt = epochMillis(2026, 5, 2, 12, 0)
    val emptyPausedConfig = baseConfig(setupTime).copy(pausedSinceMillis = pausedAt)
    val emptyEvent = LedgerEvent(
      id = 2L,
      cylinderId = emptyPausedConfig.id,
      timestampMillis = setupTime + 3_600_000L,
      eventType = LedgerEventType.SCALE_CALIBRATION,
      bps = 1.5,
      solenoidStartMinutes = emptyPausedConfig.solenoidStartMinutes,
      solenoidEndMinutes = emptyPausedConfig.solenoidEndMinutes,
      scaleWeightGrams = emptyPausedConfig.tareWeightGrams
    )
    val after18h = pausedAt + Co2AlertPolicy.PAUSED_REMINDER_DELAY_MILLIS + 3_600_000L
    val projEmptyPaused = Co2PhysicsEngine.evaluateLedger(emptyPausedConfig, listOf(emptyEvent), after18h, fixedZone)
    assertTrue(projEmptyPaused.isEmpty)
    assertTrue(projEmptyPaused.isPaused)
    assertNull(Co2AlertPolicy.evaluateDueNotification(projEmptyPaused, AlertDeliveryState(setupTime), after18h))
    assertNull(Co2AlertPolicy.computeNextAlarmPlan(projEmptyPaused, AlertDeliveryState(setupTime), after18h))

    // Clock rollback to 2 hours before pausedSinceMillis must keep bottle paused and silent
    val rolledBackNow = pausedAt - 2L * 3_600_000L
    val pausedConfig = baseConfig(setupTime).copy(pausedSinceMillis = pausedAt)
    val projRollback = Co2PhysicsEngine.evaluateLedger(pausedConfig, emptyList(), rolledBackNow, fixedZone)
    assertTrue("Clock rollback must not silently unpause bottle", projRollback.isPaused)
    assertFalse("Clock rollback must not resume burn while paused", projRollback.hasActiveBurn)
    assertNull(Co2AlertPolicy.evaluateDueNotification(projRollback, AlertDeliveryState(setupTime), rolledBackNow))
  }

  @Test
  fun testComputeNextAlarmPlanCatchesUpDueAlertsAndDefersWhenBlocked() {
    val setupTime = epochMillis(2026, 5, 1, 9, 0)
    val config = baseConfig(setupTime)
    val proj0 = Co2PhysicsEngine.evaluateLedger(config, emptyList(), setupTime, fixedZone)

    // Simulate undelivered REFILL_WARNING already past due
    val pastDue = proj0.alertTimestampMillis + 3_600_000L
    val projDue = Co2PhysicsEngine.evaluateLedger(config, emptyList(), pastDue, fixedZone)
    val state = AlertDeliveryState(setupTimestampMillis = setupTime, checkInNotified = true)

    val catchUpPlan = Co2AlertPolicy.computeNextAlarmPlan(projDue, state, pastDue)
    assertNotNull(catchUpPlan)
    assertEquals(AlertStage.REFILL_WARNING, catchUpPlan!!.stage)
    assertEquals(pastDue + Co2AlertPolicy.IMMEDIATE_CATCHUP_DELAY_MILLIS, catchUpPlan.triggerAtMillis)

    // If delivery was blocked by OS permissions, defer instead of spinning every 5s
    val deferredPlan = Co2AlertPolicy.computeNextAlarmPlan(
      projDue,
      state,
      pastDue,
      deferDueUntilNextFollowUp = true
    )
    assertNotNull(deferredPlan)
    assertTrue(
      "Deferred plan must not spin immediately after blocked delivery",
      deferredPlan!!.triggerAtMillis >= pastDue + 60_000L
    )

    // Undelivered PAUSED_REMINDER past 18h must catch up instead of returning null
    val pausedAt = epochMillis(2026, 5, 2, 10, 0)
    val pausedPast18h = pausedAt + Co2AlertPolicy.PAUSED_REMINDER_DELAY_MILLIS + 600_000L
    val pausedProj = Co2PhysicsEngine.evaluateLedger(
      config.copy(pausedSinceMillis = pausedAt),
      emptyList(),
      pausedPast18h,
      fixedZone
    )
    val pauseCatchUp = Co2AlertPolicy.computeNextAlarmPlan(pausedProj, AlertDeliveryState(setupTime), pausedPast18h)
    assertNotNull("Past-due pause reminder must not be dropped", pauseCatchUp)
    assertEquals(AlertStage.PAUSED_REMINDER, pauseCatchUp!!.stage)
    assertEquals(pausedPast18h + Co2AlertPolicy.IMMEDIATE_CATCHUP_DELAY_MILLIS, pauseCatchUp.triggerAtMillis)

    // Deferred pause reminder waits daily follow-up
    val pauseDeferred = Co2AlertPolicy.computeNextAlarmPlan(
      pausedProj,
      AlertDeliveryState(setupTime),
      pausedPast18h,
      deferDueUntilNextFollowUp = true
    )
    assertNotNull(pauseDeferred)
    assertEquals(pausedPast18h + Co2AlertPolicy.DAILY_FOLLOWUP_MILLIS, pauseDeferred!!.triggerAtMillis)
  }

  @Test
  fun testClockRollbackWithFutureLastNotifiedAtResetsSuppression() {
    val setupTime = epochMillis(2026, 5, 1, 9, 0)
    val config = baseConfig(setupTime)
    val proj0 = Co2PhysicsEngine.evaluateLedger(config, emptyList(), setupTime, fixedZone)
    val inWindowNow = proj0.alertTimestampMillis + 3_600_000L
    val projNow = Co2PhysicsEngine.evaluateLedger(config, emptyList(), inWindowNow, fixedZone)

    val corruptedFutureState = AlertDeliveryState(
      setupTimestampMillis = setupTime,
      checkInNotified = true,
      lastNotifiedStage = AlertStage.REFILL_WARNING,
      lastNotifiedAtMillis = inWindowNow + 2L * 86_400_000L // 2 days in the future
    )
    val normalized = Co2AlertPolicy.normalizeStateForProjection(projNow, corruptedFutureState, inWindowNow)
    assertNull("Future lastNotifiedAtMillis must clear stale delivery state", normalized.lastNotifiedStage)
    assertEquals(0L, normalized.lastNotifiedAtMillis)
    assertEquals(AlertStage.REFILL_WARNING, Co2AlertPolicy.evaluateDueNotification(projNow, corruptedFutureState, inWindowNow))
  }

  @Test
  fun testQuietHoursAdjustmentDoesNotSnapBackWhenEvaluatedAtNight() {
    // 100g net, 10g cutoff => 90g usable. 0.001 g/bubble * 1 BPS = 3.6 g/hr => 25 active hours.
    // Solenoid 00:00-04:00 (4h/day) -> cutoff lands ~02:00 AM, alert 5 days earlier raw at 02:00 AM -> deferred to 08:30 AM.
    val setup = epochMillis(2026, 5, 1, 0, 0)
    val config = CylinderConfig(
      tareWeightGrams = 3000.0,
      fullGrossWeightGrams = 3100.0,
      solenoidStartMinutes = 0,
      solenoidEndMinutes = 4 * 60,
      startingBps = 1.0,
      dangerThresholdPercent = 10.0,
      notificationLeadTimeDays = 5,
      setupTimestampMillis = setup,
      carriedGramsPerBubble = 0.001
    )
    val day0Proj = Co2PhysicsEngine.evaluateLedger(config, emptyList(), setup, fixedZone)
    val alertDay0Zdt = java.time.Instant.ofEpochMilli(day0Proj.alertTimestampMillis).atZone(fixedZone)
    assertTrue("Alert should be in waking hours (08:00-20:59), got ${alertDay0Zdt.hour}", alertDay0Zdt.hour in 8..20)

    // Evaluate at 03:00 AM on the alert day (after raw 02:00 AM, before 08:30 AM)
    val threeAmOnAlertDay = alertDay0Zdt.toLocalDate().atTime(3, 0).atZone(fixedZone).toInstant().toEpochMilli()
    val projAt3Am = Co2PhysicsEngine.evaluateLedger(config, emptyList(), threeAmOnAlertDay, fixedZone)
    assertEquals(
      "Alert timestamp must remain stable at waking hour and not snap back to 02:00 AM",
      day0Proj.alertTimestampMillis,
      projAt3Am.alertTimestampMillis
    )
  }

  @Test
  fun testOpenShopDayShiftingWhenSetupIsOnSameOpenFriday() {
    // Friday 2026-05-08 16:00 setup; raw Sunday 2026-05-10 10:00 alert; weekdays only (Mon-Fri)
    val fridayAfternoon = epochMillis(2026, 5, 8, 16, 0)
    val sundayMorning = epochMillis(2026, 5, 10, 10, 0)
    val (alignedMillis, shifted) = Co2PhysicsEngine.alignTimestampToOpenShopDays(
      candidateMillis = sundayMorning,
      shopDaysMask = CylinderConfig.WEEKDAYS_MASK,
      minAllowedMillis = fridayAfternoon,
      zoneId = fixedZone
    )
    assertTrue("Sunday alert must shift back to open Friday afternoon", shifted)
    assertEquals(fridayAfternoon, alignedMillis)

    // Mon-Sat open: Saturday stays Saturday; Sunday shifts to Saturday
    val saturdayNoon = epochMillis(2026, 5, 9, 12, 0)
    val (satAligned, satShifted) = Co2PhysicsEngine.alignTimestampToOpenShopDays(
      candidateMillis = saturdayNoon,
      shopDaysMask = CylinderConfig.MON_TO_SAT_MASK,
      minAllowedMillis = epochMillis(2026, 5, 1, 9, 0),
      zoneId = fixedZone
    )
    assertFalse(satShifted)
    assertEquals(saturdayNoon, satAligned)

    val (sunToSat, sunShifted) = Co2PhysicsEngine.alignTimestampToOpenShopDays(
      candidateMillis = sundayMorning,
      shopDaysMask = CylinderConfig.MON_TO_SAT_MASK,
      minAllowedMillis = epochMillis(2026, 5, 1, 9, 0),
      zoneId = fixedZone
    )
    assertTrue(sunShifted)
    assertEquals(java.time.DayOfWeek.SATURDAY, java.time.Instant.ofEpochMilli(sunToSat).atZone(fixedZone).dayOfWeek)
  }
}

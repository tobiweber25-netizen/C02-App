package com.aquarium.co2tracker.domain

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

class Co2InputValidatorTest {

  private val fixedZone: ZoneId = ZoneId.of("Africa/Johannesburg")

  private fun epochMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
    ZonedDateTime.of(LocalDateTime.of(year, month, day, hour, minute), fixedZone).toInstant().toEpochMilli()

  @Test
  fun parseDecimalInputAcceptsPlainDotAndCommaAndRejectsUnsafeFormats() {
    assertEquals(1.5, Co2PhysicsEngine.parseDecimalInput("1.5")!!, 1e-9)
    assertEquals(1.5, Co2PhysicsEngine.parseDecimalInput("1,5")!!, 1e-9)
    assertEquals(-4.25, Co2PhysicsEngine.parseDecimalInput(" -4,25 ")!!, 1e-9)
    assertEquals(0.5, Co2PhysicsEngine.parseDecimalInput(".5")!!, 1e-9)
    assertEquals(0.5, Co2PhysicsEngine.parseDecimalInput(",5")!!, 1e-9)
    assertEquals(0.0, Co2PhysicsEngine.parseDecimalInput("0")!!, 1e-9)
    assertEquals(0.0, Co2PhysicsEngine.parseDecimalInput("0,0")!!, 1e-9)
    assertEquals(5.0, Co2PhysicsEngine.parseDecimalInput("5.")!!, 1e-9)
    assertEquals(5.0, Co2PhysicsEngine.parseDecimalInput("5,")!!, 1e-9)

    val rejected = listOf(
      "", "   ", ".", ",", "+", "-",
      "1e30", "1e308", "1E5",
      "1f", "1d", "1.5f",
      "NaN", "Infinity", "-Infinity",
      "1.2.3", "1,2.3", "1,2,3",
      "--5", "++5", "abc"
    )
    rejected.forEach { input ->
      assertNull("Expected null for '$input'", Co2PhysicsEngine.parseDecimalInput(input))
    }
  }

  @Test
  fun validateSetupInputsHandlesBareAndRegulatorModesAndExtremeValues() {
    // Valid bare cylinder using comma decimals
    val bare = Co2InputValidator.validateSetupInputs(
      tareWeightText = "3350,5",
      fullGrossText = "4850,5",
      includeRegulator = false,
      regulatorWeightText = "0",
      workingPressureText = "2,5",
      pressureUnit = PressureUnit.BAR,
      elevationText = "1700",
      startHourText = "10",
      startMinText = "30",
      endHourText = "18",
      endMinText = "00",
      startingBpsText = "1,5",
      dangerThresholdText = "10",
      leadTimeDaysText = "5",
      refillCostText = "150,5"
    )
    assertTrue(bare.isValid)
    assertEquals(3350.5, bare.effectiveTareGrams, 1e-6)
    assertEquals(0.0, bare.effectiveRegulatorGrams, 1e-6)
    assertEquals(1500.0, bare.netCo2Grams, 1e-6)
    assertEquals(150.5, bare.refillCost!!, 1e-6)

    // Regulator checked with empty or zero weight MUST fail
    val regEmpty = Co2InputValidator.validateSetupInputs(
      tareWeightText = "3350",
      fullGrossText = "5450",
      includeRegulator = true,
      regulatorWeightText = "",
      workingPressureText = "2.5",
      pressureUnit = PressureUnit.BAR,
      elevationText = "0",
      startHourText = "10",
      startMinText = "30",
      endHourText = "18",
      endMinText = "00",
      startingBpsText = "1.5",
      dangerThresholdText = "10",
      leadTimeDaysText = "5",
      refillCostText = ""
    )
    assertFalse(regEmpty.isValid)
    assertTrue(regEmpty.isRegulatorError)
    assertNotNull(regEmpty.regulatorErrorMessage)

    val regZero = regEmpty.copy()
    val regZeroResult = Co2InputValidator.validateSetupInputs(
      tareWeightText = "3350",
      fullGrossText = "5450",
      includeRegulator = true,
      regulatorWeightText = "0",
      workingPressureText = "2.5",
      pressureUnit = PressureUnit.BAR,
      elevationText = "0",
      startHourText = "10",
      startMinText = "30",
      endHourText = "18",
      endMinText = "00",
      startingBpsText = "1.5",
      dangerThresholdText = "10",
      leadTimeDaysText = "5",
      refillCostText = ""
    )
    assertFalse(regZeroResult.isValid)
    assertTrue(regZeroResult.isRegulatorError)
    assertNotNull(regZero)

    // Regulator checked with fullGross <= tare + reg MUST fail with unmistakable message
    val grossBelowBase = Co2InputValidator.validateSetupInputs(
      tareWeightText = "3350",
      fullGrossText = "3900",
      includeRegulator = true,
      regulatorWeightText = "600",
      workingPressureText = "2.5",
      pressureUnit = PressureUnit.BAR,
      elevationText = "0",
      startHourText = "10",
      startMinText = "30",
      endHourText = "18",
      endMinText = "00",
      startingBpsText = "1.5",
      dangerThresholdText = "10",
      leadTimeDaysText = "5",
      refillCostText = ""
    )
    assertFalse(grossBelowBase.isValid)
    assertFalse(grossBelowBase.isGrossValid)
    assertTrue(grossBelowBase.grossErrorMessage!!.contains("empty bottle + regulator"))
    assertTrue(grossBelowBase.grossErrorMessage!!.contains("3950g"))

    // Valid regulator-attached setup
    val regValid = Co2InputValidator.validateSetupInputs(
      tareWeightText = "3350",
      fullGrossText = "5450",
      includeRegulator = true,
      regulatorWeightText = "600",
      workingPressureText = "36.25",
      pressureUnit = PressureUnit.PSI,
      elevationText = "",
      startHourText = "10",
      startMinText = "30",
      endHourText = "18",
      endMinText = "00",
      startingBpsText = "0",
      dangerThresholdText = "0",
      leadTimeDaysText = "0",
      refillCostText = "0"
    )
    assertTrue(regValid.isValid)
    assertEquals(3950.0, regValid.effectiveTareGrams, 1e-6)
    assertEquals(1500.0, regValid.netCo2Grams, 1e-6)
    assertEquals(0.0, regValid.elevationMeters!!, 1e-6)
    assertNull("0 refill cost normalizes to null", regValid.refillCost)

    // Extreme numbers & blank/bad schedule fields MUST fail
    val extreme = Co2InputValidator.validateSetupInputs(
      tareWeightText = "150000",
      fullGrossText = "250000",
      includeRegulator = true,
      regulatorWeightText = "30000",
      workingPressureText = "25",
      pressureUnit = PressureUnit.BAR,
      elevationText = "9000",
      startHourText = "",
      startMinText = "60",
      endHourText = "24",
      endMinText = "00",
      startingBpsText = "75",
      dangerThresholdText = "99",
      leadTimeDaysText = "400",
      refillCostText = "2000000"
    )
    assertFalse(extreme.isValid)
    assertFalse(extreme.isTareValid)
    assertTrue(extreme.isRegulatorError)
    assertFalse(extreme.isGrossValid)
    assertFalse(extreme.isPressureValid)
    assertFalse(extreme.isElevationValid)
    assertFalse(extreme.schedule.isValid)
    assertFalse(extreme.isBpsValid)
    assertFalse(extreme.isDangerValid)
    assertFalse(extreme.isLeadValid)
    assertFalse(extreme.isCostValid)
  }

  @Test
  fun validateScaleCheckInInputCoversAllEdgeCases() {
    // Blank
    val blank = Co2InputValidator.validateScaleCheckInInput("", 3950.0, 5450.0, includeRegulatorWeight = true)
    assertFalse(blank.isValid)
    assertNull(blank.message)

    // Non-numeric / scientific notation
    val junk = Co2InputValidator.validateScaleCheckInInput("4e3", 3950.0, 5450.0, includeRegulatorWeight = false)
    assertFalse(junk.isValid)
    assertNotNull(junk.message)

    // Far below tare (regulator attached hint)
    val farBelowReg = Co2InputValidator.validateScaleCheckInInput("3350", 3950.0, 5450.0, includeRegulatorWeight = true)
    assertFalse(farBelowReg.isValid)
    assertTrue(farBelowReg.message!!.contains("regulator is attached"))

    // Within 50g below tare -> allowed with empty warning
    val emptyTol = Co2InputValidator.validateScaleCheckInInput("3920", 3950.0, 5450.0, includeRegulatorWeight = true)
    assertTrue(emptyTol.isValid)
    assertTrue(emptyTol.isAtOrBelowTare)
    assertTrue(emptyTol.isWarningOnly)
    assertTrue(emptyTol.message!!.contains("0g CO2"))

    // Valid mid-range with comma
    val valid = Co2InputValidator.validateScaleCheckInInput("4750,5", 3950.0, 5450.0, includeRegulatorWeight = true)
    assertTrue(valid.isValid)
    assertFalse(valid.isWarningOnly)
    assertEquals(4750.5, valid.weightGrams!!, 1e-6)
    assertNull(valid.message)

    // Above gross on bare bottle mentions Edit Settings regulator toggle
    val aboveGrossBare = Co2InputValidator.validateScaleCheckInInput("5100", 3350.0, 4850.0, includeRegulatorWeight = false)
    assertFalse(aboveGrossBare.isValid)
    assertTrue(aboveGrossBare.message!!.contains("Weighed with regulator attached"))
  }

  @Test
  fun validateBpsScheduleAndDowntimeInputs() {
    assertTrue(Co2InputValidator.validateBpsInput("0").isValid)
    assertTrue(Co2InputValidator.validateBpsInput("1,25").isValid)
    assertTrue(Co2InputValidator.validateBpsInput("50").isValid)
    assertFalse(Co2InputValidator.validateBpsInput("").isValid)
    assertFalse(Co2InputValidator.validateBpsInput("-1").isValid)
    assertFalse(Co2InputValidator.validateBpsInput("50.1").isValid)
    assertFalse(Co2InputValidator.validateBpsInput("1e2").isValid)

    val validSchedule = Co2InputValidator.validateScheduleInput("09", "30", "17", "45")
    assertTrue(validSchedule.isValid)
    assertEquals(9 * 60 + 30, validSchedule.startTotalMinutes)
    assertEquals(17 * 60 + 45, validSchedule.endTotalMinutes)

    val badSchedule = Co2InputValidator.validateScheduleInput("24", "00", "17", "")
    assertFalse(badSchedule.isValid)
    assertTrue(badSchedule.isStartHourError)
    assertTrue(badSchedule.isEndMinuteError)
    assertNotNull(badSchedule.errorMessage)

    assertFalse(Co2InputValidator.validateDowntimeInput("").isValid)
    assertFalse(Co2InputValidator.validateDowntimeInput("0").isValid)
    assertFalse(Co2InputValidator.validateDowntimeInput("0,0").isValid)
    assertFalse(Co2InputValidator.validateDowntimeInput("-9000").isValid)
    assertFalse(Co2InputValidator.validateDowntimeInput("9000").isValid)
    assertFalse(Co2InputValidator.validateDowntimeInput("abc").isValid)
    assertTrue(Co2InputValidator.validateDowntimeInput("-4,5").isValid)
    assertTrue(Co2InputValidator.validateDowntimeInput("2.25").isValid)
  }

  @Test
  fun displayFormatMatchesExactLiveProjections() {
    assertEquals("0", Co2DisplayFormat.formatBps(0.0))
    assertEquals("0", Co2DisplayFormat.formatBps(Double.NaN))
    assertEquals("1.5", Co2DisplayFormat.formatBps(1.5))
    assertEquals("1.25", Co2DisplayFormat.formatBps(1.25))
    assertEquals("2.0", Co2DisplayFormat.formatBps(2.0))

    assertEquals("3350", Co2DisplayFormat.formatEditableDecimal(3350.0))
    assertEquals("3350.5", Co2DisplayFormat.formatEditableDecimal(3350.5))
    assertEquals("", Co2DisplayFormat.formatEditableDecimal(Double.NaN))

    assertEquals("Under 1 day", Co2DisplayFormat.formatDaysLabel(0.0))
    assertEquals("Under 1 day", Co2DisplayFormat.formatDaysLabel(0.4))
    assertEquals("1 day", Co2DisplayFormat.formatDaysLabel(1.0))
    assertEquals("2 days", Co2DisplayFormat.formatDaysLabel(1.2))

    val setup = epochMillis(2026, 5, 1, 9, 0)
    val cfg = CylinderConfig(
      tareWeightGrams = 3000.0,
      fullGrossWeightGrams = 4000.0, // 1000g net
      setupTimestampMillis = setup,
      startingBps = 1.0
    )

    // 0.3g remaining -> isEmpty == true -> "0"
    val emptyEvent = LedgerEvent(
      id = 2L, cylinderId = 1L, timestampMillis = setup + 60_000L,
      eventType = LedgerEventType.SCALE_CALIBRATION, bps = 1.0,
      solenoidStartMinutes = 600, solenoidEndMinutes = 1080, scaleWeightGrams = 3000.3
    )
    val emptyProj = Co2PhysicsEngine.evaluateLedger(cfg, listOf(emptyEvent), setup + 60_000L, fixedZone)
    assertEquals("0", Co2DisplayFormat.formatRemainingPercent(emptyProj))

    // 5g remaining on 1000g bottle (0.5%) -> "<1"
    val lowEvent = emptyEvent.copy(scaleWeightGrams = 3005.0)
    val lowProj = Co2PhysicsEngine.evaluateLedger(cfg, listOf(lowEvent), setup + 60_000L, fixedZone)
    assertEquals("<1", Co2DisplayFormat.formatRemainingPercent(lowProj))

    // Full 1000g -> "100"
    val fullProj = Co2PhysicsEngine.evaluateLedger(cfg, emptyList(), setup, fixedZone)
    assertEquals("100", Co2DisplayFormat.formatRemainingPercent(fullProj))
  }
}

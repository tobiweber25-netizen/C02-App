package com.aquarium.co2tracker.domain

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.math.roundToLong

object Co2DisplayFormat {
  fun formatRemainingPercent(projection: CylinderProjection): String = when {
    projection.isEmpty -> "0"
    projection.remainingCo2Grams > 0.5 && projection.remainingTotalPercent < 1.0 -> "<1"
    else -> projection.remainingTotalPercent.roundToInt().toString()
  }

  fun formatBps(bps: Double): String {
    if (!bps.isFinite() || bps <= 0.0) return "0"
    val twoDecimal = String.format(Locale.US, "%.2f", bps)
    return if (twoDecimal.endsWith("0")) twoDecimal.dropLast(1) else twoDecimal
  }

  fun formatEditableDecimal(value: Double): String {
    if (!value.isFinite()) return ""
    val rounded = Math.round(value).toDouble()
    return if (abs(value - rounded) < 1e-6) {
      value.roundToLong().toString()
    } else {
      String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.')
    }
  }

  fun formatDaysLabel(days: Double): String {
    if (!days.isFinite() || days < 1.0) return "Under 1 day"
    val count = ceil(days).toInt()
    return if (count == 1) "1 day" else "$count days"
  }
}

data class ScheduleValidationResult(
  val isValid: Boolean,
  val startHour: Int?,
  val startMinute: Int?,
  val endHour: Int?,
  val endMinute: Int?,
  val isStartHourError: Boolean,
  val isStartMinuteError: Boolean,
  val isEndHourError: Boolean,
  val isEndMinuteError: Boolean,
  val startTotalMinutes: Int,
  val endTotalMinutes: Int,
  val errorMessage: String?
)

data class SetupValidationResult(
  val isValid: Boolean,
  val tareGrams: Double?,
  val regulatorGrams: Double?,
  val effectiveRegulatorGrams: Double,
  val effectiveTareGrams: Double,
  val fullGrossGrams: Double?,
  val netCo2Grams: Double,
  val workingPressure: Double?,
  val elevationMeters: Double?,
  val startingBps: Double?,
  val dangerPercent: Double?,
  val leadDays: Int?,
  val refillCost: Double?,
  val schedule: ScheduleValidationResult,
  val isTareValid: Boolean,
  val isRegulatorError: Boolean,
  val isGrossValid: Boolean,
  val isPressureValid: Boolean,
  val isElevationValid: Boolean,
  val isBpsValid: Boolean,
  val isDangerValid: Boolean,
  val isLeadValid: Boolean,
  val isCostValid: Boolean,
  val tareErrorMessage: String?,
  val regulatorErrorMessage: String?,
  val grossErrorMessage: String?,
  val pressureErrorMessage: String?,
  val elevationErrorMessage: String?,
  val bpsErrorMessage: String?,
  val dangerOrLeadErrorMessage: String?,
  val costErrorMessage: String?
)

data class ScaleValidationResult(
  val isValid: Boolean,
  val weightGrams: Double?,
  val isAtOrBelowTare: Boolean,
  val isWarningOnly: Boolean,
  val message: String?
)

data class BpsValidationResult(
  val isValid: Boolean,
  val bps: Double?,
  val errorMessage: String?
)

data class DowntimeValidationResult(
  val isValid: Boolean,
  val hoursDelta: Double?,
  val errorMessage: String?
)

object Co2InputValidator {
  const val MAX_TARE_WEIGHT_GRAMS = 100_000.0
  const val MAX_REGULATOR_WEIGHT_GRAMS = 25_000.0
  const val MAX_FULL_GROSS_WEIGHT_GRAMS = 200_000.0
  const val MAX_BPS = 50.0
  const val MAX_WORKING_PRESSURE_BAR = 20.0
  const val MAX_WORKING_PRESSURE_PSI = 300.0
  const val MIN_ELEVATION_METERS = -500.0
  const val MAX_ELEVATION_METERS = 6000.0
  const val MAX_DANGER_THRESHOLD_PERCENT = 95.0
  const val MAX_LEAD_TIME_DAYS = 365
  const val MAX_REFILL_COST = 1_000_000.0
  const val MAX_DOWNTIME_HOURS_ABS = 8760.0
  const val SCALE_BELOW_TARE_TOLERANCE_GRAMS = 50.0

  private val TIME_PART_REGEX = Regex("^[0-9]{1,2}$")
  private val LEAD_DAYS_REGEX = Regex("^[0-9]{1,3}$")

  fun validateScheduleInput(
    startHourText: String,
    startMinText: String,
    endHourText: String,
    endMinText: String,
    fallbackStartMinutes: Int = 10 * 60 + 30,
    fallbackEndMinutes: Int = 18 * 60
  ): ScheduleValidationResult {
    val sH = parseStrictTimePart(startHourText, 0..23)
    val sM = parseStrictTimePart(startMinText, 0..59)
    val eH = parseStrictTimePart(endHourText, 0..23)
    val eM = parseStrictTimePart(endMinText, 0..59)

    val isValid = sH != null && sM != null && eH != null && eM != null
    val normFallbackStart = ((fallbackStartMinutes % 1440) + 1440) % 1440
    val normFallbackEnd = ((fallbackEndMinutes % 1440) + 1440) % 1440

    val resolvedSH = sH ?: (normFallbackStart / 60)
    val resolvedSM = sM ?: (normFallbackStart % 60)
    val resolvedEH = eH ?: (normFallbackEnd / 60)
    val resolvedEM = eM ?: (normFallbackEnd % 60)

    return ScheduleValidationResult(
      isValid = isValid,
      startHour = sH,
      startMinute = sM,
      endHour = eH,
      endMinute = eM,
      isStartHourError = sH == null,
      isStartMinuteError = sM == null,
      isEndHourError = eH == null,
      isEndMinuteError = eM == null,
      startTotalMinutes = resolvedSH * 60 + resolvedSM,
      endTotalMinutes = resolvedEH * 60 + resolvedEM,
      errorMessage = if (isValid) null else "Enter valid 24-hour times (Hour 0–23, Min 0–59)."
    )
  }

  fun validateSetupInputs(
    tareWeightText: String,
    fullGrossText: String,
    includeRegulator: Boolean,
    regulatorWeightText: String,
    workingPressureText: String,
    pressureUnit: PressureUnit,
    elevationText: String,
    startHourText: String,
    startMinText: String,
    endHourText: String,
    endMinText: String,
    startingBpsText: String,
    dangerThresholdText: String,
    leadTimeDaysText: String,
    refillCostText: String,
    fallbackStartMinutes: Int = 10 * 60 + 30,
    fallbackEndMinutes: Int = 18 * 60
  ): SetupValidationResult {
    val tareGrams = Co2PhysicsEngine.parseDecimalInput(tareWeightText)
    val isTareValid = tareGrams != null && tareGrams > 0.0 && tareGrams <= MAX_TARE_WEIGHT_GRAMS
    val tareErrorMessage = if (tareWeightText.isNotBlank() && !isTareValid) {
      "Enter empty bottle tare weight (1–100,000g)."
    } else {
      null
    }

    val parsedRegGrams = Co2PhysicsEngine.parseDecimalInput(regulatorWeightText)
    val isRegValid = !includeRegulator || (
      parsedRegGrams != null &&
        parsedRegGrams > 0.0 &&
        parsedRegGrams <= MAX_REGULATOR_WEIGHT_GRAMS
      )
    val isRegulatorError = includeRegulator && !isRegValid
    val regulatorErrorMessage = if (isRegulatorError) {
      "Enter regulator weight (> 0g, up to 25,000g), or uncheck if weighed bare."
    } else {
      null
    }
    val effectiveRegulatorGrams = if (includeRegulator && parsedRegGrams != null && parsedRegGrams > 0.0 && parsedRegGrams <= MAX_REGULATOR_WEIGHT_GRAMS) {
      parsedRegGrams
    } else {
      0.0
    }
    val effectiveTareGrams = (tareGrams?.takeIf { isTareValid } ?: 0.0) + effectiveRegulatorGrams

    val grossGrams = Co2PhysicsEngine.parseDecimalInput(fullGrossText)
    val isGrossValid = isTareValid &&
      isRegValid &&
      grossGrams != null &&
      grossGrams > effectiveTareGrams &&
      grossGrams <= MAX_FULL_GROSS_WEIGHT_GRAMS
    val grossErrorMessage = when {
      fullGrossText.isBlank() -> null
      grossGrams == null -> "Enter a valid full gross weight in grams."
      grossGrams > MAX_FULL_GROSS_WEIGHT_GRAMS -> "Full gross weight cannot exceed 200,000g."
      isTareValid && isRegValid && grossGrams <= effectiveTareGrams -> {
        if (includeRegulator && effectiveRegulatorGrams > 0.0) {
          "Full gross weight must exceed empty bottle + regulator (${Co2DisplayFormat.formatEditableDecimal(effectiveTareGrams)}g)."
        } else {
          "Full gross weight must exceed empty bottle tare (${Co2DisplayFormat.formatEditableDecimal(effectiveTareGrams)}g)."
        }
      }
      else -> null
    }
    val netCo2Grams = if (isGrossValid) (grossGrams - effectiveTareGrams).coerceAtLeast(0.0) else 0.0

    val maxPressure = if (pressureUnit == PressureUnit.BAR) MAX_WORKING_PRESSURE_BAR else MAX_WORKING_PRESSURE_PSI
    val parsedWorkingPressure = Co2PhysicsEngine.parseDecimalInput(workingPressureText)
    val isPressureValid = parsedWorkingPressure != null && parsedWorkingPressure in 0.0..maxPressure
    val pressureErrorMessage = if (workingPressureText.isNotBlank() && !isPressureValid) {
      val unitLabel = pressureUnit.symbol
      val maxLabel = Co2DisplayFormat.formatEditableDecimal(maxPressure)
      "Working pressure must be between 0 and $maxLabel $unitLabel."
    } else {
      null
    }

    val parsedElevation = if (elevationText.isBlank()) 0.0 else Co2PhysicsEngine.parseDecimalInput(elevationText)
    val isElevationValid = parsedElevation != null && parsedElevation in MIN_ELEVATION_METERS..MAX_ELEVATION_METERS
    val elevationErrorMessage = if (elevationText.isNotBlank() && !isElevationValid) {
      "Elevation must be between -500m and 6,000m."
    } else {
      null
    }

    val schedule = validateScheduleInput(
      startHourText = startHourText,
      startMinText = startMinText,
      endHourText = endHourText,
      endMinText = endMinText,
      fallbackStartMinutes = fallbackStartMinutes,
      fallbackEndMinutes = fallbackEndMinutes
    )

    val bpsResult = validateBpsInput(startingBpsText)
    val parsedDangerPct = Co2PhysicsEngine.parseDecimalInput(dangerThresholdText)
    val isDangerValid = parsedDangerPct != null && parsedDangerPct in 0.0..MAX_DANGER_THRESHOLD_PERCENT

    val trimmedLead = leadTimeDaysText.trim()
    val parsedLeadDays = if (LEAD_DAYS_REGEX.matches(trimmedLead)) trimmedLead.toIntOrNull() else null
    val isLeadValid = parsedLeadDays != null && parsedLeadDays in 0..MAX_LEAD_TIME_DAYS
    val dangerOrLeadErrorMessage = if (
      (dangerThresholdText.isNotBlank() && !isDangerValid) ||
      (leadTimeDaysText.isNotBlank() && !isLeadValid)
    ) {
      "Danger cutoff must be 0–95% and alert lead time must be 0–365 days."
    } else {
      null
    }

    val parsedCost = if (refillCostText.isBlank()) null else Co2PhysicsEngine.parseDecimalInput(refillCostText)
    val isCostValid = refillCostText.isBlank() || (parsedCost != null && parsedCost in 0.0..MAX_REFILL_COST)
    val costErrorMessage = if (refillCostText.isNotBlank() && !isCostValid) {
      "Enter a valid refill cost (0 to 1,000,000)."
    } else {
      null
    }

    val isValid = isTareValid &&
      isGrossValid &&
      isRegValid &&
      isPressureValid &&
      isElevationValid &&
      schedule.isValid &&
      bpsResult.isValid &&
      isDangerValid &&
      isLeadValid &&
      isCostValid

    return SetupValidationResult(
      isValid = isValid,
      tareGrams = tareGrams,
      regulatorGrams = parsedRegGrams,
      effectiveRegulatorGrams = effectiveRegulatorGrams,
      effectiveTareGrams = effectiveTareGrams,
      fullGrossGrams = grossGrams,
      netCo2Grams = netCo2Grams,
      workingPressure = parsedWorkingPressure,
      elevationMeters = parsedElevation,
      startingBps = bpsResult.bps,
      dangerPercent = parsedDangerPct,
      leadDays = parsedLeadDays,
      refillCost = parsedCost?.takeIf { it > 0.0 },
      schedule = schedule,
      isTareValid = isTareValid,
      isRegulatorError = isRegulatorError,
      isGrossValid = isGrossValid,
      isPressureValid = isPressureValid,
      isElevationValid = isElevationValid,
      isBpsValid = bpsResult.isValid,
      isDangerValid = isDangerValid,
      isLeadValid = isLeadValid,
      isCostValid = isCostValid,
      tareErrorMessage = tareErrorMessage,
      regulatorErrorMessage = regulatorErrorMessage,
      grossErrorMessage = grossErrorMessage,
      pressureErrorMessage = pressureErrorMessage,
      elevationErrorMessage = elevationErrorMessage,
      bpsErrorMessage = if (startingBpsText.isNotBlank()) bpsResult.errorMessage else null,
      dangerOrLeadErrorMessage = dangerOrLeadErrorMessage,
      costErrorMessage = costErrorMessage
    )
  }

  fun validateScaleCheckInInput(
    weightText: String,
    effectiveTareGrams: Double,
    fullGrossGrams: Double,
    includeRegulatorWeight: Boolean
  ): ScaleValidationResult {
    if (weightText.isBlank()) {
      return ScaleValidationResult(
        isValid = false,
        weightGrams = null,
        isAtOrBelowTare = false,
        isWarningOnly = false,
        message = null
      )
    }

    val parsed = Co2PhysicsEngine.parseDecimalInput(weightText)
      ?: return ScaleValidationResult(
        isValid = false,
        weightGrams = null,
        isAtOrBelowTare = false,
        isWarningOnly = false,
        message = "Enter a valid weight in grams (numbers with . or ,)."
      )

    val minAllowed = (effectiveTareGrams - SCALE_BELOW_TARE_TOLERANCE_GRAMS).coerceAtLeast(0.0)
    if (parsed < minAllowed) {
      val msg = if (includeRegulatorWeight) {
        "Scale reading is far below empty bottle + regulator (${effectiveTareGrams.roundToInt()}g). Make sure the regulator is attached."
      } else {
        "Scale reading is far below empty bottle tare (${effectiveTareGrams.roundToInt()}g). Check your scale zero."
      }
      return ScaleValidationResult(
        isValid = false,
        weightGrams = parsed,
        isAtOrBelowTare = true,
        isWarningOnly = false,
        message = msg
      )
    }

    if (parsed > fullGrossGrams) {
      val msg = if (includeRegulatorWeight) {
        "Scale reading exceeds full gross weight (${fullGrossGrams.roundToInt()}g)."
      } else {
        "Scale reading exceeds full gross weight (${fullGrossGrams.roundToInt()}g). If the regulator is attached, turn on 'Weighed with regulator attached' in Edit Settings."
      }
      return ScaleValidationResult(
        isValid = false,
        weightGrams = parsed,
        isAtOrBelowTare = false,
        isWarningOnly = false,
        message = msg
      )
    }

    if (parsed <= effectiveTareGrams) {
      return ScaleValidationResult(
        isValid = true,
        weightGrams = parsed,
        isAtOrBelowTare = true,
        isWarningOnly = true,
        message = "At or below empty base (${effectiveTareGrams.roundToInt()}g) — will record 0g CO2 remaining (empty bottle)."
      )
    }

    return ScaleValidationResult(
      isValid = true,
      weightGrams = parsed,
      isAtOrBelowTare = false,
      isWarningOnly = false,
      message = null
    )
  }

  fun validateBpsInput(bpsText: String): BpsValidationResult {
    if (bpsText.isBlank()) {
      return BpsValidationResult(
        isValid = false,
        bps = null,
        errorMessage = "Enter a bubble rate (0 to 50 BPS)."
      )
    }
    val parsed = Co2PhysicsEngine.parseDecimalInput(bpsText)
    return if (parsed != null && parsed in 0.0..MAX_BPS) {
      BpsValidationResult(isValid = true, bps = parsed, errorMessage = null)
    } else {
      BpsValidationResult(
        isValid = false,
        bps = parsed,
        errorMessage = "Bubble rate must be between 0 and 50 BPS."
      )
    }
  }

  fun validateDowntimeInput(hoursText: String): DowntimeValidationResult {
    if (hoursText.isBlank()) {
      return DowntimeValidationResult(
        isValid = false,
        hoursDelta = null,
        errorMessage = null
      )
    }
    val parsed = Co2PhysicsEngine.parseDecimalInput(hoursText)
      ?: return DowntimeValidationResult(
        isValid = false,
        hoursDelta = null,
        errorMessage = "Enter a valid number of hours (e.g. -4.0 or 2.5)."
      )
    if (parsed == 0.0) {
      return DowntimeValidationResult(
        isValid = false,
        hoursDelta = parsed,
        errorMessage = "Hours override cannot be 0. Use negative for downtime or positive for extra runtime."
      )
    }
    if (abs(parsed) > MAX_DOWNTIME_HOURS_ABS) {
      return DowntimeValidationResult(
        isValid = false,
        hoursDelta = parsed,
        errorMessage = "Hours override must be between -8,760 and +8,760 hours."
      )
    }
    return DowntimeValidationResult(
      isValid = true,
      hoursDelta = parsed,
      errorMessage = null
    )
  }

  private fun parseStrictTimePart(raw: String, range: IntRange): Int? {
    val trimmed = raw.trim()
    if (!TIME_PART_REGEX.matches(trimmed)) return null
    val value = trimmed.toIntOrNull() ?: return null
    return value.takeIf { it in range }
  }
}

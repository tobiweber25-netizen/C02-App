package com.aquarium.co2tracker.ui.dialogs

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import com.aquarium.co2tracker.domain.*
import com.aquarium.co2tracker.ui.components.*
import com.aquarium.co2tracker.ui.theme.*
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun InitialCylinderSetupDialog(
  currentConfig: CylinderConfig? = null,
  isEditSettingsMode: Boolean = false,
  isAddBottleMode: Boolean = false,
  previousCalibratedCoeff: Double? = null,
  onDismiss: () -> Unit,
  onConfirm: (CylinderConfig) -> Unit
) {
  val defaultName = when {
    isAddBottleMode -> "Spare CO2 Cylinder"
    else -> currentConfig?.cylinderName ?: "Primary CO2 Cylinder"
  }
  var cylinderNameText by remember { mutableStateOf(defaultName) }
  var bottleStatus by remember {
    mutableStateOf(
      when {
        isAddBottleMode -> BottleStatus.SPARE_FULL
        isEditSettingsMode -> currentConfig?.bottleStatus ?: BottleStatus.ACTIVE
        currentConfig == null -> BottleStatus.READY
        else -> if (currentConfig.bottleStatus == BottleStatus.READY) BottleStatus.READY else BottleStatus.ACTIVE
      }
    )
  }

  var tareWeightText by remember {
    mutableStateOf(
      if (!isAddBottleMode && currentConfig != null && currentConfig.tareWeightGrams > 0.0) {
        Co2DisplayFormat.formatEditableDecimal(currentConfig.tareWeightGrams)
      } else {
        ""
      }
    )
  }
  var fullGrossText by remember {
    mutableStateOf(
      if (!isAddBottleMode && currentConfig != null && currentConfig.fullGrossWeightGrams > 0.0) {
        Co2DisplayFormat.formatEditableDecimal(currentConfig.fullGrossWeightGrams)
      } else {
        ""
      }
    )
  }
  var includeRegulator by remember {
    mutableStateOf(if (isAddBottleMode) false else (currentConfig?.includeRegulatorWeight ?: false))
  }
  var regulatorWeightText by remember {
    mutableStateOf(
      if (!isAddBottleMode && currentConfig != null && currentConfig.regulatorWeightGrams > 0.0) {
        Co2DisplayFormat.formatEditableDecimal(currentConfig.regulatorWeightGrams)
      } else {
        ""
      }
    )
  }

  var workingPressureText by remember {
    mutableStateOf(currentConfig?.workingPressureValue?.let(Co2DisplayFormat::formatEditableDecimal) ?: "2.5")
  }
  var pressureUnit by remember { mutableStateOf(currentConfig?.workingPressureUnit ?: PressureUnit.BAR) }
  var fluidType by remember { mutableStateOf(currentConfig?.fluidType ?: FluidType.WATER) }
  var elevationText by remember {
    mutableStateOf(if (currentConfig != null) Co2DisplayFormat.formatEditableDecimal(currentConfig.elevationMeters) else "0")
  }

  val curStartH = (currentConfig?.solenoidStartMinutes ?: (10 * 60 + 30)) / 60
  val curStartM = (currentConfig?.solenoidStartMinutes ?: (10 * 60 + 30)) % 60
  val curEndH = (currentConfig?.solenoidEndMinutes ?: (18 * 60)) / 60
  val curEndM = (currentConfig?.solenoidEndMinutes ?: (18 * 60)) % 60

  var startHourText by remember { mutableStateOf(String.format(Locale.US, "%02d", curStartH)) }
  var startMinText by remember { mutableStateOf(String.format(Locale.US, "%02d", curStartM)) }
  var endHourText by remember { mutableStateOf(String.format(Locale.US, "%02d", curEndH)) }
  var endMinText by remember { mutableStateOf(String.format(Locale.US, "%02d", curEndM)) }

  var startingBpsText by remember { mutableStateOf(Co2DisplayFormat.formatEditableDecimal(currentConfig?.startingBps ?: 1.5)) }
  var dangerThresholdText by remember { mutableStateOf(Co2DisplayFormat.formatEditableDecimal(currentConfig?.dangerThresholdPercent ?: 10.0)) }
  var leadTimeDaysText by remember { mutableStateOf((currentConfig?.notificationLeadTimeDays ?: 5).toString()) }

  // Upgrade #3: Carry-over calibration & Refill Cost
  val canCarryCalibration = !isEditSettingsMode && !isAddBottleMode && previousCalibratedCoeff != null
  var carryCalibration by remember { mutableStateOf(canCarryCalibration) }
  var refillCostText by remember {
    mutableStateOf(
      if (isAddBottleMode) "" else currentConfig?.lastRefillCost?.takeIf { it > 0.0 }?.let(Co2DisplayFormat::formatEditableDecimal).orEmpty()
    )
  }

  // Upgrade #5: Refill Shop Open Days & Reconnect Leak Checklist
  var shopDaysMask by remember { mutableIntStateOf(currentConfig?.refillShopDaysMask ?: CylinderConfig.ALL_DAYS_MASK) }
  var shopNameText by remember { mutableStateOf(currentConfig?.refillShopName.orEmpty()) }
  var checkWasher by remember { mutableStateOf(false) }
  var checkNutTight by remember { mutableStateOf(false) }
  var checkSoapTest by remember { mutableStateOf(false) }

  val validation = Co2InputValidator.validateSetupInputs(
    tareWeightText = tareWeightText,
    fullGrossText = fullGrossText,
    includeRegulator = includeRegulator,
    regulatorWeightText = regulatorWeightText,
    workingPressureText = workingPressureText,
    pressureUnit = pressureUnit,
    elevationText = elevationText,
    startHourText = startHourText,
    startMinText = startMinText,
    endHourText = endHourText,
    endMinText = endMinText,
    startingBpsText = startingBpsText,
    dangerThresholdText = dangerThresholdText,
    leadTimeDaysText = leadTimeDaysText,
    refillCostText = refillCostText,
    fallbackStartMinutes = currentConfig?.solenoidStartMinutes ?: (10 * 60 + 30),
    fallbackEndMinutes = currentConfig?.solenoidEndMinutes ?: (18 * 60)
  )

  val isValid = validation.isValid
  val effectiveTare = validation.effectiveTareGrams
  val calculatedNetCo2 = validation.netCo2Grams

  val elevationMeters = validation.elevationMeters?.takeIf {
    it in Co2InputValidator.MIN_ELEVATION_METERS..Co2InputValidator.MAX_ELEVATION_METERS
  } ?: 0.0
  val calculatedAtmPressureKpa = Co2PhysicsEngine.calculateAtmosphericPressureKpa(elevationMeters)

  val startTotalMinutes = validation.schedule.startTotalMinutes
  val endTotalMinutes = validation.schedule.endTotalMinutes
  val activeHoursPerDay = Co2PhysicsEngine.calculateActiveSolenoidHoursPerDay(startTotalMinutes, endTotalMinutes)

  val sheetTitle = when {
    isAddBottleMode -> "Add Spare Bottle or Tank"
    isEditSettingsMode -> "Edit Cylinder Settings"
    else -> "Cylinder Setup & Refill"
  }
  val sheetSubtitle = when {
    isAddBottleMode -> "Save another cylinder with its empty weight for quick swaps or multi-tank tracking."
    isEditSettingsMode -> "Update pressure, weights, shop days, or alert margins without erasing your ledger."
    else -> "Configure bottle weights, refill shop days, and optional carry-over calibration."
  }

  AquaModalSheet(
    title = sheetTitle,
    subtitle = sheetSubtitle,
    iconType = AquaIconType.CYLINDER_REFILL,
    accentColor = PearlEmerald,
    onDismiss = onDismiss
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f, fill = false)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
      // Bottle Role / Activation Status picker
      if (isAddBottleMode) {
        AquaSectionHeader(title = "Bottle Role")
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
          FilterChip(
            selected = bottleStatus == BottleStatus.SPARE_FULL,
            onClick = { bottleStatus = BottleStatus.SPARE_FULL },
            label = { Text("Spare", style = AquaTextStyles.caption, maxLines = 1) },
            colors = aquaChipColors(StarphireCyan),
            modifier = Modifier.weight(1f)
          )
          FilterChip(
            selected = bottleStatus == BottleStatus.READY,
            onClick = { bottleStatus = BottleStatus.READY },
            label = { Text("Ready", style = AquaTextStyles.caption, maxLines = 1) },
            colors = aquaChipColors(StarphireCyan),
            modifier = Modifier.weight(1f)
          )
          FilterChip(
            selected = bottleStatus == BottleStatus.ACTIVE,
            onClick = { bottleStatus = BottleStatus.ACTIVE },
            label = { Text("Active", style = AquaTextStyles.caption, maxLines = 1) },
            colors = aquaChipColors(PearlEmerald),
            modifier = Modifier.weight(1f)
          )
        }
      } else if (!isEditSettingsMode) {
        AquaSectionHeader(title = "Activation Status")
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
          FilterChip(
            selected = bottleStatus == BottleStatus.READY,
            onClick = { bottleStatus = BottleStatus.READY },
            label = { Text("Activate Later", style = AquaTextStyles.caption, maxLines = 1) },
            colors = aquaChipColors(StarphireCyan),
            modifier = Modifier.weight(1f)
          )
          FilterChip(
            selected = bottleStatus == BottleStatus.ACTIVE,
            onClick = { bottleStatus = BottleStatus.ACTIVE },
            label = { Text("Active on Tank", style = AquaTextStyles.caption, maxLines = 1) },
            colors = aquaChipColors(PearlEmerald),
            modifier = Modifier.weight(1f)
          )
        }
        if (bottleStatus == BottleStatus.READY) {
          Text(
            text = "Saves all weights and settings at 100% with zero tracking until you tap Activate on Tank.",
            style = AquaTextStyles.caption,
            color = InkSecondary
          )
        }
      }

      // 1. Cylinder Identity & Weights
      AquaSectionHeader(title = "Bottle Weight & Gas Mass")

      OutlinedTextField(
        value = cylinderNameText,
        onValueChange = { cylinderNameText = it },
        label = { Text("Tank / Cylinder Name") },
        placeholder = { Text("e.g. ADA 90P Rimless CO2") },
        singleLine = true,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(PearlEmerald),
        modifier = Modifier.fillMaxWidth()
      )

      OutlinedTextField(
        value = tareWeightText,
        onValueChange = { tareWeightText = it },
        label = { Text("Tare Weight (g)") },
        placeholder = { Text("e.g. 3350") },
        supportingText = {
          Text(
            text = validation.tareErrorMessage
              ?: "Empty bottle alone — no gas, no regulator (often stamped on neck).",
            style = AquaTextStyles.caption,
            color = if (validation.tareErrorMessage != null) DropCheckerCoral else InkSecondary
          )
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        isError = validation.tareErrorMessage != null,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(PearlEmerald),
        modifier = Modifier.fillMaxWidth()
      )

      Row(
        modifier = Modifier
          .fillMaxWidth()
          .clip(RoundedCornerShape(Radius.sm))
          .clickable { includeRegulator = !includeRegulator }
          .padding(vertical = Spacing.xxs),
        verticalAlignment = Alignment.CenterVertically
      ) {
        Checkbox(
          checked = includeRegulator,
          onCheckedChange = { includeRegulator = it },
          colors = CheckboxDefaults.colors(
            checkedColor = PearlEmerald,
            checkmarkColor = OnPearlEmerald,
            uncheckedColor = StarphireRimBright
          )
        )
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = "Weighed with regulator attached",
            style = AquaTextStyles.bodySm,
            fontWeight = FontWeight.Medium,
            color = InkPrimary
          )
          Text(
            text = "Adds Regulator Weight to Tare Weight so Net CO2 and future scale check-ins stay accurate.",
            style = AquaTextStyles.caption,
            color = InkSecondary
          )
        }
      }

      if (includeRegulator) {
        OutlinedTextField(
          value = regulatorWeightText,
          onValueChange = { regulatorWeightText = it },
          label = { Text("Regulator Weight (g)") },
          placeholder = { Text("e.g. 600") },
          supportingText = {
            Text(
              text = validation.regulatorErrorMessage
                ?: "Added to Tare Weight so Net CO2 and future scale check-ins stay accurate.",
              style = AquaTextStyles.caption,
              color = if (validation.regulatorErrorMessage != null) DropCheckerCoral else InkSecondary
            )
          },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          isError = validation.isRegulatorError,
          shape = RoundedCornerShape(Radius.md),
          colors = aquaTextFieldColors(PearlEmerald),
          modifier = Modifier.fillMaxWidth()
        )
      }

      OutlinedTextField(
        value = fullGrossText,
        onValueChange = { fullGrossText = it },
        label = {
          Text(
            if (includeRegulator) {
              "Full Gross Weight (g) — With Regulator"
            } else {
              "Full Gross Weight (g) — Bottle + Gas"
            }
          )
        },
        placeholder = { Text(if (includeRegulator) "e.g. 5450" else "e.g. 4850") },
        supportingText = {
          Text(
            text = validation.grossErrorMessage ?: if (includeRegulator) {
              "Full bottle with gas AND regulator attached on the scale."
            } else {
              "Full bottle with gas only (no regulator attached)."
            },
            style = AquaTextStyles.caption,
            color = if (validation.grossErrorMessage != null) DropCheckerCoral else InkSecondary
          )
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        isError = validation.grossErrorMessage != null,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(PearlEmerald),
        modifier = Modifier.fillMaxWidth()
      )

      GlassInsetWell(
        modifier = Modifier.fillMaxWidth(),
        borderColor = PearlEmerald.copy(alpha = AlphaTokens.rimMedium),
        contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm)
      ) {
        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              text = "NET CO2 FILL MASS",
              style = AquaTextStyles.monoMicro,
              color = InkSecondary
            )
            Text(
              text = if (validation.isGrossValid) {
                String.format(Locale.US, "%,dg CO2", calculatedNetCo2.roundToInt())
              } else {
                "-- g CO2"
              },
              style = AquaTextStyles.monoLarge,
              color = if (validation.isGrossValid) PearlEmerald else InkTertiary
            )
          }
          if (includeRegulator) {
            if (validation.isTareValid && !validation.isRegulatorError) {
              Text(
                text = String.format(
                  Locale.US,
                  "Empty Base: Tare %,dg + Regulator %,dg = %,dg",
                  (validation.tareGrams ?: 0.0).roundToInt(),
                  validation.effectiveRegulatorGrams.roundToInt(),
                  effectiveTare.roundToInt()
                ),
                style = AquaTextStyles.caption,
                color = InkSecondary
              )
            }
            if (validation.isGrossValid) {
              Text(
                text = String.format(
                  Locale.US,
                  "Net CO2: Full Gross %,dg − Empty Base %,dg = %,dg",
                  (validation.fullGrossGrams ?: 0.0).roundToInt(),
                  effectiveTare.roundToInt(),
                  calculatedNetCo2.roundToInt()
                ),
                style = AquaTextStyles.caption,
                color = InkPrimary
              )
            }
            Text(
              text = "Weigh with regulator attached on all future scale check-ins.",
              style = AquaTextStyles.caption,
              color = StarphireCyan
            )
          } else {
            if (validation.isGrossValid) {
              Text(
                text = String.format(
                  Locale.US,
                  "Net CO2: Full Gross %,dg − Empty Tare %,dg = %,dg",
                  (validation.fullGrossGrams ?: 0.0).roundToInt(),
                  effectiveTare.roundToInt(),
                  calculatedNetCo2.roundToInt()
                ),
                style = AquaTextStyles.caption,
                color = InkPrimary
              )
            }
            Text(
              text = "Weigh bare bottle (no regulator) on future scale check-ins.",
              style = AquaTextStyles.caption,
              color = InkSecondary
            )
          }
        }
      }

      // Carry-Over Calibration Toggle (Upgrade #3)
      if (canCarryCalibration) {
        val carriedValue = previousCalibratedCoeff
        GlassInsetWell(
          modifier = Modifier.fillMaxWidth(),
          borderColor = DropCheckerOptimal.copy(alpha = AlphaTokens.rimSoft),
          contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = Spacing.xs)
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
          ) {
            Checkbox(
              checked = carryCalibration,
              onCheckedChange = { carryCalibration = it },
              colors = CheckboxDefaults.colors(
                checkedColor = DropCheckerOptimal,
                checkmarkColor = OnPearlEmerald,
                uncheckedColor = StarphireRimBright
              )
            )
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = "Carry over proven burn calibration",
                style = AquaTextStyles.bodySm,
                color = InkPrimary
              )
              Text(
                text = String.format(
                  Locale.US,
                  "Keeps %.5fg/bubble from your previous fill for Day-1 accuracy",
                  carriedValue
                ),
                style = AquaTextStyles.caption,
                color = InkSecondary
              )
            }
          }
        }
      }

      // Optional Refill Cost field for Refill Archive tracking
      OutlinedTextField(
        value = refillCostText,
        onValueChange = { refillCostText = it },
        label = { Text("Refill Cost (Optional)") },
        placeholder = { Text("e.g. 150 (tracks monthly cost in archive)") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        isError = !validation.isCostValid,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(StarphireCyan),
        modifier = Modifier.fillMaxWidth()
      )
      if (validation.costErrorMessage != null) {
        Text(
          text = validation.costErrorMessage,
          style = AquaTextStyles.caption,
          color = DropCheckerCoral
        )
      }

      Spacer(modifier = Modifier.height(Spacing.xs))

      // 2. Pressure & Bubble Counter Fluid
      AquaSectionHeader(title = "Regulator Pressure & Fluid")

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
      ) {
        OutlinedTextField(
          value = workingPressureText,
          onValueChange = { workingPressureText = it },
          label = { Text("Working Pressure") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          isError = workingPressureText.isNotBlank() && !validation.isPressureValid,
          shape = RoundedCornerShape(Radius.md),
          colors = aquaTextFieldColors(StarphireCyan),
          modifier = Modifier.weight(1.2f)
        )

        Row(
          modifier = Modifier.weight(1f),
          horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
          FilterChip(
            selected = pressureUnit == PressureUnit.BAR,
            onClick = { pressureUnit = PressureUnit.BAR },
            label = { Text("Bar", style = AquaTextStyles.monoCaption) },
            colors = aquaChipColors(StarphireCyan),
            modifier = Modifier.weight(1f)
          )
          FilterChip(
            selected = pressureUnit == PressureUnit.PSI,
            onClick = { pressureUnit = PressureUnit.PSI },
            label = { Text("PSI", style = AquaTextStyles.monoCaption) },
            colors = aquaChipColors(StarphireCyan),
            modifier = Modifier.weight(1f)
          )
        }
      }
      if (validation.pressureErrorMessage != null) {
        Text(
          text = validation.pressureErrorMessage,
          style = AquaTextStyles.caption,
          color = DropCheckerCoral
        )
      }

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
      ) {
        FilterChip(
          selected = fluidType == FluidType.WATER,
          onClick = { fluidType = FluidType.WATER },
          label = { Text(FluidType.WATER.displayName, style = AquaTextStyles.caption) },
          colors = aquaChipColors(PearlEmerald),
          modifier = Modifier.weight(1f)
        )
        FilterChip(
          selected = fluidType == FluidType.MINERAL_OIL,
          onClick = { fluidType = FluidType.MINERAL_OIL },
          label = { Text(FluidType.MINERAL_OIL.displayName, style = AquaTextStyles.caption) },
          colors = aquaChipColors(PearlEmerald),
          modifier = Modifier.weight(1f)
        )
      }

      Spacer(modifier = Modifier.height(Spacing.xs))

      // 3. Elevation & Atmospheric Baseline
      AquaSectionHeader(
        title = "Atmospheric Elevation",
        trailingLabel = String.format(Locale.US, "%.1f kPa", calculatedAtmPressureKpa),
        trailingColor = StarphireCyan
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
      ) {
        OutlinedTextField(
          value = elevationText,
          onValueChange = { elevationText = it },
          label = { Text("Elevation (m)") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          isError = elevationText.isNotBlank() && !validation.isElevationValid,
          shape = RoundedCornerShape(Radius.md),
          colors = aquaTextFieldColors(StarphireCyan),
          modifier = Modifier.weight(1f)
        )

        FilledTonalButton(
          onClick = { elevationText = "0" },
          shape = RoundedCornerShape(Radius.md),
          colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = GlassWell,
            contentColor = StarphireCyan
          )
        ) {
          Text("Sea 0m", style = AquaTextStyles.monoCaption)
        }

        FilledTonalButton(
          onClick = { elevationText = "1700" },
          shape = RoundedCornerShape(Radius.md),
          colors = ButtonDefaults.filledTonalButtonColors(
            containerColor = GlassWell,
            contentColor = StarphireCyan
          )
        ) {
          Text("1700m", style = AquaTextStyles.monoCaption)
        }
      }
      if (validation.elevationErrorMessage != null) {
        Text(
          text = validation.elevationErrorMessage,
          style = AquaTextStyles.caption,
          color = DropCheckerCoral
        )
      }

      Spacer(modifier = Modifier.height(Spacing.xs))

      // 4. Solenoid Photoperiod & Starting BPS
      AquaSectionHeader(
        title = "Solenoid Schedule & Flow",
        trailingLabel = String.format(Locale.US, "%.1f HRS/DAY", activeHoursPerDay),
        trailingColor = PearlEmerald
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
      ) {
        OutlinedTextField(
          value = startHourText,
          onValueChange = { if (it.length <= 2) startHourText = it },
          label = { Text("ON Hr") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          singleLine = true,
          isError = validation.schedule.isStartHourError,
          shape = RoundedCornerShape(Radius.md),
          colors = aquaTextFieldColors(PearlEmerald),
          modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
          value = startMinText,
          onValueChange = { if (it.length <= 2) startMinText = it },
          label = { Text("ON Min") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          singleLine = true,
          isError = validation.schedule.isStartMinuteError,
          shape = RoundedCornerShape(Radius.md),
          colors = aquaTextFieldColors(PearlEmerald),
          modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
          value = endHourText,
          onValueChange = { if (it.length <= 2) endHourText = it },
          label = { Text("OFF Hr") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          singleLine = true,
          isError = validation.schedule.isEndHourError,
          shape = RoundedCornerShape(Radius.md),
          colors = aquaTextFieldColors(PearlEmerald),
          modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
          value = endMinText,
          onValueChange = { if (it.length <= 2) endMinText = it },
          label = { Text("OFF Min") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          singleLine = true,
          isError = validation.schedule.isEndMinuteError,
          shape = RoundedCornerShape(Radius.md),
          colors = aquaTextFieldColors(PearlEmerald),
          modifier = Modifier.weight(1f)
        )
      }
      if (validation.schedule.errorMessage != null) {
        Text(
          text = validation.schedule.errorMessage,
          style = AquaTextStyles.caption,
          color = DropCheckerCoral
        )
      }

      OutlinedTextField(
        value = startingBpsText,
        onValueChange = { startingBpsText = it },
        label = { Text("Starting Bubble Rate (BPS)") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        isError = startingBpsText.isNotBlank() && !validation.isBpsValid,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(PearlEmerald),
        modifier = Modifier.fillMaxWidth()
      )
      if (validation.bpsErrorMessage != null) {
        Text(
          text = validation.bpsErrorMessage,
          style = AquaTextStyles.caption,
          color = DropCheckerCoral
        )
      } else if (!isEditSettingsMode && bottleStatus == BottleStatus.READY) {
        Text(
          text = "Optional now — you can dial this in when you activate on the tank.",
          style = AquaTextStyles.caption,
          color = InkSecondary
        )
      }

      Spacer(modifier = Modifier.height(Spacing.xs))

      // 5. Safety Alert Thresholds & Refill Shop Open Days (Upgrade #5)
      AquaSectionHeader(title = "Safety Alerts & Shop Days")

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
      ) {
        OutlinedTextField(
          value = dangerThresholdText,
          onValueChange = { dangerThresholdText = it },
          label = { Text("Danger Cutoff (%)") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
          singleLine = true,
          isError = dangerThresholdText.isNotBlank() && !validation.isDangerValid,
          shape = RoundedCornerShape(Radius.md),
          colors = aquaTextFieldColors(DropCheckerAmber),
          modifier = Modifier.weight(1f)
        )
        OutlinedTextField(
          value = leadTimeDaysText,
          onValueChange = { leadTimeDaysText = it },
          label = { Text("Alert Lead (Days)") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          singleLine = true,
          isError = leadTimeDaysText.isNotBlank() && !validation.isLeadValid,
          shape = RoundedCornerShape(Radius.md),
          colors = aquaTextFieldColors(DropCheckerAmber),
          modifier = Modifier.weight(1f)
        )
      }

      if (validation.dangerOrLeadErrorMessage != null) {
        Text(
          text = validation.dangerOrLeadErrorMessage,
          style = AquaTextStyles.caption,
          color = DropCheckerCoral
        )
      }

      // 7-day Refill Shop Open Days Toggle Strip
      Text(
        text = "REFILL SHOP OPEN DAYS (SHIFTS ALERTS AHEAD OF CLOSED DAYS)",
        style = AquaTextStyles.monoMicro,
        color = InkTertiary
      )
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
      ) {
        val dayLetters = listOf("M", "T", "W", "T", "F", "S", "S")
        dayLetters.forEachIndexed { idx, letter ->
          val bit = 1 shl idx
          val isOpen = (shopDaysMask and bit) != 0
          val chipShape = RoundedCornerShape(Radius.sm)
          Box(
            modifier = Modifier
              .weight(1f)
              .clip(chipShape)
              .background(if (isOpen) PearlEmerald.copy(alpha = AlphaTokens.mediumTint) else GlassWell)
              .border(
                StrokeTokens.hairline,
                if (isOpen) PearlEmerald.copy(alpha = AlphaTokens.rimMedium) else StarphireRimSubtle,
                chipShape
              )
              .clickable {
                val toggled = shopDaysMask xor bit
                // Keep at least 1 open day selected
                if (toggled != 0) shopDaysMask = toggled
              }
              .padding(vertical = Spacing.sm),
            contentAlignment = Alignment.Center
          ) {
            Text(
              text = letter,
              style = AquaTextStyles.monoCaption,
              fontWeight = if (isOpen) FontWeight.Bold else FontWeight.Normal,
              color = if (isOpen) PearlEmerald else InkTertiary
            )
          }
        }
      }

      OutlinedTextField(
        value = shopNameText,
        onValueChange = { shopNameText = it },
        label = { Text("Local Refill Shop / Notes (Optional)") },
        placeholder = { Text("e.g. Fire Safety Depot • Mon–Fri 8–4") },
        singleLine = true,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(DropCheckerAmber),
        modifier = Modifier.fillMaxWidth()
      )

      // 6. Reconnect Leak-Prevention Checklist (on active New Refill only — Upgrade #5)
      if (!isEditSettingsMode && !isAddBottleMode && bottleStatus == BottleStatus.ACTIVE) {
        Spacer(modifier = Modifier.height(Spacing.xs))
        GlassInsetWell(
          modifier = Modifier.fillMaxWidth(),
          borderColor = StarphireCyan.copy(alpha = AlphaTokens.rimSoft),
          contentPadding = PaddingValues(Spacing.md)
        ) {
          Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(
              text = "RECONNECT LEAK-CHECK LIST",
              style = AquaTextStyles.monoMicro,
              color = StarphireCyan
            )
            ChecklistRow("Fresh nylon/PTFE washer seated in regulator nut", checkWasher) { checkWasher = it }
            ChecklistRow("Regulator nut tightened snugly with wrench", checkNutTight) { checkNutTight = it }
            ChecklistRow("Soapy-water spray test showed zero bubbles", checkSoapTest) { checkSoapTest = it }
          }
        }
      }

      Spacer(modifier = Modifier.height(Spacing.sm))
    }

    Spacer(modifier = Modifier.height(Spacing.md))

    val buildConfig: () -> CylinderConfig? = {
      val tare = validation.tareGrams
      val gross = validation.fullGrossGrams
      val pressure = validation.workingPressure
      val bps = validation.startingBps
      val dangerPct = validation.dangerPercent
      val leadDays = validation.leadDays
      if (validation.isValid && tare != null && gross != null && pressure != null && bps != null && dangerPct != null && leadDays != null) {
        val cleanName = cylinderNameText.trim().ifBlank { "Primary CO2 Cylinder" }
        CylinderConfig(
          id = if (isAddBottleMode) 0L else (currentConfig?.id ?: 1L),
          cylinderName = cleanName,
          tareWeightGrams = tare,
          fullGrossWeightGrams = gross,
          includeRegulatorWeight = includeRegulator,
          regulatorWeightGrams = validation.effectiveRegulatorGrams,
          workingPressureValue = pressure,
          workingPressureUnit = pressureUnit,
          fluidType = fluidType,
          elevationMeters = elevationMeters,
          atmosphericPressureKpa = calculatedAtmPressureKpa,
          solenoidStartMinutes = startTotalMinutes,
          solenoidEndMinutes = endTotalMinutes,
          startingBps = bps,
          dangerThresholdPercent = dangerPct.coerceIn(0.0, Co2InputValidator.MAX_DANGER_THRESHOLD_PERCENT),
          notificationLeadTimeDays = leadDays.coerceIn(0, Co2InputValidator.MAX_LEAD_TIME_DAYS),
          setupTimestampMillis = if (isEditSettingsMode && currentConfig != null) {
            currentConfig.setupTimestampMillis
          } else {
            System.currentTimeMillis()
          },
          bottleStatus = if (isEditSettingsMode) (currentConfig?.bottleStatus ?: BottleStatus.ACTIVE) else bottleStatus,
          isSelected = true,
          pausedSinceMillis = if (isEditSettingsMode) currentConfig?.pausedSinceMillis else null,
          carriedGramsPerBubble = when {
            isEditSettingsMode -> currentConfig?.carriedGramsPerBubble
            canCarryCalibration && carryCalibration -> previousCalibratedCoeff
            else -> null
          },
          refillShopDaysMask = shopDaysMask,
          refillShopName = shopNameText.trim(),
          lastRefillCost = validation.refillCost
        )
      } else {
        null
      }
    }

    // Sticky Footer Action Bar
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
      OutlinedButton(
        onClick = onDismiss,
        modifier = Modifier.weight(1f),
        shape = RoundedCornerShape(Radius.md),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = InkSecondary)
      ) {
        Text(text = "Cancel", style = AquaTextStyles.bodySm)
      }

      Button(
        onClick = { buildConfig()?.let(onConfirm) },
        enabled = isValid,
        modifier = Modifier.weight(1.5f),
        shape = RoundedCornerShape(Radius.md),
        colors = ButtonDefaults.buttonColors(
          containerColor = PearlEmerald,
          contentColor = OnPearlEmerald,
          disabledContainerColor = GlassWell,
          disabledContentColor = InkTertiary
        )
      ) {
        Text(
          text = when {
            isAddBottleMode -> "Add Bottle"
            isEditSettingsMode -> "Save Settings"
            bottleStatus == BottleStatus.READY -> "Save (Activate Later)"
            else -> "Initialize Cylinder"
          },
          style = AquaTextStyles.bodySm,
          fontWeight = FontWeight.Bold
        )
      }
    }
  }
}

@Composable
private fun ChecklistRow(
  label: String,
  checked: Boolean,
  onCheckedChange: (Boolean) -> Unit
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .clickable { onCheckedChange(!checked) },
    verticalAlignment = Alignment.CenterVertically
  ) {
    Checkbox(
      checked = checked,
      onCheckedChange = onCheckedChange,
      colors = CheckboxDefaults.colors(
        checkedColor = PearlEmerald,
        checkmarkColor = OnPearlEmerald,
        uncheckedColor = StarphireRimBright
      )
    )
    Text(
      text = label,
      style = AquaTextStyles.caption,
      color = if (checked) InkPrimary else InkSecondary
    )
  }
}

package com.aquarium.co2tracker.ui.dialogs

import androidx.compose.animation.AnimatedVisibility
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
    isAddBottleMode -> "Spare Cylinder"
    else -> currentConfig?.cylinderName ?: "Main Tank"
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

  val canCarryCalibration = !isEditSettingsMode && !isAddBottleMode && previousCalibratedCoeff != null
  var carryCalibration by remember { mutableStateOf(canCarryCalibration) }
  var refillCostText by remember {
    mutableStateOf(
      if (isAddBottleMode) "" else currentConfig?.lastRefillCost?.takeIf { it > 0.0 }?.let(Co2DisplayFormat::formatEditableDecimal).orEmpty()
    )
  }

  var shopDaysMask by remember { mutableIntStateOf(currentConfig?.refillShopDaysMask ?: CylinderConfig.ALL_DAYS_MASK) }
  var shopNameText by remember { mutableStateOf(currentConfig?.refillShopName.orEmpty()) }
  var checkWasher by remember { mutableStateOf(false) }
  var checkNutTight by remember { mutableStateOf(false) }
  var checkSoapTest by remember { mutableStateOf(false) }
  var showMoreOptions by remember { mutableStateOf(false) }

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

  val hasAdvancedError = !validation.isElevationValid ||
    !validation.isDangerValid ||
    !validation.isLeadValid ||
    !validation.isCostValid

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
    isAddBottleMode -> "Add Cylinder"
    isEditSettingsMode -> "Edit Cylinder"
    currentConfig == null -> "Set Up Cylinder"
    else -> "New Refill"
  }

  AquaModalSheet(
    title = sheetTitle,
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
      // Status selector (only when creating or refilling)
      if (isAddBottleMode) {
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
            label = { Text("Active Now", style = AquaTextStyles.caption, maxLines = 1) },
            colors = aquaChipColors(PearlEmerald),
            modifier = Modifier.weight(1f)
          )
        }
      }

      // 1. Name & Weights
      AquaSectionHeader(
        title = "Weights",
        infoTitle = "Cylinder Weights",
        infoMessage = "• Empty Weight: Empty bottle alone (no gas, no regulator — usually stamped on the neck).\n\n" +
          "• Include regulator: Turn on if you weigh with the regulator attached. Its weight is added to your empty base.\n\n" +
          "• Full Weight: Full bottle on the scale (with regulator if checked, or bare bottle if unchecked).\n\n" +
          "• Net CO2: Full Weight minus Empty Base."
      )

      OutlinedTextField(
        value = cylinderNameText,
        onValueChange = { cylinderNameText = it },
        label = { Text("Cylinder Name") },
        placeholder = { Text("Main Tank") },
        singleLine = true,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(PearlEmerald),
        modifier = Modifier.fillMaxWidth()
      )

      OutlinedTextField(
        value = tareWeightText,
        onValueChange = { tareWeightText = it },
        label = { Text("Empty Weight") },
        placeholder = { Text("3350") },
        suffix = { AquaUnitSuffix("g") },
        supportingText = validation.tareErrorMessage?.let { err ->
          { Text(text = err, style = AquaTextStyles.caption, color = DropCheckerCoral) }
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
        Text(
          text = "Include regulator weight",
          style = AquaTextStyles.bodySm,
          color = InkPrimary,
          modifier = Modifier.weight(1f)
        )
      }

      if (includeRegulator) {
        OutlinedTextField(
          value = regulatorWeightText,
          onValueChange = { regulatorWeightText = it },
          label = { Text("Regulator Weight") },
          placeholder = { Text("600") },
          suffix = { AquaUnitSuffix("g") },
          supportingText = validation.regulatorErrorMessage?.let { err ->
            { Text(text = err, style = AquaTextStyles.caption, color = DropCheckerCoral) }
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
        label = { Text(if (includeRegulator) "Full Weight (+ Reg)" else "Full Weight") },
        placeholder = { Text(if (includeRegulator) "5450" else "4850") },
        suffix = { AquaUnitSuffix("g") },
        supportingText = validation.grossErrorMessage?.let { err ->
          { Text(text = err, style = AquaTextStyles.caption, color = DropCheckerCoral) }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        isError = validation.grossErrorMessage != null,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(PearlEmerald),
        modifier = Modifier.fillMaxWidth()
      )

      // Compact Live Net CO2 Readout
      GlassInsetWell(
        modifier = Modifier.fillMaxWidth(),
        borderColor = PearlEmerald.copy(alpha = AlphaTokens.rimMedium),
        contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Column {
            Text(text = "NET CO2", style = AquaTextStyles.monoMicro, color = InkSecondary)
            if (includeRegulator && validation.isTareValid && !validation.isRegulatorError) {
              Text(
                text = String.format(Locale.US, "Base %,d g", effectiveTare.roundToInt()),
                style = AquaTextStyles.monoCaption,
                color = InkTertiary
              )
            }
          }
          Text(
            text = if (validation.isGrossValid) {
              String.format(Locale.US, "%,d g", calculatedNetCo2.roundToInt())
            } else {
              "-- g"
            },
            style = AquaTextStyles.monoLarge,
            color = if (validation.isGrossValid) PearlEmerald else InkTertiary
          )
        }
      }

      if (canCarryCalibration) {
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(Radius.sm))
            .clickable { carryCalibration = !carryCalibration },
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
          Text(
            text = "Keep previous calibration",
            style = AquaTextStyles.bodySm,
            color = InkPrimary
          )
        }
      }

      // 2. Timer & Bubble Rate
      AquaSectionHeader(
        title = "Timer & Rate",
        trailingLabel = String.format(Locale.US, "%.1f h/day", activeHoursPerDay),
        trailingColor = PearlEmerald,
        infoTitle = "Timer & Rate",
        infoMessage = "• ON / OFF: 24-hour times your CO2 solenoid turns on and off each day.\n\n" +
          "• Bubble Rate: Bubbles per second (BPS) in your bubble counter."
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
      ) {
        OutlinedTextField(
          value = startHourText,
          onValueChange = { if (it.length <= 2) startHourText = it },
          label = { Text("ON h") },
          placeholder = { Text("10") },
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
          label = { Text("ON m") },
          placeholder = { Text("30") },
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
          label = { Text("OFF h") },
          placeholder = { Text("18") },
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
          label = { Text("OFF m") },
          placeholder = { Text("00") },
          keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
          singleLine = true,
          isError = validation.schedule.isEndMinuteError,
          shape = RoundedCornerShape(Radius.md),
          colors = aquaTextFieldColors(PearlEmerald),
          modifier = Modifier.weight(1f)
        )
      }
      if (validation.schedule.errorMessage != null) {
        Text(text = validation.schedule.errorMessage, style = AquaTextStyles.caption, color = DropCheckerCoral)
      }

      OutlinedTextField(
        value = startingBpsText,
        onValueChange = { startingBpsText = it },
        label = { Text("Bubble Rate") },
        placeholder = { Text("1.5") },
        suffix = { AquaUnitSuffix("BPS") },
        supportingText = validation.bpsErrorMessage?.let { err ->
          { Text(text = err, style = AquaTextStyles.caption, color = DropCheckerCoral) }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        isError = startingBpsText.isNotBlank() && !validation.isBpsValid,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(PearlEmerald),
        modifier = Modifier.fillMaxWidth()
      )

      // 3. Working Pressure
      AquaSectionHeader(
        title = "Working Pressure",
        infoTitle = "Working Pressure",
        infoMessage = "Read from the smaller outlet gauge on your CO2 regulator (not the high-pressure tank gauge).\n\nMost planted aquariums run at 2.0–3.0 bar (30–45 PSI)."
      )

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
      ) {
        OutlinedTextField(
          value = workingPressureText,
          onValueChange = { workingPressureText = it },
          label = { Text("Pressure") },
          placeholder = { Text(if (pressureUnit == PressureUnit.BAR) "2.5" else "36") },
          suffix = { AquaUnitSuffix(pressureUnit.symbol) },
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
            label = { Text("bar", style = AquaTextStyles.monoCaption) },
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
        Text(text = validation.pressureErrorMessage, style = AquaTextStyles.caption, color = DropCheckerCoral)
      }

      // 4. Collapsible More Options (Fluid, Elevation, Alerts, Shop Days, Cost)
      val expanded = showMoreOptions || hasAdvancedError
      RimlessGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = Radius.md,
        accentRim = if (hasAdvancedError) DropCheckerCoral else null,
        onClick = { showMoreOptions = !expanded },
        contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = "More options",
            style = AquaTextStyles.bodySm,
            fontWeight = FontWeight.Medium,
            color = if (hasAdvancedError) DropCheckerCoral else InkSecondary
          )
          Text(
            text = if (expanded) "HIDE" else "SHOW",
            style = AquaTextStyles.monoMicro,
            color = StarphireCyan
          )
        }
      }

      AnimatedVisibility(visible = expanded) {
        Column(
          modifier = Modifier.fillMaxWidth(),
          verticalArrangement = Arrangement.spacedBy(Spacing.md)
        ) {
          // Bubble Counter Fluid
          AquaSectionHeader(
            title = "Counter Fluid",
            infoTitle = "Bubble Counter Fluid",
            infoMessage = "Choose Water or Mineral Oil. Oil forms slightly different bubble sizes than water, improving the starting estimate."
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
          ) {
            FilterChip(
              selected = fluidType == FluidType.WATER,
              onClick = { fluidType = FluidType.WATER },
              label = { Text("Water", style = AquaTextStyles.caption) },
              colors = aquaChipColors(PearlEmerald),
              modifier = Modifier.weight(1f)
            )
            FilterChip(
              selected = fluidType == FluidType.MINERAL_OIL,
              onClick = { fluidType = FluidType.MINERAL_OIL },
              label = { Text("Mineral Oil", style = AquaTextStyles.caption) },
              colors = aquaChipColors(PearlEmerald),
              modifier = Modifier.weight(1f)
            )
          }

          // Elevation
          AquaSectionHeader(
            title = "Elevation",
            trailingLabel = String.format(Locale.US, "%.1f kPa", calculatedAtmPressureKpa),
            trailingColor = StarphireCyan,
            infoTitle = "Why Elevation Matters",
            infoMessage = "Air pressure is lower at higher altitudes (e.g. 1,700 m vs sea level 0 m).\n\nSetting your approximate elevation improves the starting estimate before your first scale check-in."
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically
          ) {
            OutlinedTextField(
              value = elevationText,
              onValueChange = { elevationText = it },
              label = { Text("Altitude") },
              placeholder = { Text("0") },
              suffix = { AquaUnitSuffix("m") },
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
              Text("0 m", style = AquaTextStyles.monoCaption)
            }

            FilledTonalButton(
              onClick = { elevationText = "1700" },
              shape = RoundedCornerShape(Radius.md),
              colors = ButtonDefaults.filledTonalButtonColors(
                containerColor = GlassWell,
                contentColor = StarphireCyan
              )
            ) {
              Text("1700 m", style = AquaTextStyles.monoCaption)
            }
          }
          if (validation.elevationErrorMessage != null) {
            Text(text = validation.elevationErrorMessage, style = AquaTextStyles.caption, color = DropCheckerCoral)
          }

          // Alerts & Shop Days
          AquaSectionHeader(
            title = "Alerts & Refill Shop",
            infoTitle = "Safety Alerts & Shop Days",
            infoMessage = "• Safety Floor (%): Reserve level where you should refill before end-of-tank dump risk.\n\n" +
              "• Alert Lead (days): How many days before the floor you want a warning.\n\n" +
              "• Shop Open Days: Shifts refill alerts ahead of closed days (like weekends)."
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
          ) {
            OutlinedTextField(
              value = dangerThresholdText,
              onValueChange = { dangerThresholdText = it },
              label = { Text("Safety Floor") },
              placeholder = { Text("10") },
              suffix = { AquaUnitSuffix("%") },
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
              label = { Text("Alert Lead") },
              placeholder = { Text("5") },
              suffix = { AquaUnitSuffix("d") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
              singleLine = true,
              isError = leadTimeDaysText.isNotBlank() && !validation.isLeadValid,
              shape = RoundedCornerShape(Radius.md),
              colors = aquaTextFieldColors(DropCheckerAmber),
              modifier = Modifier.weight(1f)
            )
          }
          if (validation.dangerOrLeadErrorMessage != null) {
            Text(text = validation.dangerOrLeadErrorMessage, style = AquaTextStyles.caption, color = DropCheckerCoral)
          }

          Text(
            text = "SHOP OPEN DAYS",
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

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
          ) {
            OutlinedTextField(
              value = shopNameText,
              onValueChange = { shopNameText = it },
              label = { Text("Refill Shop") },
              placeholder = { Text("Optional") },
              singleLine = true,
              shape = RoundedCornerShape(Radius.md),
              colors = aquaTextFieldColors(DropCheckerAmber),
              modifier = Modifier.weight(1.3f)
            )
            OutlinedTextField(
              value = refillCostText,
              onValueChange = { refillCostText = it },
              label = { Text("Cost") },
              placeholder = { Text("150") },
              keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
              singleLine = true,
              isError = !validation.isCostValid,
              shape = RoundedCornerShape(Radius.md),
              colors = aquaTextFieldColors(StarphireCyan),
              modifier = Modifier.weight(1f)
            )
          }
          if (validation.costErrorMessage != null) {
            Text(text = validation.costErrorMessage, style = AquaTextStyles.caption, color = DropCheckerCoral)
          }
        }
      }

      // Compact Reconnect Checklist (only on active New Refill)
      if (!isEditSettingsMode && !isAddBottleMode && currentConfig != null && bottleStatus == BottleStatus.ACTIVE) {
        GlassInsetWell(
          modifier = Modifier.fillMaxWidth(),
          borderColor = StarphireCyan.copy(alpha = AlphaTokens.rimSoft),
          contentPadding = PaddingValues(Spacing.md)
        ) {
          Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
            Text(text = "RECONNECT CHECK", style = AquaTextStyles.monoMicro, color = StarphireCyan)
            ChecklistRow("Fresh washer seated", checkWasher) { checkWasher = it }
            ChecklistRow("Regulator nut tight", checkNutTight) { checkNutTight = it }
            ChecklistRow("Soap leak test clear", checkSoapTest) { checkSoapTest = it }
          }
        }
      }

      Spacer(modifier = Modifier.height(Spacing.xs))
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
        val cleanName = cylinderNameText.trim().ifBlank { "Main Tank" }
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
        modifier = Modifier.weight(1.4f),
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
            isAddBottleMode -> "Add"
            isEditSettingsMode -> "Save"
            bottleStatus == BottleStatus.READY -> "Save"
            else -> "Start Tracking"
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

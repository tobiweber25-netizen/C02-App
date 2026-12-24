package com.aquarium.co2tracker.ui.dialogs

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import com.aquarium.co2tracker.domain.Co2InputValidator
import com.aquarium.co2tracker.domain.Co2PhysicsEngine
import com.aquarium.co2tracker.domain.CylinderProjection
import com.aquarium.co2tracker.ui.components.*
import com.aquarium.co2tracker.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ScaleCheckInDialog(
  projection: CylinderProjection,
  onDismiss: () -> Unit,
  onConfirm: (scaleWeightGrams: Double) -> Unit
) {
  val hasRegulator = projection.config.includeRegulatorWeight
  val emptyBase = projection.config.effectiveTareWeightGrams
  val bareTare = projection.config.tareWeightGrams
  val regulatorWeight = projection.config.regulatorWeightGrams
  val fullGross = projection.config.fullGrossWeightGrams
  val estimatedGross = emptyBase + projection.remainingCo2Grams
  var weightText by remember { mutableStateOf("") }

  val validation = Co2InputValidator.validateScaleCheckInInput(
    weightText = weightText,
    effectiveTareGrams = emptyBase,
    fullGrossGrams = fullGross,
    includeRegulatorWeight = hasRegulator
  )
  val inputWeight = validation.weightGrams
  val isValid = validation.isValid

  val preview = remember(projection, inputWeight, isValid) {
    if (isValid && inputWeight != null) {
      Co2PhysicsEngine.previewScaleCheckIn(
        projection = projection,
        measuredScaleWeightGrams = inputWeight
      )
    } else {
      null
    }
  }

  val dateFormatter = remember { SimpleDateFormat("dd MMM", Locale.getDefault()) }

  AquaModalSheet(
    title = "Scale Check-In",
    iconType = AquaIconType.SCALE_BALANCE,
    accentColor = DropCheckerOptimal,
    onDismiss = onDismiss
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f, fill = false)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
      val modeAccent = if (hasRegulator) DropCheckerOptimal else StarphireCyan
      val scaleInfoMessage = if (hasRegulator) {
        String.format(
          Locale.US,
          "Weigh the bottle with the regulator still attached.\n\nEmpty bottle (%,d g) + regulator (%,d g) = %,d g empty base.\nFull weight: %,d g.",
          bareTare.roundToInt(),
          regulatorWeight.roundToInt(),
          emptyBase.roundToInt(),
          fullGross.roundToInt()
        )
      } else {
        String.format(
          Locale.US,
          "Weigh the bare bottle without the regulator attached.\n\nEmpty bottle: %,d g.\nFull weight: %,d g.",
          emptyBase.roundToInt(),
          fullGross.roundToInt()
        )
      }

      GlassInsetWell(
        modifier = Modifier.fillMaxWidth(),
        borderColor = modeAccent.copy(alpha = AlphaTokens.rimSoft),
        contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.xs)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(
            text = if (hasRegulator) "WITH REGULATOR" else "BARE BOTTLE",
            style = AquaTextStyles.monoMicro,
            color = modeAccent
          )
          AquaInfoButton(
            title = "How to Weigh",
            message = scaleInfoMessage,
            accentColor = modeAccent
          )
        }
      }

      OutlinedTextField(
        value = weightText,
        onValueChange = { weightText = it },
        label = { Text("Current Weight") },
        placeholder = { Text("~${estimatedGross.roundToInt()}") },
        suffix = { AquaUnitSuffix("g") },
        supportingText = validation.message?.let { msg ->
          {
            Text(
              text = msg,
              style = AquaTextStyles.caption,
              color = if (validation.isWarningOnly) DropCheckerAmber else DropCheckerCoral
            )
          }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        isError = weightText.isNotBlank() && !isValid,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(DropCheckerOptimal),
        modifier = Modifier.fillMaxWidth()
      )

      val previewAccent = when {
        preview?.possibleLeakDetected == true -> DropCheckerCoral
        preview?.willRecalibrateRate == true -> DropCheckerOptimal
        preview != null -> DropCheckerAmber
        else -> InkTertiary
      }

      GlassInsetWell(
        modifier = Modifier.fillMaxWidth(),
        borderColor = if (preview != null) previewAccent.copy(alpha = AlphaTokens.rimMedium) else GlassWellBorder,
        contentPadding = PaddingValues(Spacing.md)
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Text(text = "Used", style = AquaTextStyles.caption, color = InkSecondary)
            Text(
              text = if (preview != null) String.format(Locale.US, "%,d g", preview.exactConsumedGrams.roundToInt()) else "--",
              style = AquaTextStyles.monoBody,
              color = InkPrimary
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Text(text = "Remaining", style = AquaTextStyles.caption, color = InkSecondary)
            Text(
              text = if (preview != null) {
                String.format(
                  Locale.US,
                  "%,d / %,d g",
                  preview.remainingAfterGrams.roundToInt(),
                  projection.config.initialNetCo2Grams.roundToInt()
                )
              } else {
                "--"
              },
              style = AquaTextStyles.monoBody,
              color = if (preview != null) previewAccent else InkSecondary
            )
          }

          if (preview != null && projection.hasActiveBurn && preview.remainingAfterGrams > 0.5) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Text(text = "Empty Est.", style = AquaTextStyles.caption, color = InkSecondary)
              Text(
                text = dateFormatter.format(Date(preview.projectedEmptyMillis)),
                style = AquaTextStyles.monoBody,
                color = InkPrimary
              )
            }
          }

          if (preview?.possibleLeakDetected == true) {
            Spacer(modifier = Modifier.height(Spacing.xxs))
            Text(
              text = "High gas loss — check for leaks",
              style = AquaTextStyles.caption,
              color = DropCheckerCoral
            )
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(Spacing.lg))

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
        onClick = {
          if (isValid && inputWeight != null) onConfirm(inputWeight)
        },
        enabled = isValid,
        modifier = Modifier.weight(1.4f),
        shape = RoundedCornerShape(Radius.md),
        colors = ButtonDefaults.buttonColors(
          containerColor = DropCheckerOptimal,
          contentColor = OnPearlEmerald,
          disabledContainerColor = GlassWell,
          disabledContentColor = InkTertiary
        )
      ) {
        Text(
          text = if (preview?.willRecalibrateRate == true) "Calibrate" else "Save",
          style = AquaTextStyles.bodySm,
          fontWeight = FontWeight.Bold
        )
      }
    }
  }
}

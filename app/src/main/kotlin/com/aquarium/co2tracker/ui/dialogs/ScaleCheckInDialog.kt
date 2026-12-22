package com.aquarium.co2tracker.ui.dialogs

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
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

  val dateFormatter = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }

  val subtitleText = if (hasRegulator) {
    "Weigh bottle + gas + regulator together to snap remaining CO2 and calibrate your burn rate."
  } else {
    "Weigh the bare bottle + gas only (no regulator) to snap remaining CO2 and calibrate your burn rate."
  }

  AquaModalSheet(
    title = "Scale Check-In Calibration",
    subtitle = subtitleText,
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
      GlassInsetWell(
        modifier = Modifier.fillMaxWidth(),
        borderColor = modeAccent.copy(alpha = AlphaTokens.rimMedium),
        contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm)
      ) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
          Text(
            text = if (hasRegulator) "WEIGH WITH REGULATOR ATTACHED" else "WEIGH BARE BOTTLE (NO REGULATOR)",
            style = AquaTextStyles.monoMicro,
            color = modeAccent
          )
          Text(
            text = if (hasRegulator) {
              String.format(
                Locale.US,
                "Empty bottle %,dg + Regulator %,dg = %,dg empty base • Full: %,dg",
                bareTare.roundToInt(),
                regulatorWeight.roundToInt(),
                emptyBase.roundToInt(),
                fullGross.roundToInt()
              )
            } else {
              String.format(
                Locale.US,
                "Empty bottle tare: %,dg • Full gross: %,dg",
                emptyBase.roundToInt(),
                fullGross.roundToInt()
              )
            },
            style = AquaTextStyles.caption,
            color = InkSecondary
          )
        }
      }

      OutlinedTextField(
        value = weightText,
        onValueChange = { weightText = it },
        label = {
          Text(
            if (hasRegulator) {
              "Current Scale Weight (g) — Bottle + Gas + Regulator"
            } else {
              "Current Scale Weight (g) — Bottle + Gas Only"
            }
          )
        },
        placeholder = { Text("Estimated ~${estimatedGross.roundToInt()}g") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        isError = weightText.isNotBlank() && !isValid,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(DropCheckerOptimal),
        modifier = Modifier.fillMaxWidth()
      )

      if (validation.message != null) {
        val messageColor = when {
          validation.isWarningOnly -> DropCheckerAmber
          else -> DropCheckerCoral
        }
        Text(
          text = validation.message,
          style = AquaTextStyles.caption,
          color = messageColor
        )
      }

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
          Text(
            text = when {
              preview == null -> "ENTER SCALE READING TO PREVIEW"
              preview.possibleLeakDetected -> "CALIBRATION + POSSIBLE LEAK WARNING"
              preview.willRecalibrateRate -> "BURN RATE CALIBRATION LOCK"
              else -> "REMAINING WEIGHT SNAP ONLY"
            },
            style = AquaTextStyles.monoMicro,
            color = previewAccent
          )

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Text(text = "Total CO2 Consumed", style = AquaTextStyles.caption, color = InkSecondary)
            Text(
              text = String.format(Locale.US, "%,dg", (preview?.exactConsumedGrams ?: 0.0).roundToInt()),
              style = AquaTextStyles.monoBody,
              color = InkPrimary
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Text(text = "Snap Remaining Net CO2", style = AquaTextStyles.caption, color = InkSecondary)
            Text(
              text = String.format(
                Locale.US,
                "%,dg / %,dg",
                (preview?.remainingAfterGrams ?: 0.0).roundToInt(),
                projection.config.initialNetCo2Grams.roundToInt()
              ),
              style = AquaTextStyles.monoBody,
              color = if (preview != null) previewAccent else InkSecondary
            )
          }

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
          ) {
            Text(text = "Resulting Mass / Bubble", style = AquaTextStyles.caption, color = InkSecondary)
            Text(
              text = String.format(
                Locale.US,
                "%.5fg",
                preview?.resultingGramsPerBubble ?: projection.activeGramsPerBubble
              ),
              style = AquaTextStyles.monoCaption,
              color = if (preview?.willRecalibrateRate == true) PearlEmerald else InkTertiary
            )
          }

          if (preview != null && projection.hasActiveBurn && preview.remainingAfterGrams > 0.5) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.SpaceBetween
            ) {
              Text(text = "Updated Empty Est. (0g)", style = AquaTextStyles.caption, color = InkSecondary)
              Text(
                text = dateFormatter.format(Date(preview.projectedEmptyMillis)),
                style = AquaTextStyles.monoCaption,
                color = InkPrimary
              )
            }
          }

          if (preview != null) {
            Spacer(modifier = Modifier.height(Spacing.xxs))
            Text(
              text = if (preview.possibleLeakDetected) {
                "Warning: CO2 drop is much faster than normal for your BPS & pressure—check for slow leaks."
              } else {
                preview.feedbackMessage
              },
              style = AquaTextStyles.caption,
              color = if (preview.possibleLeakDetected) DropCheckerCoral else InkSecondary
            )
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(Spacing.xl))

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
          text = if (preview?.willRecalibrateRate == true) "Calibrate & Lock" else "Save Weight",
          style = AquaTextStyles.bodySm,
          fontWeight = FontWeight.Bold
        )
      }
    }
  }
}

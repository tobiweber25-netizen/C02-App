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
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun ScheduleUpdateDialog(
  projection: CylinderProjection,
  onDismiss: () -> Unit,
  onConfirm: (startMin: Int, endMin: Int) -> Unit
) {
  val curStartH = projection.currentStartMinutes / 60
  val curStartM = projection.currentStartMinutes % 60
  val curEndH = projection.currentEndMinutes / 60
  val curEndM = projection.currentEndMinutes % 60

  var startHourText by remember { mutableStateOf(String.format(Locale.US, "%02d", curStartH)) }
  var startMinText by remember { mutableStateOf(String.format(Locale.US, "%02d", curStartM)) }
  var endHourText by remember { mutableStateOf(String.format(Locale.US, "%02d", curEndH)) }
  var endMinText by remember { mutableStateOf(String.format(Locale.US, "%02d", curEndM)) }

  val validation = Co2InputValidator.validateScheduleInput(
    startHourText = startHourText,
    startMinText = startMinText,
    endHourText = endHourText,
    endMinText = endMinText,
    fallbackStartMinutes = projection.currentStartMinutes,
    fallbackEndMinutes = projection.currentEndMinutes
  )
  val isTimeValid = validation.isValid
  val startTotalMinutes = validation.startTotalMinutes
  val endTotalMinutes = validation.endTotalMinutes
  val previewActiveHours = Co2PhysicsEngine.calculateActiveSolenoidHoursPerDay(startTotalMinutes, endTotalMinutes)
  val whatIf = remember(projection, startTotalMinutes, endTotalMinutes) {
    Co2PhysicsEngine.previewWhatIfChange(
      projection = projection,
      newStartMinutes = startTotalMinutes,
      newEndMinutes = endTotalMinutes
    )
  }
  val previewDailyBurn = whatIf.newDailyBurnGrams
  val dateFormatter = remember { SimpleDateFormat("dd MMM yyyy", Locale.getDefault()) }

  AquaModalSheet(
    title = "Solenoid Photoperiod",
    subtitle = "Past gas consumption is banked. Future depletion updates with the new daily window.",
    iconType = AquaIconType.PHOTOPERIOD_ARC,
    accentColor = StarphireCyan,
    onDismiss = onDismiss
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f, fill = false)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
      Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
          text = "SOLENOID ON TIME (24H)",
          style = AquaTextStyles.monoMicro,
          color = InkTertiary
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
          verticalAlignment = Alignment.CenterVertically
        ) {
          OutlinedTextField(
            value = startHourText,
            onValueChange = { if (it.length <= 2) startHourText = it },
            label = { Text("Hour (0-23)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            isError = validation.isStartHourError,
            shape = RoundedCornerShape(Radius.md),
            colors = aquaTextFieldColors(StarphireCyan),
            modifier = Modifier.weight(1f)
          )
          Text(text = ":", style = AquaTextStyles.displayNumber, color = InkSecondary)
          OutlinedTextField(
            value = startMinText,
            onValueChange = { if (it.length <= 2) startMinText = it },
            label = { Text("Min (0-59)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            isError = validation.isStartMinuteError,
            shape = RoundedCornerShape(Radius.md),
            colors = aquaTextFieldColors(StarphireCyan),
            modifier = Modifier.weight(1f)
          )
        }
      }

      Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Text(
          text = "SOLENOID OFF TIME (24H)",
          style = AquaTextStyles.monoMicro,
          color = InkTertiary
        )
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
          verticalAlignment = Alignment.CenterVertically
        ) {
          OutlinedTextField(
            value = endHourText,
            onValueChange = { if (it.length <= 2) endHourText = it },
            label = { Text("Hour (0-23)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            isError = validation.isEndHourError,
            shape = RoundedCornerShape(Radius.md),
            colors = aquaTextFieldColors(StarphireCyan),
            modifier = Modifier.weight(1f)
          )
          Text(text = ":", style = AquaTextStyles.displayNumber, color = InkSecondary)
          OutlinedTextField(
            value = endMinText,
            onValueChange = { if (it.length <= 2) endMinText = it },
            label = { Text("Min (0-59)") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            singleLine = true,
            isError = validation.isEndMinuteError,
            shape = RoundedCornerShape(Radius.md),
            colors = aquaTextFieldColors(StarphireCyan),
            modifier = Modifier.weight(1f)
          )
        }
      }

      if (validation.errorMessage != null) {
        Text(
          text = validation.errorMessage,
          style = AquaTextStyles.caption,
          color = DropCheckerCoral
        )
      }

      // Live 24-Hour Photoperiod Visual Preview
      GlassInsetWell(
        modifier = Modifier.fillMaxWidth(),
        borderColor = StarphireCyan.copy(alpha = AlphaTokens.rimSoft),
        contentPadding = PaddingValues(Spacing.md)
      ) {
        Column(modifier = Modifier.fillMaxWidth()) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Text(
              text = String.format(Locale.US, "%.2f hrs / day", previewActiveHours),
              style = AquaTextStyles.monoBody,
              fontWeight = FontWeight.SemiBold,
              color = StarphireCyan
            )
            Text(
              text = String.format(Locale.US, "Burn %.2f g/day", previewDailyBurn),
              style = AquaTextStyles.monoCaption,
              color = InkSecondary
            )
          }
          Spacer(modifier = Modifier.height(Spacing.sm))
          PhotoperiodTimelineBar(
            startMinutes = startTotalMinutes,
            endMinutes = endTotalMinutes,
            nowMinuteOfDay = currentLocalMinuteOfDay()
          )
          if (projection.currentBps > 0.0 && !projection.isBelowDangerThreshold) {
            Spacer(modifier = Modifier.height(Spacing.sm))
            val hasDeltaBaseline = projection.hasActiveBurn || (projection.isPaused && projection.currentBps > 0.0)
            val deltaDays = whatIf.cutoffDeltaDays.roundToInt()
            val deltaTag = when {
              abs(deltaDays) == 0 -> "no change"
              deltaDays > 0 -> "+${deltaDays}d longer"
              else -> "${deltaDays}d earlier"
            }
            val deltaColor = when {
              !hasDeltaBaseline -> InkPrimary
              deltaDays < 0 -> DropCheckerAmber
              deltaDays > 0 -> DropCheckerOptimal
              else -> InkSecondary
            }
            Text(
              text = if (hasDeltaBaseline) {
                "New cutoff: ${dateFormatter.format(Date(whatIf.newCutoffMillis))} ($deltaTag)"
              } else {
                "New cutoff: ${dateFormatter.format(Date(whatIf.newCutoffMillis))}"
              },
              style = AquaTextStyles.caption,
              color = deltaColor
            )
            Text(
              text = "Estimated empty (0g): ${dateFormatter.format(Date(whatIf.newEmptyMillis))}",
              style = AquaTextStyles.caption,
              color = InkSecondary
            )
          } else if (projection.currentBps > 0.0 && projection.isBelowDangerThreshold && !projection.isEmpty) {
            Spacer(modifier = Modifier.height(Spacing.sm))
            Text(
              text = "Already below safety floor",
              style = AquaTextStyles.caption,
              color = DropCheckerCoral
            )
            Text(
              text = "Estimated empty (0g): ${dateFormatter.format(Date(whatIf.newEmptyMillis))}",
              style = AquaTextStyles.caption,
              color = InkSecondary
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
        onClick = { onConfirm(startTotalMinutes, endTotalMinutes) },
        enabled = isTimeValid,
        modifier = Modifier.weight(1.4f),
        shape = RoundedCornerShape(Radius.md),
        colors = ButtonDefaults.buttonColors(
          containerColor = StarphireCyan,
          contentColor = OnStarphireCyan,
          disabledContainerColor = GlassWell,
          disabledContentColor = InkTertiary
        )
      ) {
        Text(
          text = "Save & Recalculate",
          style = AquaTextStyles.bodySm,
          fontWeight = FontWeight.Bold
        )
      }
    }
  }
}

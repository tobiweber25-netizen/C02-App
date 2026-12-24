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
import java.util.Locale
import kotlin.math.abs

@Composable
fun DowntimeOverrideDialog(
  projection: CylinderProjection,
  onDismiss: () -> Unit,
  onConfirm: (hoursDelta: Double, note: String) -> Unit
) {
  var isOffTime by remember { mutableStateOf(true) }
  var hoursText by remember { mutableStateOf("") }
  var noteText by remember { mutableStateOf("") }

  // Convert positive duration + direction toggle into signed delta for the validator
  val rawMagnitude = Co2PhysicsEngine.parseDecimalInput(hoursText)
  val signedInput = when {
    hoursText.isBlank() -> ""
    rawMagnitude != null && rawMagnitude > 0.0 -> {
      val signed = if (isOffTime) -abs(rawMagnitude) else abs(rawMagnitude)
      signed.toString()
    }
    else -> hoursText
  }
  val validation = Co2InputValidator.validateDowntimeInput(signedInput)
  val hoursDelta = validation.hoursDelta?.takeIf { validation.isValid } ?: 0.0
  val isHoursValid = validation.isValid && (rawMagnitude == null || rawMagnitude > 0.0)
  val gramEquivalent = hoursDelta * projection.hourlyBurnRateGrams

  AquaModalSheet(
    title = "Runtime Adjustment",
    iconType = AquaIconType.DOWNTIME_PAUSE,
    accentColor = DropCheckerAmber,
    onDismiss = onDismiss
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f, fill = false)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
      // Unambiguous direction toggle: CO2 Off (-) vs Extra On (+)
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
      ) {
        FilterChip(
          selected = isOffTime,
          onClick = { isOffTime = true },
          label = { Text("CO2 Off (-)", style = AquaTextStyles.caption) },
          colors = aquaChipColors(DropCheckerAmber),
          modifier = Modifier.weight(1f)
        )
        FilterChip(
          selected = !isOffTime,
          onClick = { isOffTime = false },
          label = { Text("Extra On (+)", style = AquaTextStyles.caption) },
          colors = aquaChipColors(StarphireCyan),
          modifier = Modifier.weight(1f)
        )
      }

      // Quick Presets
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
      ) {
        listOf("2" to "2 h", "4" to "4 h", "8" to "8 h").forEach { (value, label) ->
          FilledTonalButton(
            onClick = { hoursText = value },
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(Radius.md),
            colors = ButtonDefaults.filledTonalButtonColors(
              containerColor = GlassWell,
              contentColor = DropCheckerAmber
            )
          ) {
            Text(text = label, style = AquaTextStyles.monoBody, fontWeight = FontWeight.SemiBold)
          }
        }
      }

      OutlinedTextField(
        value = hoursText,
        onValueChange = { hoursText = it },
        label = { Text("Duration") },
        placeholder = { Text("2.0") },
        suffix = { AquaUnitSuffix("hrs") },
        supportingText = if (hoursText.isNotBlank() && !isHoursValid) {
          {
            Text(
              text = validation.errorMessage ?: "Enter hours greater than 0",
              style = AquaTextStyles.caption,
              color = DropCheckerCoral
            )
          }
        } else {
          null
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        isError = hoursText.isNotBlank() && !isHoursValid,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(DropCheckerAmber),
        modifier = Modifier.fillMaxWidth()
      )

      OutlinedTextField(
        value = noteText,
        onValueChange = { noteText = it },
        label = { Text("Note") },
        placeholder = { Text("Optional (e.g. outage, trim)") },
        singleLine = true,
        shape = RoundedCornerShape(Radius.md),
        colors = aquaTextFieldColors(DropCheckerAmber),
        modifier = Modifier.fillMaxWidth()
      )

      GlassInsetWell(
        modifier = Modifier.fillMaxWidth(),
        borderColor = DropCheckerAmber.copy(alpha = AlphaTokens.rimSoft),
        contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Text(
            text = if (isOffTime) "CO2 SAVED" else "EXTRA CO2",
            style = AquaTextStyles.monoMicro,
            color = InkTertiary
          )
          Text(
            text = if (isHoursValid) {
              String.format(Locale.US, "%+.1f h · %.1f g", hoursDelta, abs(gramEquivalent))
            } else {
              "--"
            },
            style = AquaTextStyles.monoBody,
            fontWeight = FontWeight.SemiBold,
            color = if (isHoursValid) DropCheckerAmber else InkTertiary
          )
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
          val h = validation.hoursDelta
          if (isHoursValid && h != null) onConfirm(h, noteText.trim())
        },
        enabled = isHoursValid,
        modifier = Modifier.weight(1.4f),
        shape = RoundedCornerShape(Radius.md),
        colors = ButtonDefaults.buttonColors(
          containerColor = DropCheckerAmber,
          contentColor = OnDropCheckerWarning,
          disabledContainerColor = GlassWell,
          disabledContentColor = InkTertiary
        )
      ) {
        Text(
          text = "Apply",
          style = AquaTextStyles.bodySm,
          fontWeight = FontWeight.Bold
        )
      }
    }
  }
}

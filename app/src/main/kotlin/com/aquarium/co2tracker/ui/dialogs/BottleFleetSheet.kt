package com.aquarium.co2tracker.ui.dialogs

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.Co2DisplayFormat
import com.aquarium.co2tracker.domain.CylinderProjection
import com.aquarium.co2tracker.ui.components.*
import com.aquarium.co2tracker.ui.theme.*
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun BottleFleetSheet(
  allCylinders: List<CylinderProjection>,
  activeProjection: CylinderProjection?,
  onDismiss: () -> Unit,
  onSelectCylinder: (Long) -> Unit,
  onSwapInSpare: (spareId: Long, carryCalibration: Boolean) -> Unit,
  onMarkSpareRefilled: (Long) -> Unit,
  onDeleteCylinder: (Long) -> Unit,
  onAddNewBottle: () -> Unit,
  onActivateReady: (Long) -> Unit = {},
  onEditCylinder: (Long) -> Unit = {}
) {
  val outgoingActive = when {
    activeProjection?.config?.bottleStatus == BottleStatus.ACTIVE -> activeProjection
    else -> allCylinders.singleOrNull { it.config.bottleStatus == BottleStatus.ACTIVE }
  }
  val canCarryCalibration = outgoingActive?.isScaleCalibrated == true && !outgoingActive.possibleLeakDetected
  var carryCalibrationOnSwap by remember(outgoingActive?.config?.id, canCarryCalibration) {
    mutableStateOf(canCarryCalibration)
  }
  var bottleToDelete by remember { mutableStateOf<CylinderProjection?>(null) }

  if (bottleToDelete != null) {
    val target = bottleToDelete!!
    AlertDialog(
      onDismissRequest = { bottleToDelete = null },
      shape = RoundedCornerShape(Radius.xl),
      title = { Text("Delete Cylinder?", style = AquaTextStyles.cardTitle, color = InkPrimary) },
      text = {
        Text(
          text = "Delete '${target.config.cylinderName}' and its history?",
          style = AquaTextStyles.bodySm,
          color = InkSecondary
        )
      },
      confirmButton = {
        Button(
          onClick = {
            onDeleteCylinder(target.config.id)
            bottleToDelete = null
          },
          shape = RoundedCornerShape(Radius.md),
          colors = ButtonDefaults.buttonColors(containerColor = DropCheckerCoral, contentColor = OnDropCheckerCritical)
        ) {
          Text("Delete", fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(onClick = { bottleToDelete = null }) {
          Text("Cancel", color = InkSecondary)
        }
      },
      containerColor = GlassSurfaceElevated
    )
  }

  val hasSpareReady = allCylinders.any { it.config.bottleStatus == BottleStatus.SPARE_FULL }

  AquaModalSheet(
    title = "Cylinders",
    iconType = AquaIconType.CYLINDER_REFILL,
    accentColor = PearlEmerald,
    onDismiss = onDismiss
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f, fill = false)
        .verticalScroll(rememberScrollState()),
      verticalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
      if (hasSpareReady && canCarryCalibration) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically
        ) {
          Checkbox(
            checked = carryCalibrationOnSwap,
            onCheckedChange = { carryCalibrationOnSwap = it },
            colors = CheckboxDefaults.colors(
              checkedColor = PearlEmerald,
              checkmarkColor = OnPearlEmerald,
              uncheckedColor = StarphireRimBright
            )
          )
          Text(
            text = "Keep calibration on swap",
            style = AquaTextStyles.caption,
            color = InkPrimary
          )
        }
      }

      allCylinders.forEach { item ->
        val isCurrent = activeProjection?.config?.id == item.config.id
        val statusAccent = when (item.config.bottleStatus) {
          BottleStatus.ACTIVE -> if (item.isBelowDangerThreshold) DropCheckerCoral else PearlEmerald
          BottleStatus.READY -> StarphireCyan
          BottleStatus.SPARE_FULL -> StarphireCyan
          BottleStatus.NEEDS_REFILL -> DropCheckerAmber
        }

        RimlessGlassSurface(
          modifier = Modifier.fillMaxWidth(),
          cornerRadius = Radius.md,
          accentRim = if (isCurrent) PearlEmerald else statusAccent,
          onClick = { onSelectCylinder(item.config.id) },
          contentPadding = PaddingValues(Spacing.md)
        ) {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = item.config.cylinderName,
                style = AquaTextStyles.bodySm,
                fontWeight = FontWeight.SemiBold,
                color = InkPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
              )
              Spacer(modifier = Modifier.height(Spacing.xxs))
              Text(
                text = String.format(
                  Locale.US,
                  "%,d / %,d g · %s%%",
                  item.remainingCo2Grams.roundToInt(),
                  item.config.initialNetCo2Grams.roundToInt(),
                  Co2DisplayFormat.formatRemainingPercent(item)
                ),
                style = AquaTextStyles.monoCaption,
                color = InkSecondary
              )
            }
            AquaStatusPill(
              label = when (item.config.bottleStatus) {
                BottleStatus.ACTIVE -> "ACTIVE"
                BottleStatus.READY -> "NOT ACTIVE"
                BottleStatus.SPARE_FULL -> "SPARE"
                BottleStatus.NEEDS_REFILL -> "REFILL"
              },
              accentColor = statusAccent,
              showPulseDot = item.config.bottleStatus == BottleStatus.ACTIVE
            )
          }

          Spacer(modifier = Modifier.height(Spacing.sm))

          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
          ) {
            when (item.config.bottleStatus) {
              BottleStatus.READY -> {
                Button(
                  onClick = { onActivateReady(item.config.id) },
                  modifier = Modifier.weight(1f),
                  shape = RoundedCornerShape(Radius.sm),
                  contentPadding = PaddingValues(vertical = Spacing.xs),
                  colors = ButtonDefaults.buttonColors(
                    containerColor = PearlEmerald,
                    contentColor = OnPearlEmerald
                  )
                ) {
                  Text("Activate", style = AquaTextStyles.caption, fontWeight = FontWeight.Bold)
                }
              }
              BottleStatus.SPARE_FULL -> {
                Button(
                  onClick = { onSwapInSpare(item.config.id, carryCalibrationOnSwap) },
                  modifier = Modifier.weight(1f),
                  shape = RoundedCornerShape(Radius.sm),
                  contentPadding = PaddingValues(vertical = Spacing.xs),
                  colors = ButtonDefaults.buttonColors(
                    containerColor = PearlEmerald,
                    contentColor = OnPearlEmerald
                  )
                ) {
                  Text("Swap In", style = AquaTextStyles.caption, fontWeight = FontWeight.Bold)
                }
              }
              BottleStatus.NEEDS_REFILL -> {
                OutlinedButton(
                  onClick = { onMarkSpareRefilled(item.config.id) },
                  modifier = Modifier.weight(1f),
                  shape = RoundedCornerShape(Radius.sm),
                  contentPadding = PaddingValues(vertical = Spacing.xs),
                  colors = ButtonDefaults.outlinedButtonColors(contentColor = StarphireCyan),
                  border = BorderStroke(StrokeTokens.hairline, StarphireCyan.copy(alpha = AlphaTokens.rimMedium))
                ) {
                  Text("Mark Full", style = AquaTextStyles.caption, fontWeight = FontWeight.SemiBold)
                }
              }
              BottleStatus.ACTIVE -> {
                if (!isCurrent) {
                  OutlinedButton(
                    onClick = { onSelectCylinder(item.config.id) },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(Radius.sm),
                    contentPadding = PaddingValues(vertical = Spacing.xs),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = PearlEmerald),
                    border = BorderStroke(StrokeTokens.hairline, PearlEmerald.copy(alpha = AlphaTokens.rimSoft))
                  ) {
                    Text("View", style = AquaTextStyles.caption, fontWeight = FontWeight.SemiBold)
                  }
                }
              }
            }

            val hasPrimaryAction = item.config.bottleStatus != BottleStatus.ACTIVE || !isCurrent
            OutlinedButton(
              onClick = { onEditCylinder(item.config.id) },
              modifier = if (hasPrimaryAction) Modifier else Modifier.weight(1f),
              shape = RoundedCornerShape(Radius.sm),
              contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.xs),
              colors = ButtonDefaults.outlinedButtonColors(contentColor = StarphireCyan),
              border = BorderStroke(StrokeTokens.hairline, StarphireCyan.copy(alpha = AlphaTokens.rimSoft))
            ) {
              Text("Edit", style = AquaTextStyles.caption, maxLines = 1)
            }

            OutlinedButton(
              onClick = { bottleToDelete = item },
              modifier = if (hasPrimaryAction) Modifier else Modifier.weight(1f),
              shape = RoundedCornerShape(Radius.sm),
              contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.xs),
              colors = ButtonDefaults.outlinedButtonColors(contentColor = DropCheckerCoral),
              border = BorderStroke(StrokeTokens.hairline, DropCheckerCoral.copy(alpha = AlphaTokens.rimSoft))
            ) {
              Text("Delete", style = AquaTextStyles.caption, maxLines = 1)
            }
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(Spacing.md))

    Button(
      onClick = onAddNewBottle,
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(Radius.md),
      colors = ButtonDefaults.buttonColors(
        containerColor = PearlEmerald,
        contentColor = OnPearlEmerald
      )
    ) {
      Text(
        text = "+ Add Cylinder",
        style = AquaTextStyles.bodySm,
        fontWeight = FontWeight.Bold
      )
    }
  }
}

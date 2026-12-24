package com.aquarium.co2tracker.ui.dialogs

import android.os.SystemClock
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import com.aquarium.co2tracker.domain.Co2DisplayFormat
import com.aquarium.co2tracker.domain.Co2InputValidator
import com.aquarium.co2tracker.domain.Co2PhysicsEngine
import com.aquarium.co2tracker.domain.CylinderProjection
import com.aquarium.co2tracker.domain.DropCheckerStatus
import com.aquarium.co2tracker.domain.FluidType
import com.aquarium.co2tracker.ui.components.*
import com.aquarium.co2tracker.ui.theme.*
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.roundToInt

private enum class BpsInputMode(val label: String) {
  MANUAL("Manual"),
  TAP_MEASURE("Tap"),
  PACE_GUIDE("Pulse")
}

@Composable
fun BpsUpdateDialog(
  projection: CylinderProjection,
  onDismiss: () -> Unit,
  onConfirm: (Double, DropCheckerStatus?) -> Unit,
  isActivationMode: Boolean = false
) {
  var bpsText by remember {
    mutableStateOf(Co2DisplayFormat.formatEditableDecimal(projection.currentBps))
  }
  var inputMode by remember { mutableStateOf(BpsInputMode.MANUAL) }
  var tapTimestamps by remember { mutableStateOf<List<Long>>(emptyList()) }
  var selectedDropChecker by remember { mutableStateOf<DropCheckerStatus?>(null) }
  var pacePulseOn by remember { mutableStateOf(false) }
  var pulseTriggerId by remember { mutableIntStateOf(0) }

  val haptic = LocalHapticFeedback.current
  val validation = Co2InputValidator.validateBpsInput(bpsText)
  val currentBps = validation.bps?.takeIf { validation.isValid } ?: projection.currentBps
  val tapResult = remember(tapTimestamps) {
    Co2PhysicsEngine.calculateBpsFromTapTimestamps(tapTimestamps)
  }

  val whatIf = remember(projection, currentBps) {
    Co2PhysicsEngine.previewWhatIfChange(
      projection = projection,
      newBps = currentBps
    )
  }
  val isValid = validation.isValid
  val dateFormatter = remember { SimpleDateFormat("dd MMM", Locale.getDefault()) }

  // Clear pulse highlight immediately when leaving Pulse mode or out of range
  LaunchedEffect(inputMode, isValid, currentBps) {
    if (inputMode != BpsInputMode.PACE_GUIDE || !isValid || currentBps < 0.1 || currentBps > 8.0) {
      pacePulseOn = false
    }
  }

  // Triggered directly on exact zero-drift bubble emissions so Pulse & glass tube stay 100% locked
  LaunchedEffect(pulseTriggerId) {
    if (pulseTriggerId > 0 && inputMode == BpsInputMode.PACE_GUIDE && isValid && currentBps in 0.1..8.0) {
      pacePulseOn = true
      haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
      val flashMs = (1000.0 / currentBps / 3.0).toLong().coerceIn(45L, 160L)
      delay(flashMs)
      pacePulseOn = false
    }
  }

  AquaModalSheet(
    title = if (isActivationMode) "Activate Cylinder" else "Bubble Rate",
    iconType = AquaIconType.BUBBLE_VALVE,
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
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
      ) {
        BpsInputMode.entries.forEach { mode ->
          FilterChip(
            selected = inputMode == mode,
            onClick = { inputMode = mode },
            label = { Text(mode.label, style = AquaTextStyles.caption, maxLines = 1, softWrap = false) },
            colors = aquaChipColors(PearlEmerald),
            modifier = Modifier.weight(1f)
          )
        }
      }

      when (inputMode) {
        BpsInputMode.MANUAL -> {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
          ) {
            listOf(-0.2, -0.1, 0.1, 0.2).forEach { delta ->
              val label = if (delta > 0) String.format(Locale.US, "+%.1f", delta) else String.format(Locale.US, "%.1f", delta)
              FilledTonalButton(
                onClick = {
                  val cur = Co2PhysicsEngine.parseDecimalInput(bpsText) ?: projection.currentBps
                  val next = (cur + delta).coerceIn(0.0, Co2InputValidator.MAX_BPS)
                  bpsText = String.format(Locale.US, "%.1f", next)
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(Radius.md),
                contentPadding = PaddingValues(vertical = Spacing.sm),
                colors = ButtonDefaults.filledTonalButtonColors(
                  containerColor = GlassWell,
                  contentColor = PearlEmerald
                )
              ) {
                Text(text = label, style = AquaTextStyles.monoBody, fontWeight = FontWeight.SemiBold)
              }
            }
          }

          OutlinedTextField(
            value = bpsText,
            onValueChange = { bpsText = it },
            label = { Text("Rate") },
            placeholder = { Text("1.5") },
            suffix = { AquaUnitSuffix("BPS") },
            supportingText = if (bpsText.isNotBlank() && validation.errorMessage != null) {
              { Text(text = validation.errorMessage, style = AquaTextStyles.caption, color = DropCheckerCoral) }
            } else {
              null
            },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            singleLine = true,
            isError = bpsText.isNotBlank() && !isValid,
            shape = RoundedCornerShape(Radius.md),
            modifier = Modifier.fillMaxWidth(),
            colors = aquaTextFieldColors(PearlEmerald)
          )
        }

        BpsInputMode.TAP_MEASURE -> {
          val tapShape = RoundedCornerShape(Radius.lg)
          Box(
            modifier = Modifier
              .fillMaxWidth()
              .clip(tapShape)
              .background(
                Brush.verticalGradient(
                  listOf(PearlEmerald.copy(alpha = AlphaTokens.mediumTint), GlassWell)
                )
              )
              .border(
                StrokeTokens.medium,
                if (tapResult?.isSteady == true) PearlEmerald else StarphireRimBright,
                tapShape
              )
              .clickable {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                val now = SystemClock.elapsedRealtime()
                val updated = (tapTimestamps + now).takeLast(14)
                tapTimestamps = updated
                Co2PhysicsEngine.calculateBpsFromTapTimestamps(updated)?.let { measured ->
                  bpsText = Co2DisplayFormat.formatBps(measured.bps)
                }
              }
              .padding(vertical = Spacing.xl, horizontal = Spacing.normal),
            contentAlignment = Alignment.Center
          ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
              AquaStatusPill(
                label = when {
                  tapResult == null -> "TAP EACH BUBBLE"
                  tapResult.isSteady -> "STEADY (${tapResult.tapCount})"
                  else -> "${tapResult.tapCount} TAPS"
                },
                accentColor = if (tapResult?.isSteady == true) DropCheckerOptimal else StarphireCyan,
                showPulseDot = tapResult != null
              )
              Spacer(modifier = Modifier.height(Spacing.sm))
              Text(
                text = if (tapResult != null) "${Co2DisplayFormat.formatBps(tapResult.bps)} BPS" else "Tap Here",
                style = AquaTextStyles.displayNumber,
                color = InkPrimary
              )
            }
          }

          if (tapTimestamps.isNotEmpty()) {
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.End
            ) {
              TextButton(
                onClick = {
                  tapTimestamps = emptyList()
                  bpsText = Co2DisplayFormat.formatEditableDecimal(projection.currentBps)
                }
              ) {
                Text("Reset", color = InkSecondary, style = AquaTextStyles.caption)
              }
            }
          }
        }

        BpsInputMode.PACE_GUIDE -> {
          GlassInsetWell(
            modifier = Modifier.fillMaxWidth(),
            borderColor = if (pacePulseOn) PearlEmerald else StarphireRimMid,
            contentPadding = PaddingValues(Spacing.normal)
          ) {
            Column(
              modifier = Modifier.fillMaxWidth(),
              horizontalAlignment = Alignment.CenterHorizontally
            ) {
              AquaStatusPill(
                label = if (pacePulseOn) "PULSE" else "MATCH BUBBLES",
                accentColor = if (pacePulseOn) PearlEmerald else StarphireCyan,
                showPulseDot = pacePulseOn
              )
              Spacer(modifier = Modifier.height(Spacing.sm))
              Text(
                text = "${Co2DisplayFormat.formatBps(currentBps)} BPS",
                style = AquaTextStyles.displayNumber,
                color = if (pacePulseOn) PearlEmerald else InkPrimary
              )
              Spacer(modifier = Modifier.height(Spacing.md))
              Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
              ) {
                listOf(-0.2, -0.1, 0.1, 0.2).forEach { delta ->
                  val label = if (delta > 0) String.format(Locale.US, "+%.1f", delta) else String.format(Locale.US, "%.1f", delta)
                  FilledTonalButton(
                    onClick = {
                      val cur = Co2PhysicsEngine.parseDecimalInput(bpsText) ?: projection.currentBps
                      val next = (cur + delta).coerceIn(0.1, 8.0)
                      bpsText = String.format(Locale.US, "%.1f", next)
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(Radius.md),
                    contentPadding = PaddingValues(vertical = Spacing.xs),
                    colors = ButtonDefaults.filledTonalButtonColors(
                      containerColor = GlassSurfaceElevated,
                      contentColor = PearlEmerald
                    )
                  ) {
                    Text(text = label, style = AquaTextStyles.monoCaption)
                  }
                }
              }
            }
          }
        }
      }

      // Live Bubble Counter + Runway Preview
      GlassInsetWell(
        modifier = Modifier.fillMaxWidth(),
        borderColor = PearlEmerald.copy(alpha = AlphaTokens.rimSoft),
        contentPadding = PaddingValues(Spacing.md)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(Spacing.normal)
        ) {
          LiveBubbleCounterTube(
            bps = currentBps,
            fluidType = projection.config.fluidType,
            onBubbleEmitted = {
              if (inputMode == BpsInputMode.PACE_GUIDE && isValid && currentBps in 0.1..8.0) {
                pulseTriggerId++
              }
            }
          )

          Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
            if (!isValid) {
              Text(
                text = "0 – 50 BPS",
                style = AquaTextStyles.caption,
                color = DropCheckerCoral
              )
            } else {
              Text(
                text = String.format(Locale.US, "%.2f g/day", whatIf.newDailyBurnGrams),
                style = AquaTextStyles.monoLarge,
                color = PearlEmerald
              )
              if (currentBps > 0.0 && !projection.isBelowDangerThreshold) {
                val hasDeltaBaseline = projection.hasActiveBurn || (projection.isPaused && projection.currentBps > 0.0)
                val deltaDays = whatIf.cutoffDeltaDays.roundToInt()
                val deltaTag = when {
                  abs(deltaDays) == 0 -> ""
                  deltaDays > 0 -> " (+${deltaDays}d)"
                  else -> " (${deltaDays}d)"
                }
                val deltaColor = when {
                  !hasDeltaBaseline -> InkPrimary
                  deltaDays < 0 -> DropCheckerAmber
                  deltaDays > 0 -> DropCheckerOptimal
                  else -> InkSecondary
                }
                Text(
                  text = "Cutoff ${dateFormatter.format(Date(whatIf.newCutoffMillis))}${if (hasDeltaBaseline) deltaTag else ""}",
                  style = AquaTextStyles.monoCaption,
                  color = deltaColor
                )
                Text(
                  text = "Empty ${dateFormatter.format(Date(whatIf.newEmptyMillis))}",
                  style = AquaTextStyles.monoCaption,
                  color = InkSecondary
                )
              } else if (currentBps > 0.0 && projection.isBelowDangerThreshold && !projection.isEmpty) {
                Text(
                  text = "Empty ${dateFormatter.format(Date(whatIf.newEmptyMillis))}",
                  style = AquaTextStyles.monoCaption,
                  color = DropCheckerCoral
                )
              } else if (currentBps == 0.0) {
                Text(
                  text = "Paused (0 BPS)",
                  style = AquaTextStyles.caption,
                  color = StarphireCyan
                )
              }
            }
          }
        }
      }

      if (!isActivationMode) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
          Text(
            text = "DROP CHECKER",
            style = AquaTextStyles.monoMicro,
            color = InkTertiary
          )
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
          ) {
            DropCheckerStatus.entries.forEach { status ->
              val accent = when (status) {
                DropCheckerStatus.LOW_BLUE -> DropCheckerAqua
                DropCheckerStatus.OPTIMAL_GREEN -> DropCheckerOptimal
                DropCheckerStatus.HIGH_YELLOW -> DropCheckerAmber
              }
              val selected = selectedDropChecker == status
              FilterChip(
                selected = selected,
                onClick = {
                  selectedDropChecker = if (selected) null else status
                },
                label = { Text(status.shortLabel, style = AquaTextStyles.monoMicro) },
                colors = aquaChipColors(accent),
                modifier = Modifier.weight(1f)
              )
            }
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
          val v = validation.bps
          if (isValid && v != null) onConfirm(v, selectedDropChecker)
        },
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
          text = if (isActivationMode) "Activate" else "Save",
          style = AquaTextStyles.bodySm,
          fontWeight = FontWeight.Bold
        )
      }
    }
  }
}

internal class BubbleCounterStepper(
  initialAccumulator: Double = 1.0
) {
  private var emitAccumulator: Double = initialAccumulator
  val bubbles: MutableList<Float> = mutableListOf()

  /**
   * Advances simulation by [dtSeconds] at exact emission rate [bps] for [fluidType].
   * Returns how many new bubbles were emitted on this frame.
   *
   * Water vs. Mineral Oil:
   * - Emission cadence (bubbles per second) is strictly equal to [bps] for both fluids.
   * - Mineral oil is much more viscous, so bubbles rise slower (~1.15s vs ~0.60s in water)
   *   and are ~1.105x wider in diameter (cube root of the 1.35x bubble volume multiplier).
   */
  fun step(dtSeconds: Double, bps: Double, fluidType: FluidType): Int {
    val dt = dtSeconds.coerceIn(0.0, 0.1)
    val riseSeconds = riseDurationSeconds(fluidType)
    val progressStep = (dt / riseSeconds).toFloat()

    var idx = bubbles.lastIndex
    while (idx >= 0) {
      val next = bubbles[idx] + progressStep
      if (next >= 1f) {
        bubbles.removeAt(idx)
      } else {
        bubbles[idx] = next
      }
      idx--
    }

    val rate = bps.takeIf { it.isFinite() && it > 0.0 }?.coerceIn(MIN_VISUAL_BPS, MAX_VISUAL_BPS) ?: 0.0
    if (rate <= 0.0) {
      emitAccumulator = 1.0
      return 0
    }

    emitAccumulator += dt * rate
    if (emitAccumulator < 1.0) return 0

    val emittedCount = emitAccumulator.toInt()
    emitAccumulator -= emittedCount
    val spawned = emittedCount.coerceAtMost(MAX_SPAWNS_PER_FRAME)

    // Place each newly emitted bubble at its exact sub-frame elapsed age for zero spacing jitter
    for (k in spawned - 1 downTo 0) {
      val subFrameAgeSec = (emitAccumulator + k) / rate
      val initialProgress = (subFrameAgeSec / riseSeconds).toFloat().coerceIn(0f, 0.98f)
      if (bubbles.size >= MAX_VISIBLE_BUBBLES) {
        bubbles.removeAt(0)
      }
      bubbles.add(initialProgress)
    }

    return emittedCount
  }

  companion object {
    const val MIN_VISUAL_BPS = 0.01
    const val MAX_VISUAL_BPS = 20.0
    const val WATER_RISE_SECONDS = 0.60
    const val MINERAL_OIL_RISE_SECONDS = 1.15
    private const val MAX_SPAWNS_PER_FRAME = 4
    private const val MAX_VISIBLE_BUBBLES = 36

    fun riseDurationSeconds(fluidType: FluidType): Double = when (fluidType) {
      FluidType.WATER -> WATER_RISE_SECONDS
      FluidType.MINERAL_OIL -> MINERAL_OIL_RISE_SECONDS
    }

    fun bubbleRadiusScale(fluidType: FluidType): Float =
      cbrt(fluidType.volumeMultiplier).toFloat()
  }
}

@Composable
private fun LiveBubbleCounterTube(
  bps: Double,
  fluidType: FluidType,
  onBubbleEmitted: () -> Unit = {}
) {
  val latestBps by rememberUpdatedState(bps)
  val latestFluid by rememberUpdatedState(fluidType)
  val latestOnEmit by rememberUpdatedState(onBubbleEmitted)
  val stepper = remember { BubbleCounterStepper() }
  var renderTick by remember { mutableLongStateOf(0L) }

  // Frame-driven exact accumulator so BPS & fluid viscosity update live with zero timing drift
  LaunchedEffect(Unit) {
    var lastNanos = 0L
    while (true) {
      withFrameNanos { now ->
        val dt = if (lastNanos == 0L) 0.0 else (now - lastNanos) / 1_000_000_000.0
        lastNanos = now
        val emitted = stepper.step(dtSeconds = dt, bps = latestBps, fluidType = latestFluid)
        if (emitted > 0) {
          latestOnEmit()
        }
        renderTick = now
      }
    }
  }

  val radiusScale = BubbleCounterStepper.bubbleRadiusScale(fluidType)
  val (fluidTopColor, fluidBottomColor) = when (fluidType) {
    FluidType.WATER -> VesselLiquidBright.copy(alpha = 0.22f) to VesselLiquidDeep.copy(alpha = 0.50f)
    FluidType.MINERAL_OIL -> VesselLiquidAmberBright.copy(alpha = 0.20f) to VesselLiquidAmberDeep.copy(alpha = 0.48f)
  }

  Canvas(
    modifier = Modifier.size(
      width = VesselTokens.miniBubbleTubeWidth,
      height = VesselTokens.miniBubbleTubeHeight
    )
  ) {
    // Read renderTick so Canvas redraws smoothly every frame
    @Suppress("UNUSED_EXPRESSION")
    renderTick

    val w = size.width
    val h = size.height
    val corner = CornerRadius(w * 0.42f, w * 0.42f)

    drawRoundRect(
      brush = Brush.verticalGradient(listOf(fluidTopColor, fluidBottomColor)),
      topLeft = Offset(w * 0.14f, h * 0.12f),
      size = Size(w * 0.72f, h * 0.78f),
      cornerRadius = corner
    )

    drawRoundRect(
      color = StarphireRimBright,
      topLeft = Offset(w * 0.12f, h * 0.08f),
      size = Size(w * 0.76f, h * 0.84f),
      cornerRadius = corner,
      style = Stroke(width = StrokeTokens.medium.toPx())
    )

    drawLine(
      color = InkPrimary.copy(alpha = 0.28f),
      start = Offset(w * 0.26f, h * 0.20f),
      end = Offset(w * 0.26f, h * 0.76f),
      strokeWidth = StrokeTokens.hairline.toPx(),
      cap = StrokeCap.Round
    )

    val activeBubbles = stepper.bubbles
    for (i in 0 until activeBubbles.size) {
      val p = activeBubbles[i]
      val y = h * 0.84f - p * (h * 0.64f)
      val r = w * 0.105f * radiusScale * (0.88f + 0.20f * p)
      val edgeFade = (p * 6f).coerceIn(0f, 1f) * ((1f - p) * 5f).coerceIn(0f, 1f)
      val alpha = (0.95f * edgeFade).coerceIn(0f, 0.95f)
      if (alpha > 0.02f) {
        drawCircle(
          color = PearlEmerald.copy(alpha = alpha * 0.55f),
          radius = r * 1.45f,
          center = Offset(w * 0.50f, y)
        )
        drawCircle(
          color = VesselBubbleHighlight.copy(alpha = alpha),
          radius = r,
          center = Offset(w * 0.50f, y)
        )
      }
    }
  }
}

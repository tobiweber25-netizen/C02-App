package com.aquarium.co2tracker.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.style.TextOverflow
import com.aquarium.co2tracker.domain.Co2DisplayFormat
import com.aquarium.co2tracker.domain.CylinderProjection
import com.aquarium.co2tracker.domain.FluidType
import com.aquarium.co2tracker.ui.theme.*
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun ActiveSettingsSummaryCard(
  projection: CylinderProjection,
  modifier: Modifier = Modifier,
  nowMinuteOfDay: Int = currentLocalMinuteOfDay(),
  onBpsClick: (() -> Unit)? = null,
  onScheduleClick: (() -> Unit)? = null,
  onScaleClick: (() -> Unit)? = null
) {
  val scheduleStr = "${formatMinuteOfDay(projection.currentStartMinutes)} – ${formatMinuteOfDay(projection.currentEndMinutes)}"
  val isInjectingNow = projection.hasActiveBurn && !projection.isEmpty && isSolenoidActiveAtMinute(
    minuteOfDay = nowMinuteOfDay,
    startMinutes = projection.currentStartMinutes,
    endMinutes = projection.currentEndMinutes
  )

  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(Spacing.sm)
  ) {
    // 1. Key Rate Pair: Bubble Rate & Daily Burn
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Min),
      horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
      TelemetryTile(
        label = "BUBBLE RATE",
        value = Co2DisplayFormat.formatBps(projection.currentBps),
        unit = "BPS",
        accentColor = PearlEmerald,
        iconType = AquaIconType.BUBBLE_VALVE,
        onClick = onBpsClick,
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight()
      )

      TelemetryTile(
        label = "DAILY BURN",
        value = String.format(Locale.US, "%.1f", projection.dailyBurnRateGrams),
        unit = "g/day",
        accentColor = StarphireCyan,
        iconType = AquaIconType.BRAND_DROPLET,
        onClick = null,
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight()
      )
    }

    // 2. Compact 24-Hour Solenoid Timer Card (Tappable)
    RimlessGlassSurface(
      modifier = Modifier.fillMaxWidth(),
      onClick = onScheduleClick,
      accentRim = if (isInjectingNow) PearlEmerald else null,
      contentPadding = PaddingValues(Spacing.md)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
          AquaIcon(
            type = AquaIconType.PHOTOPERIOD_ARC,
            tint = StarphireCyan,
            size = IconSize.sm
          )
          Text(
            text = scheduleStr,
            style = AquaTextStyles.monoLarge,
            color = InkPrimary
          )
        }

        Text(
          text = String.format(Locale.US, "%.1f h/day", projection.activeSolenoidHoursPerDay),
          style = AquaTextStyles.monoCaption,
          color = if (isInjectingNow) PearlEmerald else InkSecondary
        )
      }

      Spacer(modifier = Modifier.height(Spacing.sm))

      PhotoperiodTimelineBar(
        startMinutes = projection.currentStartMinutes,
        endMinutes = projection.currentEndMinutes,
        nowMinuteOfDay = nowMinuteOfDay
      )
    }

    // 3. Compact Single-Row Calibration & Hardware Baseline Strip (Tappable for Scale Check-In)
    val calibColor = when {
      projection.possibleLeakDetected -> DropCheckerCoral
      projection.isScaleCalibrated -> DropCheckerOptimal
      else -> DropCheckerAqua
    }
    val fluidShortName = if (projection.config.fluidType == FluidType.WATER) "Water" else "Oil"
    val hardwareSpec = "${Co2DisplayFormat.formatEditableDecimal(projection.config.workingPressureBar)} bar · $fluidShortName · ${projection.config.elevationMeters.roundToInt()} m"

    RimlessGlassSurface(
      modifier = Modifier.fillMaxWidth(),
      cornerRadius = Radius.md,
      onClick = onScaleClick,
      accentRim = calibColor,
      contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
          modifier = Modifier.weight(1f)
        ) {
          AquaIcon(
            type = AquaIconType.SCALE_BALANCE,
            tint = calibColor,
            size = IconSize.sm
          )
          Column {
            Text(
              text = when {
                projection.possibleLeakDetected -> "Possible Leak"
                projection.isScaleCalibrated -> "Calibrated"
                else -> "Estimated Rate"
              },
              style = AquaTextStyles.bodySm,
              color = if (projection.possibleLeakDetected) DropCheckerCoral else InkPrimary
            )
            Text(
              text = hardwareSpec,
              style = AquaTextStyles.monoCaption,
              color = InkTertiary
            )
          }
        }

        if (onScaleClick != null) {
          AquaIcon(
            type = AquaIconType.CHEVRON_RIGHT,
            tint = InkTertiary,
            size = IconSize.xs
          )
        }
      }
    }
  }
}

@Composable
fun PhotoperiodTimelineBar(
  startMinutes: Int,
  endMinutes: Int,
  nowMinuteOfDay: Int,
  modifier: Modifier = Modifier
) {
  val startFrac = (((startMinutes % 1440) + 1440) % 1440) / 1440f
  val endFrac = (((endMinutes % 1440) + 1440) % 1440) / 1440f
  val nowFrac = (((nowMinuteOfDay % 1440) + 1440) % 1440) / 1440f

  Column(modifier = modifier.fillMaxWidth()) {
    Canvas(
      modifier = Modifier
        .fillMaxWidth()
        .height(VesselTokens.photoperiodBarHeight)
    ) {
      val trackTop = size.height * 0.28f
      val trackHeight = StrokeTokens.timelineTrack.toPx()
      val corner = CornerRadius(trackHeight / 2f, trackHeight / 2f)

      drawRoundRect(
        color = GlassWell,
        topLeft = Offset(0f, trackTop),
        size = Size(size.width, trackHeight),
        cornerRadius = corner
      )

      listOf(0f, 0.25f, 0.5f, 0.75f, 1f).forEach { frac ->
        val x = (size.width * frac).coerceIn(StrokeTokens.hairline.toPx(), size.width - StrokeTokens.hairline.toPx())
        drawLine(
          color = StarphireRimMid,
          start = Offset(x, trackTop + trackHeight + Spacing.xs.toPx()),
          end = Offset(x, size.height),
          strokeWidth = StrokeTokens.hairline.toPx(),
          cap = StrokeCap.Round
        )
      }

      val activeBrush = Brush.horizontalGradient(
        listOf(StarphireCyan, PearlEmerald, PearlMintGlow)
      )
      when {
        startMinutes == endMinutes -> {
          drawRoundRect(
            brush = activeBrush,
            topLeft = Offset(0f, trackTop),
            size = Size(size.width, trackHeight),
            cornerRadius = corner
          )
        }
        endFrac > startFrac -> {
          val x1 = size.width * startFrac
          val width = (size.width * (endFrac - startFrac)).coerceAtLeast(trackHeight)
          drawRoundRect(
            brush = activeBrush,
            topLeft = Offset(x1, trackTop),
            size = Size(width, trackHeight),
            cornerRadius = corner
          )
        }
        else -> {
          val x1 = size.width * startFrac
          drawRoundRect(
            brush = activeBrush,
            topLeft = Offset(x1, trackTop),
            size = Size(size.width - x1, trackHeight),
            cornerRadius = corner
          )
          drawRoundRect(
            brush = activeBrush,
            topLeft = Offset(0f, trackTop),
            size = Size(size.width * endFrac, trackHeight),
            cornerRadius = corner
          )
        }
      }

      val nowX = (size.width * nowFrac).coerceIn(trackHeight, size.width - trackHeight)
      val beaconCenter = Offset(nowX, trackTop + trackHeight / 2f)
      drawCircle(
        color = PearlEmerald.copy(alpha = AlphaTokens.glowAmbient),
        radius = trackHeight * 1.45f,
        center = beaconCenter
      )
      drawCircle(
        color = InkPrimary,
        radius = trackHeight * 0.62f,
        center = beaconCenter
      )
    }

    Spacer(modifier = Modifier.height(Spacing.xxs))

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween
    ) {
      listOf("00h", "06h", "12h", "18h", "24h").forEach { hourMark ->
        Text(
          text = hourMark,
          style = AquaTextStyles.monoMicro,
          color = InkTertiary
        )
      }
    }
  }
}

@Composable
private fun TelemetryTile(
  label: String,
  value: String,
  unit: String,
  accentColor: Color,
  iconType: AquaIconType,
  onClick: (() -> Unit)?,
  modifier: Modifier = Modifier
) {
  RimlessGlassSurface(
    modifier = modifier,
    onClick = onClick,
    contentPadding = PaddingValues(Spacing.md)
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(
        text = label,
        style = AquaTextStyles.monoMicro,
        color = InkTertiary,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f, fill = false)
      )
      AquaIcon(type = iconType, tint = accentColor, size = IconSize.sm)
    }

    Spacer(modifier = Modifier.height(Spacing.sm))

    Row(
      verticalAlignment = Alignment.Bottom,
      horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
      Text(
        text = value,
        style = AquaTextStyles.displayNumber,
        color = InkPrimary,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis
      )
      Text(
        text = unit,
        style = AquaTextStyles.monoCaption,
        color = accentColor,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier.padding(bottom = Spacing.xs)
      )
    }
  }
}

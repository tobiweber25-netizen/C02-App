package com.aquarium.co2tracker.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.Co2DisplayFormat
import com.aquarium.co2tracker.domain.CylinderProjection
import com.aquarium.co2tracker.ui.theme.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private data class RefillBannerState(
  val accent: Color,
  val headline: String,
  val tag: String
)

@Composable
fun RefillWindowCard(
  projection: CylinderProjection,
  modifier: Modifier = Modifier,
  historicalSealDriftPercent: Int? = null,
  onActivateClick: (() -> Unit)? = null,
  onSwapInClick: (() -> Unit)? = null,
  onMarkRefilledClick: (() -> Unit)? = null
) {
  val shortDate = remember { SimpleDateFormat("dd MMM", Locale.getDefault()) }
  val alertDateStr = shortDate.format(Date(projection.alertTimestampMillis))
  val cutoffDateStr = shortDate.format(Date(projection.depletionTimestampMillis))
  val emptyDateStr = shortDate.format(Date(projection.emptyTimestampMillis))

  val cutoffPercentInt = projection.config.dangerThresholdPercent.roundToInt()

  val state = when {
    projection.config.bottleStatus == BottleStatus.READY -> RefillBannerState(
      accent = StarphireCyan,
      headline = "Not active",
      tag = "READY"
    )
    projection.config.bottleStatus == BottleStatus.SPARE_FULL -> RefillBannerState(
      accent = StarphireCyan,
      headline = "Full spare",
      tag = "SPARE"
    )
    projection.config.bottleStatus == BottleStatus.NEEDS_REFILL -> RefillBannerState(
      accent = DropCheckerCoral,
      headline = "Needs refill",
      tag = "REFILL"
    )
    projection.isEmpty -> RefillBannerState(
      accent = DropCheckerCoral,
      headline = "Empty",
      tag = "EMPTY"
    )
    projection.isBelowDangerThreshold -> RefillBannerState(
      accent = DropCheckerCoral,
      headline = "Below $cutoffPercentInt% floor",
      tag = "REFILL"
    )
    projection.isPaused -> RefillBannerState(
      accent = DropCheckerAmber,
      headline = "CO2 paused",
      tag = "PAUSED"
    )
    !projection.hasActiveBurn -> RefillBannerState(
      accent = DropCheckerAqua,
      headline = "Paused (0 BPS)",
      tag = "PAUSED"
    )
    projection.isInRefillWindow -> RefillBannerState(
      accent = DropCheckerAmber,
      headline = "Refill window",
      tag = "REFILL"
    )
    else -> RefillBannerState(
      accent = DropCheckerOptimal,
      headline = "${Co2DisplayFormat.formatDaysLabel(projection.daysUntilRefillWindow)} to refill",
      tag = "OPTIMAL"
    )
  }

  val totalNet = projection.config.initialNetCo2Grams.coerceAtLeast(1.0)
  val cutoffFraction = if (projection.config.dangerThresholdPercent <= 0.0) {
    0.0f
  } else {
    (projection.config.dangerThresholdGrams / totalNet).toFloat().coerceIn(0.05f, 0.95f)
  }
  val alertGrams = projection.config.dangerThresholdGrams +
    (projection.config.safeLeadTimeDays * projection.dailyBurnRateGrams)
  val alertFraction = (alertGrams / totalNet).toFloat().coerceIn(cutoffFraction, 0.98f)
  val currentFraction = (projection.remainingTotalPercent / 100.0).toFloat().coerceIn(0f, 1f)

  val showDates = projection.config.bottleStatus == BottleStatus.ACTIVE &&
    (projection.hasActiveBurn || projection.isBelowDangerThreshold)

  RimlessGlassSurface(
    modifier = modifier.fillMaxWidth(),
    accentRim = if (projection.possibleLeakDetected) DropCheckerCoral else state.accent
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
      DropCheckerGlyph(reagentColor = state.accent)

      Text(
        text = state.headline,
        style = AquaTextStyles.cardTitle,
        color = InkPrimary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f)
      )

      AquaStatusPill(
        label = state.tag,
        accentColor = state.accent,
        showPulseDot = false
      )
    }

    // Contextual 1-tap primary action for Ready / Spare / Needs Refill bottles
    if (projection.config.bottleStatus == BottleStatus.READY && onActivateClick != null) {
      Spacer(modifier = Modifier.height(Spacing.md))
      Button(
        onClick = onActivateClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radius.md),
        colors = ButtonDefaults.buttonColors(
          containerColor = PearlEmerald,
          contentColor = OnPearlEmerald
        )
      ) {
        Text(
          text = "Activate on Tank",
          style = AquaTextStyles.bodySm,
          fontWeight = FontWeight.Bold
        )
      }
    } else if (projection.config.bottleStatus == BottleStatus.SPARE_FULL && onSwapInClick != null) {
      Spacer(modifier = Modifier.height(Spacing.md))
      Button(
        onClick = onSwapInClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radius.md),
        colors = ButtonDefaults.buttonColors(
          containerColor = PearlEmerald,
          contentColor = OnPearlEmerald
        )
      ) {
        Text(
          text = "Swap Onto Tank",
          style = AquaTextStyles.bodySm,
          fontWeight = FontWeight.Bold
        )
      }
    } else if (projection.config.bottleStatus == BottleStatus.NEEDS_REFILL && onMarkRefilledClick != null) {
      Spacer(modifier = Modifier.height(Spacing.md))
      OutlinedButton(
        onClick = onMarkRefilledClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radius.md),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = StarphireCyan),
        border = BorderStroke(StrokeTokens.hairline, StarphireCyan.copy(alpha = AlphaTokens.rimMedium))
      ) {
        Text(
          text = "Mark Refilled",
          style = AquaTextStyles.bodySm,
          fontWeight = FontWeight.SemiBold
        )
      }
    }

    // Concise anomaly or calibration notice (only when relevant)
    val checkInTs = projection.recommendedCheckInTimestampMillis
    val alertNotice: Pair<Color, String>? = when {
      projection.possibleLeakDetected ->
        DropCheckerCoral to "Possible CO2 leak — check regulator & tubing"
      historicalSealDriftPercent != null && historicalSealDriftPercent >= 25 ->
        DropCheckerAmber to "Burn +$historicalSealDriftPercent% vs past fills — check washer"
      !projection.isScaleCalibrated && projection.hasActiveBurn && !projection.isBelowDangerThreshold && checkInTs != null -> {
        val label = if (checkInTs <= projection.evaluatedAtMillis) {
          "Scale check-in ready"
        } else {
          "Scale check-in · ${shortDate.format(Date(checkInTs))}"
        }
        DropCheckerAqua to label
      }
      else -> null
    }
    if (alertNotice != null) {
      Spacer(modifier = Modifier.height(Spacing.sm))
      GlassInsetWell(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = Radius.sm,
        borderColor = alertNotice.first.copy(alpha = AlphaTokens.rimMedium),
        contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.xs)
      ) {
        Text(
          text = alertNotice.second,
          style = AquaTextStyles.caption,
          color = alertNotice.first
        )
      }
    }

    Spacer(modifier = Modifier.height(Spacing.md))

    // Minimal Horizon Track
    Column(modifier = Modifier.fillMaxWidth()) {
      Canvas(
        modifier = Modifier
          .fillMaxWidth()
          .height(VesselTokens.horizonBarHeight)
      ) {
        val barH = size.height
        val barRadius = CornerRadius(barH / 2f, barH / 2f)

        drawRoundRect(
          color = GlassWell,
          size = size,
          cornerRadius = barRadius
        )
        drawRoundRect(
          color = DropCheckerCoral.copy(alpha = 0.28f),
          size = Size(size.width * cutoffFraction, barH),
          cornerRadius = barRadius
        )
        val warnStart = size.width * cutoffFraction
        val warnWidth = (size.width * (alertFraction - cutoffFraction)).coerceAtLeast(0f)
        drawRect(
          color = DropCheckerAmber.copy(alpha = 0.24f),
          topLeft = Offset(warnStart, 0f),
          size = Size(warnWidth, barH)
        )
        if (currentFraction > 0.001f) {
          val fillW = (size.width * currentFraction).coerceAtLeast(barH)
          drawRoundRect(
            brush = Brush.horizontalGradient(
              colors = listOf(state.accent.copy(alpha = 0.65f), state.accent)
            ),
            size = Size(fillW.coerceAtMost(size.width), barH),
            cornerRadius = barRadius
          )
        }
        val alertX = size.width * alertFraction
        drawLine(
          color = DropCheckerAmber,
          start = Offset(alertX, 0f),
          end = Offset(alertX, barH),
          strokeWidth = StrokeTokens.bold.toPx()
        )
        val cutoffX = size.width * cutoffFraction
        drawLine(
          color = DropCheckerCoral,
          start = Offset(cutoffX, 0f),
          end = Offset(cutoffX, barH),
          strokeWidth = StrokeTokens.bold.toPx()
        )
        val markerX = (size.width * currentFraction).coerceIn(barH / 2f, size.width - barH / 2f)
        drawCircle(
          color = InkPrimary,
          radius = barH * 0.45f,
          center = Offset(markerX, barH / 2f)
        )
      }

      Spacer(modifier = Modifier.height(Spacing.xs))

      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
      ) {
        Text(
          text = "$cutoffPercentInt%",
          style = AquaTextStyles.monoMicro,
          color = DropCheckerCoral.copy(alpha = 0.85f)
        )
        Text(
          text = "-${projection.config.safeLeadTimeDays}d",
          style = AquaTextStyles.monoMicro,
          color = DropCheckerAmber.copy(alpha = 0.9f)
        )
        Text(
          text = "100%",
          style = AquaTextStyles.monoMicro,
          color = InkTertiary
        )
      }
    }

    Spacer(modifier = Modifier.height(Spacing.md))

    // Unified 3-Column Date Bar: Alert · Cutoff · Empty
    GlassInsetWell(
      modifier = Modifier.fillMaxWidth(),
      cornerRadius = Radius.md,
      borderColor = StarphireRimSubtle,
      contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        HorizonDateColumn(
          label = if (projection.alertShiftedForShopDays) "ALERT*" else "ALERT",
          value = if (showDates) alertDateStr else "--",
          valueColor = if (showDates) state.accent else InkTertiary
        )
        Box(
          modifier = Modifier
            .width(StrokeTokens.hairline)
            .height(Spacing.xl)
            .background(StarphireRimSubtle)
        )
        HorizonDateColumn(
          label = "CUTOFF $cutoffPercentInt%",
          value = if (showDates) cutoffDateStr else "--",
          valueColor = if (showDates) InkPrimary else InkTertiary
        )
        Box(
          modifier = Modifier
            .width(StrokeTokens.hairline)
            .height(Spacing.xl)
            .background(StarphireRimSubtle)
        )
        HorizonDateColumn(
          label = "EMPTY 0g",
          value = when {
            projection.isEmpty -> "Now"
            showDates -> emptyDateStr
            else -> "--"
          },
          valueColor = when {
            projection.isEmpty || projection.isBelowDangerThreshold -> DropCheckerCoral
            showDates -> InkSecondary
            else -> InkTertiary
          }
        )
      }
    }
  }
}

@Composable
private fun HorizonDateColumn(
  label: String,
  value: String,
  valueColor: Color
) {
  Column(horizontalAlignment = Alignment.Start) {
    Text(
      text = label,
      style = AquaTextStyles.monoMicro,
      color = InkTertiary,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis
    )
    Spacer(modifier = Modifier.height(Spacing.xxs))
    Text(
      text = value,
      style = AquaTextStyles.monoBody,
      fontWeight = FontWeight.SemiBold,
      color = valueColor,
      maxLines = 1,
      softWrap = false,
      overflow = TextOverflow.Ellipsis
    )
  }
}

package com.aquarium.co2tracker.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.aquarium.co2tracker.ui.theme.*
import java.util.Locale

@Composable
fun QuickActionsRow(
  onBpsClick: () -> Unit,
  onScheduleClick: () -> Unit,
  onDowntimeClick: () -> Unit,
  onScaleClick: () -> Unit,
  onRefillResetClick: () -> Unit,
  modifier: Modifier = Modifier,
  onEditSettingsClick: (() -> Unit)? = null,
  isPaused: Boolean = false,
  pausedMissedHours: Double = 0.0,
  canTogglePause: Boolean = true,
  onToggleLivePause: (() -> Unit)? = null
) {
  Column(
    modifier = modifier.fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(Spacing.sm)
  ) {
    // One-Tap Live Pause / Resume Bar (only while active)
    if (onToggleLivePause != null && canTogglePause) {
      val pauseAccent = if (isPaused) PearlEmerald else DropCheckerAmber
      RimlessGlassSurface(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = Radius.md,
        elevated = isPaused,
        accentRim = pauseAccent,
        onClick = onToggleLivePause,
        contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm)
      ) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.SpaceBetween
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            modifier = Modifier.weight(1f)
          ) {
            AquaIcon(
              type = AquaIconType.DOWNTIME_PAUSE,
              tint = pauseAccent,
              size = IconSize.sm
            )
            Text(
              text = if (isPaused) {
                String.format(Locale.US, "Paused · %.1f h missed", pausedMissedHours)
              } else {
                "Pause CO2"
              },
              style = AquaTextStyles.bodySm,
              fontWeight = FontWeight.SemiBold,
              color = InkPrimary
            )
          }

          AquaStatusPill(
            label = if (isPaused) "RESUME" else "PAUSE",
            accentColor = pauseAccent,
            showPulseDot = isPaused
          )
        }
      }
    }

    // 2x2 Minimal Utilitarian Control Grid
    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Min),
      horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
      ControlDeckButton(
        iconType = AquaIconType.BUBBLE_VALVE,
        title = "Bubble Rate",
        accentColor = PearlEmerald,
        onClick = onBpsClick,
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight()
      )

      ControlDeckButton(
        iconType = AquaIconType.PHOTOPERIOD_ARC,
        title = "Daily Timer",
        accentColor = StarphireCyan,
        onClick = onScheduleClick,
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight()
      )
    }

    Row(
      modifier = Modifier
        .fillMaxWidth()
        .height(IntrinsicSize.Min),
      horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
      ControlDeckButton(
        iconType = AquaIconType.SCALE_BALANCE,
        title = "Scale Check",
        accentColor = DropCheckerOptimal,
        onClick = onScaleClick,
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight()
      )

      ControlDeckButton(
        iconType = AquaIconType.DOWNTIME_PAUSE,
        title = "Downtime",
        accentColor = DropCheckerAmber,
        onClick = onDowntimeClick,
        modifier = Modifier
          .weight(1f)
          .fillMaxHeight()
      )
    }

    // Minimal Bottom Utility Row: Edit Settings + New Refill
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
      if (onEditSettingsClick != null) {
        OutlinedButton(
          onClick = onEditSettingsClick,
          modifier = Modifier.weight(1f),
          shape = RoundedCornerShape(Radius.md),
          contentPadding = PaddingValues(vertical = Spacing.md),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = StarphireCyan),
          border = BorderStroke(StrokeTokens.hairline, StarphireCyan.copy(alpha = AlphaTokens.rimSoft))
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
          ) {
            AquaIcon(type = AquaIconType.EDIT, tint = StarphireCyan, size = IconSize.xs)
            Text(
              text = "Edit",
              style = AquaTextStyles.bodySm,
              fontWeight = FontWeight.SemiBold
            )
          }
        }
      }

      OutlinedButton(
        onClick = onRefillResetClick,
        modifier = Modifier.weight(1f),
        shape = RoundedCornerShape(Radius.md),
        contentPadding = PaddingValues(vertical = Spacing.md),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = PearlEmerald),
        border = BorderStroke(StrokeTokens.hairline, PearlEmerald.copy(alpha = AlphaTokens.rimMedium))
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
          AquaIcon(type = AquaIconType.CYLINDER_REFILL, tint = PearlEmerald, size = IconSize.xs)
          Text(
            text = "New Refill",
            style = AquaTextStyles.bodySm,
            fontWeight = FontWeight.SemiBold
          )
        }
      }
    }
  }
}

@Composable
private fun ControlDeckButton(
  iconType: AquaIconType,
  title: String,
  accentColor: Color,
  onClick: () -> Unit,
  modifier: Modifier = Modifier
) {
  RimlessGlassSurface(
    modifier = modifier,
    cornerRadius = Radius.md,
    onClick = onClick,
    contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.md)
  ) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
    ) {
      Box(
        modifier = Modifier
          .size(IconSize.xl)
          .clip(RoundedCornerShape(Radius.sm))
          .background(accentColor.copy(alpha = AlphaTokens.subtleTint))
          .border(
            StrokeTokens.hairline,
            accentColor.copy(alpha = AlphaTokens.rimSoft),
            RoundedCornerShape(Radius.sm)
          ),
        contentAlignment = Alignment.Center
      ) {
        AquaIcon(
          type = iconType,
          tint = accentColor,
          size = IconSize.sm
        )
      }

      Text(
        text = title,
        style = AquaTextStyles.bodySm,
        fontWeight = FontWeight.SemiBold,
        color = InkPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
      )
    }
  }
}

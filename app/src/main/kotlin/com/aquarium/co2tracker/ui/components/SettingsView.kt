package com.aquarium.co2tracker.ui.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aquarium.co2tracker.BuildConfig
import com.aquarium.co2tracker.alarm.Co2AlarmScheduler
import com.aquarium.co2tracker.domain.CylinderConfig
import com.aquarium.co2tracker.domain.CylinderProjection
import com.aquarium.co2tracker.ui.theme.*
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun SettingsView(
  projection: CylinderProjection?,
  onCheckForUpdates: () -> Unit,
  onTriggerTestNotification: () -> Unit,
  onConfigureCylinder: () -> Unit,
  modifier: Modifier = Modifier,
  onEditSettings: (() -> Unit)? = null,
  onDeleteCylinder: ((Long) -> Unit)? = null,
  allCylinders: List<CylinderProjection> = emptyList(),
  onOpenBottleFleet: (() -> Unit)? = null
) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var permissionRefreshTick by remember { mutableIntStateOf(0) }

  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        permissionRefreshTick++
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  val appNotificationsEnabled = remember(permissionRefreshTick) {
    Co2AlarmScheduler.areNotificationsEnabled(context)
  }
  val channelMuted = remember(permissionRefreshTick) {
    appNotificationsEnabled && Co2AlarmScheduler.isAlertChannelMuted(context)
  }
  val notificationsEnabled = remember(permissionRefreshTick) {
    Co2AlarmScheduler.canDeliverNotifications(context)
  }
  val canExact = remember(permissionRefreshTick) {
    Co2AlarmScheduler.canScheduleExactAlarms(context)
  }
  val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
  val isIgnoringBatteryOptimizations = remember(permissionRefreshTick) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      powerManager?.isIgnoringBatteryOptimizations(context.packageName) == true
    } else {
      true
    }
  }
  val allDiagnosticsHealthy = notificationsEnabled && canExact && isIgnoringBatteryOptimizations

  var showSpecs by remember { mutableStateOf(false) }
  var showDeleteConfirm by remember { mutableStateOf(false) }

  if (showDeleteConfirm && projection != null && onDeleteCylinder != null) {
    AlertDialog(
      onDismissRequest = { showDeleteConfirm = false },
      shape = RoundedCornerShape(Radius.xl),
      title = { Text("Delete Cylinder?", style = AquaTextStyles.cardTitle, color = InkPrimary) },
      text = {
        Text(
          text = "Delete '${projection.config.cylinderName}' and its history?",
          style = AquaTextStyles.bodySm,
          color = InkSecondary
        )
      },
      confirmButton = {
        Button(
          onClick = {
            onDeleteCylinder(projection.config.id)
            showDeleteConfirm = false
          },
          shape = RoundedCornerShape(Radius.md),
          colors = ButtonDefaults.buttonColors(containerColor = DropCheckerCoral, contentColor = OnDropCheckerCritical)
        ) {
          Text("Delete", fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteConfirm = false }) {
          Text("Cancel", color = InkSecondary)
        }
      },
      containerColor = GlassSurfaceElevated
    )
  }

  Column(
    modifier = modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState()),
    verticalArrangement = Arrangement.spacedBy(Spacing.md)
  ) {
    // 1. Cylinder Card
    RimlessGlassSurface(
      modifier = Modifier.fillMaxWidth(),
      accentRim = if (projection != null) PearlEmerald else DropCheckerAmber
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(
          text = projection?.config?.cylinderName ?: "No Cylinder",
          style = AquaTextStyles.cardTitle,
          color = InkPrimary
        )
        if (onOpenBottleFleet != null && projection != null) {
          TextButton(
            onClick = onOpenBottleFleet,
            contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = Spacing.none)
          ) {
            Text(
              text = "All (${allCylinders.size.coerceAtLeast(1)})",
              style = AquaTextStyles.monoCaption,
              color = StarphireCyan
            )
          }
        }
      }

      if (projection != null) {
        Spacer(modifier = Modifier.height(Spacing.sm))
        GlassInsetWell(
          modifier = Modifier.fillMaxWidth(),
          contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm)
        ) {
          val hasRegulator = projection.config.includeRegulatorWeight && projection.config.regulatorWeightGrams > 0.0
          val weightInfoMessage = if (hasRegulator) {
            String.format(
              Locale.US,
              "Empty bottle (%,d g) + regulator (%,d g) = %,d g base.\n\nNet CO2: %,d g − %,d g = %,d g.\n\nKeep the regulator attached when weighing.",
              projection.config.tareWeightGrams.roundToInt(),
              projection.config.regulatorWeightGrams.roundToInt(),
              projection.config.effectiveTareWeightGrams.roundToInt(),
              projection.config.fullGrossWeightGrams.roundToInt(),
              projection.config.effectiveTareWeightGrams.roundToInt(),
              projection.config.initialNetCo2Grams.roundToInt()
            )
          } else {
            String.format(
              Locale.US,
              "Empty bottle: %,d g.\nNet CO2: %,d g − %,d g = %,d g.\n\nWeigh bare bottle without regulator.",
              projection.config.effectiveTareWeightGrams.roundToInt(),
              projection.config.fullGrossWeightGrams.roundToInt(),
              projection.config.effectiveTareWeightGrams.roundToInt(),
              projection.config.initialNetCo2Grams.roundToInt()
            )
          }
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
          ) {
            SettingsMetricColumn(
              label = if (hasRegulator) "EMPTY + REG" else "EMPTY",
              value = String.format(Locale.US, "%,d g", projection.config.effectiveTareWeightGrams.roundToInt())
            )
            SettingsMetricColumn(
              label = "FULL",
              value = String.format(Locale.US, "%,d g", projection.config.fullGrossWeightGrams.roundToInt())
            )
            SettingsMetricColumn(
              label = "NET CO2",
              value = String.format(Locale.US, "%,d g", projection.config.initialNetCo2Grams.roundToInt()),
              accent = PearlEmerald
            )
            AquaInfoButton(title = "Weights", message = weightInfoMessage)
          }
        }

        if (projection.config.refillShopDaysMask != CylinderConfig.ALL_DAYS_MASK || projection.config.refillShopName.isNotBlank()) {
          Spacer(modifier = Modifier.height(Spacing.sm))
          val dayNames = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
          val openDays = dayNames.filterIndexed { i, _ -> (projection.config.refillShopDaysMask and (1 shl i)) != 0 }
          val shopSummary = buildString {
            if (projection.config.refillShopName.isNotBlank()) {
              append(projection.config.refillShopName)
              append(" · ")
            }
            append(openDays.joinToString(", "))
          }
          Text(text = shopSummary, style = AquaTextStyles.caption, color = StarphireCyan)
        }
      }

      Spacer(modifier = Modifier.height(Spacing.md))

      if (projection != null && onEditSettings != null) {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
        ) {
          OutlinedButton(
            onClick = onEditSettings,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(Radius.md),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = PearlEmerald),
            border = BorderStroke(StrokeTokens.hairline, PearlEmerald.copy(alpha = AlphaTokens.rimMedium))
          ) {
            Text(text = "Edit", style = AquaTextStyles.bodySm, fontWeight = FontWeight.SemiBold)
          }
          OutlinedButton(
            onClick = onConfigureCylinder,
            modifier = Modifier.weight(1f),
            shape = RoundedCornerShape(Radius.md),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = InkPrimary),
            border = BorderStroke(StrokeTokens.hairline, StarphireRimBright)
          ) {
            Text(text = "New Refill", style = AquaTextStyles.bodySm, fontWeight = FontWeight.SemiBold)
          }
        }
      } else {
        Button(
          onClick = onConfigureCylinder,
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(Radius.md),
          colors = ButtonDefaults.buttonColors(containerColor = PearlEmerald, contentColor = OnPearlEmerald)
        ) {
          Text(text = "Set Up Cylinder", style = AquaTextStyles.bodySm, fontWeight = FontWeight.Bold)
        }
      }

      if (projection != null && onDeleteCylinder != null) {
        Spacer(modifier = Modifier.height(Spacing.sm))
        OutlinedButton(
          onClick = { showDeleteConfirm = true },
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(Radius.md),
          colors = ButtonDefaults.outlinedButtonColors(contentColor = DropCheckerCoral),
          border = BorderStroke(StrokeTokens.hairline, DropCheckerCoral.copy(alpha = AlphaTokens.rimSoft))
        ) {
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
          ) {
            AquaIcon(type = AquaIconType.TRASH, tint = DropCheckerCoral, size = IconSize.xs)
            Text(text = "Delete Cylinder", style = AquaTextStyles.bodySm, fontWeight = FontWeight.SemiBold)
          }
        }
      }
    }

    // 2. Alerts & Permissions Card (Compact Single-Line Status Rows)
    RimlessGlassSurface(
      modifier = Modifier.fillMaxWidth(),
      accentRim = if (allDiagnosticsHealthy) DropCheckerOptimal else DropCheckerAmber
    ) {
      Text(text = "Alerts", style = AquaTextStyles.cardTitle, color = InkPrimary)

      Spacer(modifier = Modifier.height(Spacing.md))

      DiagnosticRow(
        title = "Notifications",
        badgeLabel = when {
          notificationsEnabled -> "OK"
          channelMuted -> "MUTED"
          else -> "OFF"
        },
        isHealthy = notificationsEnabled,
        fixLabel = if (!notificationsEnabled) {
          if (channelMuted) "Unmute" else "Enable"
        } else null,
        onFixClick = {
          try {
            val intent = if (channelMuted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
              Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                putExtra(Settings.EXTRA_CHANNEL_ID, Co2AlarmScheduler.CHANNEL_ID)
              }
            } else {
              Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
              }
            }
            context.startActivity(intent)
          } catch (_: Exception) {
            try {
              val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
              }
              context.startActivity(fallback)
            } catch (_: Exception) {}
          }
        }
      )

      Spacer(modifier = Modifier.height(Spacing.sm))

      DiagnosticRow(
        title = "Exact Alarms",
        badgeLabel = if (canExact) "OK" else "FIX",
        isHealthy = canExact,
        fixLabel = if (!canExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) "Allow" else null,
        onFixClick = {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
              val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.parse("package:${context.packageName}")
              }
              context.startActivity(intent)
            } catch (_: Exception) {}
          }
        }
      )

      Spacer(modifier = Modifier.height(Spacing.sm))

      DiagnosticRow(
        title = "Battery",
        badgeLabel = if (isIgnoringBatteryOptimizations) "OK" else "LIMITED",
        isHealthy = isIgnoringBatteryOptimizations,
        fixLabel = if (!isIgnoringBatteryOptimizations && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) "Allow" else null,
        onFixClick = {
          if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
              val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:${context.packageName}")
              }
              context.startActivity(intent)
            } catch (_: Exception) {
              try {
                context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
              } catch (_: Exception) {}
            }
          }
        }
      )

      Spacer(modifier = Modifier.height(Spacing.md))

      OutlinedButton(
        onClick = onTriggerTestNotification,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radius.md),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = PearlEmerald),
        border = BorderStroke(StrokeTokens.hairline, PearlEmerald.copy(alpha = AlphaTokens.rimMedium))
      ) {
        Text(text = "Send Test Alert", style = AquaTextStyles.bodySm, fontWeight = FontWeight.SemiBold)
      }
    }

    // 3. App Updates Card
    RimlessGlassSurface(
      modifier = Modifier.fillMaxWidth(),
      accentRim = StarphireCyan
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Column {
          Text(text = "Updates", style = AquaTextStyles.cardTitle, color = InkPrimary)
          Text(
            text = "v${BuildConfig.VERSION_NAME}",
            style = AquaTextStyles.monoCaption,
            color = StarphireCyan
          )
        }
        Button(
          onClick = onCheckForUpdates,
          shape = RoundedCornerShape(Radius.md),
          colors = ButtonDefaults.buttonColors(
            containerColor = PearlEmerald,
            contentColor = OnPearlEmerald
          )
        ) {
          Text(text = "Check", style = AquaTextStyles.bodySm, fontWeight = FontWeight.Bold)
        }
      }
    }

    // 4. Compact Engine Info
    RimlessGlassSurface(
      modifier = Modifier.fillMaxWidth(),
      cornerRadius = Radius.md,
      onClick = { showSpecs = !showSpecs },
      contentPadding = PaddingValues(Spacing.md)
    ) {
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
      ) {
        Text(text = "Diagnostics", style = AquaTextStyles.caption, color = InkSecondary)
        Text(
          text = if (showSpecs) "HIDE" else "SHOW",
          style = AquaTextStyles.monoMicro,
          color = InkTertiary
        )
      }

      AnimatedVisibility(visible = showSpecs) {
        Column(modifier = Modifier.padding(top = Spacing.sm)) {
          GlassInsetWell(
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = Radius.sm
          ) {
            Text(
              text = "• BootReceiver (Boot / Time / Zone)\n" +
                "• Exact RTC Wakeup Alarms\n" +
                "• Daily WorkManager Watchdog\n" +
                "• Local SQLite (co2_tracker.db)",
              style = AquaTextStyles.monoCaption,
              color = InkTertiary
            )
          }
        }
      }
    }

    Spacer(modifier = Modifier.height(Spacing.screenBottomClearance))
  }
}

@Composable
private fun SettingsMetricColumn(
  label: String,
  value: String,
  accent: androidx.compose.ui.graphics.Color = InkPrimary
) {
  Column {
    Text(text = label, style = AquaTextStyles.monoMicro, color = InkTertiary)
    Spacer(modifier = Modifier.height(Spacing.xxs))
    Text(
      text = value,
      style = AquaTextStyles.monoBody,
      fontWeight = FontWeight.SemiBold,
      color = accent
    )
  }
}

@Composable
private fun DiagnosticRow(
  title: String,
  badgeLabel: String,
  isHealthy: Boolean,
  fixLabel: String?,
  onFixClick: () -> Unit
) {
  val accent = if (isHealthy) DropCheckerOptimal else DropCheckerAmber
  GlassInsetWell(
    modifier = Modifier.fillMaxWidth(),
    borderColor = accent.copy(alpha = AlphaTokens.rimSoft),
    contentPadding = PaddingValues(horizontal = Spacing.md, vertical = Spacing.sm)
  ) {
    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.SpaceBetween,
      verticalAlignment = Alignment.CenterVertically
    ) {
      Text(text = title, style = AquaTextStyles.bodySm, color = InkPrimary)
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
      ) {
        if (fixLabel != null) {
          TextButton(
            onClick = onFixClick,
            contentPadding = PaddingValues(horizontal = Spacing.sm, vertical = Spacing.none)
          ) {
            Text(
              text = fixLabel,
              style = AquaTextStyles.caption,
              fontWeight = FontWeight.SemiBold,
              color = DropCheckerAmber
            )
          }
        }
        AquaStatusPill(label = badgeLabel, accentColor = accent, showPulseDot = true)
      }
    }
  }
}

package com.aquarium.co2tracker.ui.dialogs

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.aquarium.co2tracker.alarm.Co2AlarmScheduler
import com.aquarium.co2tracker.domain.CylinderProjection
import com.aquarium.co2tracker.ui.components.*
import com.aquarium.co2tracker.ui.theme.*

@Composable
fun SettingsNotificationDialog(
  projection: CylinderProjection?,
  onDismiss: () -> Unit,
  onTriggerTestNotification: () -> Unit,
  onCheckForUpdates: (() -> Unit)? = null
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
  val allHealthy = notificationsEnabled && canExact && isIgnoringBatteryOptimizations

  AquaModalSheet(
    title = "Alerts & Device Reliability",
    subtitle = "Notification health check for Android 15+ and Doze Mode",
    iconType = AquaIconType.ALERT_BELL,
    accentColor = if (allHealthy) DropCheckerOptimal else DropCheckerAmber,
    onDismiss = onDismiss
  ) {
    val notifAccent = if (notificationsEnabled) DropCheckerOptimal else DropCheckerAmber
    GlassInsetWell(
      modifier = Modifier.fillMaxWidth(),
      borderColor = notifAccent.copy(alpha = AlphaTokens.rimSoft)
    ) {
      Column {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(text = "Notification Permission", style = AquaTextStyles.bodySm, color = InkPrimary)
          AquaStatusPill(
            label = when {
              notificationsEnabled -> "ALLOWED"
              channelMuted -> "MUTED"
              else -> "BLOCKED"
            },
            accentColor = notifAccent
          )
        }
        Spacer(modifier = Modifier.height(Spacing.xs))
        Text(
          text = when {
            notificationsEnabled -> "Notifications are allowed and ready to alert you."
            channelMuted -> "The CO2 Refill Warning Alerts channel is muted. Turn it back on in settings."
            else -> "Android is blocking alerts from this app. Enable notifications so warnings appear."
          },
          style = AquaTextStyles.caption,
          color = InkSecondary
        )
      }
    }

    if (!notificationsEnabled) {
      Spacer(modifier = Modifier.height(Spacing.sm))
      OutlinedButton(
        onClick = {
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
              val fallbackNotif = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
              }
              context.startActivity(fallbackNotif)
            } catch (_: Exception) {
              val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:${context.packageName}")
              }
              context.startActivity(fallback)
            }
          }
        },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radius.md)
      ) {
        Text(
          text = if (channelMuted) "Unmute Alert Channel" else "Open Notification Settings",
          style = AquaTextStyles.bodySm
        )
      }
    }

    Spacer(modifier = Modifier.height(Spacing.sm))

    val exactAccent = if (canExact) DropCheckerOptimal else DropCheckerAmber
    GlassInsetWell(
      modifier = Modifier.fillMaxWidth(),
      borderColor = exactAccent.copy(alpha = AlphaTokens.rimSoft)
    ) {
      Column {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(text = "Exact Alarm Permission", style = AquaTextStyles.bodySm, color = InkPrimary)
          AquaStatusPill(
            label = if (canExact) "ACTIVE" else "REQUIRED",
            accentColor = exactAccent
          )
        }
        Spacer(modifier = Modifier.height(Spacing.xs))
        Text(
          text = if (canExact) {
            "Exact alarms are armed and allowed while idle."
          } else {
            "Allow exact alarms in system settings so refill reminders fire on time."
          },
          style = AquaTextStyles.caption,
          color = InkSecondary
        )
      }
    }

    if (!canExact && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      Spacer(modifier = Modifier.height(Spacing.sm))
      OutlinedButton(
        onClick = {
          try {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
              data = Uri.parse("package:${context.packageName}")
            }
            context.startActivity(intent)
          } catch (_: Exception) {}
        },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radius.md)
      ) {
        Text(text = "Open Exact Alarm Settings", style = AquaTextStyles.bodySm)
      }
    }

    Spacer(modifier = Modifier.height(Spacing.sm))

    val batteryAccent = if (isIgnoringBatteryOptimizations) DropCheckerOptimal else DropCheckerAmber
    GlassInsetWell(
      modifier = Modifier.fillMaxWidth(),
      borderColor = batteryAccent.copy(alpha = AlphaTokens.rimSoft)
    ) {
      Column {
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          Text(text = "Battery Deep-Sleep Bypass", style = AquaTextStyles.bodySm, color = InkPrimary)
          AquaStatusPill(
            label = if (isIgnoringBatteryOptimizations) "UNRESTRICTED" else "OPTIMIZED",
            accentColor = batteryAccent
          )
        }
        Spacer(modifier = Modifier.height(Spacing.xs))
        Text(
          text = if (isIgnoringBatteryOptimizations) {
            "Exempt from deep sleep. Daily watchdog runs uninterrupted."
          } else {
            "Allow unrestricted battery access so long-cycle reminders never sleep."
          },
          style = AquaTextStyles.caption,
          color = InkSecondary
        )
      }
    }

    if (!isIgnoringBatteryOptimizations && Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      Spacer(modifier = Modifier.height(Spacing.sm))
      OutlinedButton(
        onClick = {
          try {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
              data = Uri.parse("package:${context.packageName}")
            }
            context.startActivity(intent)
          } catch (_: Exception) {
            val fallbackIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            context.startActivity(fallbackIntent)
          }
        },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radius.md)
      ) {
        Text(text = "Allow Unrestricted Battery", style = AquaTextStyles.bodySm)
      }
    }

    Spacer(modifier = Modifier.height(Spacing.normal))

    Button(
      onClick = onTriggerTestNotification,
      modifier = Modifier.fillMaxWidth(),
      shape = RoundedCornerShape(Radius.md),
      colors = ButtonDefaults.buttonColors(
        containerColor = PearlEmerald,
        contentColor = OnPearlEmerald
      )
    ) {
      Text(text = "Trigger Test Notification", style = AquaTextStyles.bodySm, fontWeight = FontWeight.Bold)
    }

    if (onCheckForUpdates != null) {
      Spacer(modifier = Modifier.height(Spacing.sm))
      OutlinedButton(
        onClick = onCheckForUpdates,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(Radius.md),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = StarphireCyan),
        border = BorderStroke(StrokeTokens.hairline, StarphireCyan.copy(alpha = AlphaTokens.rimMedium))
      ) {
        Text(text = "Check for Wireless Update", style = AquaTextStyles.bodySm, fontWeight = FontWeight.SemiBold)
      }
    }

    Spacer(modifier = Modifier.height(Spacing.sm))

    TextButton(
      onClick = onDismiss,
      modifier = Modifier.align(Alignment.End)
    ) {
      Text(text = "Done", color = InkSecondary)
    }
  }
}

package com.aquarium.co2tracker.alarm

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.aquarium.co2tracker.MainActivity
import com.aquarium.co2tracker.R
import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.CylinderProjection
import com.aquarium.co2tracker.widget.Co2WidgetProvider
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

object Co2AlarmScheduler {
  const val CHANNEL_ID = "co2_cylinder_refill_channel"
  const val CHANNEL_NAME = "CO2 Refill Warning Alerts"
  const val ACTION_EXACT_ALARM = "com.aquarium.co2tracker.ACTION_CO2_REFILL_ALARM"
  const val ALARM_REQUEST_CODE = 4200
  const val NOTIFICATION_ID_REFILL = 4201
  const val NOTIFICATION_ID_TEST = 4202
  const val NOTIFICATION_ID_CHECK_IN = 4203
  const val NOTIFICATION_ID_PAUSED = 4204

  private const val PREFS_NAME = "co2_alert_delivery_state"
  private val alarmLock = Any()

  fun enqueueDailyWatchdogWork(context: Context) {
    val watchdogRequest = PeriodicWorkRequestBuilder<Co2DailyWatchdogWorker>(
      24, TimeUnit.HOURS,
      2, TimeUnit.HOURS
    ).build()

    WorkManager.getInstance(context).enqueueUniquePeriodicWork(
      Co2DailyWatchdogWorker.WORK_NAME,
      ExistingPeriodicWorkPolicy.KEEP,
      watchdogRequest
    )
  }

  fun createNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
      val channel = NotificationChannel(
        CHANNEL_ID,
        CHANNEL_NAME,
        NotificationManager.IMPORTANCE_HIGH
      ).apply {
        description = "Exact-time high priority alarms when aquarium CO2 cylinder requires checking or refilling"
        enableVibration(true)
        vibrationPattern = longArrayOf(0, 450, 200, 450)
      }
      val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
      manager.createNotificationChannel(channel)
    }
  }

  fun canScheduleExactAlarms(context: Context): Boolean {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      alarmManager.canScheduleExactAlarms()
    } else {
      true
    }
  }

  fun areNotificationsEnabled(context: Context): Boolean {
    return NotificationManagerCompat.from(context).areNotificationsEnabled()
  }

  fun isAlertChannelMuted(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
    createNotificationChannel(context)
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    val channel = manager.getNotificationChannel(CHANNEL_ID) ?: return false
    return channel.importance == NotificationManager.IMPORTANCE_NONE
  }

  fun canDeliverNotifications(context: Context): Boolean {
    if (!areNotificationsEnabled(context)) return false
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val granted = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
      ) == PackageManager.PERMISSION_GRANTED
      if (!granted) return false
    }
    return !isAlertChannelMuted(context)
  }

  fun notificationIdFor(stage: AlertStage, cylinderId: Long): Int {
    val cylinderOffset = ((cylinderId - 1L).coerceAtLeast(0L) % 20L).toInt() * 10
    val baseId = when (stage) {
      AlertStage.CHECK_IN -> NOTIFICATION_ID_CHECK_IN
      AlertStage.PAUSED_REMINDER -> NOTIFICATION_ID_PAUSED
      else -> NOTIFICATION_ID_REFILL
    }
    return baseId + cylinderOffset
  }

  fun dismissStageNotification(context: Context, stage: AlertStage, cylinderId: Long) {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    manager.cancel(notificationIdFor(stage, cylinderId))
  }

  fun dismissNotificationsForCylinder(context: Context, cylinderId: Long) {
    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    manager.cancel(notificationIdFor(AlertStage.REFILL_WARNING, cylinderId))
    manager.cancel(notificationIdFor(AlertStage.CHECK_IN, cylinderId))
    manager.cancel(notificationIdFor(AlertStage.PAUSED_REMINDER, cylinderId))
  }

  private fun keyPrefix(cylinderId: Long): String = "c_${cylinderId}_"

  private fun loadDeliveryState(context: Context, cylinderId: Long): AlertDeliveryState {
    val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val p = keyPrefix(cylinderId)
    val stageName = prefs.getString("${p}last_notified_stage", null)
    val stage = stageName?.let { runCatching { AlertStage.valueOf(it) }.getOrNull() }
    return AlertDeliveryState(
      setupTimestampMillis = prefs.getLong("${p}setup_timestamp_millis", 0L),
      checkInNotified = prefs.getBoolean("${p}check_in_notified", false),
      lastNotifiedStage = stage,
      lastNotifiedAtMillis = prefs.getLong("${p}last_notified_at_millis", 0L),
      pausedReminderForMillis = prefs.getLong("${p}paused_reminder_for_millis", 0L)
    )
  }

  private fun saveDeliveryState(context: Context, cylinderId: Long, state: AlertDeliveryState) {
    val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val p = keyPrefix(cylinderId)
    prefs.edit()
      .putLong("${p}setup_timestamp_millis", state.setupTimestampMillis)
      .putBoolean("${p}check_in_notified", state.checkInNotified)
      .putString("${p}last_notified_stage", state.lastNotifiedStage?.name)
      .putLong("${p}last_notified_at_millis", state.lastNotifiedAtMillis)
      .putLong("${p}paused_reminder_for_millis", state.pausedReminderForMillis)
      .commit()
  }

  fun clearDeliveryState(context: Context, cylinderId: Long? = null) = synchronized(alarmLock) {
    val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    if (cylinderId == null) {
      prefs.edit().clear().commit()
    } else {
      val p = keyPrefix(cylinderId)
      prefs.edit()
        .remove("${p}setup_timestamp_millis")
        .remove("${p}check_in_notified")
        .remove("${p}last_notified_stage")
        .remove("${p}last_notified_at_millis")
        .remove("${p}paused_reminder_for_millis")
        .commit()
    }
  }

  /**
   * Evaluates ALL active cylinders for due notifications and arms the earliest upcoming exact alarm.
   */
  fun evaluateAndNotifyAllActive(
    context: Context,
    projections: List<CylinderProjection>,
    nowMillis: Long = System.currentTimeMillis()
  ) = synchronized(alarmLock) {
    createNotificationChannel(context)
    val active = projections.filter { it.config.bottleStatus == BottleStatus.ACTIVE }
    if (active.isEmpty()) {
      cancelAlarm(context)
      Co2WidgetProvider.updateAllWidgets(context)
      return@synchronized
    }

    val multiActive = active.size > 1
    val candidatePlans = mutableListOf<Pair<CylinderProjection, NextAlarmPlan>>()

    for (projection in active) {
      val cid = projection.config.id
      val rawState = loadDeliveryState(context, cid)
      val normalizedState = Co2AlertPolicy.normalizeStateForProjection(projection, rawState, nowMillis)
      if (normalizedState != rawState) {
        saveDeliveryState(context, cid, normalizedState)
      }

      val dueStage = Co2AlertPolicy.evaluateDueNotification(
        projection = projection,
        rawState = normalizedState,
        nowMillis = nowMillis
      )
      var delivered = false
      val finalState = if (dueStage != null) {
        delivered = showStageNotification(context, dueStage, projection, includeCylinderName = multiActive)
        if (delivered) {
          val updated = Co2AlertPolicy.recordNotificationDelivered(
            projection = projection,
            rawState = normalizedState,
            stage = dueStage,
            deliveredAtMillis = nowMillis
          )
          saveDeliveryState(context, cid, updated)
          updated
        } else {
          normalizedState
        }
      } else {
        normalizedState
      }

      val nextPlan = Co2AlertPolicy.computeNextAlarmPlan(
        projection = projection,
        rawState = finalState,
        nowMillis = nowMillis,
        deferDueUntilNextFollowUp = dueStage != null && !delivered
      )
      if (nextPlan != null) {
        candidatePlans.add(projection to nextPlan)
      }
    }

    val earliest = candidatePlans.minByOrNull { it.second.triggerAtMillis }
    if (earliest != null) {
      enqueueDailyWatchdogWork(context)
      scheduleAlarmIntent(context, earliest.first, earliest.second)
    } else {
      cancelPendingAlarmOnly(context)
      if (active.none { it.hasActiveBurn || (it.isPaused && !it.isEmpty && it.currentBps > 0.0) }) {
        WorkManager.getInstance(context).cancelUniqueWork(Co2DailyWatchdogWorker.WORK_NAME)
      }
    }

    Co2WidgetProvider.updateAllWidgets(context)
  }

  fun scheduleForAllActive(
    context: Context,
    projections: List<CylinderProjection>,
    nowMillis: Long = System.currentTimeMillis()
  ) = synchronized(alarmLock) {
    createNotificationChannel(context)
    val active = projections.filter { it.config.bottleStatus == BottleStatus.ACTIVE }
    if (active.isEmpty()) {
      cancelAlarm(context)
      Co2WidgetProvider.updateAllWidgets(context)
      return@synchronized
    }

    val candidatePlans = mutableListOf<Pair<CylinderProjection, NextAlarmPlan>>()
    for (projection in active) {
      val cid = projection.config.id
      val rawState = loadDeliveryState(context, cid)
      val normalizedState = Co2AlertPolicy.normalizeStateForProjection(projection, rawState, nowMillis)
      if (normalizedState != rawState) {
        saveDeliveryState(context, cid, normalizedState)
      }
      val nextPlan = Co2AlertPolicy.computeNextAlarmPlan(projection, normalizedState, nowMillis)
      if (nextPlan != null) {
        candidatePlans.add(projection to nextPlan)
      }
    }

    val earliest = candidatePlans.minByOrNull { it.second.triggerAtMillis }
    if (earliest != null) {
      enqueueDailyWatchdogWork(context)
      scheduleAlarmIntent(context, earliest.first, earliest.second)
    } else {
      cancelPendingAlarmOnly(context)
      if (active.none { it.hasActiveBurn || (it.isPaused && !it.isEmpty && it.currentBps > 0.0) }) {
        WorkManager.getInstance(context).cancelUniqueWork(Co2DailyWatchdogWorker.WORK_NAME)
      }
    }

    Co2WidgetProvider.updateAllWidgets(context)
  }

  /**
   * Backward-compatible single-cylinder entry points.
   */
  fun evaluateAndNotifyIfDue(
    context: Context,
    projection: CylinderProjection?,
    nowMillis: Long = System.currentTimeMillis()
  ): AlertStage? = synchronized(alarmLock) {
    if (projection == null) {
      cancelAlarm(context)
      Co2WidgetProvider.updateAllWidgets(context)
      return@synchronized null
    }
    createNotificationChannel(context)
    val cid = projection.config.id
    val rawState = loadDeliveryState(context, cid)
    val normalizedState = Co2AlertPolicy.normalizeStateForProjection(projection, rawState, nowMillis)
    if (normalizedState != rawState) {
      saveDeliveryState(context, cid, normalizedState)
    }
    val dueStage = Co2AlertPolicy.evaluateDueNotification(projection, normalizedState, nowMillis)
    var delivered = false
    val finalState = if (dueStage != null) {
      delivered = showStageNotification(context, dueStage, projection)
      if (delivered) {
        val updated = Co2AlertPolicy.recordNotificationDelivered(projection, normalizedState, dueStage, nowMillis)
        saveDeliveryState(context, cid, updated)
        updated
      } else {
        normalizedState
      }
    } else {
      normalizedState
    }
    val plan = Co2AlertPolicy.computeNextAlarmPlan(
      projection = projection,
      rawState = finalState,
      nowMillis = nowMillis,
      deferDueUntilNextFollowUp = dueStage != null && !delivered
    )
    if (plan != null) {
      enqueueDailyWatchdogWork(context)
      scheduleAlarmIntent(context, projection, plan)
    } else {
      cancelPendingAlarmOnly(context)
    }
    Co2WidgetProvider.updateAllWidgets(context)
    if (delivered) dueStage else null
  }

  fun scheduleExactDepletionAlarm(context: Context, projection: CylinderProjection?) {
    if (projection == null) {
      cancelAlarm(context)
      Co2WidgetProvider.updateAllWidgets(context)
      return
    }
    scheduleForAllActive(context, listOf(projection))
  }

  private fun scheduleAlarmIntent(
    context: Context,
    projection: CylinderProjection,
    plan: NextAlarmPlan
  ) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val intent = Intent(context, Co2AlarmReceiver::class.java).apply {
      action = ACTION_EXACT_ALARM
      putExtra("ALERT_STAGE", plan.stage.name)
      putExtra("CYLINDER_ID", projection.config.id)
      putExtra("REMAINING_GRAMS", projection.remainingCo2Grams)
      putExtra("DEPLETION_MILLIS", projection.depletionTimestampMillis)
      putExtra("EMPTY_MILLIS", projection.emptyTimestampMillis)
      putExtra("ALERT_MILLIS", projection.alertTimestampMillis)
      putExtra("LEAD_TIME_DAYS", projection.config.safeLeadTimeDays)
      putExtra("IS_CALIBRATED", projection.isScaleCalibrated)
    }

    val pendingIntent = PendingIntent.getBroadcast(
      context,
      ALARM_REQUEST_CODE,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    try {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.triggerAtMillis, pendingIntent)
      } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.triggerAtMillis, pendingIntent)
      } else {
        alarmManager.setExact(AlarmManager.RTC_WAKEUP, plan.triggerAtMillis, pendingIntent)
      }
    } catch (_: SecurityException) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, plan.triggerAtMillis, pendingIntent)
      } else {
        alarmManager.set(AlarmManager.RTC_WAKEUP, plan.triggerAtMillis, pendingIntent)
      }
    }
  }

  private fun cancelPendingAlarmOnly(context: Context) {
    val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    val intent = Intent(context, Co2AlarmReceiver::class.java).apply {
      action = ACTION_EXACT_ALARM
    }
    val pendingIntent = PendingIntent.getBroadcast(
      context,
      ALARM_REQUEST_CODE,
      intent,
      PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
    )
    if (pendingIntent != null) {
      alarmManager.cancel(pendingIntent)
      pendingIntent.cancel()
    }
  }

  fun cancelAlarm(context: Context) {
    cancelPendingAlarmOnly(context)
    WorkManager.getInstance(context).cancelUniqueWork(Co2DailyWatchdogWorker.WORK_NAME)
  }

  fun triggerTestNotification(context: Context): Boolean {
    createNotificationChannel(context)
    if (!canDeliverNotifications(context)) return false

    val intent = Intent(context, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val contentPendingIntent = PendingIntent.getActivity(
      context,
      NOTIFICATION_ID_TEST,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val canExact = canScheduleExactAlarms(context)
    val exactStatus = if (canExact) "Exact Alarms Active (Doze Bypass OK)" else "Standard Alarms (Allow Exact in Settings)"

    val builder = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_co2_cylinder)
      .setContentTitle("CO2 Alert System Test: Verified")
      .setContentText("Alarm system online. Status: $exactStatus")
      .setStyle(
        NotificationCompat.BigTextStyle().bigText(
          "Test alert successfully delivered! Status: $exactStatus. Check-in, refill warning, safety cutoff, pause reminder, and empty alerts are armed with a daily watchdog backup."
        )
      )
      .setPriority(NotificationCompat.PRIORITY_MAX)
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setAutoCancel(true)
      .setContentIntent(contentPendingIntent)

    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    return try {
      manager.notify(NOTIFICATION_ID_TEST, builder.build())
      true
    } catch (_: SecurityException) {
      false
    }
  }

  fun showStageNotification(
    context: Context,
    stage: AlertStage,
    projection: CylinderProjection,
    includeCylinderName: Boolean = false
  ): Boolean {
    createNotificationChannel(context)
    if (!canDeliverNotifications(context)) return false

    val dateFormatter = SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault())
    val effectiveCutoffMillis = if (projection.isScaleCalibrated) {
      projection.depletionTimestampMillis
    } else {
      projection.conservativeDepletionTimestampMillis
    }
    val cutoffDateStr = dateFormatter.format(Date(effectiveCutoffMillis))
    val emptyDateStr = dateFormatter.format(Date(projection.emptyTimestampMillis))

    val copy = Co2AlertPolicy.buildNotificationCopy(
      stage = stage,
      projection = projection,
      cutoffDateStr = cutoffDateStr,
      emptyDateStr = emptyDateStr,
      includeCylinderName = includeCylinderName
    )

    val notificationId = notificationIdFor(stage, projection.config.id)

    val intent = Intent(context, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val contentPendingIntent = PendingIntent.getActivity(
      context,
      notificationId,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val builder = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_co2_cylinder)
      .setContentTitle(copy.title)
      .setContentText(copy.body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(copy.body))
      .setPriority(if (copy.isUrgent) NotificationCompat.PRIORITY_MAX else NotificationCompat.PRIORITY_HIGH)
      .setCategory(if (copy.isUrgent) NotificationCompat.CATEGORY_ALARM else NotificationCompat.CATEGORY_REMINDER)
      .setVibrate(
        if (copy.isUrgent) longArrayOf(0, 500, 200, 500, 200, 500) else longArrayOf(0, 350, 150, 350)
      )
      .setAutoCancel(true)
      .setContentIntent(contentPendingIntent)

    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    return try {
      manager.notify(notificationId, builder.build())
      true
    } catch (_: SecurityException) {
      false
    }
  }

  fun showFallbackNotification(context: Context, intent: Intent) {
    createNotificationChannel(context)
    if (!canDeliverNotifications(context)) return

    val stage = intent.getStringExtra("ALERT_STAGE")?.let {
      runCatching { AlertStage.valueOf(it) }.getOrNull()
    }
    val cylinderId = intent.getLongExtra("CYLINDER_ID", 1L)

    when (stage) {
      AlertStage.PAUSED_REMINDER -> {
        val notificationId = notificationIdFor(AlertStage.PAUSED_REMINDER, cylinderId)
        postSimpleReminderNotification(
          context = context,
          notificationId = notificationId,
          title = "CO2 Tracking Is Still Paused",
          body = "Your CO2 has been paused for over 18 hours. Tap Resume if your solenoid is back on so remaining gas stays accurate."
        )
      }
      AlertStage.CHECK_IN -> {
        val notificationId = notificationIdFor(AlertStage.CHECK_IN, cylinderId)
        postSimpleReminderNotification(
          context = context,
          notificationId = notificationId,
          title = "CO2 Check-In: Weigh Canister to Calibrate",
          body = "Weigh your cylinder on a scale and log a check-in to lock in your real burn rate."
        )
      }
      else -> {
        if (intent.hasExtra("DEPLETION_MILLIS")) {
          val remainingGrams = intent.getDoubleExtra("REMAINING_GRAMS", 0.0).coerceAtLeast(0.0)
          val depletionMillis = intent.getLongExtra("DEPLETION_MILLIS", System.currentTimeMillis())
          val leadTimeDays = intent.getIntExtra("LEAD_TIME_DAYS", 5)
          showRefillNotification(
            context = context,
            remainingGrams = remainingGrams,
            depletionMillis = depletionMillis,
            leadTimeDays = leadTimeDays,
            isUrgentEmpty = remainingGrams <= 0.5 || depletionMillis <= System.currentTimeMillis()
          )
        }
      }
    }
  }

  private fun postSimpleReminderNotification(
    context: Context,
    notificationId: Int,
    title: String,
    body: String
  ) {
    val openIntent = Intent(context, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val contentPendingIntent = PendingIntent.getActivity(
      context,
      notificationId,
      openIntent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
    val builder = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_co2_cylinder)
      .setContentTitle(title)
      .setContentText(body)
      .setStyle(NotificationCompat.BigTextStyle().bigText(body))
      .setPriority(NotificationCompat.PRIORITY_HIGH)
      .setCategory(NotificationCompat.CATEGORY_REMINDER)
      .setVibrate(longArrayOf(0, 350, 150, 350))
      .setAutoCancel(true)
      .setContentIntent(contentPendingIntent)

    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    try {
      manager.notify(notificationId, builder.build())
    } catch (_: SecurityException) {
      // Ignore if permission revoked concurrently
    }
  }

  fun showRefillNotification(
    context: Context,
    remainingGrams: Double,
    depletionMillis: Long,
    leadTimeDays: Int,
    isUrgentEmpty: Boolean
  ) {
    createNotificationChannel(context)
    if (!canDeliverNotifications(context)) return

    val intent = Intent(context, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
    }
    val contentPendingIntent = PendingIntent.getActivity(
      context,
      NOTIFICATION_ID_REFILL,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    val dateFormatter = SimpleDateFormat("EEE, dd MMM yyyy", Locale.getDefault())
    val depletionDateStr = dateFormatter.format(Date(depletionMillis))

    val remainingDaysApprox = ((depletionMillis - System.currentTimeMillis()) / 86_400_000.0).coerceAtLeast(0.0)
    val daysStr = when {
      remainingDaysApprox < 1.0 -> "< 1 day"
      else -> "~${kotlin.math.ceil(remainingDaysApprox).toInt()} days"
    }

    val title = if (isUrgentEmpty) {
      "CRITICAL: Aquarium CO2 Cylinder At Safety Cutoff!"
    } else {
      "CO2 Refill Warning: $daysStr Remaining"
    }

    val safeGrams = remainingGrams.coerceAtLeast(0.0).roundToInt()
    val content = if (isUrgentEmpty) {
      "Remaining CO2 is at or below safety cutoff (~${safeGrams}g remaining). Check canister weight and prepare refill immediately."
    } else {
      "Estimated CO2: ~${safeGrams}g. Safety cutoff expected around $depletionDateStr ($leadTimeDays d lead). Time to check and arrange a refill."
    }

    val builder = NotificationCompat.Builder(context, CHANNEL_ID)
      .setSmallIcon(R.drawable.ic_co2_cylinder)
      .setContentTitle(title)
      .setContentText(content)
      .setStyle(NotificationCompat.BigTextStyle().bigText(content))
      .setPriority(NotificationCompat.PRIORITY_MAX)
      .setCategory(NotificationCompat.CATEGORY_ALARM)
      .setVibrate(longArrayOf(0, 500, 200, 500, 200, 500))
      .setAutoCancel(true)
      .setContentIntent(contentPendingIntent)

    val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    try {
      manager.notify(NOTIFICATION_ID_REFILL, builder.build())
    } catch (_: SecurityException) {
      // Ignore if permission revoked concurrently
    }
  }
}

package com.aquarium.co2tracker.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.aquarium.co2tracker.MainActivity
import com.aquarium.co2tracker.R
import com.aquarium.co2tracker.alarm.AlertStage
import com.aquarium.co2tracker.alarm.Co2AlarmScheduler
import com.aquarium.co2tracker.data.Co2Repository
import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.Co2DisplayFormat
import com.aquarium.co2tracker.domain.CylinderProjection
import com.aquarium.co2tracker.ui.components.currentLocalMinuteOfDay
import com.aquarium.co2tracker.ui.components.isSolenoidActiveAtMinute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

internal enum class WidgetTone {
  EMERALD,
  CYAN,
  AMBER,
  CORAL
}

internal data class WidgetRenderState(
  val cylinderName: String,
  val badgeText: String,
  val badgeTone: WidgetTone,
  val percentText: String,
  val percentTone: WidgetTone,
  val gramsText: String,
  val runwayText: String,
  val emptyLabel: String,
  val showPauseButton: Boolean,
  val pauseButtonText: String,
  val pauseButtonTone: WidgetTone
)

class Co2WidgetProvider : AppWidgetProvider() {

  override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
    val pendingResult = goAsync()
    scope.launch {
      try {
        renderWidgets(context, appWidgetManager, appWidgetIds)
      } finally {
        pendingResult.finish()
      }
    }
  }

  override fun onReceive(context: Context, intent: Intent) {
    super.onReceive(context, intent)
    if (intent.action == ACTION_WIDGET_TOGGLE_PAUSE) {
      val pendingResult = goAsync()
      scope.launch {
        try {
          val repo = Co2Repository(context)
          val (updatedProj, _) = repo.toggleLivePause()
          if (updatedProj != null && !updatedProj.isPaused) {
            Co2AlarmScheduler.dismissStageNotification(
              context,
              AlertStage.PAUSED_REMINDER,
              updatedProj.config.id
            )
          }
          val allProjections = repo.getAllProjections()
          Co2AlarmScheduler.scheduleForAllActive(context, allProjections)
          refreshAllWidgetsNow(context)
        } finally {
          pendingResult.finish()
        }
      }
    }
  }

  companion object {
    const val ACTION_WIDGET_TOGGLE_PAUSE = "com.aquarium.co2tracker.ACTION_WIDGET_TOGGLE_PAUSE"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal fun buildWidgetState(
      projection: CylinderProjection?,
      nowMinuteOfDay: Int = currentLocalMinuteOfDay(),
      dateFormatter: SimpleDateFormat = SimpleDateFormat("dd MMM", Locale.getDefault())
    ): WidgetRenderState {
      if (projection == null) {
        return WidgetRenderState(
          cylinderName = "AquaCO2 Pulse",
          badgeText = "SETUP",
          badgeTone = WidgetTone.CYAN,
          percentText = "--%",
          percentTone = WidgetTone.EMERALD,
          gramsText = "Tap to configure cylinder",
          runwayText = "Weight & schedule needed",
          emptyLabel = "No bottle active",
          showPauseButton = false,
          pauseButtonText = "Pause",
          pauseButtonTone = WidgetTone.AMBER
        )
      }

      val isDosingNow = projection.hasActiveBurn && !projection.isEmpty &&
        isSolenoidActiveAtMinute(
          minuteOfDay = nowMinuteOfDay,
          startMinutes = projection.currentStartMinutes,
          endMinutes = projection.currentEndMinutes
        )

      val (badgeText, badgeTone) = when {
        projection.config.bottleStatus == BottleStatus.NEEDS_REFILL || projection.isEmpty -> "EMPTY" to WidgetTone.CORAL
        projection.config.bottleStatus == BottleStatus.READY -> "READY" to WidgetTone.CYAN
        projection.config.bottleStatus == BottleStatus.SPARE_FULL -> "SPARE" to WidgetTone.CYAN
        projection.isPaused -> "PAUSED" to WidgetTone.AMBER
        !projection.hasActiveBurn -> "0 BPS" to WidgetTone.CYAN
        projection.isBelowDangerThreshold -> "CUTOFF" to WidgetTone.CORAL
        projection.isInRefillWindow -> "REFILL" to WidgetTone.AMBER
        isDosingNow -> "DOSING" to WidgetTone.EMERALD
        else -> "STANDBY" to WidgetTone.CYAN
      }

      val percentTone = when {
        projection.config.bottleStatus == BottleStatus.NEEDS_REFILL || projection.isBelowDangerThreshold || projection.isEmpty -> WidgetTone.CORAL
        projection.config.bottleStatus == BottleStatus.READY -> WidgetTone.CYAN
        projection.config.bottleStatus == BottleStatus.SPARE_FULL -> WidgetTone.CYAN
        projection.isInRefillWindow || projection.isPaused -> WidgetTone.AMBER
        !projection.hasActiveBurn -> WidgetTone.CYAN
        else -> WidgetTone.EMERALD
      }

      val percentText = "${Co2DisplayFormat.formatRemainingPercent(projection)}%"

      val runwayText = when {
        projection.config.bottleStatus == BottleStatus.READY -> "Ready to activate on tank"
        projection.config.bottleStatus == BottleStatus.SPARE_FULL -> "Full spare ready to swap"
        projection.config.bottleStatus == BottleStatus.NEEDS_REFILL || projection.isEmpty -> "Refill needed now"
        projection.isPaused -> String.format(Locale.US, "Paused • %.1fh missed", projection.pausedMissedSolenoidHours)
        !projection.hasActiveBurn -> "Tracking paused (0 BPS)"
        projection.isBelowDangerThreshold -> "Below safety cutoff!"
        projection.isInRefillWindow -> "Refill window open now"
        else -> {
          val label = Co2DisplayFormat.formatDaysLabel(projection.daysUntilRefillWindow.coerceAtLeast(0.0))
          if (label == "Under 1 day") "Refill window in <1 day" else "Refill in $label"
        }
      }

      val emptyLabel = when {
        projection.config.bottleStatus == BottleStatus.NEEDS_REFILL -> "Empty: Refill"
        projection.config.bottleStatus == BottleStatus.READY -> "Not active yet"
        projection.config.bottleStatus == BottleStatus.SPARE_FULL -> "Ready to swap"
        projection.isEmpty -> "Empty: Now"
        projection.isPaused -> "Empty: Paused"
        !projection.hasActiveBurn -> "Empty: 0 BPS"
        else -> "Empty: ${dateFormatter.format(Date(projection.emptyTimestampMillis))}"
      }

      val gramsText = String.format(
        Locale.US,
        "%,dg / %,dg CO2",
        projection.remainingCo2Grams.roundToInt(),
        projection.config.initialNetCo2Grams.roundToInt()
      )

      return WidgetRenderState(
        cylinderName = projection.config.cylinderName,
        badgeText = badgeText,
        badgeTone = badgeTone,
        percentText = percentText,
        percentTone = percentTone,
        gramsText = gramsText,
        runwayText = runwayText,
        emptyLabel = emptyLabel,
        showPauseButton = projection.config.bottleStatus == BottleStatus.ACTIVE,
        pauseButtonText = if (projection.isPaused) "Resume" else "Pause",
        pauseButtonTone = if (projection.isPaused) WidgetTone.EMERALD else WidgetTone.AMBER
      )
    }

    suspend fun refreshAllWidgetsNow(context: Context) {
      val manager = AppWidgetManager.getInstance(context)
      val ids = manager.getAppWidgetIds(ComponentName(context, Co2WidgetProvider::class.java))
      if (ids.isEmpty()) return
      runCatching { renderWidgets(context, manager, ids) }
    }

    fun updateAllWidgets(context: Context) {
      val manager = AppWidgetManager.getInstance(context)
      val ids = manager.getAppWidgetIds(ComponentName(context, Co2WidgetProvider::class.java))
      if (ids.isEmpty()) return
      scope.launch {
        runCatching { renderWidgets(context, manager, ids) }
      }
    }

    private suspend fun renderWidgets(
      context: Context,
      appWidgetManager: AppWidgetManager,
      appWidgetIds: IntArray
    ) {
      val repo = Co2Repository(context)
      val projection = repo.refreshProjection()
      val state = buildWidgetState(
        projection = projection,
        nowMinuteOfDay = currentLocalMinuteOfDay(),
        dateFormatter = SimpleDateFormat("dd MMM", Locale.getDefault())
      )

      val openAppIntent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
      }
      val openAppPending = PendingIntent.getActivity(
        context,
        5100,
        openAppIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )

      val togglePauseIntent = Intent(context, Co2WidgetProvider::class.java).apply {
        action = ACTION_WIDGET_TOGGLE_PAUSE
      }
      val togglePausePending = PendingIntent.getBroadcast(
        context,
        5101,
        togglePauseIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )

      val emerald = ContextCompat.getColor(context, R.color.widget_emerald)
      val cyan = ContextCompat.getColor(context, R.color.widget_cyan)
      val amber = ContextCompat.getColor(context, R.color.widget_amber)
      val coral = ContextCompat.getColor(context, R.color.widget_coral)

      fun resolveTone(tone: WidgetTone): Int = when (tone) {
        WidgetTone.EMERALD -> emerald
        WidgetTone.CYAN -> cyan
        WidgetTone.AMBER -> amber
        WidgetTone.CORAL -> coral
      }

      for (widgetId in appWidgetIds) {
        val views = RemoteViews(context.packageName, R.layout.widget_co2_status)
        views.setOnClickPendingIntent(R.id.widget_root, openAppPending)
        views.setTextViewText(R.id.widget_cylinder_name, state.cylinderName)
        views.setTextViewText(R.id.widget_status_badge, state.badgeText)
        views.setTextColor(R.id.widget_status_badge, resolveTone(state.badgeTone))
        views.setTextViewText(R.id.widget_percent, state.percentText)
        views.setTextColor(R.id.widget_percent, resolveTone(state.percentTone))
        views.setTextViewText(R.id.widget_grams, state.gramsText)
        views.setTextViewText(R.id.widget_runway, state.runwayText)
        views.setTextViewText(R.id.widget_empty_date, state.emptyLabel)

        if (state.showPauseButton) {
          views.setViewVisibility(R.id.widget_pause_button, View.VISIBLE)
          views.setTextViewText(R.id.widget_pause_button, state.pauseButtonText)
          views.setTextColor(R.id.widget_pause_button, resolveTone(state.pauseButtonTone))
          views.setOnClickPendingIntent(R.id.widget_pause_button, togglePausePending)
        } else {
          views.setViewVisibility(R.id.widget_pause_button, View.GONE)
        }

        appWidgetManager.updateAppWidget(widgetId, views)
      }
    }
  }
}

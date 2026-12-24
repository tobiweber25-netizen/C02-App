package com.aquarium.co2tracker.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.aquarium.co2tracker.MainActivity
import com.aquarium.co2tracker.R
import com.aquarium.co2tracker.data.Co2Repository
import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.Co2DisplayFormat
import com.aquarium.co2tracker.domain.CylinderProjection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal enum class WidgetTone {
  EMERALD,
  AMBER,
  CORAL,
  INACTIVE
}

internal data class CompactWidgetState(
  val isActive: Boolean,
  val activeCylinderId: Long?,
  val fillFraction: Float,
  val dangerThresholdFraction: Float,
  val percentDigits: String,
  val showPercentSign: Boolean,
  val tone: WidgetTone
) {
  val readoutText: String
    get() = if (showPercentSign) "$percentDigits%" else percentDigits
}

/**
 * Compact 1x2 tall-and-thin vertical fill gauge widget for the active CO2 cylinder.
 */
class Co2WidgetProvider : AppWidgetProvider() {

  override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
    val pendingResult = goAsync()
    scope.launch {
      try {
        renderWidgetsForOrientation(
          context = context,
          appWidgetManager = appWidgetManager,
          appWidgetIds = appWidgetIds,
          orientation = GaugeOrientation.VERTICAL
        )
      } finally {
        pendingResult.finish()
      }
    }
  }

  override fun onAppWidgetOptionsChanged(
    context: Context,
    appWidgetManager: AppWidgetManager,
    appWidgetId: Int,
    newOptions: Bundle
  ) {
    val pendingResult = goAsync()
    scope.launch {
      try {
        renderWidgetsForOrientation(
          context = context,
          appWidgetManager = appWidgetManager,
          appWidgetIds = intArrayOf(appWidgetId),
          orientation = GaugeOrientation.VERTICAL,
          overrideOptions = newOptions
        )
      } finally {
        pendingResult.finish()
      }
    }
  }

  companion object {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()

    /**
     * Resolves the active CO2 cylinder strictly from [BottleStatus.ACTIVE] bottles:
     * prefers the currently selected cylinder if active, otherwise the first active bottle.
     * Returns null when no active cylinder exists.
     */
    internal fun resolveActiveProjection(projections: List<CylinderProjection>): CylinderProjection? =
      projections.firstOrNull { it.config.isSelected && it.config.bottleStatus == BottleStatus.ACTIVE }
        ?: projections.firstOrNull { it.config.bottleStatus == BottleStatus.ACTIVE }

    internal fun buildCompactWidgetState(projection: CylinderProjection?): CompactWidgetState {
      if (projection == null || projection.config.bottleStatus != BottleStatus.ACTIVE) {
        return CompactWidgetState(
          isActive = false,
          activeCylinderId = null,
          fillFraction = 0f,
          dangerThresholdFraction = 0f,
          percentDigits = "--",
          showPercentSign = false,
          tone = WidgetTone.INACTIVE
        )
      }

      val fillFraction = (projection.remainingTotalPercent / 100.0).toFloat().coerceIn(0f, 1f)
      val dangerFraction = if (projection.config.dangerThresholdPercent <= 0.0) {
        0f
      } else {
        (projection.config.dangerThresholdPercent / 100.0).toFloat().coerceIn(0f, 0.95f)
      }
      val tone = when {
        projection.isBelowDangerThreshold || projection.isEmpty -> WidgetTone.CORAL
        projection.isInRefillWindow || projection.remainingTotalPercent <= 25.0 || projection.isPaused ->
          WidgetTone.AMBER
        else -> WidgetTone.EMERALD
      }

      return CompactWidgetState(
        isActive = true,
        activeCylinderId = projection.config.id,
        fillFraction = fillFraction,
        dangerThresholdFraction = dangerFraction,
        percentDigits = Co2DisplayFormat.formatRemainingPercent(projection),
        showPercentSign = true,
        tone = tone
      )
    }

    internal fun createLaunchIntent(context: Context, activeCylinderId: Long?): Intent =
      Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or
          Intent.FLAG_ACTIVITY_CLEAR_TOP or
          Intent.FLAG_ACTIVITY_SINGLE_TOP
        putExtra(MainActivity.EXTRA_OPEN_ACTIVE_CYLINDER, true)
        if (activeCylinderId != null) {
          putExtra(MainActivity.EXTRA_TARGET_CYLINDER_ID, activeCylinderId)
        }
      }

    internal fun resolveWidgetDimensionsDp(
      context: Context,
      orientation: GaugeOrientation,
      options: Bundle?
    ): Triple<Float, Float, Float> {
      val isLandscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
      val minW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
      val maxW = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 0) ?: 0
      val minH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
      val maxH = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 0) ?: 0

      // On Android AppWidgetOptions: portrait uses (MIN_WIDTH, MAX_HEIGHT); landscape uses (MAX_WIDTH, MIN_HEIGHT).
      val activeW = if (isLandscape) (if (maxW > 0) maxW else minW) else (if (minW > 0) minW else maxW)
      val activeH = if (isLandscape) (if (minH > 0) minH else maxH) else (if (maxH > 0) maxH else minH)

      return when (orientation) {
        GaugeOrientation.VERTICAL -> {
          val widgetW = (if (activeW > 0) activeW else 58).toFloat()
          val widgetH = (if (activeH > 0) activeH else 128).toFloat()
          val innerW = (widgetW - 16f).coerceIn(28f, 140f)
          val innerH = (widgetH - 44f).coerceIn(54f, 320f)
          val textDp = when {
            widgetW < 52f -> 12f
            widgetW < 64f -> 13.5f
            widgetW < 82f -> 15f
            else -> 16f
          }
          Triple(innerW, innerH, textDp)
        }

        GaugeOrientation.HORIZONTAL -> {
          val widgetW = (if (activeW > 0) activeW else 148).toFloat()
          val innerW = (widgetW - 76f).coerceIn(48f, 300f)
          val innerH = 16f // Matches fixed 16dp ImageView height in widget_co2_horizontal.xml
          val textDp = when {
            widgetW < 126f -> 13.5f
            else -> 15.5f
          }
          Triple(innerW, innerH, textDp)
        }
      }
    }

    internal fun buildRemoteViews(
      context: Context,
      state: CompactWidgetState,
      orientation: GaugeOrientation,
      options: Bundle?
    ): RemoteViews {
      val layoutRes = when (orientation) {
        GaugeOrientation.VERTICAL -> R.layout.widget_co2_vertical
        GaugeOrientation.HORIZONTAL -> R.layout.widget_co2_horizontal
      }

      val (gaugeWidthDp, gaugeHeightDp, textDp) = resolveWidgetDimensionsDp(context, orientation, options)

      val gaugeBitmap = Co2WidgetGaugeRenderer.renderGaugeBitmap(
        context = context,
        state = state,
        orientation = orientation,
        widthDp = gaugeWidthDp,
        heightDp = gaugeHeightDp
      )

      val launchIntent = createLaunchIntent(context, state.activeCylinderId)
      val requestCode = if (orientation == GaugeOrientation.VERTICAL) 5100 else 5102
      val openAppPending = PendingIntent.getActivity(
        context,
        requestCode,
        launchIntent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
      )

      val views = RemoteViews(context.packageName, layoutRes)
      views.setInt(
        R.id.widget_root,
        "setBackgroundResource",
        if (state.isActive) R.drawable.widget_glass_bg else R.drawable.widget_glass_bg_inactive
      )
      views.setOnClickPendingIntent(R.id.widget_root, openAppPending)
      views.setImageViewBitmap(R.id.widget_gauge_image, gaugeBitmap)
      views.setTextViewTextSize(R.id.widget_percent, TypedValue.COMPLEX_UNIT_DIP, textDp)
      views.setTextViewText(R.id.widget_percent, buildStyledReadout(context, state))
      views.setContentDescription(
        R.id.widget_root,
        if (state.isActive) "Active CO2 cylinder ${state.readoutText}" else "No active CO2 cylinder"
      )
      return views
    }

    private fun buildStyledReadout(context: Context, state: CompactWidgetState): CharSequence {
      val primaryInk = ContextCompat.getColor(context, R.color.widget_ink_primary)
      val mutedInk = ContextCompat.getColor(context, R.color.widget_ink_tertiary)
      if (!state.isActive || !state.showPercentSign) {
        return SpannableString(state.readoutText).apply {
          setSpan(ForegroundColorSpan(mutedInk), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
      }

      val accent = when (state.tone) {
        WidgetTone.EMERALD -> ContextCompat.getColor(context, R.color.widget_emerald)
        WidgetTone.AMBER -> ContextCompat.getColor(context, R.color.widget_amber)
        WidgetTone.CORAL -> ContextCompat.getColor(context, R.color.widget_coral)
        WidgetTone.INACTIVE -> mutedInk
      }

      val text = state.readoutText
      val digitsEnd = state.percentDigits.length
      return SpannableString(text).apply {
        setSpan(ForegroundColorSpan(primaryInk), 0, digitsEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(ForegroundColorSpan(accent), digitsEnd, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        setSpan(RelativeSizeSpan(0.76f), digitsEnd, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
      }
    }

    suspend fun refreshAllWidgetsNow(context: Context) {
      val manager = AppWidgetManager.getInstance(context)
      val verticalIds = manager.getAppWidgetIds(ComponentName(context, Co2WidgetProvider::class.java))
      val horizontalIds = manager.getAppWidgetIds(ComponentName(context, Co2HorizontalWidgetProvider::class.java))
      if (verticalIds.isEmpty() && horizontalIds.isEmpty()) return

      refreshMutex.withLock {
        runCatching {
          val state = loadCurrentCompactState(context)
          if (verticalIds.isNotEmpty()) {
            applyStateToWidgets(context, manager, verticalIds, state, GaugeOrientation.VERTICAL)
          }
          if (horizontalIds.isNotEmpty()) {
            applyStateToWidgets(context, manager, horizontalIds, state, GaugeOrientation.HORIZONTAL)
          }
        }
      }
    }

    fun updateAllWidgets(context: Context) {
      val manager = AppWidgetManager.getInstance(context)
      val verticalIds = manager.getAppWidgetIds(ComponentName(context, Co2WidgetProvider::class.java))
      val horizontalIds = manager.getAppWidgetIds(ComponentName(context, Co2HorizontalWidgetProvider::class.java))
      if (verticalIds.isEmpty() && horizontalIds.isEmpty()) return

      scope.launch {
        refreshAllWidgetsNow(context)
      }
    }

    internal suspend fun renderWidgetsForOrientation(
      context: Context,
      appWidgetManager: AppWidgetManager,
      appWidgetIds: IntArray,
      orientation: GaugeOrientation,
      overrideOptions: Bundle? = null
    ) {
      if (appWidgetIds.isEmpty()) return
      refreshMutex.withLock {
        val state = loadCurrentCompactState(context)
        applyStateToWidgets(context, appWidgetManager, appWidgetIds, state, orientation, overrideOptions)
      }
    }

    private suspend fun loadCurrentCompactState(context: Context): CompactWidgetState {
      val repo = Co2Repository(context)
      val activeProjection = resolveActiveProjection(repo.getAllProjections())
      return buildCompactWidgetState(activeProjection)
    }

    private fun applyStateToWidgets(
      context: Context,
      appWidgetManager: AppWidgetManager,
      appWidgetIds: IntArray,
      state: CompactWidgetState,
      orientation: GaugeOrientation,
      overrideOptions: Bundle? = null
    ) {
      for (widgetId in appWidgetIds) {
        val options = overrideOptions ?: appWidgetManager.getAppWidgetOptions(widgetId)
        val views = buildRemoteViews(context, state, orientation, options)
        appWidgetManager.updateAppWidget(widgetId, views)
      }
    }
  }
}

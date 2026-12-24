package com.aquarium.co2tracker.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Compact 2x1 (resizable to 3x1/4x1) long-and-narrow horizontal fill strip widget
 * for the active CO2 cylinder.
 */
class Co2HorizontalWidgetProvider : AppWidgetProvider() {

  override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
    val pendingResult = goAsync()
    scope.launch {
      try {
        Co2WidgetProvider.renderWidgetsForOrientation(
          context = context,
          appWidgetManager = appWidgetManager,
          appWidgetIds = appWidgetIds,
          orientation = GaugeOrientation.HORIZONTAL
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
        Co2WidgetProvider.renderWidgetsForOrientation(
          context = context,
          appWidgetManager = appWidgetManager,
          appWidgetIds = intArrayOf(appWidgetId),
          orientation = GaugeOrientation.HORIZONTAL,
          overrideOptions = newOptions
        )
      } finally {
        pendingResult.finish()
      }
    }
  }

  companion object {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  }
}

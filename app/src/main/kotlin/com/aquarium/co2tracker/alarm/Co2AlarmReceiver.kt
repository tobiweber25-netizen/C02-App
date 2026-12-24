package com.aquarium.co2tracker.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.aquarium.co2tracker.data.Co2Repository
import com.aquarium.co2tracker.widget.Co2WidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class Co2AlarmReceiver : BroadcastReceiver() {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override fun onReceive(context: Context, intent: Intent?) {
    val pendingResult = goAsync()
    scope.launch {
      try {
        val repository = Co2Repository(context)
        val allProjections = repository.getAllProjections()
        Co2AlarmScheduler.evaluateAndNotifyAllActive(context, allProjections, updateWidgets = false)
        Co2WidgetProvider.refreshAllWidgetsNow(context)
      } catch (_: Exception) {
        if (intent != null) {
          Co2AlarmScheduler.showFallbackNotification(context, intent)
        }
      } finally {
        pendingResult?.finish()
      }
    }
  }
}

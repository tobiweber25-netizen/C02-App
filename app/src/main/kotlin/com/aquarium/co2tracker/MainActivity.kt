package com.aquarium.co2tracker

import android.content.Intent
import android.graphics.Color as AndroidColor
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.aquarium.co2tracker.ui.theme.CO2CylinderTrackerTheme

data class WidgetLaunchRequest(
  val token: Long,
  val targetCylinderId: Long?
)

class MainActivity : ComponentActivity() {
  private var widgetLaunchRequest by mutableStateOf<WidgetLaunchRequest?>(null)

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    handleWidgetIntent(intent)

    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
    )
    setContent {
      CO2CylinderTrackerTheme {
        Surface(
          modifier = Modifier.fillMaxSize(),
          color = MaterialTheme.colorScheme.background
        ) {
          MainNavigation(widgetLaunchRequest = widgetLaunchRequest)
        }
      }
    }
  }

  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    handleWidgetIntent(intent)
  }

  private fun handleWidgetIntent(launchIntent: Intent?) {
    if (launchIntent?.getBooleanExtra(EXTRA_OPEN_ACTIVE_CYLINDER, false) == true) {
      val targetId = if (launchIntent.hasExtra(EXTRA_TARGET_CYLINDER_ID)) {
        launchIntent.getLongExtra(EXTRA_TARGET_CYLINDER_ID, -1L).takeIf { it > 0L }
      } else {
        null
      }
      widgetLaunchRequest = WidgetLaunchRequest(
        token = System.nanoTime(),
        targetCylinderId = targetId
      )
      launchIntent.removeExtra(EXTRA_OPEN_ACTIVE_CYLINDER)
      launchIntent.removeExtra(EXTRA_TARGET_CYLINDER_ID)
    }
  }

  companion object {
    const val EXTRA_OPEN_ACTIVE_CYLINDER = "com.aquarium.co2tracker.EXTRA_OPEN_ACTIVE_CYLINDER"
    const val EXTRA_TARGET_CYLINDER_ID = "com.aquarium.co2tracker.EXTRA_TARGET_CYLINDER_ID"
  }
}

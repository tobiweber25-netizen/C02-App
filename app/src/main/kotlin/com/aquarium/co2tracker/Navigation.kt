package com.aquarium.co2tracker

import androidx.compose.runtime.Composable
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.ui.NavDisplay
import com.aquarium.co2tracker.ui.main.MainScreen

@Composable
fun MainNavigation(widgetLaunchRequest: WidgetLaunchRequest? = null) {
  val backStack = rememberNavBackStack(Main)

  NavDisplay(
    backStack = backStack,
    onBack = { backStack.removeLastOrNull() },
    entryProvider =
      entryProvider {
        entry<Main> {
          MainScreen(widgetLaunchRequest = widgetLaunchRequest)
        }
      },
  )
}

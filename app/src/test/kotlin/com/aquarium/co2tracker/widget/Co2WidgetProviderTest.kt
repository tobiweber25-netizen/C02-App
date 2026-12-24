package com.aquarium.co2tracker.widget

import android.app.Application
import android.os.Bundle
import androidx.test.core.app.ApplicationProvider
import com.aquarium.co2tracker.MainActivity
import com.aquarium.co2tracker.data.Co2DatabaseHelper
import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.Co2DisplayFormat
import com.aquarium.co2tracker.domain.Co2PhysicsEngine
import com.aquarium.co2tracker.domain.CylinderConfig
import com.aquarium.co2tracker.domain.LedgerEvent
import com.aquarium.co2tracker.domain.LedgerEventType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class Co2WidgetProviderTest {

  private lateinit var context: Application
  private val zone: ZoneId = ZoneId.systemDefault()

  private fun epochMillis(year: Int, month: Int, day: Int, hour: Int, minute: Int = 0): Long =
    ZonedDateTime.of(LocalDateTime.of(year, month, day, hour, minute), zone).toInstant().toEpochMilli()

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    Co2DatabaseHelper.resetInstanceForTests()
    context.deleteDatabase(Co2DatabaseHelper.DATABASE_NAME)
  }

  @After
  fun tearDown() {
    Co2DatabaseHelper.resetInstanceForTests()
    context.deleteDatabase(Co2DatabaseHelper.DATABASE_NAME)
  }

  private fun baseConfig(
    id: Long = 1L,
    setupMillis: Long,
    status: BottleStatus = BottleStatus.ACTIVE,
    isSelected: Boolean = true,
    bps: Double = 1.5,
    pausedSince: Long? = null
  ) = CylinderConfig(
    id = id,
    cylinderName = "ADA 90P",
    tareWeightGrams = 3350.0,
    fullGrossWeightGrams = 4850.0,
    workingPressureValue = 2.5,
    atmosphericPressureKpa = 83.0,
    solenoidStartMinutes = 10 * 60,
    solenoidEndMinutes = 18 * 60,
    startingBps = bps,
    dangerThresholdPercent = 10.0,
    notificationLeadTimeDays = 5,
    setupTimestampMillis = setupMillis,
    bottleStatus = status,
    isSelected = isSelected,
    pausedSinceMillis = pausedSince,
    carriedGramsPerBubble = 0.00020
  )

  @Test
  fun resolveActiveProjectionSelectsOnlyActiveCylinder() {
    val setup = epochMillis(2026, 5, 1, 9, 0)
    val now = epochMillis(2026, 5, 1, 12, 0)

    val spareSelected = Co2PhysicsEngine.evaluateLedger(
      baseConfig(id = 2L, setupMillis = setup, status = BottleStatus.SPARE_FULL, isSelected = true),
      emptyList(),
      now,
      zone
    )
    val activeUnselected = Co2PhysicsEngine.evaluateLedger(
      baseConfig(id = 1L, setupMillis = setup, status = BottleStatus.ACTIVE, isSelected = false),
      emptyList(),
      now,
      zone
    )
    val readyOnly = Co2PhysicsEngine.evaluateLedger(
      baseConfig(id = 3L, setupMillis = setup, status = BottleStatus.READY, isSelected = true),
      emptyList(),
      now,
      zone
    )

    // When a spare is selected in the app, widget still tracks the ACTIVE cylinder
    val resolved = Co2WidgetProvider.resolveActiveProjection(listOf(spareSelected, activeUnselected))
    assertEquals(1L, resolved?.config?.id)

    // When no ACTIVE cylinder exists (only spare/ready), widget resolves null
    assertNull(Co2WidgetProvider.resolveActiveProjection(listOf(spareSelected, readyOnly)))
    assertNull(Co2WidgetProvider.resolveActiveProjection(emptyList()))
  }

  @Test
  fun buildCompactWidgetStateHandlesAllFillAndInactiveStates() {
    // 1. No active cylinder -> empty dimmed state with "--"
    val inactive = Co2WidgetProvider.buildCompactWidgetState(null)
    assertFalse(inactive.isActive)
    assertNull(inactive.activeCylinderId)
    assertEquals("--", inactive.readoutText)
    assertEquals(0f, inactive.fillFraction, 0.0001f)
    assertEquals(WidgetTone.INACTIVE, inactive.tone)

    val setup = epochMillis(2026, 5, 1, 9, 0)

    // Non-active bottles never display as active
    val readyProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setupMillis = setup, status = BottleStatus.READY), emptyList(), setup, zone)
    val spareProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setupMillis = setup, status = BottleStatus.SPARE_FULL), emptyList(), setup, zone)
    val needsRefillProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setupMillis = setup, status = BottleStatus.NEEDS_REFILL), emptyList(), setup, zone)
    assertFalse(Co2WidgetProvider.buildCompactWidgetState(readyProj).isActive)
    assertFalse(Co2WidgetProvider.buildCompactWidgetState(spareProj).isActive)
    assertFalse(Co2WidgetProvider.buildCompactWidgetState(needsRefillProj).isActive)

    // 2. Healthy active cylinder -> Emerald tone + exact percentage
    val healthyProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setupMillis = setup), emptyList(), epochMillis(2026, 5, 1, 12, 0), zone)
    val healthy = Co2WidgetProvider.buildCompactWidgetState(healthyProj)
    assertTrue(healthy.isActive)
    assertEquals(1L, healthy.activeCylinderId)
    assertEquals(WidgetTone.EMERALD, healthy.tone)
    assertEquals("${Co2DisplayFormat.formatRemainingPercent(healthyProj)}%", healthy.readoutText)
    assertEquals(0.10f, healthy.dangerThresholdFraction, 0.001f)

    // 3. Paused active cylinder -> Amber tone
    val pausedProj = Co2PhysicsEngine.evaluateLedger(
      baseConfig(setupMillis = setup, pausedSince = epochMillis(2026, 5, 1, 10, 0)),
      emptyList(),
      epochMillis(2026, 5, 1, 12, 0),
      zone
    )
    assertEquals(WidgetTone.AMBER, Co2WidgetProvider.buildCompactWidgetState(pausedProj).tone)

    // 4. Refill window open -> Amber tone
    val refillScale = LedgerEvent(
      id = 2L, cylinderId = 1L, timestampMillis = setup + 60_000L,
      eventType = LedgerEventType.SCALE_CALIBRATION, bps = 1.5,
      solenoidStartMinutes = 600, solenoidEndMinutes = 1080, scaleWeightGrams = 3350.0 + 180.0
    )
    val refillProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setupMillis = setup), listOf(refillScale), setup + 60_000L, zone)
    val refillState = Co2WidgetProvider.buildCompactWidgetState(refillProj)
    assertEquals(WidgetTone.AMBER, refillState.tone)
    assertEquals("12%", refillState.readoutText)

    // 5. Below safety cutoff -> Coral tone
    val cutoffProj = Co2PhysicsEngine.evaluateLedger(
      baseConfig(setupMillis = setup),
      listOf(refillScale.copy(scaleWeightGrams = 3350.0 + 100.0)),
      setup + 60_000L,
      zone
    )
    val cutoffState = Co2WidgetProvider.buildCompactWidgetState(cutoffProj)
    assertEquals(WidgetTone.CORAL, cutoffState.tone)
    assertEquals("7%", cutoffState.readoutText)

    // 6. Sub-1% and Empty (0%)
    val subOneProj = Co2PhysicsEngine.evaluateLedger(
      baseConfig(setupMillis = setup),
      listOf(refillScale.copy(scaleWeightGrams = 3355.0)),
      setup + 60_000L,
      zone
    )
    val subOneState = Co2WidgetProvider.buildCompactWidgetState(subOneProj)
    assertEquals("<1%", subOneState.readoutText)
    assertEquals(WidgetTone.CORAL, subOneState.tone)

    val emptyProj = Co2PhysicsEngine.evaluateLedger(
      baseConfig(setupMillis = setup),
      listOf(refillScale.copy(scaleWeightGrams = 3350.3)),
      setup + 60_000L,
      zone
    )
    val emptyState = Co2WidgetProvider.buildCompactWidgetState(emptyProj)
    assertEquals("0%", emptyState.readoutText)
    assertEquals(WidgetTone.CORAL, emptyState.tone)
  }

  @Test
  fun verticalAndHorizontalRenderersProduceValidBitmapsAndRemoteViews() {
    val activeState = CompactWidgetState(
      isActive = true,
      activeCylinderId = 42L,
      fillFraction = 0.68f,
      dangerThresholdFraction = 0.10f,
      percentDigits = "68",
      showPercentSign = true,
      tone = WidgetTone.EMERALD
    )
    val inactiveState = Co2WidgetProvider.buildCompactWidgetState(null)

    for (orientation in GaugeOrientation.entries) {
      val activeBitmap = Co2WidgetGaugeRenderer.renderGaugeBitmap(context, activeState, orientation, 60f, 120f)
      assertTrue(activeBitmap.width > 0 && activeBitmap.height > 0)

      val inactiveBitmap = Co2WidgetGaugeRenderer.renderGaugeBitmap(context, inactiveState, orientation, 140f, 18f)
      assertTrue(inactiveBitmap.width > 0 && inactiveBitmap.height > 0)

      val views = Co2WidgetProvider.buildRemoteViews(context, activeState, orientation, Bundle())
      assertNotNull(views)
    }

    val launchIntent = Co2WidgetProvider.createLaunchIntent(context, 42L)
    assertTrue(launchIntent.getBooleanExtra(MainActivity.EXTRA_OPEN_ACTIVE_CYLINDER, false))
    assertEquals(42L, launchIntent.getLongExtra(MainActivity.EXTRA_TARGET_CYLINDER_ID, -1L))
  }

  @Test
  fun resolveWidgetDimensionsMatchesPortraitHeightAndFixedHorizontalBarHeight() {
    val verticalOptions = Bundle().apply {
      putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 50)
      putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, 90)
      putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 96)
      putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 168)
    }
    val (vW, vH, vTextDp) = Co2WidgetProvider.resolveWidgetDimensionsDp(
      context = context,
      orientation = GaugeOrientation.VERTICAL,
      options = verticalOptions
    )
    assertEquals(34f, vW, 0.01f)
    assertEquals(124f, vH, 0.01f) // Uses portrait MAX_HEIGHT (168 - 44), not landscape MIN_HEIGHT (96 - 44)
    assertEquals(12f, vTextDp, 0.01f) // Narrow 1x2 cell clamps text size so "100%" never clips

    val horizontalOptions = Bundle().apply {
      putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 160)
      putInt(android.appwidget.AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 72)
    }
    val (hW, hH, hTextDp) = Co2WidgetProvider.resolveWidgetDimensionsDp(
      context = context,
      orientation = GaugeOrientation.HORIZONTAL,
      options = horizontalOptions
    )
    assertEquals(84f, hW, 0.01f)
    assertEquals(16f, hH, 0.01f) // Matches fixed 16dp ImageView height in widget_co2_horizontal.xml
    assertEquals(15.5f, hTextDp, 0.01f)
  }
}

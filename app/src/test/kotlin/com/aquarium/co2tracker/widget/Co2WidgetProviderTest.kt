package com.aquarium.co2tracker.widget

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.aquarium.co2tracker.data.Co2DatabaseHelper
import com.aquarium.co2tracker.data.Co2Repository
import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.Co2DisplayFormat
import com.aquarium.co2tracker.domain.Co2PhysicsEngine
import com.aquarium.co2tracker.domain.CylinderConfig
import com.aquarium.co2tracker.domain.LedgerEvent
import com.aquarium.co2tracker.domain.LedgerEventType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Date
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class Co2WidgetProviderTest {

  private lateinit var context: Application
  private val dateFmt = SimpleDateFormat("dd MMM", Locale.US)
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
    setupMillis: Long,
    status: BottleStatus = BottleStatus.ACTIVE,
    bps: Double = 1.5,
    pausedSince: Long? = null
  ) = CylinderConfig(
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
    pausedSinceMillis = pausedSince,
    carriedGramsPerBubble = 0.00020
  )

  @Test
  fun buildWidgetStateMatchesCoreProjectionAcrossAllTenStates() {
    // 1. Unconfigured
    val unconf = Co2WidgetProvider.buildWidgetState(null, 12 * 60, dateFmt)
    assertEquals("SETUP", unconf.badgeText)
    assertEquals("--%", unconf.percentText)
    assertFalse(unconf.showPauseButton)

    val setup = epochMillis(2026, 5, 1, 9, 0)

    // 2. Active & Dosing (12:00 inside 10:00-18:00)
    val dosingProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setup), emptyList(), epochMillis(2026, 5, 1, 12, 0), zone)
    val dosing = Co2WidgetProvider.buildWidgetState(dosingProj, 12 * 60, dateFmt)
    assertEquals("DOSING", dosing.badgeText)
    assertEquals(WidgetTone.EMERALD, dosing.badgeTone)
    assertEquals("${Co2DisplayFormat.formatRemainingPercent(dosingProj)}%", dosing.percentText)
    assertEquals("Empty: ${dateFmt.format(Date(dosingProj.emptyTimestampMillis))}", dosing.emptyLabel)
    assertTrue(dosing.showPauseButton)
    assertEquals("Pause", dosing.pauseButtonText)

    // 3. Active & Standby (20:00 outside 10:00-18:00)
    val standby = Co2WidgetProvider.buildWidgetState(dosingProj, 20 * 60, dateFmt)
    assertEquals("STANDBY", standby.badgeText)
    assertEquals(WidgetTone.CYAN, standby.badgeTone)

    // 4. 0 BPS
    val zeroBpsProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setup, bps = 0.0), emptyList(), setup, zone)
    val zeroBps = Co2WidgetProvider.buildWidgetState(zeroBpsProj, 12 * 60, dateFmt)
    assertEquals("0 BPS", zeroBps.badgeText)
    assertEquals("Empty: 0 BPS", zeroBps.emptyLabel)
    assertEquals("Tracking paused (0 BPS)", zeroBps.runwayText)

    // 5. Paused (2 active hours missed between 10:00 and 12:00)
    val pauseAt = epochMillis(2026, 5, 1, 10, 0)
    val pausedProj = Co2PhysicsEngine.evaluateLedger(
      baseConfig(setup, pausedSince = pauseAt),
      emptyList(),
      epochMillis(2026, 5, 1, 12, 0),
      zone
    )
    val paused = Co2WidgetProvider.buildWidgetState(pausedProj, 12 * 60, dateFmt)
    assertEquals("PAUSED", paused.badgeText)
    assertEquals("Resume", paused.pauseButtonText)
    assertEquals("Empty: Paused", paused.emptyLabel)
    assertTrue(paused.runwayText.contains("2.0h missed"))

    // 6. Refill window open (200g remaining on 1500g bottle, cutoff = 150g, lead = 5d at ~8.64g/d -> ~43g lead)
    val refillScale = LedgerEvent(
      id = 2L, cylinderId = 1L, timestampMillis = setup + 60_000L,
      eventType = LedgerEventType.SCALE_CALIBRATION, bps = 1.5,
      solenoidStartMinutes = 600, solenoidEndMinutes = 1080, scaleWeightGrams = 3350.0 + 180.0
    )
    val refillProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setup), listOf(refillScale), setup + 60_000L, zone)
    assertTrue(refillProj.isInRefillWindow && !refillProj.isBelowDangerThreshold)
    val refill = Co2WidgetProvider.buildWidgetState(refillProj, 12 * 60, dateFmt)
    assertEquals("REFILL", refill.badgeText)
    assertEquals("Refill window open now", refill.runwayText)

    // 7. Below safety cutoff (100g remaining < 150g cutoff)
    val cutoffScale = refillScale.copy(scaleWeightGrams = 3350.0 + 100.0)
    val cutoffProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setup), listOf(cutoffScale), setup + 60_000L, zone)
    val cutoff = Co2WidgetProvider.buildWidgetState(cutoffProj, 12 * 60, dateFmt)
    assertEquals("CUTOFF", cutoff.badgeText)
    assertEquals(WidgetTone.CORAL, cutoff.badgeTone)
    assertEquals("Below safety cutoff!", cutoff.runwayText)

    // 8. Empty (0.3g remaining -> 0% and EMPTY) & <1% (5g remaining on 1500g)
    val tinyEmptyScale = refillScale.copy(scaleWeightGrams = 3350.3)
    val tinyEmptyProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setup), listOf(tinyEmptyScale), setup + 60_000L, zone)
    val tinyEmpty = Co2WidgetProvider.buildWidgetState(tinyEmptyProj, 12 * 60, dateFmt)
    assertEquals("EMPTY", tinyEmpty.badgeText)
    assertEquals("0%", tinyEmpty.percentText)
    assertEquals("Empty: Now", tinyEmpty.emptyLabel)

    val subOnePctScale = refillScale.copy(scaleWeightGrams = 3355.0)
    val subOnePctProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setup), listOf(subOnePctScale), setup + 60_000L, zone)
    val subOnePct = Co2WidgetProvider.buildWidgetState(subOnePctProj, 12 * 60, dateFmt)
    assertEquals("<1%", subOnePct.percentText)
    assertEquals("CUTOFF", subOnePct.badgeText)

    // 9. Spare full
    val spareProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setup, status = BottleStatus.SPARE_FULL), emptyList(), setup, zone)
    val spare = Co2WidgetProvider.buildWidgetState(spareProj, 12 * 60, dateFmt)
    assertEquals("SPARE", spare.badgeText)
    assertEquals("Ready to swap", spare.emptyLabel)
    assertFalse(spare.showPauseButton)

    // 9b. Ready to activate
    val readyProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setup, status = BottleStatus.READY), emptyList(), setup, zone)
    val ready = Co2WidgetProvider.buildWidgetState(readyProj, 12 * 60, dateFmt)
    assertEquals("READY", ready.badgeText)
    assertEquals(WidgetTone.CYAN, ready.badgeTone)
    assertEquals(WidgetTone.CYAN, ready.percentTone)
    assertEquals("Ready to activate on tank", ready.runwayText)
    assertEquals("Not active yet", ready.emptyLabel)
    assertFalse(ready.showPauseButton)

    // 10. Needs refill
    val needsRefillProj = Co2PhysicsEngine.evaluateLedger(baseConfig(setup, status = BottleStatus.NEEDS_REFILL), emptyList(), setup, zone)
    val needsRefill = Co2WidgetProvider.buildWidgetState(needsRefillProj, 12 * 60, dateFmt)
    assertEquals("EMPTY", needsRefill.badgeText)
    assertEquals("Empty: Refill", needsRefill.emptyLabel)
    assertFalse(needsRefill.showPauseButton)
  }

  @Test
  fun widgetOneTapPauseAndResumePersistsThroughRepository() = runBlocking {
    val repo = Co2Repository(context, Dispatchers.Unconfined)
    val setup = System.currentTimeMillis() - 3_600_000L
    repo.addNewCylinder(baseConfig(setupMillis = setup))
    assertFalse(repo.refreshProjection()!!.isPaused)

    val provider = Co2WidgetProvider()
    val toggleIntent = Intent(Co2WidgetProvider.ACTION_WIDGET_TOGGLE_PAUSE)

    // Tap 1: Pause
    provider.onReceive(context, toggleIntent)
    var waited = 0
    while (repo.getConfig()?.isPaused != true && waited < 60) {
      Thread.sleep(50)
      waited++
    }
    val pausedProj = repo.refreshProjection()!!
    assertTrue("First widget tap must pause active cylinder", pausedProj.isPaused)
    assertEquals("Resume", Co2WidgetProvider.buildWidgetState(pausedProj, 12 * 60, dateFmt).pauseButtonText)

    // Tap 2: Resume
    provider.onReceive(context, toggleIntent)
    waited = 0
    while (repo.getConfig()?.isPaused != false && waited < 60) {
      Thread.sleep(50)
      waited++
    }
    val resumedProj = repo.refreshProjection()!!
    assertFalse("Second widget tap must resume active cylinder", resumedProj.isPaused)
    assertEquals("Pause", Co2WidgetProvider.buildWidgetState(resumedProj, 12 * 60, dateFmt).pauseButtonText)
  }
}

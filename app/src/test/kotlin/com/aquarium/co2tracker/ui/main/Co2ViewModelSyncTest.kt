package com.aquarium.co2tracker.ui.main

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.work.testing.WorkManagerTestInitHelper
import com.aquarium.co2tracker.data.Co2DatabaseHelper
import com.aquarium.co2tracker.data.Co2Repository
import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.CylinderConfig
import com.aquarium.co2tracker.domain.LedgerEventType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class Co2ViewModelSyncTest {

  private lateinit var app: Application
  private val testMainDispatcher = UnconfinedTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(testMainDispatcher)
    app = ApplicationProvider.getApplicationContext()
    WorkManagerTestInitHelper.initializeTestWorkManager(app)
    Co2DatabaseHelper.resetInstanceForTests()
    app.deleteDatabase(Co2DatabaseHelper.DATABASE_NAME)
  }

  @After
  fun tearDown() {
    Co2DatabaseHelper.resetInstanceForTests()
    app.deleteDatabase(Co2DatabaseHelper.DATABASE_NAME)
    Dispatchers.resetMain()
  }

  private fun sampleConfig(
    name: String = "Main Tank",
    status: BottleStatus = BottleStatus.ACTIVE,
    setupMillis: Long = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(10)
  ) = CylinderConfig(
    cylinderName = name,
    tareWeightGrams = 3350.0,
    fullGrossWeightGrams = 4850.0,
    workingPressureValue = 2.5,
    solenoidStartMinutes = 10 * 60,
    solenoidEndMinutes = 18 * 60,
    startingBps = 1.5,
    setupTimestampMillis = setupMillis,
    bottleStatus = status
  )

  private suspend fun awaitCondition(timeoutMs: Long = 3_000L, predicate: () -> Boolean) {
    val start = System.currentTimeMillis()
    while (!predicate() && System.currentTimeMillis() - start < timeoutMs) {
      delay(20)
    }
    assertTrue("Timed out waiting for ViewModel state condition", predicate())
  }

  @Test
  fun editCylinderSettingsPreservesSetupHistoryAndAppliesNewRateAndTimer() = runBlocking {
    val repo = Co2Repository(app, Dispatchers.Unconfined)
    val setupTs = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(5)
    repo.addNewCylinder(sampleConfig(name = "Main Tank", setupMillis = setupTs))
    repo.addEvent(
      eventType = LedgerEventType.BPS_CHANGE,
      bps = 2.0,
      solenoidStartMinutes = 10 * 60,
      solenoidEndMinutes = 18 * 60,
      timestampMillis = setupTs + TimeUnit.DAYS.toMillis(1)
    )
    repo.addEvent(
      eventType = LedgerEventType.SCHEDULE_CHANGE,
      bps = 2.0,
      solenoidStartMinutes = 9 * 60,
      solenoidEndMinutes = 17 * 60,
      timestampMillis = setupTs + TimeUnit.DAYS.toMillis(2)
    )

    val viewModel = Co2ViewModel(app)
    awaitCondition { !viewModel.uiState.value.isLoading && viewModel.uiState.value.projection != null }

    // Open Edit Cylinder mode in ViewModel state (survives config changes)
    viewModel.openEditCylinderDialog()
    assertTrue(viewModel.uiState.value.showSetupDialog)
    assertEquals(SetupDialogMode.EDIT_SETTINGS, viewModel.uiState.value.setupDialogMode)

    // Save edited name + new BPS (2.5) + new timer (08:00-16:00)
    val base = viewModel.uiState.value.projection!!.config
    viewModel.updateCylinderSettings(
      base.copy(
        cylinderName = "Living Room 90P",
        startingBps = 2.5,
        solenoidStartMinutes = 8 * 60,
        solenoidEndMinutes = 16 * 60
      )
    )
    awaitCondition {
      val proj = viewModel.uiState.value.projection
      proj != null &&
        proj.config.cylinderName == "Living Room 90P" &&
        proj.currentBps == 2.5 &&
        proj.currentStartMinutes == 8 * 60 &&
        proj.currentEndMinutes == 16 * 60
    }

    val eventsAfterEdit = repo.getEvents()
    val setupEvent = eventsAfterEdit.first { it.eventType == LedgerEventType.SETUP }
    assertEquals("Original SETUP BPS must not be overwritten", 1.5, setupEvent.bps, 1e-6)
    assertEquals("Original SETUP schedule must not be overwritten", 10 * 60, setupEvent.solenoidStartMinutes)
    val eventCountAfterRateEdit = eventsAfterEdit.size

    // Renaming again with unchanged live BPS/schedule must not add spurious ledger events
    val currentProj = viewModel.uiState.value.projection!!
    viewModel.updateCylinderSettings(
      currentProj.config.copy(
        cylinderName = "Living Room 90P v2",
        startingBps = currentProj.currentBps,
        solenoidStartMinutes = currentProj.currentStartMinutes,
        solenoidEndMinutes = currentProj.currentEndMinutes
      )
    )
    awaitCondition { viewModel.uiState.value.projection?.config?.cylinderName == "Living Room 90P v2" }
    assertEquals(eventCountAfterRateEdit, repo.getEvents().size)
  }

  @Test
  fun widgetDeepLinkSelectsActiveCylinderAndClosesDialogs() = runBlocking {
    val repo = Co2Repository(app, Dispatchers.Unconfined)
    val active = repo.addNewCylinder(sampleConfig(name = "Active Tank", status = BottleStatus.ACTIVE))
    repo.addNewCylinder(
      sampleConfig(name = "Spare Tank", status = BottleStatus.SPARE_FULL),
      selectImmediately = true
    )

    val viewModel = Co2ViewModel(app)
    awaitCondition { !viewModel.uiState.value.isLoading && viewModel.uiState.value.projection?.config?.cylinderName == "Spare Tank" }

    viewModel.setActiveTab(DashboardTab.HISTORY)
    viewModel.openAddBottleDialog()
    assertEquals(DashboardTab.HISTORY, viewModel.uiState.value.activeTab)
    assertTrue(viewModel.uiState.value.showSetupDialog)

    viewModel.openActiveCylinderFromWidget(active.config.id)
    awaitCondition {
      val st = viewModel.uiState.value
      st.projection?.config?.id == active.config.id &&
        st.activeTab == DashboardTab.DASHBOARD &&
        !st.showSetupDialog &&
        st.widgetLaunchClearNonce > 0L
    }
  }

  @Test
  fun nonActiveCylinderRejectsScaleCheckInAndDowntime() = runBlocking {
    val repo = Co2Repository(app, Dispatchers.Unconfined)
    repo.addNewCylinder(sampleConfig(name = "Spare Bottle", status = BottleStatus.SPARE_FULL), selectImmediately = true)

    val viewModel = Co2ViewModel(app)
    awaitCondition { !viewModel.uiState.value.isLoading && viewModel.uiState.value.projection != null }
    val initialEventCount = repo.getEvents().size

    viewModel.logScaleCalibration(4500.0)
    awaitCondition { viewModel.uiState.value.infoMessage?.contains("Activate", ignoreCase = true) == true }
    assertEquals(initialEventCount, repo.getEvents().size)

    viewModel.clearInfoMessage()
    viewModel.logDowntime(-2.0, "Outage")
    awaitCondition { viewModel.uiState.value.infoMessage?.contains("Activate", ignoreCase = true) == true }
    assertEquals(initialEventCount, repo.getEvents().size)
    assertNotNull(viewModel.uiState.value.projection)
    assertFalse(viewModel.uiState.value.showDowntimeDialog)
    assertFalse(viewModel.uiState.value.showScaleCalibrationDialog)
  }
}

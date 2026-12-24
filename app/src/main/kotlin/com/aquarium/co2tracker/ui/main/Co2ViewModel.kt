package com.aquarium.co2tracker.ui.main

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.aquarium.co2tracker.alarm.AlertStage
import com.aquarium.co2tracker.alarm.Co2AlarmScheduler
import com.aquarium.co2tracker.data.Co2Repository
import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.Co2DisplayFormat
import com.aquarium.co2tracker.domain.Co2InputValidator
import com.aquarium.co2tracker.domain.Co2PhysicsEngine
import com.aquarium.co2tracker.domain.CylinderConfig
import com.aquarium.co2tracker.domain.CylinderProjection
import com.aquarium.co2tracker.domain.DropCheckerStatus
import com.aquarium.co2tracker.domain.LedgerEvent
import com.aquarium.co2tracker.domain.LedgerEventType
import com.aquarium.co2tracker.domain.RefillArchiveEntry
import com.aquarium.co2tracker.widget.Co2WidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

enum class DashboardTab {
  DASHBOARD,
  HISTORY,
  SETTINGS
}

enum class SetupDialogMode {
  NEW_OR_REFILL,
  EDIT_SETTINGS,
  ADD_BOTTLE
}

data class Co2UiState(
  val isLoading: Boolean = true,
  val projection: CylinderProjection? = null,
  val events: List<LedgerEvent> = emptyList(),
  val activeTab: DashboardTab = DashboardTab.DASHBOARD,
  val showBpsDialog: Boolean = false,
  val showScheduleDialog: Boolean = false,
  val showDowntimeDialog: Boolean = false,
  val showScaleCalibrationDialog: Boolean = false,
  val showSetupDialog: Boolean = false,
  val setupDialogMode: SetupDialogMode = SetupDialogMode.NEW_OR_REFILL,
  val editingCylinderId: Long? = null,
  val widgetLaunchClearNonce: Long = 0L,
  val infoMessage: String? = null,
  val allCylinders: List<CylinderProjection> = emptyList(),
  val refillArchive: List<RefillArchiveEntry> = emptyList(),
  val historicalSealDriftPercent: Int? = null,
  val showBottleFleetSheet: Boolean = false,
  val activatingCylinderId: Long? = null
)

class Co2ViewModel(application: Application) : AndroidViewModel(application) {
  private val repository = Co2Repository(application)
  private val stateMutex = Mutex()

  private val _uiState = MutableStateFlow(Co2UiState())
  val uiState: StateFlow<Co2UiState> = _uiState.asStateFlow()

  init {
    loadData()
  }

  fun loadData() {
    viewModelScope.launch {
      stateMutex.withLock {
        _uiState.update { it.copy(isLoading = true) }
        repository.initialize()
        syncFullState(clearLoading = true)
      }
    }
  }

  fun refreshLiveProjection() {
    viewModelScope.launch {
      stateMutex.withLock {
        syncFullState(clearLoading = true)
      }
    }
  }

  private suspend fun syncFullState(
    clearLoading: Boolean = false,
    infoMessage: String? = null,
    closeDialogs: (Co2UiState) -> Co2UiState = { it }
  ) {
    val projection = repository.refreshProjection()
    val events = repository.getEvents()
    val allCylinders = repository.getAllProjections()
    val archive = repository.getRefillArchive()
    val driftPct = projection?.let {
      Co2PhysicsEngine.detectHistoricalSealDriftPercent(it, archive)
    }

    _uiState.update { current ->
      closeDialogs(current).copy(
        isLoading = if (clearLoading) false else current.isLoading,
        projection = projection,
        events = sortEventsForHistory(events),
        allCylinders = allCylinders,
        refillArchive = archive,
        historicalSealDriftPercent = driftPct,
        infoMessage = infoMessage ?: current.infoMessage
      )
    }

    withContext(Dispatchers.IO) {
      Co2AlarmScheduler.scheduleForAllActive(getApplication(), allCylinders, updateWidgets = false)
      Co2WidgetProvider.refreshAllWidgetsNow(getApplication())
    }
  }

  fun onNotificationPermissionGranted() {
    viewModelScope.launch(Dispatchers.IO) {
      stateMutex.withLock {
        val allCylinders = repository.getAllProjections()
        Co2AlarmScheduler.evaluateAndNotifyAllActive(getApplication(), allCylinders, updateWidgets = false)
        Co2WidgetProvider.refreshAllWidgetsNow(getApplication())
      }
    }
  }

  fun setActiveTab(tab: DashboardTab) {
    _uiState.update { it.copy(activeTab = tab) }
  }

  fun showBpsDialog(show: Boolean) = _uiState.update { it.copy(showBpsDialog = show) }
  fun showScheduleDialog(show: Boolean) = _uiState.update { it.copy(showScheduleDialog = show) }
  fun showDowntimeDialog(show: Boolean) = _uiState.update { it.copy(showDowntimeDialog = show) }
  fun showScaleCalibrationDialog(show: Boolean) = _uiState.update { it.copy(showScaleCalibrationDialog = show) }

  fun openNewOrRefillDialog() = _uiState.update {
    it.copy(
      showSetupDialog = true,
      setupDialogMode = SetupDialogMode.NEW_OR_REFILL,
      editingCylinderId = null
    )
  }

  fun openEditCylinderDialog(cylinderId: Long? = null) = _uiState.update {
    it.copy(
      showSetupDialog = true,
      showBottleFleetSheet = false,
      setupDialogMode = SetupDialogMode.EDIT_SETTINGS,
      editingCylinderId = cylinderId ?: it.projection?.config?.id
    )
  }

  fun openAddBottleDialog() = _uiState.update {
    it.copy(
      showSetupDialog = true,
      showBottleFleetSheet = false,
      setupDialogMode = SetupDialogMode.ADD_BOTTLE,
      editingCylinderId = null
    )
  }

  fun dismissSetupDialog() = _uiState.update {
    it.copy(
      showSetupDialog = false,
      editingCylinderId = null
    )
  }

  fun showBottleFleetSheet(show: Boolean) = _uiState.update { it.copy(showBottleFleetSheet = show) }
  fun showActivateDialog(cylinderId: Long?) = _uiState.update { it.copy(activatingCylinderId = cylinderId) }
  fun showInfoMessage(message: String) = _uiState.update { it.copy(infoMessage = message) }
  fun clearInfoMessage() = _uiState.update { it.copy(infoMessage = null) }

  fun updateBps(newBps: Double, dropCheckerStatus: DropCheckerStatus? = null) {
    viewModelScope.launch {
      stateMutex.withLock {
        val curProj = repository.refreshProjection() ?: _uiState.value.projection ?: return@withLock
        val safeBps = newBps.takeIf { it.isFinite() && it in 0.0..Co2InputValidator.MAX_BPS } ?: return@withLock
        val eventTs = monotonicTimestamp(curProj)
        val dcNote = dropCheckerStatus?.let { " • Drop checker: ${it.label}" }.orEmpty()
        val oldBpsLabel = Co2DisplayFormat.formatBps(curProj.currentBps)
        val newBpsLabel = Co2DisplayFormat.formatBps(safeBps)
        repository.addEvent(
          eventType = LedgerEventType.BPS_CHANGE,
          bps = safeBps,
          solenoidStartMinutes = curProj.currentStartMinutes,
          solenoidEndMinutes = curProj.currentEndMinutes,
          note = "Adjusted BPS from $oldBpsLabel to $newBpsLabel$dcNote",
          timestampMillis = eventTs,
          dropCheckerStatus = dropCheckerStatus
        )
        syncFullState(
          infoMessage = "Bubble rate updated to $newBpsLabel BPS",
          closeDialogs = { it.copy(showBpsDialog = false) }
        )
      }
    }
  }

  fun updateSchedule(startMinutes: Int, endMinutes: Int) {
    viewModelScope.launch {
      stateMutex.withLock {
        val curProj = repository.refreshProjection() ?: _uiState.value.projection ?: return@withLock
        val eventTs = monotonicTimestamp(curProj)
        repository.addEvent(
          eventType = LedgerEventType.SCHEDULE_CHANGE,
          bps = curProj.currentBps,
          solenoidStartMinutes = startMinutes,
          solenoidEndMinutes = endMinutes,
          note = "Schedule changed to ${formatMinutes(startMinutes)} - ${formatMinutes(endMinutes)}",
          timestampMillis = eventTs
        )
        syncFullState(
          infoMessage = "Solenoid schedule updated",
          closeDialogs = { it.copy(showScheduleDialog = false) }
        )
      }
    }
  }

  fun logDowntime(hoursDelta: Double, note: String) {
    viewModelScope.launch {
      stateMutex.withLock {
        val curProj = repository.refreshProjection() ?: _uiState.value.projection ?: return@withLock
        if (curProj.config.bottleStatus != BottleStatus.ACTIVE) {
          _uiState.update {
            it.copy(
              showDowntimeDialog = false,
              infoMessage = "Activate this cylinder first to log downtime"
            )
          }
          return@withLock
        }
        val safeHours = hoursDelta.takeIf {
          it.isFinite() && it != 0.0 && abs(it) <= Co2InputValidator.MAX_DOWNTIME_HOURS_ABS
        } ?: return@withLock
        val eventTs = monotonicTimestamp(curProj)
        val hoursLabel = Co2DisplayFormat.formatEditableDecimal(safeHours)
        repository.addEvent(
          eventType = LedgerEventType.DOWNTIME_OVERRIDE,
          bps = curProj.currentBps,
          solenoidStartMinutes = curProj.currentStartMinutes,
          solenoidEndMinutes = curProj.currentEndMinutes,
          downtimeHoursDelta = safeHours,
          note = if (note.isNotBlank()) note else "Runtime override: $hoursLabel hrs",
          timestampMillis = eventTs
        )
        syncFullState(
          infoMessage = "Logged $hoursLabel hrs override",
          closeDialogs = { it.copy(showDowntimeDialog = false) }
        )
      }
    }
  }

  fun toggleLivePause() {
    viewModelScope.launch {
      stateMutex.withLock {
        val (updated, message) = repository.toggleLivePause()
        if (updated != null && !updated.isPaused) {
          withContext(Dispatchers.IO) {
            Co2AlarmScheduler.dismissStageNotification(
              getApplication(),
              AlertStage.PAUSED_REMINDER,
              updated.config.id
            )
          }
        }
        syncFullState(infoMessage = message)
      }
    }
  }

  fun logScaleCalibration(currentScaleWeightGrams: Double) {
    viewModelScope.launch {
      stateMutex.withLock {
        val curProj = repository.refreshProjection() ?: _uiState.value.projection ?: return@withLock
        if (curProj.config.bottleStatus != BottleStatus.ACTIVE) {
          _uiState.update {
            it.copy(
              showScaleCalibrationDialog = false,
              infoMessage = "Activate this cylinder first to log a scale check-in"
            )
          }
          return@withLock
        }
        val safeWeight = currentScaleWeightGrams.takeIf {
          it.isFinite() && it in 0.0..Co2InputValidator.MAX_FULL_GROSS_WEIGHT_GRAMS
        } ?: return@withLock
        val eventTs = monotonicTimestamp(curProj)
        val updatedProjection = repository.addEvent(
          eventType = LedgerEventType.SCALE_CALIBRATION,
          bps = curProj.currentBps,
          solenoidStartMinutes = curProj.currentStartMinutes,
          solenoidEndMinutes = curProj.currentEndMinutes,
          scaleWeightGrams = safeWeight,
          note = "Scale check-in: ${safeWeight.roundToInt()}g",
          timestampMillis = eventTs
        )
        if (updatedProjection?.isScaleCalibrated == true) {
          withContext(Dispatchers.IO) {
            Co2AlarmScheduler.dismissStageNotification(
              getApplication(),
              AlertStage.CHECK_IN,
              updatedProjection.config.id
            )
          }
        }
        val latestFeedback = updatedProjection?.latestCalibrationFeedback
        val feedbackMsg = when {
          updatedProjection?.possibleLeakDetected == true ->
            "Calibrated, but CO2 loss is abnormally high—check regulator & tubing for leaks!"
          !latestFeedback.isNullOrBlank() ->
            latestFeedback
          else ->
            "Scale check-in logged (${safeWeight.roundToInt()}g)"
        }
        syncFullState(
          infoMessage = feedbackMsg,
          closeDialogs = { it.copy(showScaleCalibrationDialog = false) }
        )
      }
    }
  }

  fun updateCylinderSettings(updatedConfig: CylinderConfig) {
    viewModelScope.launch {
      stateMutex.withLock {
        val existing = repository.getAllConfigs().firstOrNull { it.id == updatedConfig.id }
          ?: repository.getConfig()
        val existingEvents = existing?.let { repository.getEventsForCylinder(it.id) }.orEmpty()
        val existingProj = existing?.let { Co2PhysicsEngine.evaluateLedger(it, existingEvents) }
        val hasBpsHistory = existingEvents.any { it.eventType == LedgerEventType.BPS_CHANGE }
        val hasScheduleHistory = existingEvents.any { it.eventType == LedgerEventType.SCHEDULE_CHANGE }

        val requestedBps = updatedConfig.startingBps
        val requestedStart = updatedConfig.solenoidStartMinutes
        val requestedEnd = updatedConfig.solenoidEndMinutes

        val preservedConfig = if (existing != null) {
          updatedConfig.copy(
            id = existing.id,
            setupTimestampMillis = existing.setupTimestampMillis,
            bottleStatus = existing.bottleStatus,
            isSelected = existing.isSelected,
            pausedSinceMillis = existing.pausedSinceMillis,
            carriedGramsPerBubble = existing.carriedGramsPerBubble,
            startingBps = if (hasBpsHistory) existing.startingBps else requestedBps,
            solenoidStartMinutes = if (hasScheduleHistory) existing.solenoidStartMinutes else requestedStart,
            solenoidEndMinutes = if (hasScheduleHistory) existing.solenoidEndMinutes else requestedEnd
          )
        } else {
          updatedConfig
        }
        if (!preservedConfig.isConfigured) return@withLock
        repository.saveConfig(preservedConfig)

        if (existing != null && existingProj != null) {
          var nextEventTs = monotonicTimestamp(existingProj)
          var liveBps = existingProj.currentBps
          val bpsChanged = hasBpsHistory && abs(requestedBps - existingProj.currentBps) > 1e-6
          if (bpsChanged) {
            val oldBpsLabel = Co2DisplayFormat.formatBps(existingProj.currentBps)
            val newBpsLabel = Co2DisplayFormat.formatBps(requestedBps)
            repository.addEvent(
              eventType = LedgerEventType.BPS_CHANGE,
              bps = requestedBps,
              solenoidStartMinutes = existingProj.currentStartMinutes,
              solenoidEndMinutes = existingProj.currentEndMinutes,
              note = "Adjusted BPS from $oldBpsLabel to $newBpsLabel",
              timestampMillis = nextEventTs,
              targetCylinderId = existing.id
            )
            liveBps = requestedBps
            nextEventTs += 1L
          }

          val scheduleChanged = hasScheduleHistory &&
            (requestedStart != existingProj.currentStartMinutes || requestedEnd != existingProj.currentEndMinutes)
          if (scheduleChanged) {
            repository.addEvent(
              eventType = LedgerEventType.SCHEDULE_CHANGE,
              bps = liveBps,
              solenoidStartMinutes = requestedStart,
              solenoidEndMinutes = requestedEnd,
              note = "Schedule changed to ${formatMinutes(requestedStart)} - ${formatMinutes(requestedEnd)}",
              timestampMillis = nextEventTs,
              targetCylinderId = existing.id
            )
          }
        }

        syncFullState(
          infoMessage = "Cylinder settings updated",
          closeDialogs = { it.copy(showSetupDialog = false, editingCylinderId = null) }
        )
      }
    }
  }

  fun resetOrSetupCylinder(config: CylinderConfig) {
    viewModelScope.launch {
      stateMutex.withLock {
        if (!config.isConfigured) return@withLock
        val existing = repository.getConfig()
        val targetId = existing?.id ?: config.id
        withContext(Dispatchers.IO) {
          Co2AlarmScheduler.clearDeliveryState(getApplication(), targetId)
          Co2AlarmScheduler.dismissNotificationsForCylinder(getApplication(), targetId)
        }
        repository.resetCylinder(config, archivePrevious = true)
        val carriedNote = if (config.carriedGramsPerBubble != null) " (calibration carried over)" else ""
        val message = if (config.bottleStatus == BottleStatus.READY) {
          "Cylinder saved (${config.initialNetCo2Grams.roundToInt()}g CO2) — tap Activate when tank is live"
        } else {
          "Cylinder initialized with ${config.initialNetCo2Grams.roundToInt()}g net CO2$carriedNote"
        }
        syncFullState(
          infoMessage = message,
          closeDialogs = { it.copy(showSetupDialog = false, editingCylinderId = null) }
        )
      }
    }
  }

  fun activateCylinder(cylinderId: Long, startingBps: Double) {
    viewModelScope.launch {
      stateMutex.withLock {
        val safeBps = startingBps.takeIf { it.isFinite() && it in 0.0..Co2InputValidator.MAX_BPS } ?: return@withLock
        withContext(Dispatchers.IO) {
          Co2AlarmScheduler.clearDeliveryState(getApplication(), cylinderId)
          Co2AlarmScheduler.dismissNotificationsForCylinder(getApplication(), cylinderId)
        }
        val activated = repository.activateCylinder(cylinderId, startingBps = safeBps)
        val message = if (activated != null && activated.config.bottleStatus == BottleStatus.ACTIVE) {
          if (safeBps > 0.0) {
            "Cylinder activated on tank (${Co2DisplayFormat.formatBps(safeBps)} BPS)"
          } else {
            "Cylinder activated on tank — set Bubble Rate when ready"
          }
        } else {
          null
        }
        syncFullState(
          infoMessage = message,
          closeDialogs = { it.copy(activatingCylinderId = null, showBottleFleetSheet = false) }
        )
      }
    }
  }

  fun addNewCylinder(config: CylinderConfig, selectImmediately: Boolean = true) {
    viewModelScope.launch {
      stateMutex.withLock {
        if (!config.isConfigured) return@withLock
        repository.addNewCylinder(config, selectImmediately = selectImmediately)
        syncFullState(
          infoMessage = "Added '${config.cylinderName}' (${config.bottleStatus.label})",
          closeDialogs = { it.copy(showSetupDialog = false, editingCylinderId = null, showBottleFleetSheet = false) }
        )
      }
    }
  }

  fun selectCylinder(cylinderId: Long) {
    viewModelScope.launch {
      stateMutex.withLock {
        val selected = repository.selectCylinder(cylinderId)
        syncFullState(
          infoMessage = selected?.let { "Switched to ${it.config.cylinderName}" },
          closeDialogs = { it.copy(showBottleFleetSheet = false) }
        )
      }
    }
  }

  fun openActiveCylinderFromWidget(targetCylinderId: Long? = null) {
    viewModelScope.launch {
      stateMutex.withLock {
        val allConfigs = repository.getAllConfigs()
        val activeTarget = targetCylinderId?.let { id ->
          allConfigs.firstOrNull { it.id == id && it.bottleStatus == BottleStatus.ACTIVE }
        } ?: allConfigs.firstOrNull { it.isSelected && it.bottleStatus == BottleStatus.ACTIVE }
          ?: allConfigs.firstOrNull { it.bottleStatus == BottleStatus.ACTIVE }

        if (activeTarget != null && !activeTarget.isSelected) {
          repository.selectCylinder(activeTarget.id)
        }

        syncFullState(
          clearLoading = true,
          closeDialogs = {
            it.copy(
              activeTab = DashboardTab.DASHBOARD,
              showBpsDialog = false,
              showScheduleDialog = false,
              showDowntimeDialog = false,
              showScaleCalibrationDialog = false,
              showSetupDialog = false,
              editingCylinderId = null,
              showBottleFleetSheet = false,
              activatingCylinderId = null,
              widgetLaunchClearNonce = it.widgetLaunchClearNonce + 1L
            )
          }
        )
      }
    }
  }

  fun swapToSpareBottle(spareCylinderId: Long, carryCalibration: Boolean = true) {
    viewModelScope.launch {
      stateMutex.withLock {
        val allBefore = repository.getAllConfigs()
        val outgoingId = (allBefore.firstOrNull { it.isSelected && it.bottleStatus == BottleStatus.ACTIVE }
          ?: allBefore.singleOrNull { it.bottleStatus == BottleStatus.ACTIVE })?.id
        val swapped = repository.swapToSpareBottle(spareCylinderId, carryCalibrationFromCurrent = carryCalibration)
        withContext(Dispatchers.IO) {
          if (outgoingId != null && outgoingId != spareCylinderId) {
            Co2AlarmScheduler.clearDeliveryState(getApplication(), outgoingId)
            Co2AlarmScheduler.dismissNotificationsForCylinder(getApplication(), outgoingId)
          }
          if (swapped != null) {
            Co2AlarmScheduler.clearDeliveryState(getApplication(), spareCylinderId)
            Co2AlarmScheduler.dismissNotificationsForCylinder(getApplication(), spareCylinderId)
          }
        }
        val swapMessage = swapped?.let {
          if (outgoingId != null && outgoingId != spareCylinderId) {
            "Swapped in ${it.config.cylinderName} • previous bottle marked Needs Refill"
          } else {
            "Activated ${it.config.cylinderName} on tank"
          }
        }
        syncFullState(
          infoMessage = swapMessage,
          closeDialogs = { it.copy(showBottleFleetSheet = false) }
        )
      }
    }
  }

  fun markSpareRefilled(cylinderId: Long, newFullGrossGrams: Double? = null, refillCost: Double? = null) {
    viewModelScope.launch {
      stateMutex.withLock {
        withContext(Dispatchers.IO) {
          Co2AlarmScheduler.clearDeliveryState(getApplication(), cylinderId)
          Co2AlarmScheduler.dismissNotificationsForCylinder(getApplication(), cylinderId)
        }
        repository.markBottleRefilledAsSpare(cylinderId, newFullGrossGrams, refillCost)
        syncFullState(infoMessage = "Spare bottle marked full & ready")
      }
    }
  }

  fun deleteCylinder(cylinderId: Long) {
    viewModelScope.launch {
      stateMutex.withLock {
        withContext(Dispatchers.IO) {
          Co2AlarmScheduler.clearDeliveryState(getApplication(), cylinderId)
          Co2AlarmScheduler.dismissNotificationsForCylinder(getApplication(), cylinderId)
        }
        repository.deleteCylinder(cylinderId)
        syncFullState(
          infoMessage = "Cylinder deleted",
          closeDialogs = { it.copy(showBottleFleetSheet = false) }
        )
      }
    }
  }

  fun deleteEvent(eventId: Long) {
    viewModelScope.launch {
      stateMutex.withLock {
        repository.deleteEvent(eventId)
        syncFullState(infoMessage = "Ledger event removed. Recalculated timeline.")
      }
    }
  }

  fun deleteArchiveEntry(entryId: Long) {
    viewModelScope.launch {
      stateMutex.withLock {
        repository.deleteArchiveEntry(entryId)
        syncFullState(infoMessage = "Archived refill record removed")
      }
    }
  }

  fun triggerTestNotification() {
    val app = getApplication<Application>()
    if (!Co2AlarmScheduler.areNotificationsEnabled(app)) {
      _uiState.update {
        it.copy(infoMessage = "Notifications are disabled in Android Settings—enable them to receive CO2 alerts.")
      }
      return
    }
    if (Co2AlarmScheduler.isAlertChannelMuted(app)) {
      _uiState.update {
        it.copy(infoMessage = "The CO2 Refill Warning Alerts channel is muted—turn it back on in Settings.")
      }
      return
    }
    val sent = Co2AlarmScheduler.triggerTestNotification(app)
    _uiState.update {
      it.copy(
        infoMessage = if (sent) "Test notification sent" else "Unable to deliver notification—check Android alert permissions."
      )
    }
  }

  private fun sortEventsForHistory(events: List<LedgerEvent>): List<LedgerEvent> =
    events.sortedWith(
      compareByDescending<LedgerEvent> { it.timestampMillis }.thenByDescending { it.id }
    )

  private fun monotonicTimestamp(projection: CylinderProjection): Long {
    val lastTs = projection.evaluatedSegments.lastOrNull()?.event?.timestampMillis ?: 0L
    return max(System.currentTimeMillis(), lastTs)
  }

  private fun formatMinutes(min: Int): String {
    val normalized = ((min % 1440) + 1440) % 1440
    val h = normalized / 60
    val m = normalized % 60
    return String.format(Locale.US, "%02d:%02d", h, m)
  }
}

package com.aquarium.co2tracker.ui.main

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.aquarium.co2tracker.WidgetLaunchRequest
import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.Co2DisplayFormat
import com.aquarium.co2tracker.domain.CylinderProjection
import com.aquarium.co2tracker.ui.components.*
import com.aquarium.co2tracker.ui.dialogs.*
import com.aquarium.co2tracker.ui.theme.*
import com.aquarium.co2tracker.update.AppUpdateManager
import com.aquarium.co2tracker.update.UpdateCheckState
import com.aquarium.co2tracker.update.UpdateDownloadState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun MainScreen(
  modifier: Modifier = Modifier,
  viewModel: Co2ViewModel = viewModel(),
  widgetLaunchRequest: WidgetLaunchRequest? = null
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val snackbarHostState = remember { SnackbarHostState() }
  val coroutineScope = rememberCoroutineScope()

  val updateManager = remember { AppUpdateManager(context) }
  var updateCheckState by remember { mutableStateOf<UpdateCheckState>(UpdateCheckState.Idle) }
  var updateDownloadState by remember { mutableStateOf<UpdateDownloadState>(UpdateDownloadState.Idle) }
  var showUpdateDialog by remember { mutableStateOf(false) }
  var downloadedApkFile by remember { mutableStateOf<java.io.File?>(null) }
  var isEditSettingsMode by remember { mutableStateOf(false) }
  var isAddBottleMode by remember { mutableStateOf(false) }
  var editingCylinderId by remember { mutableStateOf<Long?>(null) }
  var resumeTick by remember { mutableIntStateOf(0) }
  var liveMinuteOfDay by remember { mutableIntStateOf(currentLocalMinuteOfDay()) }

  // Android system back returns from History/Settings to the single-screen cylinder view
  BackHandler(enabled = uiState.activeTab != DashboardTab.DASHBOARD) {
    viewModel.setActiveTab(DashboardTab.DASHBOARD)
  }

  val lifecycleOwner = LocalLifecycleOwner.current
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      if (event == Lifecycle.Event.ON_RESUME) {
        resumeTick++
        liveMinuteOfDay = currentLocalMinuteOfDay()
        viewModel.refreshLiveProjection()
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
  }

  LaunchedEffect(Unit) {
    while (true) {
      delay(60_000L)
      liveMinuteOfDay = currentLocalMinuteOfDay()
      viewModel.refreshLiveProjection()
    }
  }

  fun triggerUpdateCheck() {
    showUpdateDialog = true
    updateCheckState = UpdateCheckState.Checking
    updateDownloadState = UpdateDownloadState.Idle
    coroutineScope.launch {
      updateCheckState = updateManager.checkForUpdates()
    }
  }

  val notificationPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
    onResult = { granted ->
      if (granted) {
        viewModel.onNotificationPermissionGranted()
      }
    }
  )

  LaunchedEffect(Unit) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
      val hasPermission = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.POST_NOTIFICATIONS
      ) == PackageManager.PERMISSION_GRANTED
      if (!hasPermission) {
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
      }
    }
  }

  LaunchedEffect(widgetLaunchRequest?.token) {
    if (widgetLaunchRequest != null) {
      viewModel.openActiveCylinderFromWidget(widgetLaunchRequest.targetCylinderId)
    }
  }

  LaunchedEffect(uiState.infoMessage) {
    uiState.infoMessage?.let { msg ->
      snackbarHostState.showSnackbar(msg)
      viewModel.clearInfoMessage()
    }
  }

  MainScreenContent(
    uiState = uiState,
    snackbarHostState = snackbarHostState,
    onSelectTab = viewModel::setActiveTab,
    onTriggerUpdateCheck = { triggerUpdateCheck() },
    onShowBpsSheet = { viewModel.showBpsDialog(true) },
    onShowScheduleSheet = { viewModel.showScheduleDialog(true) },
    onShowDowntimeSheet = { viewModel.showDowntimeDialog(true) },
    onShowScaleSheet = { viewModel.showScaleCalibrationDialog(true) },
    onShowSetupSheet = {
      isEditSettingsMode = false
      isAddBottleMode = false
      editingCylinderId = null
      viewModel.showSetupDialog(true)
    },
    onShowEditSettingsSheet = {
      isEditSettingsMode = true
      isAddBottleMode = false
      editingCylinderId = uiState.projection?.config?.id
      viewModel.showSetupDialog(true)
    },
    onShowAddBottleSheet = {
      isEditSettingsMode = false
      isAddBottleMode = true
      editingCylinderId = null
      viewModel.showSetupDialog(true)
    },
    onSelectCylinder = viewModel::selectCylinder,
    onDeleteCylinder = viewModel::deleteCylinder,
    onSwapInSpare = { spareId -> viewModel.swapToSpareBottle(spareId, carryCalibration = true) },
    onMarkSpareRefilled = viewModel::markSpareRefilled,
    onToggleLivePause = viewModel::toggleLivePause,
    onOpenBottleFleet = { viewModel.showBottleFleetSheet(true) },
    onActivateReady = { viewModel.showActivateDialog(it) },
    onDeleteEvent = viewModel::deleteEvent,
    onDeleteArchiveEntry = viewModel::deleteArchiveEntry,
    onTriggerTestNotification = viewModel::triggerTestNotification,
    nowMinuteOfDay = liveMinuteOfDay,
    modifier = modifier
  )

  // Slide-up Modal Sheets
  val projection = uiState.projection
  if (projection != null) {
    if (uiState.showBpsDialog) {
      BpsUpdateDialog(
        projection = projection,
        onDismiss = { viewModel.showBpsDialog(false) },
        onConfirm = { newBps, dropChecker -> viewModel.updateBps(newBps, dropChecker) }
      )
    }

    if (uiState.showScheduleDialog) {
      ScheduleUpdateDialog(
        projection = projection,
        onDismiss = { viewModel.showScheduleDialog(false) },
        onConfirm = { sMin, eMin -> viewModel.updateSchedule(sMin, eMin) }
      )
    }

    if (uiState.showDowntimeDialog) {
      DowntimeOverrideDialog(
        projection = projection,
        onDismiss = { viewModel.showDowntimeDialog(false) },
        onConfirm = { hoursDelta, note -> viewModel.logDowntime(hoursDelta, note) }
      )
    }

    if (uiState.showScaleCalibrationDialog) {
      ScaleCheckInDialog(
        projection = projection,
        onDismiss = { viewModel.showScaleCalibrationDialog(false) },
        onConfirm = { scaleWeight -> viewModel.logScaleCalibration(scaleWeight) }
      )
    }
  }

  if (uiState.showBottleFleetSheet) {
    BottleFleetSheet(
      allCylinders = uiState.allCylinders,
      activeProjection = uiState.projection,
      onDismiss = { viewModel.showBottleFleetSheet(false) },
      onSelectCylinder = { viewModel.selectCylinder(it) },
      onSwapInSpare = { spareId, carry -> viewModel.swapToSpareBottle(spareId, carry) },
      onMarkSpareRefilled = { viewModel.markSpareRefilled(it) },
      onDeleteCylinder = { viewModel.deleteCylinder(it) },
      onAddNewBottle = {
        viewModel.showBottleFleetSheet(false)
        isEditSettingsMode = false
        isAddBottleMode = true
        editingCylinderId = null
        viewModel.showSetupDialog(true)
      },
      onActivateReady = { id ->
        viewModel.showBottleFleetSheet(false)
        viewModel.showActivateDialog(id)
      },
      onEditCylinder = { id ->
        viewModel.showBottleFleetSheet(false)
        isEditSettingsMode = true
        isAddBottleMode = false
        editingCylinderId = id
        viewModel.showSetupDialog(true)
      }
    )
  }

  val activatingId = uiState.activatingCylinderId
  if (activatingId != null) {
    val targetProj = uiState.allCylinders.firstOrNull {
      it.config.id == activatingId && it.config.bottleStatus == BottleStatus.READY
    } ?: uiState.projection?.takeIf {
      it.config.id == activatingId && it.config.bottleStatus == BottleStatus.READY
    }
    if (targetProj != null) {
      BpsUpdateDialog(
        projection = targetProj,
        isActivationMode = true,
        onDismiss = { viewModel.showActivateDialog(null) },
        onConfirm = { newBps, _ -> viewModel.activateCylinder(targetProj.config.id, newBps) }
      )
    }
  }

  if (uiState.showSetupDialog) {
    val editTargetProjection = editingCylinderId?.let { id ->
      uiState.allCylinders.firstOrNull { it.config.id == id }
    } ?: uiState.projection
    val editMode = isEditSettingsMode && editTargetProjection != null && !isAddBottleMode
    val addMode = isAddBottleMode
    val prevCalibrated = uiState.projection
      ?.takeIf { it.isScaleCalibrated && !it.possibleLeakDetected }
      ?.activeGramsPerBubble
    val dialogConfig = when {
      editMode -> editTargetProjection.config
      !addMode && projection != null -> projection.config.copy(
        startingBps = projection.currentBps,
        solenoidStartMinutes = projection.currentStartMinutes,
        solenoidEndMinutes = projection.currentEndMinutes
      )
      else -> projection?.config
    }
    InitialCylinderSetupDialog(
      currentConfig = dialogConfig,
      isEditSettingsMode = editMode,
      isAddBottleMode = addMode,
      previousCalibratedCoeff = prevCalibrated,
      onDismiss = {
        isAddBottleMode = false
        editingCylinderId = null
        viewModel.showSetupDialog(false)
      },
      onConfirm = { newConfig ->
        isAddBottleMode = false
        editingCylinderId = null
        when {
          addMode -> viewModel.addNewCylinder(newConfig, selectImmediately = newConfig.bottleStatus != BottleStatus.SPARE_FULL)
          editMode -> viewModel.updateCylinderSettings(newConfig)
          else -> viewModel.resetOrSetupCylinder(newConfig)
        }
      }
    )
  }

  if (uiState.showSettingsDialog) {
    SettingsNotificationDialog(
      projection = uiState.projection,
      onDismiss = { viewModel.showSettingsDialog(false) },
      onTriggerTestNotification = { viewModel.triggerTestNotification() },
      onCheckForUpdates = {
        viewModel.showSettingsDialog(false)
        triggerUpdateCheck()
      }
    )
  }

  if (showUpdateDialog) {
    val canInstall = remember(resumeTick, showUpdateDialog) { updateManager.canInstallUnknownApps() }
    UpdateDialog(
      checkState = updateCheckState,
      downloadState = updateDownloadState,
      canInstallUnknownApps = canInstall,
      onDismiss = {
        showUpdateDialog = false
        updateDownloadState = UpdateDownloadState.Idle
      },
      onStartDownload = { url ->
        coroutineScope.launch {
          updateDownloadState = UpdateDownloadState.Downloading(0f, 0L, 0L)
          val result = updateManager.downloadApk(url) { progress, read, total ->
            updateDownloadState = UpdateDownloadState.Downloading(progress, read, total)
          }
          result.onSuccess { file ->
            downloadedApkFile = file
            updateDownloadState = UpdateDownloadState.ReadyToInstall(file.absolutePath)
          }.onFailure { err ->
            updateDownloadState = UpdateDownloadState.Error(err.message ?: "Download failed")
          }
        }
      },
      onRequestInstallPermission = { updateManager.openUnknownAppInstallSettings() },
      onInstallApk = { downloadedApkFile?.let { updateManager.installApk(it) } }
    )
  }
}

@Composable
internal fun MainScreenContent(
  uiState: Co2UiState,
  snackbarHostState: SnackbarHostState,
  onSelectTab: (DashboardTab) -> Unit,
  onTriggerUpdateCheck: () -> Unit,
  onShowBpsSheet: () -> Unit,
  onShowScheduleSheet: () -> Unit,
  onShowDowntimeSheet: () -> Unit,
  onShowScaleSheet: () -> Unit,
  onShowSetupSheet: () -> Unit,
  onDeleteEvent: (Long) -> Unit,
  onTriggerTestNotification: () -> Unit,
  modifier: Modifier = Modifier,
  onShowEditSettingsSheet: () -> Unit = onShowSetupSheet,
  onShowAddBottleSheet: () -> Unit = onShowSetupSheet,
  onSelectCylinder: (Long) -> Unit = {},
  onDeleteCylinder: ((Long) -> Unit)? = null,
  onSwapInSpare: ((Long) -> Unit)? = null,
  onMarkSpareRefilled: ((Long) -> Unit)? = null,
  onToggleLivePause: (() -> Unit)? = null,
  onOpenBottleFleet: (() -> Unit)? = null,
  onActivateReady: ((Long) -> Unit)? = null,
  onDeleteArchiveEntry: ((Long) -> Unit)? = null,
  nowMinuteOfDay: Int = currentLocalMinuteOfDay()
) {
  var showDeleteConfirm by remember { mutableStateOf(false) }

  val currentProjection = uiState.projection
  if (showDeleteConfirm && currentProjection != null && onDeleteCylinder != null) {
    AlertDialog(
      onDismissRequest = { showDeleteConfirm = false },
      shape = RoundedCornerShape(Radius.xl),
      title = { Text("Delete Cylinder?", style = AquaTextStyles.cardTitle, color = InkPrimary) },
      text = {
        Text(
          text = "Delete '${currentProjection.config.cylinderName}' and its history?",
          style = AquaTextStyles.bodySm,
          color = InkSecondary
        )
      },
      confirmButton = {
        Button(
          onClick = {
            onDeleteCylinder(currentProjection.config.id)
            showDeleteConfirm = false
          },
          shape = RoundedCornerShape(Radius.md),
          colors = ButtonDefaults.buttonColors(containerColor = DropCheckerCoral, contentColor = OnDropCheckerCritical)
        ) {
          Text("Delete", fontWeight = FontWeight.Bold)
        }
      },
      dismissButton = {
        TextButton(onClick = { showDeleteConfirm = false }) {
          Text("Cancel", color = InkSecondary)
        }
      },
      containerColor = GlassSurfaceElevated
    )
  }

  val ambientGlow = when {
    uiState.projection?.isBelowDangerThreshold == true -> VesselLiquidCoralDeep
    uiState.projection?.isInRefillWindow == true -> VesselLiquidAmberDeep
    else -> OverheadLightGlow
  }

  AquaAmbientBackdrop(
    modifier = modifier,
    accentGlow = ambientGlow
  ) {
    Column(
      modifier = Modifier
        .fillMaxSize()
        .statusBarsPadding()
        .navigationBarsPadding()
    ) {
      // Minimal Utilitarian Top Header (Cylinder Dropdown on Dashboard; Back Header on History/Settings)
      AquaTopHeader(
        activeTab = uiState.activeTab,
        activeProjection = uiState.projection,
        allCylinders = uiState.allCylinders,
        onBackClick = { onSelectTab(DashboardTab.DASHBOARD) },
        onHistoryClick = { onSelectTab(DashboardTab.HISTORY) },
        onSettingsClick = { onSelectTab(DashboardTab.SETTINGS) },
        onSelectCylinder = onSelectCylinder,
        onEditCurrentCylinder = onShowEditSettingsSheet,
        onAddCylinder = onShowAddBottleSheet,
        onDeleteCurrentCylinder = if (onDeleteCylinder != null) {
          { showDeleteConfirm = true }
        } else {
          null
        }
      )

      // Primary Single-Screen Body
      Box(
        modifier = Modifier
          .fillMaxWidth()
          .weight(1f)
          .padding(horizontal = Spacing.screenPadding)
      ) {
        if (uiState.isLoading) {
          Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
              color = PearlEmerald,
              trackColor = GlassWell
            )
          }
        } else {
          Crossfade(
            targetState = uiState.activeTab,
            animationSpec = tween(durationMillis = 200),
            label = "screenCrossfade"
          ) { tab ->
            when (tab) {
              DashboardTab.DASHBOARD -> {
                if (uiState.projection == null) {
                  UnconfiguredVesselShowcase(
                    onConfigureClick = onShowSetupSheet
                  )
                } else {
                  val projection = uiState.projection
                  Column(
                    modifier = Modifier
                      .fillMaxSize()
                      .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(Spacing.normal)
                  ) {
                    Spacer(modifier = Modifier.height(Spacing.xxs))

                    // 1. Focal Point: Living CO2 Cylinder Gauge
                    VisualCylinderGauge(
                      projection = projection,
                      nowMinuteOfDay = nowMinuteOfDay
                    )

                    // 2. Refill Horizon & Contextual Action
                    RefillWindowCard(
                      projection = projection,
                      historicalSealDriftPercent = uiState.historicalSealDriftPercent,
                      onActivateClick = onActivateReady?.let { cb -> { cb(projection.config.id) } },
                      onSwapInClick = onSwapInSpare?.let { cb -> { cb(projection.config.id) } },
                      onMarkRefilledClick = onMarkSpareRefilled?.let { cb -> { cb(projection.config.id) } }
                    )

                    // 3. Rate, Schedule & Calibration Summary
                    ActiveSettingsSummaryCard(
                      projection = projection,
                      nowMinuteOfDay = nowMinuteOfDay,
                      onBpsClick = onShowBpsSheet,
                      onScheduleClick = onShowScheduleSheet,
                      onScaleClick = onShowScaleSheet
                    )

                    // 4. Compact Action Controls
                    QuickActionsRow(
                      onBpsClick = onShowBpsSheet,
                      onScheduleClick = onShowScheduleSheet,
                      onDowntimeClick = onShowDowntimeSheet,
                      onScaleClick = onShowScaleSheet,
                      onRefillResetClick = onShowSetupSheet,
                      onEditSettingsClick = onShowEditSettingsSheet,
                      isPaused = projection.isPaused,
                      pausedMissedHours = projection.pausedMissedSolenoidHours,
                      canTogglePause = projection.config.bottleStatus == BottleStatus.ACTIVE,
                      onToggleLivePause = onToggleLivePause
                    )

                    Spacer(modifier = Modifier.height(Spacing.screenBottomClearance))
                  }
                }
              }

              DashboardTab.HISTORY -> {
                HistoryLogView(
                  events = uiState.events,
                  evaluatedSegments = uiState.projection?.evaluatedSegments.orEmpty(),
                  refillArchive = uiState.refillArchive,
                  onDeleteEvent = onDeleteEvent,
                  onDeleteArchiveEntry = onDeleteArchiveEntry,
                  modifier = Modifier.padding(top = Spacing.xs)
                )
              }

              DashboardTab.SETTINGS -> {
                SettingsView(
                  projection = uiState.projection,
                  onCheckForUpdates = onTriggerUpdateCheck,
                  onTriggerTestNotification = onTriggerTestNotification,
                  onConfigureCylinder = onShowSetupSheet,
                  onEditSettings = onShowEditSettingsSheet,
                  onDeleteCylinder = onDeleteCylinder,
                  allCylinders = uiState.allCylinders,
                  onOpenBottleFleet = onOpenBottleFleet,
                  modifier = Modifier.padding(top = Spacing.xs)
                )
              }
            }
          }
        }
      }
    }

    // Floating Snackbar above system navigation bar
    SnackbarHost(
      hostState = snackbarHostState,
      modifier = Modifier
        .align(Alignment.BottomCenter)
        .navigationBarsPadding()
        .padding(bottom = Spacing.lg, start = Spacing.screenPadding, end = Spacing.screenPadding)
    ) { data ->
      Snackbar(
        snackbarData = data,
        shape = RoundedCornerShape(Radius.md),
        containerColor = GlassSurfaceElevated,
        contentColor = InkPrimary,
        actionColor = PearlEmerald
      )
    }
  }
}

@Composable
private fun AquaTopHeader(
  activeTab: DashboardTab,
  activeProjection: CylinderProjection?,
  allCylinders: List<CylinderProjection>,
  onBackClick: () -> Unit,
  onHistoryClick: () -> Unit,
  onSettingsClick: () -> Unit,
  onSelectCylinder: (Long) -> Unit,
  onEditCurrentCylinder: () -> Unit,
  onAddCylinder: () -> Unit,
  onDeleteCurrentCylinder: (() -> Unit)?
) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = Spacing.screenPadding, vertical = Spacing.md),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalAlignment = Alignment.CenterVertically
  ) {
    if (activeTab != DashboardTab.DASHBOARD) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.md)
      ) {
        HeaderGlassIconButton(
          iconType = AquaIconType.ARROW_BACK,
          tint = InkPrimary,
          onClick = onBackClick
        )
        Text(
          text = if (activeTab == DashboardTab.HISTORY) "History" else "Settings",
          style = AquaTextStyles.cardTitle,
          color = InkPrimary
        )
      }
    } else if (activeProjection != null) {
      // Minimal Unobtrusive Cylinder Dropdown Selector
      var menuExpanded by remember { mutableStateOf(false) }
      val triggerShape = RoundedCornerShape(Radius.pill)

      Box(modifier = Modifier.weight(1f, fill = false)) {
        Row(
          modifier = Modifier
            .clip(triggerShape)
            .background(GlassSurface.copy(alpha = 0.85f))
            .border(StrokeTokens.hairline, StarphireRimMid, triggerShape)
            .clickable { menuExpanded = true }
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
          AquaIcon(
            type = AquaIconType.BRAND_DROPLET,
            tint = PearlEmerald,
            size = IconSize.sm
          )
          Text(
            text = activeProjection.config.cylinderName,
            style = AquaTextStyles.bodySm,
            fontWeight = FontWeight.SemiBold,
            color = InkPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
          )
          AquaIcon(
            type = AquaIconType.CHEVRON_DOWN,
            tint = InkSecondary,
            size = IconSize.xs
          )
        }

        DropdownMenu(
          expanded = menuExpanded,
          onDismissRequest = { menuExpanded = false },
          containerColor = GlassSurfaceElevated,
          shape = RoundedCornerShape(Radius.lg)
        ) {
          val cylindersToList = allCylinders.ifEmpty { listOf(activeProjection) }
          cylindersToList.forEach { item ->
            val isSelected = item.config.id == activeProjection.config.id
            val dotColor = when (item.config.bottleStatus) {
              BottleStatus.ACTIVE -> if (item.isBelowDangerThreshold) DropCheckerCoral else PearlEmerald
              BottleStatus.READY -> StarphireCyan
              BottleStatus.SPARE_FULL -> StarphireCyan
              BottleStatus.NEEDS_REFILL -> DropCheckerAmber
            }
            val trailingStat = when (item.config.bottleStatus) {
              BottleStatus.ACTIVE -> "${Co2DisplayFormat.formatRemainingPercent(item)}%"
              BottleStatus.READY -> "Ready"
              BottleStatus.SPARE_FULL -> "Spare"
              BottleStatus.NEEDS_REFILL -> "Refill"
            }

            DropdownMenuItem(
              text = {
                Row(
                  modifier = Modifier.fillMaxWidth(),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                  Box(
                    modifier = Modifier
                      .size(IconSize.statusDot)
                      .clip(CircleShape)
                      .background(dotColor)
                  )
                  Text(
                    text = item.config.cylinderName,
                    style = AquaTextStyles.bodySm,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = if (isSelected) InkPrimary else InkSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                  )
                  Text(
                    text = trailingStat,
                    style = AquaTextStyles.monoCaption,
                    color = dotColor
                  )
                }
              },
              onClick = {
                menuExpanded = false
                if (!isSelected) onSelectCylinder(item.config.id)
              }
            )
          }

          HorizontalDivider(color = StarphireRimSubtle)

          DropdownMenuItem(
            text = {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
              ) {
                AquaIcon(type = AquaIconType.EDIT, tint = StarphireCyan, size = IconSize.xs)
                Text("Edit Cylinder", style = AquaTextStyles.bodySm, color = InkPrimary)
              }
            },
            onClick = {
              menuExpanded = false
              onEditCurrentCylinder()
            }
          )

          DropdownMenuItem(
            text = {
              Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
              ) {
                AquaIcon(type = AquaIconType.PLUS, tint = PearlEmerald, size = IconSize.xs)
                Text("Add Cylinder", style = AquaTextStyles.bodySm, color = PearlEmerald)
              }
            },
            onClick = {
              menuExpanded = false
              onAddCylinder()
            }
          )

          if (onDeleteCurrentCylinder != null) {
            DropdownMenuItem(
              text = {
                Row(
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                  AquaIcon(type = AquaIconType.TRASH, tint = DropCheckerCoral, size = IconSize.xs)
                  Text("Delete Cylinder", style = AquaTextStyles.bodySm, color = DropCheckerCoral)
                }
              },
              onClick = {
                menuExpanded = false
                onDeleteCurrentCylinder()
              }
            )
          }
        }
      }

      Spacer(modifier = Modifier.width(Spacing.sm))

      Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically
      ) {
        HeaderGlassIconButton(
          iconType = AquaIconType.TAB_LEDGER,
          tint = InkSecondary,
          onClick = onHistoryClick
        )
        HeaderGlassIconButton(
          iconType = AquaIconType.TAB_SETTINGS,
          tint = InkSecondary,
          onClick = onSettingsClick
        )
      }
    } else {
      // Unconfigured First-Run Header
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
      ) {
        AquaIcon(
          type = AquaIconType.BRAND_DROPLET,
          tint = PearlEmerald,
          size = IconSize.emblem
        )
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(Spacing.xs)
        ) {
          Text(
            text = "AquaCO2",
            style = AquaTextStyles.brandPrimary,
            color = InkPrimary
          )
          Text(
            text = "Pulse",
            style = AquaTextStyles.brandSecondary,
            color = PearlEmerald
          )
        }
      }

      HeaderGlassIconButton(
        iconType = AquaIconType.TAB_SETTINGS,
        tint = InkSecondary,
        onClick = onSettingsClick
      )
    }
  }
}

@Composable
private fun HeaderGlassIconButton(
  iconType: AquaIconType,
  tint: Color,
  onClick: () -> Unit
) {
  Box(
    modifier = Modifier
      .size(IconSize.headerButton)
      .clip(CircleShape)
      .background(GlassSurface.copy(alpha = 0.85f))
      .border(StrokeTokens.hairline, StarphireRimMid, CircleShape)
      .clickable(onClick = onClick),
    contentAlignment = Alignment.Center
  ) {
    AquaIcon(type = iconType, tint = tint, size = IconSize.sm)
  }
}

@Composable
private fun UnconfiguredVesselShowcase(
  onConfigureClick: () -> Unit
) {
  val infinite = rememberInfiniteTransition(label = "onboardingAmbient")
  val drift by infinite.animateFloat(
    initialValue = 0f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(
      animation = tween(durationMillis = 5400, easing = LinearEasing),
      repeatMode = RepeatMode.Restart
    ),
    label = "onboardingBubbleDrift"
  )

  Box(
    modifier = Modifier
      .fillMaxSize()
      .padding(bottom = Spacing.xxl),
    contentAlignment = Alignment.Center
  ) {
    RimlessGlassSurface(
      modifier = Modifier.fillMaxWidth(),
      cornerRadius = Radius.hero,
      accentRim = PearlEmerald,
      contentPadding = PaddingValues(Spacing.xl)
    ) {
      Canvas(
        modifier = Modifier
          .fillMaxWidth()
          .height(VesselTokens.onboardingVisualHeight)
      ) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f

        drawCircle(
          brush = Brush.radialGradient(
            listOf(PearlEmerald.copy(alpha = AlphaTokens.glowSoft), Color.Transparent),
            center = Offset(cx, h * 0.52f),
            radius = h * 0.62f
          ),
          radius = h * 0.62f,
          center = Offset(cx, h * 0.52f)
        )

        val bottleW = h * 0.42f
        val bottleH = h * 0.64f
        val bottleTop = h * 0.26f
        val bottleLeft = cx - bottleW / 2f

        drawRoundRect(
          brush = Brush.verticalGradient(
            listOf(GlassSurfaceElevatedTop.copy(alpha = 0.8f), VesselLiquidDeep.copy(alpha = 0.45f))
          ),
          topLeft = Offset(bottleLeft, bottleTop),
          size = Size(bottleW, bottleH),
          cornerRadius = CornerRadius(bottleW * 0.34f, bottleW * 0.34f)
        )
        drawRoundRect(
          color = StarphireRimBright,
          topLeft = Offset(bottleLeft, bottleTop),
          size = Size(bottleW, bottleH),
          cornerRadius = CornerRadius(bottleW * 0.34f, bottleW * 0.34f),
          style = Stroke(width = StrokeTokens.medium.toPx())
        )

        drawLine(
          color = TitaniumSilver,
          start = Offset(cx, h * 0.14f),
          end = Offset(cx, bottleTop),
          strokeWidth = StrokeTokens.bold.toPx(),
          cap = StrokeCap.Round
        )
        drawLine(
          color = PearlEmerald,
          start = Offset(cx - bottleW * 0.28f, h * 0.14f),
          end = Offset(cx + bottleW * 0.28f, h * 0.14f),
          strokeWidth = StrokeTokens.bold.toPx(),
          cap = StrokeCap.Round
        )

        listOf(
          Triple(0.0f, -0.14f, 4.5f),
          Triple(0.32f, 0.10f, 3.5f),
          Triple(0.64f, -0.04f, 5.2f),
          Triple(0.84f, 0.16f, 3.0f)
        ).forEach { (offset, xShift, radiusDp) ->
          val p = (drift + offset) % 1f
          val y = (bottleTop + bottleH * 0.88f) - p * (bottleH * 0.72f)
          val x = cx + bottleW * xShift
          val alpha = (1f - p).coerceIn(0f, 1f) * (p * 4f).coerceIn(0f, 1f) * 0.85f
          drawCircle(
            color = PearlMintGlow.copy(alpha = alpha),
            radius = radiusDp,
            center = Offset(x, y)
          )
        }
      }

      Spacer(modifier = Modifier.height(Spacing.md))

      Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally
      ) {
        Text(
          text = "Add Your Cylinder",
          style = AquaTextStyles.displayNumber,
          textAlign = TextAlign.Center,
          color = InkPrimary
        )

        Spacer(modifier = Modifier.height(Spacing.xs))

        Text(
          text = "Track CO2 level, timer, and refill alerts.",
          style = AquaTextStyles.bodySm,
          textAlign = TextAlign.Center,
          color = InkSecondary
        )

        Spacer(modifier = Modifier.height(Spacing.xl))

        Button(
          onClick = onConfigureClick,
          modifier = Modifier.fillMaxWidth(),
          shape = RoundedCornerShape(Radius.md),
          contentPadding = PaddingValues(vertical = Spacing.md),
          colors = ButtonDefaults.buttonColors(
            containerColor = PearlEmerald,
            contentColor = OnPearlEmerald
          )
        ) {
          Text(
            text = "Set Up Cylinder",
            style = AquaTextStyles.body,
            fontWeight = FontWeight.Bold
          )
        }
      }
    }
  }
}

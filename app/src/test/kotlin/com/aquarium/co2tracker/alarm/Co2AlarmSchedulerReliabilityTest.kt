package com.aquarium.co2tracker.alarm

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.aquarium.co2tracker.data.Co2DatabaseHelper
import com.aquarium.co2tracker.data.Co2Repository
import com.aquarium.co2tracker.domain.BottleStatus
import com.aquarium.co2tracker.domain.Co2PhysicsEngine
import com.aquarium.co2tracker.domain.CylinderConfig
import com.aquarium.co2tracker.domain.LedgerEventType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.shadows.ShadowNotificationManager
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class Co2AlarmSchedulerReliabilityTest {

  private lateinit var context: Application
  private lateinit var notificationManager: NotificationManager
  private lateinit var shadowNotificationManager: ShadowNotificationManager
  private lateinit var alarmManager: AlarmManager
  private lateinit var shadowAlarmManager: ShadowAlarmManager

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    WorkManagerTestInitHelper.initializeTestWorkManager(context)
    Co2DatabaseHelper.resetInstanceForTests()
    context.deleteDatabase(Co2DatabaseHelper.DATABASE_NAME)
    Co2AlarmScheduler.clearDeliveryState(context)

    notificationManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    shadowNotificationManager = shadowOf(notificationManager)
    shadowNotificationManager.setNotificationsEnabled(true)
    shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)

    alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
    shadowAlarmManager = shadowOf(alarmManager)
    ShadowAlarmManager.setCanScheduleExactAlarms(true)

    Co2AlarmScheduler.createNotificationChannel(context)
  }

  @After
  fun tearDown() {
    Co2AlarmScheduler.cancelAlarm(context)
    Co2AlarmScheduler.clearDeliveryState(context)
    Co2DatabaseHelper.resetInstanceForTests()
    context.deleteDatabase(Co2DatabaseHelper.DATABASE_NAME)
  }

  private fun activeConfig(
    id: Long = 1L,
    name: String = "Main Tank",
    setupMillis: Long,
    status: BottleStatus = BottleStatus.ACTIVE,
    bps: Double = 1.5,
    pausedSince: Long? = null
  ) = CylinderConfig(
    id = id,
    cylinderName = name,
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
    pausedSinceMillis = pausedSince
  )

  @Test
  fun blockedNotificationsAndMutedChannelDoNotMarkDeliveredOrSpinLoop() {
    val setupMillis = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(60)
    val config = activeConfig(setupMillis = setupMillis)
    val dueNow = setupMillis + TimeUnit.DAYS.toMillis(180)
    val projDue = Co2PhysicsEngine.evaluateLedger(config, emptyList(), dueNow)
    assertTrue("Projection must be empty or critical for this test", projDue.isBelowDangerThreshold || projDue.isInRefillWindow)

    // 1. OS notifications blocked
    shadowNotificationManager.setNotificationsEnabled(false)
    Co2AlarmScheduler.evaluateAndNotifyAllActive(context, listOf(projDue), dueNow)
    assertEquals(0, shadowNotificationManager.size())
    val blockedAlarm = shadowAlarmManager.peekNextScheduledAlarm()
    assertNotNull("Must keep watchdog/deferred alarm armed when blocked", blockedAlarm)
    assertTrue(
      "Must NOT spin every 5 seconds when notifications are blocked",
      blockedAlarm!!.getTriggerAtMs() >= dueNow + TimeUnit.MINUTES.toMillis(1)
    )

    // 2. Re-enable notifications -> due alert MUST now fire immediately because it was NOT marked delivered
    shadowNotificationManager.setNotificationsEnabled(true)
    Co2AlarmScheduler.evaluateAndNotifyAllActive(context, listOf(projDue), dueNow + 10_000L)
    assertEquals(1, shadowNotificationManager.size())

    // 3. Muted notification channel blocks delivery without marking a new bottle delivered
    val config2 = activeConfig(id = 2L, name = "Nano Tank", setupMillis = setupMillis)
    val proj2 = Co2PhysicsEngine.evaluateLedger(config2, emptyList(), dueNow)
    val mutedChannel = NotificationChannel(
      Co2AlarmScheduler.CHANNEL_ID,
      Co2AlarmScheduler.CHANNEL_NAME,
      NotificationManager.IMPORTANCE_NONE
    )
    notificationManager.createNotificationChannel(mutedChannel)
    assertTrue(Co2AlarmScheduler.isAlertChannelMuted(context))
    assertFalse(Co2AlarmScheduler.canDeliverNotifications(context))
    assertFalse(Co2AlarmScheduler.triggerTestNotification(context))

    val sizeBefore = shadowNotificationManager.size()
    Co2AlarmScheduler.evaluateAndNotifyAllActive(context, listOf(proj2), dueNow)
    assertEquals("Muted channel must not deliver notification", sizeBefore, shadowNotificationManager.size())

    // Restore channel importance (simulate user unmuting in Android Settings) and verify catch-up delivery works
    notificationManager.getNotificationChannel(Co2AlarmScheduler.CHANNEL_ID)?.importance =
      NotificationManager.IMPORTANCE_HIGH
    assertFalse("Channel should now be unmuted", Co2AlarmScheduler.isAlertChannelMuted(context))
    Co2AlarmScheduler.evaluateAndNotifyAllActive(context, listOf(proj2), dueNow + 20_000L)
    assertEquals(sizeBefore + 1, shadowNotificationManager.size())
  }

  @Test
  fun exactAlarmFallbackWhenPermissionRevokedStillSchedulesAlarm() {
    val now = System.currentTimeMillis()
    val config = activeConfig(setupMillis = now)
    val proj = Co2PhysicsEngine.evaluateLedger(config, emptyList(), now)

    // Allowed exact alarms -> scheduled with RTC_WAKEUP
    ShadowAlarmManager.setCanScheduleExactAlarms(true)
    Co2AlarmScheduler.scheduleForAllActive(context, listOf(proj), now)
    val exactAlarm = shadowAlarmManager.peekNextScheduledAlarm()
    assertNotNull(exactAlarm)
    assertEquals(AlarmManager.RTC_WAKEUP, exactAlarm!!.getType())
    assertTrue(exactAlarm.isAllowWhileIdle())

    // Denied exact alarms -> still schedules inexact allow-while-idle fallback
    ShadowAlarmManager.setCanScheduleExactAlarms(false)
    Co2AlarmScheduler.scheduleForAllActive(context, listOf(proj), now)
    val fallbackAlarm = shadowAlarmManager.peekNextScheduledAlarm()
    assertNotNull("Inexact fallback alarm must still be armed when exact permission is denied", fallbackAlarm)
    assertEquals(AlarmManager.RTC_WAKEUP, fallbackAlarm!!.getType())
    assertTrue(fallbackAlarm.isAllowWhileIdle())
  }

  @Test
  fun watchdogWorkerEvaluatesActiveAndCancelsWhenNoActiveBurningOrPausedBottles() = runBlocking {
    val repo = Co2Repository(context, Dispatchers.Unconfined)
    val now = System.currentTimeMillis()
    // Seed an active cylinder that is well past its alert window
    val oldSetup = now - TimeUnit.DAYS.toMillis(200)
    repo.addNewCylinder(activeConfig(name = "Tank A", setupMillis = oldSetup))

    val worker = TestListenableWorkerBuilder<Co2DailyWatchdogWorker>(context).build()
    val result = worker.doWork()
    assertEquals(ListenableWorker.Result.success(), result)
    assertTrue("Watchdog must post due alert for overdue active cylinder", shadowNotificationManager.size() >= 1)

    val workInfos = WorkManager.getInstance(context)
      .getWorkInfosForUniqueWork(Co2DailyWatchdogWorker.WORK_NAME)
      .get()
    assertTrue("Watchdog work should remain enqueued while active bottle exists", workInfos.any {
      it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING
    })

    // Pause at 0 BPS -> watchdog & alarm should cancel cleanly
    repo.addEvent(LedgerEventType.BPS_CHANGE, 0.0, 600, 1080, timestampMillis = now)
    Co2AlarmScheduler.evaluateAndNotifyAllActive(context, repo.getAllProjections(now), now)
    assertNull("0-BPS bottle must have no armed alarm", shadowAlarmManager.peekNextScheduledAlarm())
  }

  @Test
  fun bootReceiverReschedulesAndCatchesUpOnBootTimeChangeAndPermissionGrant() = runBlocking {
    val repo = Co2Repository(context, Dispatchers.Unconfined)
    val now = System.currentTimeMillis()
    val oldSetup = now - TimeUnit.DAYS.toMillis(200)
    repo.addNewCylinder(activeConfig(name = "Tank Boot", setupMillis = oldSetup))

    val actions = listOf(
      Intent.ACTION_BOOT_COMPLETED,
      "android.intent.action.TIME_SET",
      Intent.ACTION_TIMEZONE_CHANGED,
      Intent.ACTION_MY_PACKAGE_REPLACED,
      AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
    )

    for (action in actions) {
      Co2AlarmScheduler.clearDeliveryState(context)
      notificationManager.cancelAll()
      val receiver = BootReceiver()
      receiver.onReceive(context, Intent(action))
      // Allow background IO coroutine to finish
      var waited = 0
      while (shadowNotificationManager.size() == 0 && waited < 40) {
        Thread.sleep(50)
        waited++
      }
      assertTrue("BootReceiver should catch up alert for action $action", shadowNotificationManager.size() >= 1)
      assertNotNull("BootReceiver should reschedule follow-up alarm for $action", shadowAlarmManager.peekNextScheduledAlarm())
    }
  }

  @Test
  fun fallbackNotificationIsStageAwareAndDoesNotMisreportPauseOrCheckInAsCritical() {
    val pauseIntent = Intent(Co2AlarmScheduler.ACTION_EXACT_ALARM).apply {
      putExtra("ALERT_STAGE", AlertStage.PAUSED_REMINDER.name)
      putExtra("CYLINDER_ID", 1L)
      putExtra("REMAINING_GRAMS", 0.0)
      putExtra("DEPLETION_MILLIS", System.currentTimeMillis() - 10_000L)
    }
    Co2AlarmScheduler.showFallbackNotification(context, pauseIntent)
    assertEquals(1, shadowNotificationManager.size())
    val pauseTitle = shadowNotificationManager.allNotifications.first().extras.getString("android.title").orEmpty()
    assertTrue("Expected paused reminder title, got: $pauseTitle", pauseTitle.contains("Paused", ignoreCase = true))
    assertFalse(pauseTitle.contains("CRITICAL", ignoreCase = true))

    notificationManager.cancelAll()
    val checkInIntent = Intent(Co2AlarmScheduler.ACTION_EXACT_ALARM).apply {
      putExtra("ALERT_STAGE", AlertStage.CHECK_IN.name)
      putExtra("CYLINDER_ID", 1L)
      putExtra("REMAINING_GRAMS", 1400.0)
      putExtra("DEPLETION_MILLIS", System.currentTimeMillis() - 10_000L)
    }
    Co2AlarmScheduler.showFallbackNotification(context, checkInIntent)
    val checkInTitle = shadowNotificationManager.allNotifications.first().extras.getString("android.title").orEmpty()
    assertTrue("Expected check-in title, got: $checkInTitle", checkInTitle.contains("Check-In", ignoreCase = true))
    assertFalse(checkInTitle.contains("CRITICAL", ignoreCase = true))
  }

  @Test
  fun multiTankSchedulingPicksEarliestActiveAndIgnoresSparesAndZeroBps() {
    val now = System.currentTimeMillis()
    val slowActive = activeConfig(id = 1L, name = "Slow 90P", setupMillis = now, bps = 0.5)
    val fastActive = activeConfig(id = 2L, name = "Fast 60P", setupMillis = now, bps = 3.0)
    val spareFull = activeConfig(id = 3L, name = "Spare", setupMillis = now - TimeUnit.DAYS.toMillis(300), status = BottleStatus.SPARE_FULL, bps = 5.0)
    val needsRefill = activeConfig(id = 4L, name = "Empty Spare", setupMillis = now - TimeUnit.DAYS.toMillis(300), status = BottleStatus.NEEDS_REFILL, bps = 5.0)
    val zeroBpsActive = activeConfig(id = 5L, name = "Paused 0BPS", setupMillis = now - TimeUnit.DAYS.toMillis(300), status = BottleStatus.ACTIVE, bps = 0.0)

    val projections = listOf(slowActive, fastActive, spareFull, needsRefill, zeroBpsActive)
      .map { Co2PhysicsEngine.evaluateLedger(it, emptyList(), now) }

    Co2AlarmScheduler.scheduleForAllActive(context, projections, now)
    val alarm = shadowAlarmManager.peekNextScheduledAlarm()
    assertNotNull(alarm)
    @Suppress("DEPRECATION")
    val pendingIntent = shadowOf(alarm!!.operation)
    val scheduledCylinderId = pendingIntent.savedIntent.getLongExtra("CYLINDER_ID", -1L)
    assertEquals("Earliest active cylinder (Fast 60P) should be armed", 2L, scheduledCylinderId)
  }

  @Test
  fun dismissStaleNotificationsCancelsOnlyTargetedCylinder() {
    val now = System.currentTimeMillis()
    val proj1 = Co2PhysicsEngine.evaluateLedger(activeConfig(id = 1L, name = "Tank 1", setupMillis = now), emptyList(), now)
    val proj2 = Co2PhysicsEngine.evaluateLedger(activeConfig(id = 2L, name = "Tank 2", setupMillis = now), emptyList(), now)

    assertTrue(Co2AlarmScheduler.showStageNotification(context, AlertStage.CHECK_IN, proj1, includeCylinderName = true))
    assertTrue(Co2AlarmScheduler.showStageNotification(context, AlertStage.PAUSED_REMINDER, proj1, includeCylinderName = true))
    assertTrue(Co2AlarmScheduler.showStageNotification(context, AlertStage.REFILL_WARNING, proj2, includeCylinderName = true))
    assertEquals(3, shadowNotificationManager.size())

    Co2AlarmScheduler.dismissStageNotification(context, AlertStage.PAUSED_REMINDER, 1L)
    assertEquals(2, shadowNotificationManager.size())

    Co2AlarmScheduler.dismissNotificationsForCylinder(context, 1L)
    assertEquals(1, shadowNotificationManager.size())
  }
}

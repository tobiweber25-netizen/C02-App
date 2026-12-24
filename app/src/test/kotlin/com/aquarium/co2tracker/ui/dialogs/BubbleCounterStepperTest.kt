package com.aquarium.co2tracker.ui.dialogs

import com.aquarium.co2tracker.domain.FluidType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class BubbleCounterStepperTest {

  @Test
  fun emittedBubbleCountMatchesExactBpsWithZeroDriftAcrossRatesAndFluids() {
    val testRates = listOf(0.05, 0.5, 1.0, 1.5, 2.0, 3.7, 5.0, 8.0, 12.0)
    val durationSeconds = 60.0
    val fps = 60
    val dt = 1.0 / fps

    for (fluid in FluidType.entries) {
      for (bps in testRates) {
        val stepper = BubbleCounterStepper(initialAccumulator = 0.0)
        var totalEmitted = 0
        repeat((durationSeconds * fps).toInt()) {
          totalEmitted += stepper.step(dtSeconds = dt, bps = bps, fluidType = fluid)
        }
        val expected = bps * durationSeconds
        assertEquals(
          "Expected exact BPS over 60s for $bps BPS in $fluid",
          expected,
          totalEmitted.toDouble(),
          1.0
        )
      }
    }
  }

  @Test
  fun variableJitteryFrameRatesPreserveExactBpsCount() {
    val stepper = BubbleCounterStepper(initialAccumulator = 0.0)
    val frameDurations = listOf(0.008, 0.016, 0.024, 0.011, 0.033, 0.017)
    var elapsed = 0.0
    var emitted = 0
    var i = 0
    val targetBps = 2.3

    while (elapsed < 60.0) {
      val dt = frameDurations[i % frameDurations.size]
      emitted += stepper.step(dtSeconds = dt, bps = targetBps, fluidType = FluidType.WATER)
      elapsed += dt
      i++
    }

    val expected = targetBps * elapsed
    assertEquals(expected, emitted.toDouble(), 1.0)
  }

  @Test
  fun mineralOilRisesSlowerAndHasLargerBubbleRadiusMatchingVolumeMultiplier() {
    val waterRise = BubbleCounterStepper.riseDurationSeconds(FluidType.WATER)
    val oilRise = BubbleCounterStepper.riseDurationSeconds(FluidType.MINERAL_OIL)
    assertTrue("Mineral oil bubbles must rise slower than water", oilRise > waterRise)

    // Volume ratio = (r_oil / r_water)^3 must match FluidType.MINERAL_OIL.volumeMultiplier (1.35)
    val waterScale = BubbleCounterStepper.bubbleRadiusScale(FluidType.WATER).toDouble()
    val oilScale = BubbleCounterStepper.bubbleRadiusScale(FluidType.MINERAL_OIL).toDouble()
    assertEquals(1.0, waterScale, 1e-6)
    assertEquals(FluidType.MINERAL_OIL.volumeMultiplier, (oilScale / waterScale).pow(3.0), 1e-4)

    // At 2.0 BPS in steady state, slower rise in oil means more bubbles visible in the tube at once
    val waterStepper = BubbleCounterStepper(initialAccumulator = 0.0)
    val oilStepper = BubbleCounterStepper(initialAccumulator = 0.0)
    repeat(300) { // 5 seconds @ 60fps
      waterStepper.step(1.0 / 60.0, 2.0, FluidType.WATER)
      oilStepper.step(1.0 / 60.0, 2.0, FluidType.MINERAL_OIL)
    }
    assertTrue(
      "Mineral oil should retain more in-flight bubbles in the tube (${oilStepper.bubbles.size} vs ${waterStepper.bubbles.size})",
      oilStepper.bubbles.size > waterStepper.bubbles.size
    )
  }

  @Test
  fun liveRateChangeAndZeroBpsRespondImmediately() {
    val stepper = BubbleCounterStepper(initialAccumulator = 0.0)
    // Run 10 seconds at 1.0 BPS -> ~10 bubbles
    var emittedPhase1 = 0
    repeat(600) { emittedPhase1 += stepper.step(1.0 / 60.0, 1.0, FluidType.WATER) }
    assertEquals(10.0, emittedPhase1.toDouble(), 1.0)

    // Immediately change to 4.0 BPS for 10 seconds -> ~40 bubbles
    var emittedPhase2 = 0
    repeat(600) { emittedPhase2 += stepper.step(1.0 / 60.0, 4.0, FluidType.WATER) }
    assertEquals(40.0, emittedPhase2.toDouble(), 1.0)

    // Immediately drop to 0.0 BPS -> 0 new bubbles and tube drains cleanly
    var emittedPhase3 = 0
    repeat(120) { emittedPhase3 += stepper.step(1.0 / 60.0, 0.0, FluidType.WATER) }
    assertEquals(0, emittedPhase3)
    assertTrue("Tube should empty cleanly once set to 0 BPS", stepper.bubbles.isEmpty())
  }
}

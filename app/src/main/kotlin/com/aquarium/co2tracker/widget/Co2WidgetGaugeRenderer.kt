package com.aquarium.co2tracker.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withClip
import com.aquarium.co2tracker.R
import kotlin.math.min
import kotlin.math.roundToInt

internal enum class GaugeOrientation {
  VERTICAL,
  HORIZONTAL
}

internal object Co2WidgetGaugeRenderer {
  private const val MAX_RENDER_PX = 480
  private const val MIN_RENDER_PX = 24
  private const val VERTICAL_CORNER_RATIO = 0.34f
  private const val MIN_VISIBLE_FILL_FRACTION = 0.035f

  fun renderGaugeBitmap(
    context: Context,
    state: CompactWidgetState,
    orientation: GaugeOrientation,
    widthDp: Float,
    heightDp: Float
  ): Bitmap {
    val density = context.resources.displayMetrics.density.coerceIn(1f, 3f)
    val safeW = (widthDp * density).roundToInt().coerceIn(MIN_RENDER_PX, MAX_RENDER_PX)
    val safeH = (heightDp * density).roundToInt().coerceIn(MIN_RENDER_PX, MAX_RENDER_PX)

    val bitmap = createBitmap(safeW, safeH)
    val canvas = Canvas(bitmap)

    val w = safeW.toFloat()
    val h = safeH.toFloat()
    val strokePx = (1.0f * density).coerceAtLeast(1f)
    val halfStroke = strokePx * 0.5f

    val outerRect = RectF(halfStroke, halfStroke, w - halfStroke, h - halfStroke)
    val cornerRadius = when (orientation) {
      GaugeOrientation.VERTICAL -> (min(outerRect.width(), outerRect.height()) * VERTICAL_CORNER_RATIO)
        .coerceIn(6f * density, 14f * density)
      GaugeOrientation.HORIZONTAL -> outerRect.height() * 0.5f
    }

    val wellBgColor = ContextCompat.getColor(context, R.color.widget_well_bg)
    val wellBorderColor = ContextCompat.getColor(context, R.color.widget_well_border)
    val rimBorderColor = ContextCompat.getColor(context, R.color.widget_rim_border)
    val tickColor = ContextCompat.getColor(context, R.color.widget_titanium_tick)
    val coralColor = ContextCompat.getColor(context, R.color.widget_coral)

    // 1. Recessed Starphire borosilicate well backdrop
    val wellPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      style = Paint.Style.FILL
      color = if (state.isActive) wellBgColor else withAlpha(wellBgColor, 0.78f)
    }
    canvas.drawRoundRect(outerRect, cornerRadius, cornerRadius, wellPaint)

    if (!state.isActive) {
      // Quiet empty outline when no cylinder is currently active
      val emptyStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokePx
        color = withAlpha(rimBorderColor, 0.65f)
        pathEffect = DashPathEffect(floatArrayOf(4f * density, 3.5f * density), 0f)
      }
      canvas.drawRoundRect(outerRect, cornerRadius, cornerRadius, emptyStrokePaint)
      return bitmap
    }

    // 2. Inner clip path matching the recessed vessel wall
    val innerInset = strokePx * 1.15f
    val innerRect = RectF(
      innerInset,
      innerInset,
      w - innerInset,
      h - innerInset
    )
    val innerRadius = (cornerRadius - strokePx).coerceAtLeast(2f)
    val clipPath = Path().apply {
      addRoundRect(innerRect, innerRadius, innerRadius, Path.Direction.CW)
    }

    val palette = resolvePalette(context, state.tone)

    canvas.withClip(clipPath) {
      // 3. Liquid CO2 fill volume
      val fill = state.fillFraction.coerceIn(0f, 1f)
      if (fill > 0.001f) {
        val visualFill = fill.coerceAtLeast(MIN_VISIBLE_FILL_FRACTION)
        val meniscusStroke = (1.5f * density).coerceAtLeast(1.5f)
        val meniscusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
          style = Paint.Style.STROKE
          strokeWidth = meniscusStroke
          strokeCap = Paint.Cap.ROUND
          color = withAlpha(palette.meniscusGlow, 0.90f)
        }

        when (orientation) {
          GaugeOrientation.VERTICAL -> {
            val fillTop = innerRect.bottom - innerRect.height() * visualFill
            val fillRect = RectF(innerRect.left, fillTop, innerRect.right, innerRect.bottom)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
              style = Paint.Style.FILL
              shader = LinearGradient(
                0f,
                fillTop,
                0f,
                innerRect.bottom,
                intArrayOf(
                  withAlpha(palette.bright, 0.94f),
                  withAlpha(palette.mid, 0.86f),
                  withAlpha(palette.deep, 0.96f)
                ),
                floatArrayOf(0f, 0.42f, 1f),
                Shader.TileMode.CLAMP
              )
            }
            drawRect(fillRect, fillPaint)

            // Luminous meniscus along the top surface of the liquid column
            if (visualFill < 0.99f) {
              val meniscusY = (fillTop + meniscusStroke * 0.5f).coerceIn(innerRect.top, innerRect.bottom)
              drawLine(innerRect.left, meniscusY, innerRect.right, meniscusY, meniscusPaint)
            }
          }

          GaugeOrientation.HORIZONTAL -> {
            val fillRight = innerRect.left + innerRect.width() * visualFill
            val fillRect = RectF(innerRect.left, innerRect.top, fillRight, innerRect.bottom)
            val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
              style = Paint.Style.FILL
              shader = LinearGradient(
                innerRect.left,
                0f,
                fillRight,
                0f,
                intArrayOf(
                  withAlpha(palette.deep, 0.94f),
                  withAlpha(palette.mid, 0.86f),
                  withAlpha(palette.bright, 0.95f)
                ),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
              )
            }
            drawRect(fillRect, fillPaint)

            // Luminous meniscus at the leading fill edge
            if (visualFill < 0.99f) {
              val meniscusX = (fillRight - meniscusStroke * 0.5f).coerceIn(innerRect.left, innerRect.right)
              drawLine(meniscusX, innerRect.top, meniscusX, innerRect.bottom, meniscusPaint)
            }
          }
        }
      }

      // 4. Quiet graduated borosilicate micro-ticks (25% / 50% / 75%)
      val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (0.9f * density).coerceAtLeast(1f)
        strokeCap = Paint.Cap.ROUND
        color = withAlpha(tickColor, 0.24f)
      }
      val tickLevels = floatArrayOf(0.25f, 0.50f, 0.75f)
      for (level in tickLevels) {
        val isMidTick = level == 0.50f
        when (orientation) {
          GaugeOrientation.VERTICAL -> {
            val y = innerRect.bottom - innerRect.height() * level
            val len = innerRect.width() * if (isMidTick) 0.24f else 0.16f
            drawLine(innerRect.right - len - 2f * density, y, innerRect.right - 2f * density, y, tickPaint)
          }

          GaugeOrientation.HORIZONTAL -> {
            val x = innerRect.left + innerRect.width() * level
            val len = innerRect.height() * if (isMidTick) 0.30f else 0.20f
            drawLine(x, innerRect.bottom - len - 1f * density, x, innerRect.bottom - 1f * density, tickPaint)
          }
        }
      }

      // 5. Hairline safety cutoff marker (EOTD floor) when configured
      val cutoff = state.dangerThresholdFraction
      if (cutoff in 0.02f..0.95f) {
        val cutoffPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
          style = Paint.Style.STROKE
          strokeWidth = (1.0f * density).coerceAtLeast(1f)
          color = withAlpha(coralColor, 0.65f)
          pathEffect = DashPathEffect(floatArrayOf(3f * density, 2.5f * density), 0f)
        }
        when (orientation) {
          GaugeOrientation.VERTICAL -> {
            val y = innerRect.bottom - innerRect.height() * cutoff
            drawLine(innerRect.left + 2f * density, y, innerRect.right - 2f * density, y, cutoffPaint)
          }

          GaugeOrientation.HORIZONTAL -> {
            val x = innerRect.left + innerRect.width() * cutoff
            drawLine(x, innerRect.top + 1.5f * density, x, innerRect.bottom - 1.5f * density, cutoffPaint)
          }
        }
      }
    }

    // 6. Crisp Starphire glass well rim stroke
    val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
      style = Paint.Style.STROKE
      strokeWidth = strokePx
      color = wellBorderColor
    }
    canvas.drawRoundRect(outerRect, cornerRadius, cornerRadius, borderPaint)

    return bitmap
  }

  private data class FillPalette(
    val bright: Int,
    val mid: Int,
    val deep: Int,
    val meniscusGlow: Int
  )

  private fun resolvePalette(context: Context, tone: WidgetTone): FillPalette = when (tone) {
    WidgetTone.CORAL -> FillPalette(
      bright = ContextCompat.getColor(context, R.color.widget_coral),
      mid = blend(
        ContextCompat.getColor(context, R.color.widget_coral),
        ContextCompat.getColor(context, R.color.widget_liquid_coral_deep),
        0.48f
      ),
      deep = ContextCompat.getColor(context, R.color.widget_liquid_coral_deep),
      meniscusGlow = ContextCompat.getColor(context, R.color.widget_coral_glow)
    )

    WidgetTone.AMBER -> FillPalette(
      bright = ContextCompat.getColor(context, R.color.widget_amber),
      mid = blend(
        ContextCompat.getColor(context, R.color.widget_amber),
        ContextCompat.getColor(context, R.color.widget_liquid_amber_deep),
        0.48f
      ),
      deep = ContextCompat.getColor(context, R.color.widget_liquid_amber_deep),
      meniscusGlow = ContextCompat.getColor(context, R.color.widget_amber_glow)
    )

    WidgetTone.EMERALD, WidgetTone.INACTIVE -> FillPalette(
      bright = ContextCompat.getColor(context, R.color.widget_liquid_emerald_bright),
      mid = ContextCompat.getColor(context, R.color.widget_liquid_emerald_mid),
      deep = ContextCompat.getColor(context, R.color.widget_liquid_emerald_deep),
      meniscusGlow = ContextCompat.getColor(context, R.color.widget_mint_glow)
    )
  }

  private fun withAlpha(color: Int, alphaFraction: Float): Int {
    val alpha = (alphaFraction.coerceIn(0f, 1f) * 255f).roundToInt()
    return Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
  }

  private fun blend(from: Int, to: Int, ratio: Float): Int {
    val t = ratio.coerceIn(0f, 1f)
    val inv = 1f - t
    return Color.rgb(
      (Color.red(from) * inv + Color.red(to) * t).roundToInt(),
      (Color.green(from) * inv + Color.green(to) * t).roundToInt(),
      (Color.blue(from) * inv + Color.blue(to) * t).roundToInt()
    )
  }
}

/*
 * Copyright (C) 2026 Project 404
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file
 * except in compliance with the License. You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the
 * License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND.
 */
package com.android.systemui.clocks.stack

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.icu.text.DecimalFormatSymbols
import android.icu.text.MeasureFormat
import android.icu.text.NumberFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateFormat
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.core.graphics.ColorUtils
import com.android.systemui.clocks.AssetLoader
import com.android.systemui.clocks.DigitalClockFaceView
import com.android.systemui.clocks.SimpleDigitalClockTextView
import com.android.systemui.log.core.MessageBuffer
import com.android.systemui.plugins.keyguard.ui.clocks.ThemeConfig
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * The stack clock: the time in tall, thin drawn digits, start-aligned, with a charging bar on the
 * end side, holding the bolt and level, while plugged in.
 *
 * The digits are strokes ([StackGlyphs]), so their weight is the stroke width: thinner in AOD, and a
 * short pulse on plug-in. Locales whose digits are not 0-9 get the same layout with their own digits
 * as text, in Google Sans Flex at its narrowest width.
 */
abstract class StackClockViewBase(context: Context, val assets: AssetLoader, messageBuffer: MessageBuffer) :
    DigitalClockFaceView(context, messageBuffer) {
    override var digitalClockTextViewMap = mutableMapOf<Int, SimpleDigitalClockTextView>()
    override val positionedByLayout = true
    // The date row sits above the digits: in AOD the keyguard moves the clock with it instead of
    // scaling it.
    override val useAlternateSmartspaceAODTransition = true

    /** Height of one line of digits. */
    protected abstract val digitHeightDp: Float

    /** Lines to draw for [hour] and [minute]. */
    protected abstract fun lines(hour: String, minute: String): List<String>

    private val density: Float
        get() = resources.displayMetrics.density

    private val digitHeight: Float
        get() = digitHeightDp * density

    private val lineGap: Float
        get() = digitHeight * LINE_GAP

    private val lockStroke: Float
        get() = max(2f * density, digitHeight * STROKE)

    /** Room around the digits for the round stroke ends, at the widest (pulsing) stroke. */
    private val pad: Float
        get() = ceil(lockStroke * (1f + PULSE) / 2f + 1f)

    private var lines: List<String> = emptyList()
    private var locale: Locale = context.resources.configuration.locales[0]
    /** The locale's zero digit when its digits are not 0-9, else null. */
    private var nativeZero: Char? = nativeZeroOf(locale)
    private var lockColor = Color.WHITE
    private var pulse = 0f
    private var pulseAnimator: ValueAnimator? = null
    /** How far the charging UI is shown, 0..1; it eases in on plug-in and out on unplug. */
    private var chargeIn = 0f
    private var chargeAnimator: ValueAnimator? = null
    /** The last charge shown, kept to draw the UI while it eases out. */
    private var shownCharge: StackCharge? = null
    /** The first state after start() is applied as is, without animating. */
    private var chargeSettled = false

    private val battery = StackBattery(context) { onChargeChanged() }

    private val digitPaint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val textDigitPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var textDigitWeight = -1
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val subLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tmpRectF = RectF()
    private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var labelTypefaceSet = false
    private val tmpPath = Path()
    private val tmpMatrix = Matrix()
    private val tmpRect = Rect()

    init {
        layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        setWillNotDraw(false)
        clipChildren = false
        clipToPadding = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        updateTextSizes()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        chargeSettled = false
        battery.start()
    }

    override fun onDetachedFromWindow() {
        battery.stop()
        pulseAnimator?.cancel()
        chargeAnimator?.cancel()
        chargeAnimator = null
        // Detached mid-animation: end where it was heading.
        chargeIn = if (battery.charge != null) 1f else 0f
        if (battery.charge == null) shownCharge = null
        super.onDetachedFromWindow()
    }

    override fun refreshTime() {
        super.refreshTime()
        val now = Calendar.getInstance()
        val is24Hour = DateFormat.is24HourFormat(context)
        val hour =
            "%02d".format(
                Locale.ROOT,
                if (is24Hour) now.get(Calendar.HOUR_OF_DAY)
                else now.get(Calendar.HOUR).takeIf { it != 0 } ?: 12,
            )
        val minute = "%02d".format(Locale.ROOT, now.get(Calendar.MINUTE))
        contentDescription = DateFormat.getTimeFormat(context).format(Date(now.timeInMillis))
        // The time to full is not broadcast; pick up the new estimate on each tick.
        battery.update()
        val next = lines(hour, minute)
        if (next == lines) return
        val widthChanged = next.map { it.length } != lines.map { it.length }
        lines = next
        if (widthChanged) requestLayout()
        invalidate()
    }

    override fun onLocaleChanged(locale: Locale) {
        this.locale = locale
        nativeZero = nativeZeroOf(locale)
        textDigitWeight = -1
        requestLayout()
        invalidate()
    }

    override fun updateColors(assets: AssetLoader, theme: ThemeConfig) {
        lockColor =
            assets.tryReadColor(if (theme.isDarkTheme) LIGHT_DIGITS else DARK_DIGITS)
                ?: assets.getDefaultColor(theme.isDarkTheme)
        super.updateColors(assets, theme)
    }

    /** The digits keep their own size; the keyguard's clock font size doesn't apply. */
    override fun onFontSettingChanged(fontSizePx: Float) {
        updateTextSizes()
        requestLayout()
    }

    override fun animateCharge() {
        super.animateCharge()
        pulseAnimator?.cancel()
        pulseAnimator =
            ValueAnimator.ofFloat(0f, 1f, 0f).apply {
                duration = PULSE_DURATION_MS
                interpolator = EMPHASIZED
                addUpdateListener {
                    pulse = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
    }

    private fun onChargeChanged() {
        val charge = battery.charge
        if (charge != null) shownCharge = charge
        val target = if (charge != null) 1f else 0f
        if (!chargeSettled || !isAttachedToWindow) {
            chargeSettled = true
            chargeAnimator?.cancel()
            chargeIn = target
            if (charge == null) shownCharge = null
        } else if (target != chargeIn && (chargeAnimator == null || target != chargeTarget)) {
            animateChargeIn(target)
        }
        invalidate()
    }

    private var chargeTarget = 0f

    /** Eases the charging UI from where it is to [target], in on plug-in and out on unplug. */
    private fun animateChargeIn(target: Float) {
        chargeAnimator?.cancel()
        chargeTarget = target
        val from = chargeIn
        val showing = target > from
        chargeAnimator =
            ValueAnimator.ofFloat(from, target).apply {
                // The rest of the way only, when it turns around midway.
                duration =
                    ((if (showing) CHARGE_IN_MS else CHARGE_OUT_MS) * kotlin.math.abs(target - from))
                        .toLong()
                interpolator = if (showing) EMPHASIZED_DECELERATE else EMPHASIZED_ACCELERATE
                addUpdateListener {
                    chargeIn = it.animatedValue as Float
                    invalidate()
                }
                addListener(
                    object : android.animation.AnimatorListenerAdapter() {
                        private var canceled = false

                        override fun onAnimationCancel(animation: android.animation.Animator) {
                            canceled = true
                        }

                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            if (canceled) return
                            chargeAnimator = null
                            if (chargeIn == 0f) shownCharge = null
                        }
                    }
                )
                start()
            }
    }

    private fun updateTextSizes() {
        labelPaint.textSize = sp(LABEL_SP)
        subLabelPaint.textSize = sp(SUB_LABEL_SP)
    }

    private fun sp(value: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)

    // ---- Geometry ----

    private fun lineTop(i: Int): Float = pad + i * (digitHeight + lineGap)

    /** Bottom of the last line of digits. */
    private fun digitsBottom(): Float = lineTop(max(lines.size, 1) - 1) + digitHeight

    private fun linesWidth(): Float =
        lines.maxOfOrNull { line ->
            if (nativeZero == null) StackGlyphs.width(line) * digitHeight / StackGlyphs.CELL_HEIGHT
            else textDigitPaint.also { applyTextDigitStyle(0f) }.measureText(localize(line))
        } ?: 0f

    override fun calculateSize(widthMeasureSpec: Int, heightMeasureSpec: Int): Point {
        val contentWidth = (linesWidth() + 2 * pad).roundToInt()
        val width =
            when (MeasureSpec.getMode(widthMeasureSpec)) {
                MeasureSpec.UNSPECIFIED -> max(contentWidth, resources.displayMetrics.widthPixels)
                else -> MeasureSpec.getSize(widthMeasureSpec)
            }
        return Point(width, ceil(digitsBottom() + pad + BOTTOM_GAP_DP * density).toInt())
    }

    // ---- Drawing ----

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val doze = dozeFraction.coerceIn(0f, 1f)
        val color = ColorUtils.blendARGB(lockColor, Color.WHITE, doze)
        if (nativeZero == null) {
            digitPaint.color = color
            digitPaint.strokeWidth = lerp(lockStroke, lockStroke * AOD_STROKE, doze) * (1f + PULSE * pulse)
            lines.forEachIndexed { i, line ->
                StackGlyphs.draw(canvas, line, pad, lineTop(i), digitHeight, digitPaint, tmpPath, tmpMatrix)
            }
        } else {
            applyTextDigitStyle(doze)
            textDigitPaint.color = color
            lines.forEachIndexed { i, line ->
                canvas.drawText(localize(line), pad, lineTop(i) + digitHeight, textDigitPaint)
            }
        }
        val charge = shownCharge
        if (charge != null && chargeIn > 0f) {
            drawCharge(canvas, charge, color, doze, chargeIn)
        }
    }

    /** The charging bar and its labels, in [color] (the digits' colour). */
    private fun drawCharge(
        canvas: Canvas,
        charge: StackCharge,
        lineColor: Int,
        doze: Float,
        shown: Float,
    ) {
        // Everything follows [shown]: the colours fade with it, the bar rises from its bottom
        // and the labels rise into place.
        val color =
            ColorUtils.setAlphaComponent(lineColor, (Color.alpha(lineColor) * shown).roundToInt())
        val rise = (1f - shown) * CHARGE_RISE_DP * density
        applyLabelTypeface()
        labelPaint.color = color
        subLabelPaint.color = ColorUtils.setAlphaComponent(color, (Color.alpha(color) * SUB_LABEL_ALPHA).roundToInt())
        boltPaint.color = color

        // Scale on the end side, as tall as the digits, in two parts: the stop level (80%) up to
        // full on top, empty up to the stop level below. Each mark's label sits at the top of its
        // part; the level fills from the bottom across both.
        // On AOD it thins to exactly the digits' AOD stroke, around its centre so the labels
        // stay put.
        val fullWidth = TRACK_WIDTH_DP * density
        val trackWidth = lerp(fullWidth, lockStroke * AOD_STROKE, doze)
        val trackCenter = width - pad - fullWidth / 2f
        val trackStart = trackCenter - trackWidth / 2f
        val trackEnd = trackCenter + trackWidth / 2f
        val top = lineTop(0)
        val bottom = digitsBottom()
        val labelEnd = trackCenter - fullWidth / 2f - LABEL_GAP_DP * density
        val percent = NumberFormat.getPercentInstance(locale)
        val gap = TRACK_GAP_DP * density
        canvas.save()
        canvas.translate(0f, rise)
        val fullBottom = drawMark(canvas, percent.format(1.0), charge.toFullMs, labelEnd, top)
        val stopY =
            max(
                top + (bottom - top) * (100 - StackCharge.STOP_LEVEL) / 100f,
                fullBottom + MARK_SPACING_DP * density,
            ).coerceAtMost(bottom - gap - LOWER_MIN_DP * density)
        val stopMark = !charge.full && charge.level < StackCharge.STOP_LEVEL
        if (stopMark) {
            drawMark(canvas, percent.format(StackCharge.STOP_LEVEL / 100.0), charge.toStopMs, labelEnd, stopY)
        }
        canvas.restore()

        val dim = ColorUtils.setAlphaComponent(color, (Color.alpha(color) * TRACK_ALPHA).roundToInt())
        val stop = StackCharge.STOP_LEVEL
        val radius = trackWidth * TRACK_RADIUS
        // Rising from the bottom: both parts scale towards it, keeping their round ends.
        fun rising(y: Float) = bottom - (bottom - y) * shown
        val upperBottom = rising(stopY - gap / 2f)
        val lowerTop = rising(stopY + gap / 2f)
        drawSegment(canvas, trackStart, trackEnd, rising(top), upperBottom, radius, dim, color,
            ((charge.level - stop) / (100f - stop)).coerceIn(0f, 1f))
        val lowerFill = (charge.level / stop.toFloat()).coerceIn(0f, 1f)
        drawSegment(canvas, trackStart, trackEnd, lowerTop, bottom, radius, dim, color, lowerFill)

        // The level beside the bar's bottom, like the marks: bolt, then the level.
        val levelText = percent.format(charge.level / 100.0)
        labelPaint.textAlign = Paint.Align.RIGHT
        labelPaint.getTextBounds("0", 0, 1, tmpRect)
        val baseline = bottom + rise
        canvas.drawText(levelText, labelEnd, baseline, labelPaint)
        labelPaint.textAlign = Paint.Align.LEFT
        val boltSize = tmpRect.height().toFloat()
        val boltEnd = labelEnd - labelPaint.measureText(levelText) - LEVEL_ICON_GAP_DP * density
        tmpMatrix.setScale(boltSize / 10f, boltSize / 10f)
        tmpMatrix.postTranslate(boltEnd - boltSize * 0.9f, baseline - boltSize)
        BOLT.transform(tmpMatrix, tmpPath)
        boltPaint.color = color
        canvas.drawPath(tmpPath, boltPaint)
    }

    /** A rounded part of the scale from [from] to [to], dim, filled by [fill] from its bottom. */
    private fun drawSegment(
        canvas: Canvas, left: Float, right: Float, from: Float, to: Float, radius: Float,
        dim: Int, color: Int, fill: Float,
    ) {
        if (to <= from) return
        tmpRectF.set(left, from, right, to)
        trackPaint.color = dim
        canvas.drawRoundRect(tmpRectF, radius, radius, trackPaint)
        if (fill <= 0f) return
        canvas.save()
        canvas.clipRect(left, to - (to - from) * fill, right, to)
        trackPaint.color = color
        canvas.drawRoundRect(tmpRectF, radius, radius, trackPaint)
        canvas.restore()
    }

    /** A scale mark: [label] with its top at [topY], the time to reach it below. Returns its bottom. */
    private fun drawMark(canvas: Canvas, label: String, timeMs: Long, end: Float, topY: Float): Float {
        labelPaint.textAlign = Paint.Align.RIGHT
        subLabelPaint.textAlign = Paint.Align.RIGHT
        labelPaint.getTextBounds("0", 0, 1, tmpRect)
        // Cap-height aligned: the figures' top sits on topY.
        var baseline = topY - tmpRect.top
        canvas.drawText(label, end, baseline, labelPaint)
        var bottom = baseline
        formatDuration(timeMs)?.let {
            val sfm = subLabelPaint.fontMetrics
            baseline = bottom + SUB_LABEL_GAP_DP * density - sfm.ascent
            canvas.drawText(it, end, baseline, subLabelPaint)
            bottom = baseline + sfm.descent
        }
        labelPaint.textAlign = Paint.Align.LEFT
        return bottom
    }

    /** The scale's labels: Google Sans Flex, narrow like the digits. */
    private fun applyLabelTypeface() {
        if (labelTypefaceSet) return
        labelTypefaceSet = true
        val cache = assets.typefaceCache.getVariantCache(FALLBACK_FONT)
        labelPaint.typeface = cache.getTypefaceForVariant(LABEL_VARIATION)
        subLabelPaint.typeface = cache.getTypefaceForVariant(SUB_LABEL_VARIATION)
    }

    /** "1h 54m" / "50m" in the locale's narrow form, or null when unknown. */
    private fun formatDuration(ms: Long): String? {
        if (ms <= 0) return null
        val totalMinutes = max(1L, (ms + 59_999L) / 60_000L)
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        val format = MeasureFormat.getInstance(locale, MeasureFormat.FormatWidth.NARROW)
        return when {
            hours == 0L -> format.formatMeasures(Measure(minutes, MeasureUnit.MINUTE))
            minutes == 0L -> format.formatMeasures(Measure(hours, MeasureUnit.HOUR))
            else -> format.formatMeasures(Measure(hours, MeasureUnit.HOUR), Measure(minutes, MeasureUnit.MINUTE))
        }
    }

    // ---- Native-digit fallback ----

    private fun localize(line: String): String {
        val zero = nativeZero ?: return line
        return buildString(line.length) { line.forEach { append(if (it in '0'..'9') zero + (it - '0') else it) } }
    }

    /** Fallback typeface at the weight for [doze] (in steps, so AOD reuses a few cached faces). */
    private fun applyTextDigitStyle(doze: Float) {
        val weight = (lerp(TEXT_WEIGHT, TEXT_WEIGHT_AOD, doze) / 10f).roundToInt() * 10
        if (weight == textDigitWeight) return
        textDigitWeight = weight
        textDigitPaint.typeface =
            assets.typefaceCache.getVariantCache(FALLBACK_FONT).getTypefaceForVariant("'wdth' 25, 'wght' $weight")
        // Size the localized digits to the drawn digits' height.
        textDigitPaint.textSize = 100f
        val sample = localize("0123456789")
        textDigitPaint.getTextBounds(sample, 0, sample.length, tmpRect)
        val ratio = tmpRect.height() / 100f
        textDigitPaint.textSize = if (ratio > 0f) digitHeight / ratio else digitHeight
    }

    companion object {
        /** Gap between two lines of digits, relative to their height. */
        const val LINE_GAP = 0.16f
        /** Stroke width relative to the digit height; AOD and the plug-in pulse scale it. */
        const val STROKE = 0.058f
        const val AOD_STROKE = 0.5f
        const val PULSE = 0.6f
        const val PULSE_DURATION_MS = 900L
        const val TEXT_WEIGHT = 300f
        const val TEXT_WEIGHT_AOD = 150f
        const val FALLBACK_FONT = "fonts/google_sans_flex.ttf"

        const val LABEL_SP = 24f
        const val SUB_LABEL_SP = 13f
        const val LABEL_VARIATION = "'wdth' 25, 'wght' 450"
        const val SUB_LABEL_VARIATION = "'wdth' 100, 'wght' 500"
        const val SUB_LABEL_ALPHA = 0.85f
        const val SUB_LABEL_GAP_DP = 4f
        const val TRACK_ALPHA = 0.35f
        const val TRACK_WIDTH_DP = 10f
        /** Corner radius relative to the bar's width. */
        const val TRACK_RADIUS = 0.5f
        /** Between the scale's two parts. */
        const val TRACK_GAP_DP = 8f
        /** Room below the 80% mark for the level. */
        const val LOWER_MIN_DP = 72f
        const val LEVEL_ICON_GAP_DP = 4f
        const val LABEL_GAP_DP = 12f
        const val MARK_SPACING_DP = 10f
        const val BOTTOM_GAP_DP = 8f

        /** Digits on dark wallpapers, and on light ones. */
        const val LIGHT_DIGITS = "@android:color/system_accent1_100"
        const val DARK_DIGITS = "@android:color/system_accent1_800"

        private val EMPHASIZED = PathInterpolator(0.2f, 0f, 0f, 1f)
        private val EMPHASIZED_DECELERATE = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
        private val EMPHASIZED_ACCELERATE = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
        const val CHARGE_IN_MS = 500L
        const val CHARGE_OUT_MS = 250L
        /** How far the charging labels rise into place. */
        const val CHARGE_RISE_DP = 8f

        /** Charging bolt in a 10 x 10 box. */
        private val BOLT: Path =
            Path().apply {
                moveTo(6f, 0f)
                lineTo(1f, 6f)
                lineTo(4.5f, 6f)
                lineTo(3.5f, 10f)
                lineTo(9f, 3.6f)
                lineTo(5.5f, 3.6f)
                close()
            }

        fun nativeZeroOf(locale: Locale): Char? =
            DecimalFormatSymbols.getInstance(locale).zeroDigit.takeIf { it != '0' }

        fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t
    }
}

/** Large face: hour over minute ("16" / "45"). */
class StackClockViewLarge(context: Context, assets: AssetLoader, messageBuffer: MessageBuffer) :
    StackClockViewBase(context, assets, messageBuffer) {
    override val digitHeightDp = 190f

    override fun lines(hour: String, minute: String) = listOf(hour, minute)
}

/** Small face, shown with notifications: one line ("16:45"). */
class StackClockViewSmall(context: Context, assets: AssetLoader, messageBuffer: MessageBuffer) :
    StackClockViewBase(context, assets, messageBuffer) {
    override val digitHeightDp = 112f

    override fun lines(hour: String, minute: String) = listOf("$hour:$minute")
}

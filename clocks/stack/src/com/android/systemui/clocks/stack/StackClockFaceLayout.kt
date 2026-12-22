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

import android.content.Context
import android.content.res.Resources
import android.view.View
import androidx.constraintlayout.widget.Barrier
import androidx.constraintlayout.widget.ConstraintSet
import androidx.constraintlayout.widget.ConstraintSet.BOTTOM
import androidx.constraintlayout.widget.ConstraintSet.END
import androidx.constraintlayout.widget.ConstraintSet.MATCH_CONSTRAINT
import androidx.constraintlayout.widget.ConstraintSet.PARENT_ID
import androidx.constraintlayout.widget.ConstraintSet.START
import androidx.constraintlayout.widget.ConstraintSet.TOP
import androidx.constraintlayout.widget.ConstraintSet.WRAP_CONTENT
import com.android.systemui.clocks.AssetLoader
import com.android.systemui.customization.clocks.R as clocksR
import com.android.systemui.customization.clocks.utils.ContextUtils.getSafeStatusBarHeight
import com.android.systemui.customization.clocks.view.DefaultClockFaceLayout
import com.android.systemui.plugins.keyguard.ui.clocks.AodClockBurnInModel
import com.android.systemui.plugins.keyguard.ui.clocks.ClockPreviewConfig
import com.android.systemui.plugins.keyguard.ui.clocks.ClockViewIds
import kotlin.math.roundToInt

/**
 * Shared placement: the keyguard's date / weather row moves to the top start (where the small clock
 * would start) and the clock hangs below it, spanning the width so the charging scale can sit at
 * the end.
 */
internal object StackConstraints {
    const val SMALL_CLOCK_GUIDELINE_TOP = "small_clock_guideline_top"
    const val DATE_SMARTSPACE_VIEW = "date_smartspace_view"
    const val DATE_SMARTSPACE_VIEW_LARGE = "date_smartspace_view_large"
    const val BC_SMARTSPACE_VIEW = "bc_smartspace_view"
    const val SMART_SPACE_BARRIER_BOTTOM = "smart_space_barrier_bottom"
    const val KEYGUARD_CLOCK_TOP_MARGIN = "keyguard_clock_top_margin"
    const val BELOW_CLOCK_PADDING_START = "below_clock_padding_start"

    /** Between the date row and the digits. */
    const val DATE_GAP_DP = 36f

    /** A keyguard view id by name, or 0 when the host does not define it (previews). */
    fun id(assets: AssetLoader, name: String): Int = runCatching { assets.getResourcesId(name) }.getOrDefault(0)

    fun clockInset(res: Resources): Int =
        res.getDimensionPixelSize(clocksR.dimen.clock_padding_start) +
            res.getDimensionPixelSize(clocksR.dimen.status_view_margin_horizontal)

    /** As KeyguardSmartspaceViewModel.getDateWeatherStartMargin. */
    fun dateInset(assets: AssetLoader, res: Resources): Int =
        (assets.getDimensionPixelSize(BELOW_CLOCK_PADDING_START)
            ?: res.getDimensionPixelSize(clocksR.dimen.clock_padding_start)) +
            res.getDimensionPixelSize(clocksR.dimen.status_view_margin_horizontal)

    fun dateGap(res: Resources): Int = (DATE_GAP_DP * res.displayMetrics.density).roundToInt()

    fun isVisible(constraints: ConstraintSet, id: Int): Boolean =
        id != 0 && constraints.getConstraint(id)?.propertySet?.visibility == View.VISIBLE

    /** The keyguard's small clock guideline, or 0 when the set has none (previews). */
    fun guideline(constraints: ConstraintSet, assets: AssetLoader): Int {
        val guideline = id(assets, SMALL_CLOCK_GUIDELINE_TOP)
        val begin = constraints.getConstraint(guideline)?.layout?.guideBegin ?: -1
        return if (guideline != 0 && begin >= 0) guideline else 0
    }

    /** Spans [id] across the width, inside the keyguard's clock padding, height wrapping. */
    fun span(constraints: ConstraintSet, id: Int, res: Resources) {
        val inset = clockInset(res)
        constraints.clear(id, START)
        constraints.clear(id, END)
        constraints.clear(id, BOTTOM)
        constraints.constrainWidth(id, MATCH_CONSTRAINT)
        constraints.constrainHeight(id, WRAP_CONTENT)
        constraints.constrainMaxHeight(id, 0)
        constraints.connect(id, START, PARENT_ID, START, inset)
        constraints.connect(id, END, PARENT_ID, END, inset)
    }

    /** Puts the date row [date] at the top start, on [guideline] (or the parent top + [top]). */
    fun placeDate(constraints: ConstraintSet, date: Int, guideline: Int, top: Int, assets: AssetLoader, res: Resources) {
        constraints.clear(date, TOP)
        constraints.clear(date, BOTTOM)
        constraints.clear(date, START)
        constraints.clear(date, END)
        constraints.constrainWidth(date, WRAP_CONTENT)
        constraints.constrainHeight(date, WRAP_CONTENT)
        if (guideline != 0) constraints.connect(date, TOP, guideline, BOTTOM)
        else constraints.connect(date, TOP, PARENT_ID, TOP, top)
        constraints.connect(date, START, PARENT_ID, START, dateInset(assets, res))
    }

    /** Top of the date row when the set has no guideline (preview). */
    fun previewDateTop(assets: AssetLoader, context: Context): Int =
        context.getSafeStatusBarHeight() +
            (assets.getDimensionPixelSize(KEYGUARD_CLOCK_TOP_MARGIN)
                ?: (18 * context.resources.displayMetrics.density).roundToInt())

    /** Top of the clock when the set has no guideline (preview): below a date row. */
    fun previewClockTop(assets: AssetLoader, context: Context): Int =
        previewDateTop(assets, context) +
            context.resources.getDimensionPixelSize(clocksR.dimen.date_weather_view_height) +
            dateGap(context.resources)

    /**
     * Places [clock] below the visible one of [dates] (moved to the top), or on the guideline when
     * no date row shows. Returns the date row used, or 0.
     */
    fun placeBelowDate(
        constraints: ConstraintSet,
        clock: Int,
        dates: List<Int>,
        assets: AssetLoader,
        context: Context,
        evenIfHidden: Boolean = false,
    ): Int {
        val res = context.resources
        val guideline = guideline(constraints, assets)
        val date =
            dates.firstOrNull {
                isVisible(constraints, it) ||
                    (evenIfHidden && it != 0 && constraints.getConstraint(it) != null)
            } ?: 0
        constraints.clear(clock, TOP)
        if (date != 0) {
            placeDate(constraints, date, guideline, previewDateTop(assets, context), assets, res)
            constraints.connect(clock, TOP, date, BOTTOM, dateGap(res))
        } else if (guideline != 0) {
            constraints.connect(clock, TOP, guideline, BOTTOM)
        } else {
            constraints.connect(clock, TOP, PARENT_ID, TOP, previewClockTop(assets, context))
        }
        return date
    }
}

/** Large face: date row, then "16" over "45" (and the charging row), then the smartspace cards. */
class StackClockFaceLayoutLarge(
    private val clockView: StackClockViewLarge,
    private val assets: AssetLoader,
    private val context: Context,
) : DefaultClockFaceLayout(clockView) {
    private val res: Resources
        get() = context.resources

    @Deprecated("Unsupported with flexiglass. Move to composables.")
    override fun applyConstraints(constraints: ConstraintSet): ConstraintSet {
        super.applyConstraints(constraints)
        val large = ClockViewIds.LOCKSCREEN_CLOCK_VIEW_LARGE
        StackConstraints.span(constraints, large, res)
        // The keyguard shows the large-clock date row under the clock, or (large fonts, split
        // shade) the small one beside the small clock: move whichever shows above the digits.
        StackConstraints.placeBelowDate(
            constraints,
            large,
            listOf(
                StackConstraints.id(assets, StackConstraints.DATE_SMARTSPACE_VIEW_LARGE),
                StackConstraints.id(assets, StackConstraints.DATE_SMARTSPACE_VIEW),
            ),
            assets,
            context,
        )
        // The keyguard hangs the smartspace cards off the small clock container, which is gone
        // while this face shows: hang it off the digits so the cards follow below them.
        if (StackConstraints.guideline(constraints, assets) != 0) {
            constraints.connect(ClockViewIds.LOCKSCREEN_CLOCK_VIEW_SMALL, TOP, large, BOTTOM)
        }
        return constraints
    }

    @Deprecated("Unsupported with flexiglass. Move to composables.")
    override fun applyPreviewConstraints(clockPreviewConfig: ClockPreviewConfig, constraints: ConstraintSet): ConstraintSet {
        super.applyPreviewConstraints(clockPreviewConfig, constraints)
        pinPreview(constraints, assets, context)
        return constraints
    }

    override fun applyAodBurnIn(aodBurnInModel: AodClockBurnInModel) {
        // Moved with the date row instead of scaled (useAlternateSmartspaceAODTransition); follow
        // its sideways shift too, and undo a scale the keyguard may have applied before it knew.
        clockView.translationX = aodBurnInModel.translationX
        clockView.scaleX = 1f
        clockView.scaleY = 1f
    }

    companion object {
        /** Preview: the large face below where the picker draws the date row, spanning the width. */
        fun pinPreview(constraints: ConstraintSet, assets: AssetLoader, context: Context) {
            val large = ClockViewIds.LOCKSCREEN_CLOCK_VIEW_LARGE
            StackConstraints.span(constraints, large, context.resources)
            StackConstraints.placeBelowDate(
                constraints,
                large,
                listOf(StackConstraints.id(assets, StackConstraints.DATE_SMARTSPACE_VIEW_LARGE)),
                assets,
                context,
                // P404: the preview shows the date row only after placing the clock.
                evenIfHidden = true,
            )
        }
    }
}

/** Small face, with notifications: date row, then "16:45" (and the charging row), then notifications. */
class StackClockFaceLayoutSmall(
    view: StackClockViewSmall,
    private val assets: AssetLoader,
    private val context: Context,
) : DefaultClockFaceLayout(view) {
    @Deprecated("Unsupported with flexiglass. Move to composables.")
    override fun applyConstraints(constraints: ConstraintSet): ConstraintSet {
        super.applyConstraints(constraints)
        val small = ClockViewIds.LOCKSCREEN_CLOCK_VIEW_SMALL
        StackConstraints.span(constraints, small, context.resources)
        val date =
            StackConstraints.placeBelowDate(
                constraints,
                small,
                listOf(StackConstraints.id(assets, StackConstraints.DATE_SMARTSPACE_VIEW)),
                assets,
                context,
            )
        // The notifications start at this barrier; the keyguard builds it from the cards and the
        // date row only, which now sit above the digits' bottom.
        val barrier = StackConstraints.id(assets, StackConstraints.SMART_SPACE_BARRIER_BOTTOM)
        if (barrier != 0) {
            val ids =
                listOf(StackConstraints.id(assets, StackConstraints.BC_SMARTSPACE_VIEW), date, small)
                    .filter { it != 0 }
            constraints.createBarrier(barrier, Barrier.BOTTOM, 0, *ids.toIntArray())
        }
        return constraints
    }

    @Deprecated("Unsupported with flexiglass. Move to composables.")
    override fun applyPreviewConstraints(clockPreviewConfig: ClockPreviewConfig, constraints: ConstraintSet): ConstraintSet {
        super.applyPreviewConstraints(clockPreviewConfig, constraints)
        // The default small-face preview also centres the large container; keep it on the stack.
        StackClockFaceLayoutLarge.pinPreview(constraints, assets, context)
        return constraints
    }
}

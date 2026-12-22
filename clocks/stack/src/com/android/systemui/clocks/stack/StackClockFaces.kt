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

import com.android.systemui.clocks.CustomClockFaces
import com.android.systemui.plugins.keyguard.ui.clocks.ClockViewIds

/** Registers the stack clock's faces with the engine (`customizedView` names used by the design). */
object StackClockFaces {
    const val LARGE = "StackClock"
    const val SMALL = "StackClockSmall"

    fun register() {
        CustomClockFaces.registerView(LARGE) { ctx, assets, messageBuffer -> StackClockViewLarge(ctx, assets, messageBuffer) }
        CustomClockFaces.registerView(SMALL) { ctx, assets, messageBuffer -> StackClockViewSmall(ctx, assets, messageBuffer) }
        CustomClockFaces.registerLayout { view, assets, ctx, _ ->
            when (view) {
                is StackClockViewLarge -> {
                    view.id = ClockViewIds.LOCKSCREEN_CLOCK_VIEW_LARGE
                    StackClockFaceLayoutLarge(view, assets, ctx)
                }
                is StackClockViewSmall -> {
                    view.id = ClockViewIds.LOCKSCREEN_CLOCK_VIEW_SMALL
                    StackClockFaceLayoutSmall(view, assets, ctx)
                }
                else -> null
            }
        }
    }
}

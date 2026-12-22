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
package com.android.systemui.clocks

import com.android.systemui.clocks.stack.StackClockFaces
import com.android.systemui.plugins.annotations.Requires
import com.android.systemui.plugins.keyguard.ui.clocks.ClockProviderPlugin

/** Serves the DIGITAL_CLOCK_STACK design (tall drawn digits, "16" over "45") from this apk. */
@Requires(target = ClockProviderPlugin::class, version = ClockProviderPlugin.VERSION)
class StackClockProvider : BaseSimpleClockProvider(allowList = listOf("DIGITAL_CLOCK_STACK"), lazilyLoadClocks = false) {
    init {
        StackClockFaces.register()
    }
}

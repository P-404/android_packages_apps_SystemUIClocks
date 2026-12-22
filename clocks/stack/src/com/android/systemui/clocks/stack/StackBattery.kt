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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

/** What the stack clock shows while charging. */
data class StackCharge(
    val level: Int,
    val full: Boolean,
    /** Time to full in ms, or -1 when unknown. */
    val toFullMs: Long,
    /** Time to [STOP_LEVEL] in ms, or -1 when unknown or already past it. */
    val toStopMs: Long,
) {
    companion object {
        /** The intermediate mark on the scale (the usual charging limit). */
        const val STOP_LEVEL = 80
    }
}

/** Listens to the battery while attached and reports [StackCharge] (null when not charging). */
class StackBattery(private val context: Context, private val onChanged: (StackCharge?) -> Unit) {
    private val batteryManager = context.getSystemService(BatteryManager::class.java)
    private var registered = false
    private var lastIntent: Intent? = null

    var charge: StackCharge? = null
        private set

    private val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                lastIntent = intent
                update()
            }
        }

    fun start() {
        if (registered) return
        registered = true
        lastIntent =
            context.registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), Context.RECEIVER_NOT_EXPORTED)
        update()
    }

    fun stop() {
        if (!registered) return
        registered = false
        currentEma = -1.0
        context.unregisterReceiver(receiver)
    }

    /** Re-reads the time to full (it is not part of the broadcast); call once a minute. */
    fun update() {
        val intent = lastIntent
        val next = intent?.let { read(it) }
        if (next != charge) {
            charge = next
            onChanged(next)
        }
    }

    private fun read(intent: Intent): StackCharge? {
        val plugged = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val status = intent.getIntExtra(BatteryManager.EXTRA_STATUS, BatteryManager.BATTERY_STATUS_UNKNOWN)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        if (plugged == 0 || !charging) return null
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, 100).takeIf { it > 0 } ?: 100
        val level = (intent.getIntExtra(BatteryManager.EXTRA_LEVEL, 0) * 100 / scale).coerceIn(0, 100)
        val full = status == BatteryManager.BATTERY_STATUS_FULL || level >= 100
        val (toFull, toStop) = if (full) -1L to -1L else estimate(level)
        // Rounded to the minute so a tick that changes nothing visible doesn't relayout.
        return StackCharge(level, full, toMinute(toFull), toMinute(toStop))
    }

    private fun toMinute(ms: Long): Long = if (ms > 0) ms / 60_000L * 60_000L else -1L

    /**
     * Times to full and to [StackCharge.STOP_LEVEL]. The platform's estimate when it has one (it is
     * close to linear below the stop level); otherwise from the charge counter and the charging
     * current, with the current falling off above the stop level as the charger tapers.
     */
    private fun estimate(level: Int): Pair<Long, Long> {
        val stop = StackCharge.STOP_LEVEL
        val platform = runCatching { batteryManager.computeChargeTimeRemaining() }.getOrDefault(-1L)
        if (platform > 0) {
            val toStop = if (level < stop) platform * (stop - level) / (100 - level) else -1L
            return platform to toStop
        }
        val current = smoothedCurrentMicroAmp() ?: return -1L to -1L
        val counter = batteryManager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
        if (counter <= 0 || level <= 0) return -1L to -1L
        // Capacity from the charge counter, in uAh per percent.
        val perPercent = counter.toDouble() / level
        val hourMs = 3_600_000.0
        return if (level < stop) {
            // Constant current up to the stop level, then about half of it on average to full.
            val toStop = perPercent * (stop - level) / current * hourMs
            val rest = perPercent * (100 - stop) / (current * TAPER_BELOW_STOP) * hourMs
            (toStop + rest).toLong() to toStop.toLong()
        } else {
            // Already tapering: the measured current keeps falling, a little more on average.
            (perPercent * (100 - level) / (current * TAPER_ABOVE_STOP) * hourMs).toLong() to -1L
        }
    }

    private var currentEma = -1.0

    /** Charging current in uA, smoothed across updates; null while too small to estimate from. */
    private fun smoothedCurrentMicroAmp(): Double? {
        var now = batteryManager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_AVERAGE)
        if (now == 0L || now == Long.MIN_VALUE) {
            now = batteryManager.getLongProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW)
        }
        if (now == Long.MIN_VALUE) return null
        var microAmp = kotlin.math.abs(now).toDouble()
        // Some kernels report mA.
        if (microAmp in 1.0..MILLIAMP_CUTOFF) microAmp *= 1000.0
        currentEma = if (currentEma < 0) microAmp else currentEma + (microAmp - currentEma) * EMA_ALPHA
        return currentEma.takeIf { it >= MIN_CURRENT_MICRO_AMP }
    }

    companion object {
        private const val TAPER_BELOW_STOP = 0.5
        private const val TAPER_ABOVE_STOP = 0.8
        private const val EMA_ALPHA = 0.3
        private const val MILLIAMP_CUTOFF = 20_000.0
        private const val MIN_CURRENT_MICRO_AMP = 50_000.0
    }
}

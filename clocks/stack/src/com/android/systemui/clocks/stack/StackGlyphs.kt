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

import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.PathParser

/**
 * The stack clock's digits, drawn as single strokes (tall, narrow, round ends) so their weight is
 * just the stroke width and can animate. Outlines are in a [CELL_WIDTH] x [CELL_HEIGHT] unit cell.
 */
object StackGlyphs {
    const val CELL_WIDTH = 100f
    const val CELL_HEIGHT = 280f
    /** Space between two digit cells. */
    const val GAP = 36f
    const val COLON_WIDTH = 40f

    private val DATA =
        arrayOf(
            "M50,0 A50,50 0 0 1 100,50 L100,230 A50,50 0 0 1 0,230 L0,50 A50,50 0 0 1 50,0 Z",
            "M80,0 L80,280 M80,0 L40,42",
            "M0,50 A50,50 0 0 1 100,50 C100,120 0,170 0,280 L100,280",
            "M0,50 A50,50 0 0 1 100,50 L100,80 A50,50 0 0 1 50,130 M20,130 L50,130 " +
                "A50,50 0 0 1 100,180 L100,230 A50,50 0 0 1 0,230",
            "M78,280 L78,0 L0,185 L100,185",
            "M96,0 L6,0 L0,112 L50,112 A50,50 0 0 1 100,162 L100,230 A50,50 0 0 1 0,230",
            "M50,118 A50,50 0 0 1 100,168 L100,230 A50,50 0 0 1 0,230 L0,168 A50,50 0 0 1 50,118 Z " +
                "M0,168 L0,50 A50,50 0 0 1 100,50 L100,62",
            "M0,0 L100,0 L30,280",
            "M50,0 A44,44 0 0 1 94,44 L94,85 A44,44 0 0 1 50,129 A44,44 0 0 1 6,85 L6,44 " +
                "A44,44 0 0 1 50,0 Z M50,129 A50,50 0 0 1 100,179 L100,230 A50,50 0 0 1 0,230 " +
                "L0,179 A50,50 0 0 1 50,129 Z",
            "M50,162 A50,50 0 0 1 0,112 L0,50 A50,50 0 0 1 100,50 L100,112 A50,50 0 0 1 50,162 Z " +
                "M100,112 L100,230 A50,50 0 0 1 0,230 L0,218",
        )

    private val paths: Array<Path> by lazy { Array(DATA.size) { PathParser.createPathFromPathData(DATA[it]) } }

    /** Each digit's drawn extent across its cell, in unit-cell units. */
    private val inkBounds: Array<RectF> by lazy {
        Array(DATA.size) { RectF().also { r -> paths[it].computeBounds(r, true) } }
    }

    /** Width of [text] (digits and ':') in unit-cell units. */
    fun width(text: String): Float {
        var w = 0f
        text.forEachIndexed { i, c ->
            if (i > 0) w += GAP
            w += if (c == ':') COLON_WIDTH else CELL_WIDTH
        }
        return w
    }

    /**
     * Draws [text] with its top-left at ([x], [y]), digits [height] px tall. [paint] is used as is
     * for the strokes (its stroke width is the weight); the colon dots are filled with its color.
     */
    fun draw(canvas: Canvas, text: String, x: Float, y: Float, height: Float, paint: Paint, tmp: Path, matrix: Matrix) {
        val scale = height / CELL_HEIGHT
        var cx = x
        val style = paint.style
        text.forEachIndexed { i, c ->
            if (c == ':') {
                paint.style = Paint.Style.FILL
                val r = paint.strokeWidth * 0.75f
                // Centred between the digits as drawn, not their cells: a "1" only fills the
                // end of its cell, which left the colon off centre.
                val colonEnd = cx + COLON_WIDTH * scale
                val prev = text.getOrNull(i - 1)?.minus('0')?.takeIf { it in 0..9 }
                val next = text.getOrNull(i + 1)?.minus('0')?.takeIf { it in 0..9 }
                val inkStart =
                    if (prev != null) cx - (GAP + CELL_WIDTH - inkBounds[prev].right) * scale else cx
                val inkEnd =
                    if (next != null) colonEnd + (GAP + inkBounds[next].left) * scale else colonEnd
                val dx = (inkStart + inkEnd) / 2f
                canvas.drawCircle(dx, y + height * 0.36f, r, paint)
                canvas.drawCircle(dx, y + height * 0.71f, r, paint)
                paint.style = style
                cx += (COLON_WIDTH + GAP) * scale
                return@forEachIndexed
            }
            val d = c - '0'
            if (d in 0..9) {
                matrix.setScale(scale, scale)
                matrix.postTranslate(cx, y)
                paths[d].transform(matrix, tmp)
                canvas.drawPath(tmp, paint)
            }
            cx += (CELL_WIDTH + GAP) * scale
        }
    }
}

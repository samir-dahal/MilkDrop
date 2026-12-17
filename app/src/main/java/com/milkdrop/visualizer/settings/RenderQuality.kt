package com.milkdrop.visualizer.settings

import kotlin.math.roundToInt

internal class RenderQuality {
    var tier = scales.lastIndex
        private set
    private var lowSamples = 0

    fun reset() {
        tier = scales.lastIndex
        resetSamples()
    }

    fun resetSamples() {
        lowSamples = 0
    }

    fun sample(fps: Int, target: Int): Boolean {
        val previous = tier
        val lower = if (target >= 30) minOf(30, target - 2) else (target * 0.5f).roundToInt()
        if (fps < lower) {
            if (++lowSamples >= 2 && tier > 1) {
                tier--
                lowSamples = 0
            }
        } else {
            lowSamples = 0
            if (fps >= (target * (59f / 60f)).roundToInt() && tier < scales.lastIndex) tier++
        }
        return previous != tier
    }

    companion object {
        val scales = floatArrayOf(1f, 0.10f, 0.15f, 0.25f, 0.35f, 0.40f, 0.50f, 0.65f, 0.70f, 0.75f, 0.85f, 1f)
    }
}

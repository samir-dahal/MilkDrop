package com.milkdrop.visualizer.render

import android.view.MotionEvent
import android.graphics.Color
import com.milkdrop.visualizer.settings.TouchMode
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

internal data class TouchMotion(val zoom: Float = 1f, val rotation: Float = 0f) {
    companion object { val Neutral = TouchMotion() }
}

/** Maps fingers in the visible viewport. Pointer IDs keep a remaining finger from jumping on lift. */
internal class VisualTouchInput(private val renderer: MilkDropRenderer) {
    private class Pinch(val firstId: Int, val secondId: Int, val initialDistance: Float, var lastAngle: Float) {
        var rotation = 0f
    }
    private var pinch: Pinch? = null
    private val colors = mutableMapOf<Int, Int>()

    fun onTouch(event: MotionEvent, width: Int, height: Int, mode: TouchMode,
                offsetX: Int = 0, offsetY: Int = 0) {
        if (width <= 0 || height <= 0 || mode == TouchMode.OFF) {
            endGesture()
            return
        }
        val lifted = when (event.actionMasked) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                endGesture()
                return
            }
            MotionEvent.ACTION_POINTER_UP -> event.actionIndex.also {
                colors.remove(event.getPointerId(it))
                val anchor = pinch
                val liftedId = event.getPointerId(it)
                if (anchor?.firstId == liftedId || anchor?.secondId == liftedId) clearMotion()
            }
            MotionEvent.ACTION_DOWN -> { endGesture(); -1 }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_MOVE -> -1
            else -> return
        }
        if (mode == TouchMode.DRAW) {
            renderer.fingerTouches = (0 until event.pointerCount).mapNotNull { index ->
                if (index == lifted || event.getToolType(index) != MotionEvent.TOOL_TYPE_FINGER) return@mapNotNull null
                val x = (event.getX(index) + offsetX) / width
                val y = 1f - (event.getY(index) + offsetY) / height
                if (x !in 0f..1f || y !in 0f..1f) return@mapNotNull null
                val color = colors.getOrPut(event.getPointerId(index)) {
                    0x01000000 or (Color.HSVToColor(floatArrayOf(Random.nextFloat() * 360f, 0.85f, 1f)) and 0xffffff)
                }
                MilkDropRenderer.FingerTouch(color, x, y,
                    event.getSize(index).coerceIn(0f, 1f), event.getPressure(index).coerceIn(0f, 1f))
            }
        } else {
            updatePinch(event, lifted)
        }
    }

    private fun updatePinch(event: MotionEvent, lifted: Int) {
        val fingers = (0 until event.pointerCount).filter {
            it != lifted && event.getToolType(it) == MotionEvent.TOOL_TYPE_FINGER
        }
        if (fingers.size < 2) {
            clearMotion()
            return
        }
        val previous = pinch
        // A third finger can come and go without changing the existing pair.
        val first = previous?.let { event.findPointerIndex(it.firstId).takeIf(fingers::contains) } ?: fingers[0]
        val secondIndex = previous?.let {
            event.findPointerIndex(it.secondId).takeIf { index -> index != first && index in fingers }
        }
            ?: fingers.first { it != first }
        val dx = event.getX(secondIndex) - event.getX(first)
        val dy = event.getY(secondIndex) - event.getY(first)
        val distance = hypot(dx, dy)
        if (distance <= 0f || !distance.isFinite()) return
        val angle = atan2(dy, dx)
        val firstId = event.getPointerId(first)
        val secondId = event.getPointerId(secondIndex)
        if (previous == null || previous.firstId != firstId || previous.secondId != secondId) {
            pinch = Pinch(firstId, secondId, distance, angle)
            renderer.touchMotion = TouchMotion.Neutral
            return
        }
        if (event.actionMasked != MotionEvent.ACTION_MOVE) return
        // Touch Y points down, and the preset rotates its sampling coordinates.
        // Wrap each step, then accumulate it so crossing the angle boundary never resets a twist.
        val step = previous.lastAngle - angle
        previous.rotation += atan2(sin(step), cos(step))
        previous.lastAngle = angle
        renderer.touchMotion = TouchMotion(
            (distance.toDouble() / previous.initialDistance).pow(0.18).toFloat(),
            previous.rotation * 0.08f,
        )
    }

    private fun clearMotion() {
        pinch = null
        renderer.touchMotion = TouchMotion.Neutral
    }

    fun endGesture() {
        colors.clear()
        clearMotion()
        renderer.fingerTouches = emptyList()
    }
}

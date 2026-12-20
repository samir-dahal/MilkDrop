package com.milkdrop.visualizer.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.ViewGroup
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Two concentric arcs of ordinary labelled controls, with a bottom-right origin. */
internal class PresetCorner(context: Context) : ViewGroup(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    var appearance = Appearance()
        set(value) {
            field = value
            invalidate()
        }

    init {
        setWillNotDraw(false)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val extent = context.dp(SIZE)
        setMeasuredDimension(resolveSize(extent, widthMeasureSpec), resolveSize(extent, heightMeasureSpec))
        val buttonWidth = MeasureSpec.makeMeasureSpec(context.dp(BUTTON_WIDTH), MeasureSpec.EXACTLY)
        val buttonHeight = MeasureSpec.makeMeasureSpec(context.dp(BUTTON_HEIGHT), MeasureSpec.EXACTLY)
        for (index in 0 until childCount) getChildAt(index).measure(buttonWidth, buttonHeight)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val unit = resources.displayMetrics.density
        for (index in 0 until childCount) {
            val child = getChildAt(index)
            val outer = index < 3
            val radius = (if (outer) 196 else INNER_RADIUS) * unit
            val angle = Math.toRadians(if (outer) 18.0 + index * 31.0 else INNER_START + (index - 3) * 29.0)
            val x = width - (radius * cos(angle)).roundToInt() - child.measuredWidth / 2
            val y = height - (radius * sin(angle)).roundToInt() - child.measuredHeight / 2
            child.layout(x, y, x + child.measuredWidth, y + child.measuredHeight)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val radius = minOf(width, height).toFloat() - context.dp(1)
        paint.color = appearance.overlayColor
        paint.style = Paint.Style.FILL
        canvas.drawCircle(width.toFloat(), height.toFloat(), radius, paint)
        paint.color = appearance.focus
        paint.alpha = 120
        paint.strokeWidth = context.dp(1).toFloat()
        paint.style = Paint.Style.STROKE
        canvas.drawCircle(width.toFloat(), height.toFloat(), radius, paint)
        paint.color = appearance.accent
        paint.style = Paint.Style.FILL
        canvas.drawCircle(width.toFloat(), height.toFloat(), context.dp(90).toFloat(), paint)
    }

    companion object {
        const val SIZE = 235
        const val BUTTON_WIDTH = 56
        const val BUTTON_HEIGHT = 48
        private const val INNER_START = 17.0
        private const val INNER_RADIUS = 134

        fun bottomClearance(context: Context): Int {
            val center = INNER_RADIUS * context.resources.displayMetrics.density * sin(Math.toRadians(INNER_START))
            val height = context.dp(BUTTON_HEIGHT)
            return center.roundToInt() - (height + 1) / 2
        }
    }
}

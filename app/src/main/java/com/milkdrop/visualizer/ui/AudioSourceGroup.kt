package com.milkdrop.visualizer.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.RadioGroup
import androidx.core.graphics.ColorUtils

/** Draws a shared selection indicator while the radio buttons handle input and focus. */
internal class AudioSourceGroup(context: Context, attrs: AttributeSet) : RadioGroup(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val indicator = RectF()
    private val target = RectF()
    private var animator: ValueAnimator? = null
    private var appearance = Appearance()

    fun applyAppearance(value: Appearance) {
        appearance = value
        background = value.surface(context, 8)
        invalidate()
    }

    fun moveSelection(animate: Boolean = true) {
        val button = findViewById<View>(checkedRadioButtonId)
        if (button == null || button.width == 0) return
        val bounds = RectF(button.left.toFloat(), button.top.toFloat(), button.right.toFloat(), button.bottom.toFloat())
        if (bounds == target) return
        animator?.cancel()
        target.set(bounds)
        if (!animate || indicator.isEmpty || !isShown || !OverlayMotion.animationsEnabled(context)) {
            indicator.set(target)
            invalidate()
            return
        }
        val from = RectF(indicator)
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val fraction = it.animatedFraction
                indicator.set(
                    from.left + (bounds.left - from.left) * fraction,
                    from.top + (bounds.top - from.top) * fraction,
                    from.right + (bounds.right - from.right) * fraction,
                    from.bottom + (bounds.bottom - from.bottom) * fraction,
                )
                invalidate()
            }
            start()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        moveSelection(animate = false)
    }

    override fun dispatchDraw(canvas: Canvas) {
        if (!indicator.isEmpty && checkedRadioButtonId != View.NO_ID) {
            val tint = ColorUtils.blendARGB(appearance.panel, appearance.focus, .20f)
            paint.color = if (ColorUtils.calculateContrast(appearance.primary, tint) >= 4.5) tint else appearance.panel
            paint.style = Paint.Style.FILL
            val radius = context.dp(6).toFloat()
            canvas.drawRoundRect(indicator, radius, radius, paint)
            paint.color = appearance.focus
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = context.dp(if (appearance.highContrast) 2 else 1).toFloat()
            canvas.drawRoundRect(indicator, radius, radius, paint)
        }
        super.dispatchDraw(canvas)
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        indicator.set(target)
        super.onDetachedFromWindow()
    }
}

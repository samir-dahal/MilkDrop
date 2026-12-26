package com.milkdrop.visualizer.ui

import android.animation.ValueAnimator
import android.content.Context
import android.view.View
import android.view.animation.DecelerateInterpolator
import androidx.core.view.doOnPreDraw

/** Animates screen-level containers, leaving their scrollable contents clipped only by the window. */
internal class OverlayMotion {
    enum class Edge { TOP, BOTTOM, FADE }
    private val targets = mutableMapOf<View, Boolean>()

    fun reset(view: View, visible: Boolean) {
        targets.remove(view)
        view.animate().cancel()
        view.alpha = 1f
        view.translationY = 0f
        view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        view.visibility = if (visible) View.VISIBLE else View.GONE
    }

    fun setVisible(
        view: View,
        visible: Boolean,
        edge: Edge,
        layerDuringMotion: Boolean = false,
        finish: () -> Unit = {},
    ) {
        val previous = targets.put(view, visible) ?: (view.visibility == View.VISIBLE)
        if (previous == visible) return
        view.animate().cancel()
        val animate = view.isAttachedToWindow && animationsEnabled(view.context)
        fun complete() {
            view.visibility = if (visible) View.VISIBLE else View.GONE
            view.alpha = 1f
            view.translationY = 0f
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            finish()
        }
        if (!animate) {
            complete()
            return
        }
        fun offset(): Float = when (edge) {
            Edge.TOP -> -view.bottom.toFloat()
            Edge.BOTTOM -> ((view.parent as? View)?.height?.minus(view.top) ?: view.height).toFloat()
            Edge.FADE -> 0f
        }
        if (visible) {
            val fresh = view.visibility != View.VISIBLE
            view.visibility = View.VISIBLE
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            if (fresh) view.alpha = 0f
            view.doOnPreDraw {
                if (targets[view] != true) return@doOnPreDraw
                if (fresh) view.translationY = offset()
                val anim = view.animate().alpha(1f).translationY(0f).setDuration(240)
                    .setInterpolator(DecelerateInterpolator())
                // Composite translucent panel backgrounds and their text as one layer
                // while moving over the renderer. Redraw at the resting bounds afterward.
                if (layerDuringMotion) anim.withLayer().withEndAction { view.invalidate() }
                anim.start()
            }
        } else {
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            val anim = view.animate().alpha(0f).translationY(offset()).setDuration(190)
                .setInterpolator(DecelerateInterpolator()).withEndAction {
                    if (targets[view] == false) complete()
                }
            if (layerDuringMotion) anim.withLayer()
            anim.start()
        }
    }

    companion object {
        fun animationsEnabled(context: Context) = android.provider.Settings.Global.getFloat(
            context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f
        ) > 0f
    }
}

/** Keeps the two top utilities in one row while the header and Cast come and go. */
internal class TopUtilitiesMotion(private val row: View, private val fps: View, private val cast: View) {
    private var castShown = false
    private var castProgress = 0f
    private var castAnimator: ValueAnimator? = null
    private var headerOffset = 0f

    init {
        cast.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ ->
            if (right - left != oldRight - oldLeft) placeCast(castProgress)
        }
    }

    fun moveBelow(headerHeight: Int) {
        val offset = if (headerHeight == 0) 0f else (headerHeight + row.context.dp(6)).toFloat()
        if (headerOffset == offset) return
        headerOffset = offset
        if (!row.isLaidOut || !OverlayMotion.animationsEnabled(row.context)) {
            row.translationY = offset
            return
        }
        row.animate().translationY(offset).setDuration(if (offset == 0f) 190L else 240L)
            .setInterpolator(DecelerateInterpolator()).start()
    }

    fun setCastVisible(show: Boolean) {
        if (castShown == show) return
        castShown = show
        castAnimator?.cancel()
        cast.isEnabled = show
        cast.importantForAccessibility = if (show) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val target = if (show) 1f else 0f
        if (!row.isLaidOut || !OverlayMotion.animationsEnabled(row.context)) {
            placeCast(target)
            return
        }
        castAnimator = ValueAnimator.ofFloat(castProgress, target).apply {
            duration = (270 * kotlin.math.abs(target - castProgress)).toLong()
            interpolator = android.view.animation.LinearInterpolator()
            addUpdateListener { placeCast(it.animatedValue as Float) }
            start()
        }
    }

    fun refreshDirection() = placeCast(castProgress)

    private fun placeCast(progress: Float) {
        castProgress = progress
        // Open the gap before fading Cast in; on closing, fade before moving FPS back.
        val spacing = cast.measuredWidth + row.context.dp(8)
        val direction = if (row.layoutDirection == View.LAYOUT_DIRECTION_RTL) 1 else -1
        val movement = DecelerateInterpolator().getInterpolation((progress / .6f).coerceAtMost(1f))
        fps.translationX = direction * spacing * movement
        cast.alpha = ((progress - .6f) / .4f).coerceIn(0f, 1f)
        cast.visibility = if (cast.alpha > 0f) View.VISIBLE else View.INVISIBLE
    }
}

internal class PresetLockMotion(private val button: View) {
    private var expanded = false
    private var animator: ValueAnimator? = null

    init {
        button.layoutParams = button.layoutParams.apply { width = 0 }
        button.alpha = 0f
    }

    fun stop() { animator?.cancel() }

    fun setExpanded(value: Boolean, animate: Boolean) {
        val width = button.context.dp(48)
        val target = if (value) width else 0
        if (expanded == value && (button.layoutParams.width == target || (animate && animator?.isRunning == true))) return
        expanded = value
        animator?.cancel()
        if (value) button.visibility = View.VISIBLE
        button.importantForAccessibility = if (value) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else View.IMPORTANT_FOR_ACCESSIBILITY_NO
        button.isEnabled = value
        fun resize(size: Int) {
            button.layoutParams = button.layoutParams.apply { this.width = size }
            button.alpha = size / width.toFloat()
            button.visibility = if (size == 0) View.GONE else View.VISIBLE
        }
        if (!animate || !OverlayMotion.animationsEnabled(button.context) || !button.isAttachedToWindow) {
            resize(target)
            return
        }
        animator = ValueAnimator.ofInt(button.layoutParams.width.coerceAtLeast(0), target).apply {
            duration = 180L
            addUpdateListener { resize(it.animatedValue as Int) }
            start()
        }
    }
}

/** Moves the title between its start edge and the center of the available header. */
internal class PresetTitleMotion(private val label: android.widget.TextView) {
    private var centered = false
    private var progress = 0f
    private var animator: ValueAnimator? = null

    init {
        label.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> place() }
    }

    fun refreshTitle() = label.doOnPreDraw { place() }

    fun stop() { animator?.cancel() }

    fun center(value: Boolean, animate: Boolean) {
        val target = if (value) 1f else 0f
        if (centered == value && (progress == target || (animate && animator?.isRunning == true))) return
        centered = value
        animator?.cancel()
        if (!animate || !label.isLaidOut || !OverlayMotion.animationsEnabled(label.context)) {
            progress = target
            place()
            return
        }
        animator = ValueAnimator.ofFloat(progress, target).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                place()
            }
            start()
        }
    }

    private fun place() {
        val layout = label.layout ?: return
        if (layout.lineCount == 0) return
        var left = layout.getLineLeft(0)
        var right = layout.getLineRight(0)
        for (line in 1 until layout.lineCount) {
            left = minOf(left, layout.getLineLeft(line))
            right = maxOf(right, layout.getLineRight(line))
        }
        val textCenter = label.compoundPaddingLeft + (left + right) / 2f
        label.translationX = (label.width / 2f - textCenter) * progress
    }
}

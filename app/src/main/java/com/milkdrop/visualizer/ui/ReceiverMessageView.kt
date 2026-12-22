package com.milkdrop.visualizer.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat

/** A width-limited, scrollable card for phone and TV entry screens. */
internal class ReceiverMessageView(
    context: Context,
    appearance: Appearance,
    titleText: CharSequence,
    detailText: CharSequence,
    primaryText: CharSequence,
    onPrimary: () -> Unit,
) : ScrollView(context) {
    private val headings = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(context.dp(24), context.dp(24), context.dp(24), context.dp(20))
        background = appearance.surface(context, 22)
    }
    private val title = TextView(context).apply {
        text = titleText
        textSize = 26f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(appearance.primary)
        ViewCompat.setAccessibilityHeading(this, true)
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val detail = TextView(context).apply {
        text = detailText
        textSize = 16f
        setTextColor(appearance.secondary)
        setLineSpacing(context.dp(3).toFloat(), 1f)
    }
    val primary = Button(context).apply {
        text = primaryText
        isAllCaps = false
        minimumHeight = context.dp(48)
        appearance.stylePrimary(this)
        setOnClickListener { onPrimary() }
    }

    init {
        isFillViewport = true
        setBackgroundColor(Color.BLACK)
        addView(object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
                headings.layoutParams.width = minOf(context.dp(540), available)
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }.apply {
            setPadding(context.dp(24), context.dp(24), context.dp(24), context.dp(24))
            addView(headings, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        })
        headings.addView(title)
        headings.addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(10) })
        addAction(primary)
        UiFont(context).apply(headings)
    }

    fun setMessage(heading: CharSequence, message: CharSequence) {
        title.text = heading
        detail.text = message
    }

    fun secondaryAction(appearance: Appearance, label: CharSequence, action: () -> Unit) {
        addAction(Button(context).apply {
            text = label
            isAllCaps = false
            minimumHeight = context.dp(48)
            setTextColor(appearance.focus)
            background = appearance.control(context)
            setOnClickListener { action() }
            UiFont(context).apply(this)
        })
    }

    private fun addAction(button: Button) {
        headings.addView(button, LinearLayout.LayoutParams(-1, -2).apply { topMargin = context.dp(12) })
    }
}

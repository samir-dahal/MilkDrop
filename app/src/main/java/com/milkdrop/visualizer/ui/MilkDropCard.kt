package com.milkdrop.visualizer.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.Typeface
import android.text.method.LinkMovementMethod
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.core.view.ViewCompat

/** One themed surface for the heading, content and actions. */
internal class MilkDropCard(
    context: Context,
    private var appearance: Appearance,
    title: CharSequence,
    private val compact: Boolean = false,
) : Dialog(context) {
    private val uiFont = (context as? MainActivity)?.uiFont
    val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val horizontal = context.dp(if (compact) 16 else 22)
        val vertical = context.dp(if (compact) 12 else 20)
        setPadding(horizontal, vertical, horizontal, vertical)
    }

    private val heading = TextView(context).apply {
        text = title
        textSize = if (compact) 22f else 25f
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, 0, 0, context.dp(if (compact) 8 else 16))
        ViewCompat.setAccessibilityHeading(this, true)
    }
    private val scroll = ScrollView(context).apply {
        clipToPadding = false
        addView(content, ViewGroup.LayoutParams(-1, -2))
    }

    init {
        window?.requestFeature(android.view.Window.FEATURE_NO_TITLE)
        content.addView(heading)
        setContentView(scroll)
        updateStyle(appearance)
    }

    fun updateStyle(value: Appearance) {
        appearance = value
        heading.setTextColor(value.primary)
        scroll.background = value.surface(context, 22)
    }

    fun paragraph(@StringRes copy: Int, links: Boolean = false) {
        content.addView(TextView(context).apply {
            setText(copy)
            textSize = 15f
            setTextColor(appearance.secondary)
            setPadding(0, context.dp(10), 0, 0)
            if (links) {
                setLinkTextColor(appearance.focus)
                movementMethod = LinkMovementMethod.getInstance()
            }
        })
    }

    fun action(label: CharSequence, primary: Boolean, onClick: (() -> Unit)? = null): Button {
        val button = Button(context).apply {
            text = label
            isAllCaps = false
            minimumHeight = context.dp(48)
            if (primary) appearance.stylePrimary(this) else {
                background = appearance.control(context)
                setTextColor(appearance.focus)
            }
            if (onClick != null) setOnClickListener { onClick() }
        }
        content.addView(button, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = context.dp(if (compact) 4 else 12)
        })
        return button
    }

    fun applyContentFont() {
        uiFont?.apply(content)
    }

    override fun show() {
        applyContentFont()
        super.show()
        window?.let {
            it.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            it.setLayout(minOf(context.dp(if (compact) 360 else 440), context.resources.displayMetrics.widthPixels - context.dp(40)), -2)
            it.setDimAmount(.40f)
        }
    }
}

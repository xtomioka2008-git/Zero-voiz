package com.ffvoice.local.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

object UiHelpers {

    fun dp(context: Context, value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()

    fun roundedBg(
        fillColor: Int,
        radiusDp: Float,
        context: Context,
        strokeColor: Int? = null,
        strokeWidthDp: Int = 1
    ): GradientDrawable = GradientDrawable().apply {
        setColor(fillColor)
        cornerRadius = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            radiusDp,
            context.resources.displayMetrics
        )
        if (strokeColor != null) {
            setStroke(dp(context, strokeWidthDp), strokeColor)
        }
    }

    fun gradientBg(
        startHex: String,
        endHex: String,
        radiusDp: Float,
        context: Context,
        strokeColor: Int? = null,
        strokeWidthDp: Int = 1,
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.LEFT_RIGHT
    ): GradientDrawable = GradientDrawable(
        orientation,
        intArrayOf(Color.parseColor(startHex), Color.parseColor(endHex))
    ).apply {
        cornerRadius = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            radiusDp,
            context.resources.displayMetrics
        )
        if (strokeColor != null) {
            setStroke(dp(context, strokeWidthDp), strokeColor)
        }
    }

    fun addPressAnimation(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.96f).scaleY(0.96f).alpha(0.9f).setDuration(80).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120).start()
            }
            false
        }
    }

    fun makeCard(
        context: Context,
        fill: String = "#131826",
        stroke: String = "#252F4A",
        radiusDp: Float = 18f,
        paddingDp: Int = 14
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val pad = dp(context, paddingDp)
        setPadding(pad, pad, pad, pad)
        background = roundedBg(Color.parseColor(fill), radiusDp, context, Color.parseColor(stroke))
        elevation = dp(context, 2).toFloat()
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(context, 12) }
    }

    fun makeButton(
        context: Context,
        label: String,
        bgColor: String = "#FF5E3A",
        textColor: String = "#FFFFFF",
        strokeColor: String? = null,
        textSizeSp: Float = 13.5f,
        bold: Boolean = true,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        setTextColor(Color.parseColor(textColor))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        includeFontPadding = true
        gravity = Gravity.CENTER
        val h = dp(context, 12)
        val v = dp(context, 11)
        setPadding(h, v, h, v)
        background = roundedBg(
            Color.parseColor(bgColor),
            12f,
            context,
            strokeColor?.let { Color.parseColor(it) }
        )
        isClickable = true
        isFocusable = true
        addPressAnimation(this)
        setOnClickListener { onClick() }
    }

    fun makeGradientButton(
        context: Context,
        label: String,
        startHex: String,
        endHex: String,
        textColor: String = "#FFFFFF",
        textSizeSp: Float = 13.5f,
        radiusDp: Float = 12f,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        setTextColor(Color.parseColor(textColor))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        includeFontPadding = true
        gravity = Gravity.CENTER
        val h = dp(context, 14)
        val v = dp(context, 12)
        setPadding(h, v, h, v)
        background = gradientBg(startHex, endHex, radiusDp, context)
        elevation = dp(context, 3).toFloat()
        isClickable = true
        isFocusable = true
        addPressAnimation(this)
        setOnClickListener { onClick() }
    }

    fun makeIconButton(
        context: Context,
        iconRes: Int,
        bgHex: String,
        strokeHex: String,
        sizeDp: Int = 36,
        padDp: Int = 8,
        onClick: () -> Unit
    ): ImageView = ImageView(context).apply {
        setImageResource(iconRes)
        val pad = dp(context, padDp)
        setPadding(pad, pad, pad, pad)
        background = roundedBg(Color.parseColor(bgHex), 10f, context, Color.parseColor(strokeHex))
        isClickable = true
        isFocusable = true
        addPressAnimation(this)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp))
    }

    fun makePill(
        context: Context,
        label: String,
        bgHex: String,
        textHex: String,
        strokeHex: String? = null
    ): TextView = TextView(context).apply {
        text = label
        setTextColor(Color.parseColor(textHex))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        includeFontPadding = true
        setPadding(dp(context, 10), dp(context, 5), dp(context, 10), dp(context, 5))
        background = roundedBg(
            Color.parseColor(bgHex),
            20f,
            context,
            strokeHex?.let { Color.parseColor(it) }
        )
    }

    fun makeSectionLabel(context: Context, label: String): TextView = TextView(context).apply {
        text = label
        setTextColor(Color.parseColor("#94A3B8"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        letterSpacing = 0.04f
        setPadding(dp(context, 2), dp(context, 2), 0, dp(context, 8))
    }

    fun spacer(context: Context, heightDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(context, heightDp))
    }

    fun hSpacer(context: Context, widthDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(context, widthDp), 1)
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return if (m > 0) "${m}:${s.toString().padStart(2, '0')}" else "${s}s"
    }

    fun categoryColor(category: String): Pair<String, String> {
        val palette = listOf(
            "#241A3D" to "#C4B5FD", // violet
            "#112B3C" to "#38BDF8", // sky
            "#112F26" to "#34D399", // emerald
            "#3B2118" to "#FB923C", // orange
            "#381A2E" to "#F472B6", // pink
            "#2E2B14" to "#FACC15"  // amber
        )
        val idx = (category.hashCode().let { if (it == Int.MIN_VALUE) 0 else kotlin.math.abs(it) }) % palette.size
        return palette[idx]
    }
}

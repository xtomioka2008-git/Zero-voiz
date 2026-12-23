package com.ffvoice.local.ui

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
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

    fun makeCard(context: Context, fill: String = "#161B22", stroke: String = "#30363D"): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(context, 14)
            setPadding(pad, pad, pad, pad)
            background = roundedBg(Color.parseColor(fill), 14f, context, Color.parseColor(stroke))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(context, 12) }
        }

    fun makeButton(
        context: Context,
        label: String,
        bgColor: String = "#FF6B35",
        textColor: String = "#FFFFFF",
        strokeColor: String? = null,
        textSizeSp: Float = 13.5f,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        setTextColor(Color.parseColor(textColor))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        gravity = Gravity.CENTER
        val h = dp(context, 12)
        val v = dp(context, 10)
        setPadding(h, v, h, v)
        background = roundedBg(
            Color.parseColor(bgColor),
            10f,
            context,
            strokeColor?.let { Color.parseColor(it) }
        )
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    fun makePill(context: Context, label: String, bgHex: String, textHex: String): TextView =
        TextView(context).apply {
            text = label
            setTextColor(Color.parseColor(textHex))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(context, 10), dp(context, 4), dp(context, 10), dp(context, 4))
            background = roundedBg(Color.parseColor(bgHex), 20f, context)
        }

    fun spacer(context: Context, heightDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(context, heightDp))
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return if (m > 0) "${m}m ${s}s" else "${s}s"
    }
}

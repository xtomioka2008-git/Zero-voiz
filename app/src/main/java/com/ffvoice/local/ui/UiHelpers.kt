package com.ffvoice.local.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Dark + Crimson Red 3D UI toolkit.
 * Uses multi-layer raised bevels (bottom 3D lip + top gradient face + crisp stroke)
 * with tactile press-down animation so every button and card feels physically 3D.
 */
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
        orientation: GradientDrawable.Orientation = GradientDrawable.Orientation.TOP_BOTTOM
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

    /**
     * Builds a raised 3D bevel drawable: dark bottom shadow lip + bright top highlight face.
     */
    fun raised3dBg(
        context: Context,
        topHex: String,
        bottomHex: String,
        lipHex: String,
        strokeHex: String,
        radiusDp: Float = 13f,
        depthDp: Int = 4,
        strokeWidthDp: Int = 1
    ): Drawable {
        val r = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            radiusDp,
            context.resources.displayMetrics
        )
        val lip = GradientDrawable().apply {
            setColor(Color.parseColor(lipHex))
            cornerRadius = r
        }
        val face = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor(topHex), Color.parseColor(bottomHex))
        ).apply {
            cornerRadius = r
            setStroke(dp(context, strokeWidthDp), Color.parseColor(strokeHex))
        }
        return LayerDrawable(arrayOf<Drawable>(lip, face)).apply {
            setLayerInset(1, 0, 0, 0, dp(context, depthDp))
        }
    }

    /** Primary glowing Crimson Red 3D button background. */
    fun red3dBg(context: Context, radiusDp: Float = 13f, depthDp: Int = 4): Drawable =
        raised3dBg(
            context,
            topHex = "#FF3B54",
            bottomHex = "#B80A24",
            lipHex = "#5A0412",
            strokeHex = "#FF6B81",
            radiusDp = radiusDp,
            depthDp = depthDp
        )

    /** Deep dark 3D raised button background with subtle red rim. */
    fun dark3dBg(context: Context, radiusDp: Float = 13f, depthDp: Int = 4): Drawable =
        raised3dBg(
            context,
            topHex = "#21161A",
            bottomHex = "#120C0F",
            lipHex = "#050304",
            strokeHex = "#6B1A26",
            radiusDp = radiusDp,
            depthDp = depthDp
        )

    /** Raised 3D card background (dark obsidian with crimson edge). */
    fun card3dBg(context: Context, active: Boolean = false, radiusDp: Float = 16f): Drawable =
        if (active) {
            raised3dBg(
                context,
                topHex = "#2B0D14",
                bottomHex = "#15070A",
                lipHex = "#7A071A",
                strokeHex = "#FF334B",
                radiusDp = radiusDp,
                depthDp = 4,
                strokeWidthDp = 2
            )
        } else {
            raised3dBg(
                context,
                topHex = "#181418",
                bottomHex = "#0E0C0F",
                lipHex = "#040305",
                strokeHex = "#4B1520",
                radiusDp = radiusDp,
                depthDp = 4,
                strokeWidthDp = 1
            )
        }

    fun addPressAnimation(view: View) {
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN ->
                    v.animate().scaleX(0.96f).scaleY(0.96f).translationY(dp(v.context, 2).toFloat())
                        .setDuration(70).start()
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.animate().scaleX(1f).scaleY(1f).translationY(0f)
                        .setDuration(110).start()
            }
            false
        }
    }

    fun make3dButton(
        context: Context,
        label: String,
        primaryRed: Boolean = true,
        textColor: String = "#FFFFFF",
        textSizeSp: Float = 13f,
        radiusDp: Float = 13f,
        onClick: () -> Unit
    ): TextView = TextView(context).apply {
        text = label
        setTextColor(Color.parseColor(textColor))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        includeFontPadding = true
        gravity = Gravity.CENTER
        val h = dp(context, 10)
        val vTop = dp(context, 10)
        val vBot = dp(context, 14) // extra bottom padding to center text above 3D lip
        setPadding(h, vTop, h, vBot)
        background = if (primaryRed) red3dBg(context, radiusDp) else dark3dBg(context, radiusDp)
        elevation = dp(context, 4).toFloat()
        isClickable = true
        isFocusable = true
        addPressAnimation(this)
        setOnClickListener { onClick() }
    }

    fun make3dIconButton(
        context: Context,
        iconRes: Int,
        primaryRed: Boolean = false,
        sizeDp: Int = 40,
        padDp: Int = 9,
        onClick: () -> Unit
    ): ImageView = ImageView(context).apply {
        setImageResource(iconRes)
        val pad = dp(context, padDp)
        setPadding(pad, pad, pad, pad + dp(context, 2))
        background = if (primaryRed) red3dBg(context, 12f, 3) else dark3dBg(context, 12f, 3)
        elevation = dp(context, 4).toFloat()
        isClickable = true
        isFocusable = true
        addPressAnimation(this)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp))
    }

    fun makePill(
        context: Context,
        label: String,
        bgHex: String = "#2A0A11",
        textHex: String = "#FF4D6D",
        strokeHex: String? = "#8A1527"
    ): TextView = TextView(context).apply {
        text = label
        setTextColor(Color.parseColor(textHex))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
        includeFontPadding = true
        setPadding(dp(context, 9), dp(context, 3), dp(context, 9), dp(context, 3))
        background = roundedBg(
            Color.parseColor(bgHex),
            20f,
            context,
            strokeHex?.let { Color.parseColor(it) }
        )
    }

    fun spacer(context: Context, heightDp: Int): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(context, heightDp))
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return if (m > 0) "$m:${s.toString().padStart(2, '0')}" else "${s}s"
    }
}

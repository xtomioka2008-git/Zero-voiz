package com.ffvoice.local.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.ffvoice.local.R

/**
 * Custom Dark + Crimson Red 3D dialogs and menu sheet.
 * Replaces plain system AlertDialog styling across the entire Tomioka VOiz app.
 */
object Dialogs {

    data class MenuAction(
        val iconRes: Int,
        val label: String,
        val badge: String? = null,
        val primaryRed: Boolean = false,
        val onClick: () -> Unit
    )

    private fun createBaseDialog(context: Context, cancelable: Boolean = true): Pair<Dialog, LinearLayout> {
        val dlg = Dialog(context).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            setCancelable(cancelable)
            setCanceledOnTouchOutside(cancelable)
            window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        val outer = FrameLayout(context).apply {
            val pad = UiHelpers.dp(context, 18)
            setPadding(pad, pad, pad, pad)
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val padH = UiHelpers.dp(context, 18)
            val padTop = UiHelpers.dp(context, 20)
            val padBot = UiHelpers.dp(context, 20)
            setPadding(padH, padTop, padH, padBot)
            background = UiHelpers.raised3dBg(
                context,
                topHex = "#1E0C12",
                bottomHex = "#0E070A",
                lipHex = "#5A0412",
                strokeHex = "#EF233C",
                radiusDp = 20f,
                depthDp = 5,
                strokeWidthDp = 1
            )
            elevation = UiHelpers.dp(context, 14).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER
            )
        }
        outer.addView(card)
        dlg.setContentView(outer)
        dlg.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        return dlg to card
    }

    private fun addHeader(
        context: Context,
        card: LinearLayout,
        title: String,
        subtitle: String? = null,
        iconRes: Int? = null,
        useLogo: Boolean = false
    ) {
        if (useLogo || iconRes != null) {
            val badgeFrame = FrameLayout(context).apply {
                background = if (useLogo) {
                    UiHelpers.roundedBg(Color.parseColor("#000000"), 16f, context, Color.parseColor("#EF233C"), 2)
                } else {
                    UiHelpers.red3dBg(context, 16f, 3)
                }
                clipToOutline = true
                elevation = UiHelpers.dp(context, 6).toFloat()
                layoutParams = LinearLayout.LayoutParams(
                    UiHelpers.dp(context, 58),
                    UiHelpers.dp(context, 58)
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = UiHelpers.dp(context, 12)
                }
            }
            if (useLogo) {
                badgeFrame.addView(ImageView(context).apply {
                    setImageResource(R.drawable.ic_tomioka_logo)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                })
            } else if (iconRes != null) {
                badgeFrame.addView(ImageView(context).apply {
                    setImageResource(iconRes)
                    val p = UiHelpers.dp(context, 15)
                    setPadding(p, p, p, p)
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                })
            }
            card.addView(badgeFrame)
        }

        card.addView(TextView(context).apply {
            text = title
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18.5f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            gravity = Gravity.CENTER
        })

        if (!subtitle.isNullOrBlank()) {
            card.addView(TextView(context).apply {
                text = subtitle
                setTextColor(Color.parseColor("#FF6B81"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, UiHelpers.dp(context, 4), 0, 0)
            })
        }

        // Subtle crimson divider
        card.addView(View(context).apply {
            setBackgroundColor(Color.parseColor("#3D151D"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiHelpers.dp(context, 1)
            ).apply {
                topMargin = UiHelpers.dp(context, 12)
                bottomMargin = UiHelpers.dp(context, 12)
            }
        })
    }

    fun showInfoDialog(
        context: Context,
        title: String,
        message: String,
        positiveLabel: String,
        negativeLabel: String? = null,
        neutralLabel: String? = null,
        badgeText: String? = null,
        iconRes: Int? = null,
        useLogo: Boolean = false,
        cancelable: Boolean = true,
        dismissOnPositive: Boolean = true,
        onPositive: (() -> Unit)? = null,
        onNegative: (() -> Unit)? = null,
        onNeutral: (() -> Unit)? = null,
        onDismiss: (() -> Unit)? = null
    ): Dialog {
        val (dlg, card) = createBaseDialog(context, cancelable)
        addHeader(context, card, title, badgeText, iconRes, useLogo)

        val msgTv = TextView(context).apply {
            text = message
            setTextColor(Color.parseColor("#D6D3D8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setLineSpacing(UiHelpers.dp(context, 3).toFloat(), 1f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiHelpers.dp(context, 18) }
        }
        card.addView(msgTv)

        if (!neutralLabel.isNullOrBlank()) {
            val nBtn = UiHelpers.make3dButton(
                context,
                neutralLabel,
                primaryRed = false,
                textSizeSp = 13.5f
            ) {
                dlg.dismiss()
                onNeutral?.invoke()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = UiHelpers.dp(context, 10) }
            }
            card.addView(nBtn)
        }

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }

        if (!negativeLabel.isNullOrBlank()) {
            val negBtn = UiHelpers.make3dButton(
                context,
                negativeLabel,
                primaryRed = false,
                textSizeSp = 13.5f
            ) {
                dlg.dismiss()
                onNegative?.invoke()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = UiHelpers.dp(context, 8) }
            }
            btnRow.addView(negBtn)
        }

        val posBtn = UiHelpers.make3dButton(
            context,
            positiveLabel,
            primaryRed = true,
            textSizeSp = 13.5f
        ) {
            if (dismissOnPositive) dlg.dismiss()
            onPositive?.invoke()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnRow.addView(posBtn)
        card.addView(btnRow)

        if (onDismiss != null) {
            dlg.setOnDismissListener { onDismiss() }
        }

        dlg.show()
        return dlg
    }

    /**
     * Sleek 3D button menu with vector icons for the main screen three-dot button (⋮).
     */
    fun showMenuDialog(
        context: Context,
        title: String,
        subtitle: String? = null,
        items: List<MenuAction>,
        closeLabel: String
    ): Dialog {
        val (dlg, card) = createBaseDialog(context, cancelable = true)
        addHeader(context, card, title, subtitle, useLogo = true)

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val list = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(list)

        items.forEach { item ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val padH = UiHelpers.dp(context, 12)
                val padV = UiHelpers.dp(context, 10)
                setPadding(padH, padV, padH, padV + UiHelpers.dp(context, 3))
                background = if (item.primaryRed) {
                    UiHelpers.red3dBg(context, 13f, 3)
                } else {
                    UiHelpers.dark3dBg(context, 13f, 3)
                }
                elevation = UiHelpers.dp(context, 3).toFloat()
                isClickable = true
                isFocusable = true
                UiHelpers.addPressAnimation(this)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = UiHelpers.dp(context, 8) }
                setOnClickListener {
                    dlg.dismiss()
                    item.onClick()
                }
            }

            val icon = ImageView(context).apply {
                setImageResource(item.iconRes)
                setColorFilter(Color.parseColor(if (item.primaryRed) "#FFFFFF" else "#FF4D6D"))
                layoutParams = LinearLayout.LayoutParams(
                    UiHelpers.dp(context, 20),
                    UiHelpers.dp(context, 20)
                ).apply { marginEnd = UiHelpers.dp(context, 12) }
            }
            row.addView(icon)

            val labelTv = TextView(context).apply {
                text = item.label
                setTextColor(Color.parseColor("#F8FAFC"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(labelTv)

            if (!item.badge.isNullOrBlank()) {
                row.addView(
                    UiHelpers.makePill(
                        context,
                        item.badge,
                        if (item.primaryRed) "#7A071A" else "#26090E",
                        if (item.primaryRed) "#FFFFFF" else "#FF6B81",
                        if (item.primaryRed) "#FF8FA3" else "#7A1626"
                    )
                )
            }

            list.addView(row)
        }

        card.addView(scroll)

        val closeBtn = UiHelpers.make3dButton(
            context,
            closeLabel,
            primaryRed = false,
            textSizeSp = 13f
        ) {
            dlg.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = UiHelpers.dp(context, 6) }
        }
        card.addView(closeBtn)

        dlg.show()
        return dlg
    }

    /**
     * Custom 3D dialog wrapper for arbitrary input / slider views (Gain, Add Clip, Edit Clip).
     */
    fun showCustomDialog(
        context: Context,
        title: String,
        subtitle: String? = null,
        contentView: View,
        positiveLabel: String,
        negativeLabel: String? = null,
        iconRes: Int? = null,
        onPositive: () -> Unit
    ): Dialog {
        val (dlg, card) = createBaseDialog(context, cancelable = true)
        addHeader(context, card, title, subtitle, iconRes, useLogo = false)

        card.addView(
            contentView,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiHelpers.dp(context, 16) }
        )

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        if (!negativeLabel.isNullOrBlank()) {
            btnRow.addView(
                UiHelpers.make3dButton(
                    context,
                    negativeLabel,
                    primaryRed = false,
                    textSizeSp = 13.5f
                ) { dlg.dismiss() }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { marginEnd = UiHelpers.dp(context, 8) }
                }
            )
        }
        btnRow.addView(
            UiHelpers.make3dButton(
                context,
                positiveLabel,
                primaryRed = true,
                textSizeSp = 13.5f
            ) {
                dlg.dismiss()
                onPositive()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        card.addView(btnRow)
        dlg.show()
        return dlg
    }
}

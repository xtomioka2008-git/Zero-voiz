package com.ffvoice.local

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.ffvoice.local.data.FirebaseClient
import com.ffvoice.local.i18n.Strings
import com.ffvoice.local.ui.UiHelpers
import kotlin.concurrent.thread

/**
 * Online-only key login gate for Tomioka VOiz (TOMIOKA-XXXXXX).
 * Controlled live from the Firebase Realtime Database Admin Panel.
 */
class LoginActivity : Activity() {

    private lateinit var keyInput: EditText
    private lateinit var loginBtn: TextView
    private lateinit var getKeyBtn: TextView
    private lateinit var statusTv: TextView
    private lateinit var youtubeBtn: ImageView
    private lateinit var telegramBtn: ImageView
    private lateinit var socialRow: LinearLayout

    private var config = FirebaseClient.AppConfig()
    private var busy = false

    private fun tr(en: String, bn: String) = Strings.t(this, en, bn)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        loadConfigAndAutoLogin()
    }

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundResource(R.drawable.bg_main_gradient)
            isFillViewport = true
        }
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val pad = UiHelpers.dp(this@LoginActivity, 20)
            setPadding(pad, UiHelpers.dp(this@LoginActivity, 28), pad, UiHelpers.dp(this@LoginActivity, 28))
        }
        scroll.addView(outer)

        // Language switch pill (top-right inside card container)
        val langRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiHelpers.dp(this@LoginActivity, 12) }
        }
        val langBtn = UiHelpers.make3dButton(
            this,
            if (Strings.isBn(this)) "English" else "বাংলা",
            primaryRed = false,
            textSizeSp = 11.5f,
            radiusDp = 10f
        ) {
            Strings.toggleLang(this)
            setContentView(buildUi())
            applyConfigToUi(config)
        }.apply {
            setPadding(
                UiHelpers.dp(this@LoginActivity, 12),
                UiHelpers.dp(this@LoginActivity, 6),
                UiHelpers.dp(this@LoginActivity, 12),
                UiHelpers.dp(this@LoginActivity, 9)
            )
        }
        langRow.addView(langBtn)
        outer.addView(langRow)

        // Main 3D Dark + Red Login Card
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = UiHelpers.dp(this@LoginActivity, 22)
            setPadding(pad, UiHelpers.dp(this@LoginActivity, 26), pad, UiHelpers.dp(this@LoginActivity, 24))
            background = UiHelpers.card3dBg(this@LoginActivity, active = false, radiusDp = 22f)
            elevation = UiHelpers.dp(this@LoginActivity, 8).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // Custom Tomioka anime logo
        val logoFrame = FrameLayout(this).apply {
            background = UiHelpers.roundedBg(
                Color.parseColor("#000000"),
                20f,
                this@LoginActivity,
                Color.parseColor("#EF233C"),
                2
            )
            elevation = UiHelpers.dp(this@LoginActivity, 8).toFloat()
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@LoginActivity, 84),
                UiHelpers.dp(this@LoginActivity, 84)
            ).apply { bottomMargin = UiHelpers.dp(this@LoginActivity, 14) }
        }
        logoFrame.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_tomioka_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        })
        card.addView(logoFrame)

        card.addView(TextView(this).apply {
            text = "Tomioka VOiz"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
        })
        card.addView(TextView(this).apply {
            text = tr("Enter your access key to continue", "প্রবেশ করতে আপনার অ্যাক্সেস কী লিখুন")
            setTextColor(Color.parseColor("#9E9EA8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, UiHelpers.dp(this@LoginActivity, 4), 0, UiHelpers.dp(this@LoginActivity, 18))
        })

        // Key-only input row with paste button
        val inputWrap = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiHelpers.raised3dBg(
                this@LoginActivity,
                topHex = "#120B0E",
                bottomHex = "#0A0708",
                lipHex = "#030202",
                strokeHex = "#6B1A26",
                radiusDp = 13f,
                depthDp = 3
            )
            setPadding(
                UiHelpers.dp(this@LoginActivity, 12),
                UiHelpers.dp(this@LoginActivity, 4),
                UiHelpers.dp(this@LoginActivity, 6),
                UiHelpers.dp(this@LoginActivity, 7)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiHelpers.dp(this@LoginActivity, 10) }
        }

        keyInput = EditText(this).apply {
            hint = "TOMIOKA-XXXXXX"
            setHintTextColor(Color.parseColor("#6E6366"))
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.MONOSPACE
            isSingleLine = true
            inputType = InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            filters = arrayOf(InputFilter.AllCaps(), InputFilter.LengthFilter(14))
            background = null
            setText(FirebaseClient.getSavedKey(this@LoginActivity))
            layoutParams = LinearLayout.LayoutParams(0, UiHelpers.dp(this@LoginActivity, 42), 1f)
        }
        inputWrap.addView(keyInput)

        val pasteBtn = UiHelpers.make3dButton(
            this,
            tr("Paste", "পেস্ট"),
            primaryRed = false,
            textSizeSp = 11.5f,
            radiusDp = 9f
        ) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clipText = cm.primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()?.trim()?.uppercase().orEmpty()
            if (clipText.isNotEmpty()) {
                keyInput.setText(clipText)
                keyInput.setSelection(keyInput.text.length)
            } else {
                toast(tr("Clipboard is empty", "ক্লিপবোর্ড খালি"))
            }
        }.apply {
            setPadding(
                UiHelpers.dp(this@LoginActivity, 10),
                UiHelpers.dp(this@LoginActivity, 7),
                UiHelpers.dp(this@LoginActivity, 10),
                UiHelpers.dp(this@LoginActivity, 10)
            )
        }
        inputWrap.addView(pasteBtn)
        card.addView(inputWrap)

        // Status / Error text
        statusTv = TextView(this).apply {
            text = ""
            setTextColor(Color.parseColor("#FF4D6D"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiHelpers.dp(this@LoginActivity, 10) }
        }
        card.addView(statusTv)

        // Login 3D Red button
        loginBtn = UiHelpers.make3dButton(
            this,
            tr("LOGIN", "লগইন"),
            primaryRed = true,
            textSizeSp = 15f
        ) {
            attemptLogin(keyInput.text.toString())
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiHelpers.dp(this@LoginActivity, 10) }
        }
        card.addView(loginBtn)

        // Get Key 3D Dark button (toggleable from Admin Panel)
        getKeyBtn = UiHelpers.make3dButton(
            this,
            tr("Get Key", "কী নিন (Get Key)"),
            primaryRed = false,
            textSizeSp = 13.5f
        ) {
            openUrlOrWarn(config.getKeyUrl)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiHelpers.dp(this@LoginActivity, 16) }
        }
        card.addView(getKeyBtn)

        // YouTube & Telegram logo links row (URLs editable from Admin Panel)
        socialRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        youtubeBtn = UiHelpers.make3dIconButton(
            this,
            R.drawable.ic_youtube,
            primaryRed = true,
            sizeDp = 48,
            padDp = 11
        ) {
            openUrlOrWarn(config.youtubeUrl)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@LoginActivity, 48),
                UiHelpers.dp(this@LoginActivity, 48)
            ).apply { marginEnd = UiHelpers.dp(this@LoginActivity, 14) }
        }
        telegramBtn = UiHelpers.make3dIconButton(
            this,
            R.drawable.ic_telegram,
            primaryRed = false,
            sizeDp = 48,
            padDp = 11
        ) {
            openUrlOrWarn(config.telegramUrl)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@LoginActivity, 48),
                UiHelpers.dp(this@LoginActivity, 48)
            )
        }
        socialRow.addView(youtubeBtn)
        socialRow.addView(telegramBtn)
        card.addView(socialRow)

        outer.addView(card)
        return scroll
    }

    private fun showStatus(msg: String) {
        runOnUiThread {
            statusTv.text = msg
            statusTv.visibility = if (msg.isBlank()) View.GONE else View.VISIBLE
        }
    }

    private fun setBusy(loading: Boolean) {
        busy = loading
        runOnUiThread {
            loginBtn.isEnabled = !loading
            loginBtn.text = if (loading) tr("Checking...", "যাচাই হচ্ছে...") else tr("LOGIN", "লগইন")
        }
    }

    private fun loadConfigAndAutoLogin() {
        if (!FirebaseClient.isOnline(this)) {
            showOfflineDialog()
            return
        }
        setBusy(true)
        thread {
            val cfgRes = FirebaseClient.fetchConfig()
            val cfg = cfgRes.getOrElse { FirebaseClient.AppConfig() }
            runOnUiThread {
                if (cfgRes.isFailure) {
                    setBusy(false)
                    showStatus(tr("Cannot reach server. Check internet.", "সার্ভারে সংযোগ হচ্ছে না। ইন্টারনেট দেখুন।"))
                    return@runOnUiThread
                }
                config = cfg
                applyConfigToUi(cfg)

                if (shouldForceUpdate(cfg)) {
                    setBusy(false)
                    showForceUpdateDialog(cfg)
                    return@runOnUiThread
                }

                val saved = FirebaseClient.getSavedKey(this)
                if (saved.isNotBlank()) {
                    setBusy(false)
                    attemptLogin(saved, silentIfInvalid = false)
                } else {
                    setBusy(false)
                }
            }
        }
    }

    private fun applyConfigToUi(cfg: FirebaseClient.AppConfig) {
        getKeyBtn.visibility = if (cfg.getKeyEnabled) View.VISIBLE else View.GONE
        youtubeBtn.alpha = if (cfg.youtubeUrl.isNotBlank()) 1f else 0.45f
        telegramBtn.alpha = if (cfg.telegramUrl.isNotBlank()) 1f else 0.45f
    }

    private fun shouldForceUpdate(cfg: FirebaseClient.AppConfig): Boolean {
        if (!cfg.forceUpdateEnabled) return false
        return cfg.latestVersionCode <= 0 || cfg.latestVersionCode > BuildConfig.VERSION_CODE
    }

    private fun attemptLogin(rawKey: String, silentIfInvalid: Boolean = false) {
        if (busy) return
        if (!FirebaseClient.isOnline(this)) {
            showOfflineDialog()
            return
        }
        val cleaned = rawKey.trim().uppercase()
        if (cleaned.isEmpty()) {
            showStatus(tr("Please enter your key.", "আগে আপনার কী লিখুন।"))
            return
        }

        setBusy(true)
        showStatus("")
        thread {
            // Always refresh config first to enforce latest Force Update toggle
            val cfg = FirebaseClient.fetchConfig().getOrNull() ?: config
            config = cfg
            if (shouldForceUpdate(cfg)) {
                runOnUiThread {
                    setBusy(false)
                    applyConfigToUi(cfg)
                    showForceUpdateDialog(cfg)
                }
                return@thread
            }

            when (val res = FirebaseClient.verifyKey(this, cleaned)) {
                is FirebaseClient.KeyResult.Valid -> {
                    runOnUiThread {
                        setBusy(false)
                        val intent = Intent(this, MainActivity::class.java).apply {
                            putExtra("show_welcome", cfg.welcomeEnabled)
                            putExtra("show_notice", cfg.noticeEnabled)
                        }
                        startActivity(intent)
                        finish()
                    }
                }
                is FirebaseClient.KeyResult.Invalid -> {
                    FirebaseClient.clearSavedKey(this)
                    runOnUiThread {
                        setBusy(false)
                        if (!silentIfInvalid) showStatus(tr(res.reasonEn, res.reasonBn))
                    }
                }
                is FirebaseClient.KeyResult.NetworkError -> {
                    runOnUiThread {
                        setBusy(false)
                        showStatus(tr("Network error: ${res.message}", "নেটওয়ার্ক সমস্যা: ${res.message}"))
                    }
                }
            }
        }
    }

    private fun showOfflineDialog() {
        AlertDialog.Builder(this)
            .setCancelable(false)
            .setTitle(tr("No Internet Connection", "ইন্টারনেট সংযোগ নেই"))
            .setMessage(
                tr(
                    "Tomioka VOiz is an online app. Please turn on mobile data or Wi-Fi to continue.",
                    "Tomioka VOiz একটি অনলাইন অ্যাপ। ঢুকতে হলে ইন্টারনেট চালু করুন।"
                )
            )
            .setPositiveButton(tr("Retry", "আবার চেষ্টা")) { _, _ -> loadConfigAndAutoLogin() }
            .setNegativeButton(tr("Exit", "বের হন")) { _, _ -> finishAffinity() }
            .show()
    }

    /** Mandatory update dialog: ONLY Update and Exit — zero skip/later option. */
    private fun showForceUpdateDialog(cfg: FirebaseClient.AppConfig) {
        val verInfo = if (cfg.latestVersionName.isNotBlank()) " (v${cfg.latestVersionName})" else ""
        val msg = cfg.updateMessage.ifBlank {
            tr(
                "A mandatory update$verInfo is required to continue using Tomioka VOiz.",
                "Tomioka VOiz ব্যবহার করতে নতুন আপডেট$verInfo দেওয়া বাধ্যতামূলক।"
            )
        }
        val dlg = AlertDialog.Builder(this)
            .setCancelable(false)
            .setTitle(tr("Update Required$verInfo", "আপডেট আবশ্যক$verInfo"))
            .setMessage(msg)
            .setPositiveButton(tr("Update", "আপডেট করুন"), null)
            .setNegativeButton(tr("Exit", "বের হন")) { _, _ -> finishAffinity() }
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (cfg.updateUrl.isNotBlank()) {
                    runCatching {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cfg.updateUrl)))
                    }
                } else {
                    toast(tr("Update link not set by Admin", "অ্যাডমিন এখনো আপডেট লিংক দেননি"))
                }
            }
        }
        dlg.setCanceledOnTouchOutside(false)
        dlg.show()
    }

    private fun openUrlOrWarn(url: String) {
        if (url.isBlank() || !(url.startsWith("http://") || url.startsWith("https://"))) {
            toast(tr("Link not set yet", "লিংক এখনো সেট করা নেই"))
            return
        }
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            toast(tr("Could not open link", "লিংক খোলা যায়নি"))
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}

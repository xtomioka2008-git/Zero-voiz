package com.ffvoice.local

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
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
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.ffvoice.local.data.FirebaseClient
import com.ffvoice.local.i18n.Strings
import com.ffvoice.local.ui.Dialogs
import com.ffvoice.local.ui.UiHelpers
import kotlin.concurrent.thread

/**
 * Online-only key login gate for Tomioka VOiz (TOMIOKA-XXXXXX).
 * 1) Shows a loading screen while fetching Firebase config (no button flicker).
 * 2) Reveals the Login UI strictly matching the Admin Panel config.
 * 3) Keeps the last valid key pre-filled, but NEVER auto-logs in (user must tap LOGIN).
 */
class LoginActivity : Activity() {

    private lateinit var loadingOverlay: LinearLayout
    private lateinit var contentScroll: ScrollView
    private lateinit var keyInput: EditText
    private lateinit var loginBtn: TextView
    private lateinit var getKeyBtn: TextView
    private lateinit var statusTv: TextView
    private lateinit var youtubeBtn: ImageView
    private lateinit var telegramBtn: ImageView
    private lateinit var socialRow: LinearLayout

    private var config = FirebaseClient.AppConfig()
    private var configLoaded = false
    private var busy = false

    private fun tr(en: String, bn: String) = Strings.t(this, en, bn)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Safety net: ensure overlay is never shown over the Login screen
        OverlayService.sendAction(this, OverlayService.ACTION_CLOSE)
        setContentView(buildUi())
        loadConfigOnStart()
    }

    private fun buildUi(): View {
        val root = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.bg_main_gradient)
        }

        // === Login Screen Content (hidden until config finishes loading) ===
        contentScroll = ScrollView(this).apply {
            isFillViewport = true
            visibility = if (configLoaded) View.VISIBLE else View.GONE
        }
        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            val pad = UiHelpers.dp(this@LoginActivity, 20)
            setPadding(pad, UiHelpers.dp(this@LoginActivity, 28), pad, UiHelpers.dp(this@LoginActivity, 28))
        }
        contentScroll.addView(outer)

        // Language switch pill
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
            val prevKey = if (::keyInput.isInitialized) keyInput.text.toString() else ""
            setContentView(buildUi())
            if (prevKey.isNotEmpty()) keyInput.setText(prevKey)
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

        // Key-only input row with paste button (pre-filled with saved key, no auto-login)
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

        // Get Key 3D Dark button (visibility strictly follows Admin Panel config)
        getKeyBtn = UiHelpers.make3dButton(
            this,
            tr("Get Key", "কী নিন (Get Key)"),
            primaryRed = false,
            textSizeSp = 13.5f
        ) {
            openUrlOrWarn(config.getKeyUrl)
        }.apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiHelpers.dp(this@LoginActivity, 16) }
        }
        card.addView(getKeyBtn)

        // YouTube & Telegram logo links row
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
        root.addView(contentScroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // === Splash / Loading Screen (shown on app open while fetching config) ===
        loadingOverlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            visibility = if (configLoaded) View.GONE else View.VISIBLE
            setPadding(
                UiHelpers.dp(this@LoginActivity, 24),
                UiHelpers.dp(this@LoginActivity, 24),
                UiHelpers.dp(this@LoginActivity, 24),
                UiHelpers.dp(this@LoginActivity, 24)
            )
        }
        val loadLogo = FrameLayout(this).apply {
            background = UiHelpers.roundedBg(
                Color.parseColor("#000000"),
                22f,
                this@LoginActivity,
                Color.parseColor("#EF233C"),
                2
            )
            elevation = UiHelpers.dp(this@LoginActivity, 10).toFloat()
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@LoginActivity, 92),
                UiHelpers.dp(this@LoginActivity, 92)
            ).apply { bottomMargin = UiHelpers.dp(this@LoginActivity, 16) }
        }
        loadLogo.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_tomioka_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        })
        loadingOverlay.addView(loadLogo)

        loadingOverlay.addView(TextView(this).apply {
            text = "Tomioka VOiz"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setPadding(0, 0, 0, UiHelpers.dp(this@LoginActivity, 18))
        })

        loadingOverlay.addView(ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(Color.parseColor("#EF233C"))
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@LoginActivity, 38),
                UiHelpers.dp(this@LoginActivity, 38)
            ).apply { bottomMargin = UiHelpers.dp(this@LoginActivity, 12) }
        })

        loadingOverlay.addView(TextView(this).apply {
            text = tr("Loading...", "লোড হচ্ছে...")
            setTextColor(Color.parseColor("#9E9EA8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        })

        root.addView(loadingOverlay, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        return root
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

    private fun revealLoginScreen() {
        configLoaded = true
        loadingOverlay.visibility = View.GONE
        contentScroll.visibility = View.VISIBLE
    }

    private fun loadConfigOnStart() {
        if (!FirebaseClient.isOnline(this)) {
            showOfflineDialog()
            return
        }
        loadingOverlay.visibility = View.VISIBLE
        contentScroll.visibility = View.GONE

        thread {
            val cfgRes = FirebaseClient.fetchConfig()
            val cfg = cfgRes.getOrElse { FirebaseClient.AppConfig() }
            runOnUiThread {
                if (cfgRes.isFailure) {
                    showRetryDialog()
                    return@runOnUiThread
                }
                config = cfg
                applyConfigToUi(cfg)

                if (shouldForceUpdate(cfg)) {
                    showForceUpdateDialog(cfg)
                    return@runOnUiThread
                }

                // Always show the Login screen after config loads (NO auto-login).
                // The saved key stays pre-filled in keyInput so user just taps LOGIN.
                revealLoginScreen()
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

    private fun attemptLogin(rawKey: String) {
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
            // Re-check latest config in case Admin changed Force Update while on login screen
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
                        applyConfigToUi(cfg)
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
                        showStatus(tr(res.reasonEn, res.reasonBn))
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

    private fun showRetryDialog() {
        Dialogs.showInfoDialog(
            context = this,
            title = tr("Connection Failed", "সংযোগ ব্যর্থ হয়েছে"),
            message = tr(
                "Could not reach the server. Please check your internet and try again.",
                "সার্ভারে সংযোগ হচ্ছে না। ইন্টারনেট চেক করে আবার চেষ্টা করুন।"
            ),
            positiveLabel = tr("Retry", "আবার চেষ্টা"),
            negativeLabel = tr("Exit", "বের হন"),
            iconRes = R.drawable.ic_shield,
            cancelable = false,
            onPositive = { loadConfigOnStart() },
            onNegative = { finishAffinity() }
        )
    }

    private fun showOfflineDialog() {
        Dialogs.showInfoDialog(
            context = this,
            title = tr("No Internet Connection", "ইন্টারনেট সংযোগ নেই"),
            message = tr(
                "Tomioka VOiz is an online app. Please turn on mobile data or Wi-Fi to continue.",
                "Tomioka VOiz একটি অনলাইন অ্যাপ। ঢুকতে হলে ইন্টারনেট চালু করুন।"
            ),
            positiveLabel = tr("Retry", "আবার চেষ্টা"),
            negativeLabel = tr("Exit", "বের হন"),
            iconRes = R.drawable.ic_shield,
            cancelable = false,
            onPositive = { loadConfigOnStart() },
            onNegative = { finishAffinity() }
        )
    }

    private fun showForceUpdateDialog(cfg: FirebaseClient.AppConfig) {
        val verInfo = if (cfg.latestVersionName.isNotBlank()) "v${cfg.latestVersionName}" else null
        val msg = cfg.updateMessage.ifBlank {
            tr(
                "A mandatory update is required to continue using Tomioka VOiz.",
                "Tomioka VOiz ব্যবহার করতে নতুন আপডেট দেওয়া বাধ্যতামূলক।"
            )
        }
        Dialogs.showInfoDialog(
            context = this,
            title = tr("Update Required", "আপডেট আবশ্যক"),
            badgeText = verInfo,
            message = msg,
            positiveLabel = tr("Update Now", "আপডেট করুন"),
            negativeLabel = tr("Exit", "বের হন"),
            iconRes = R.drawable.ic_download,
            cancelable = false,
            dismissOnPositive = false,
            onPositive = {
                if (cfg.updateUrl.isNotBlank()) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cfg.updateUrl))) }
                } else {
                    toast(tr("Update link not set by Admin", "অ্যাডমিন এখনো আপডেট লিংক দেননি"))
                }
            },
            onNegative = { finishAffinity() }
        )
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

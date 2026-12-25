package com.ffvoice.local

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.ffvoice.local.audio.AudioPlayer
import com.ffvoice.local.data.FirebaseClient
import com.ffvoice.local.data.VoiceStore
import com.ffvoice.local.i18n.Strings
import com.ffvoice.local.inject.InjectorManager
import com.ffvoice.local.model.VoiceClip
import com.ffvoice.local.ui.UiHelpers
import rikka.shizuku.Shizuku
import kotlin.concurrent.thread

class MainActivity : Activity() {

    companion object {
        private const val REQ_PICK_MEDIA = 2001
        private const val REQ_IMPORT_ZIP = 2002
        private const val REQ_OVERLAY_PERM = 2003
        private const val REQ_NOTIF_PERM = 2004
        private const val REQ_PICK_COVER = 2005
    }

    private lateinit var store: VoiceStore
    private lateinit var rootFrame: FrameLayout
    private lateinit var overlayBtn: TextView
    private lateinit var injectBtn: TextView
    private lateinit var modePill: TextView
    private lateinit var clipsContainer: LinearLayout
    private lateinit var countLabel: TextView
    private lateinit var searchBox: EditText

    // Dynamic bottom player bar
    private lateinit var playerBarWrap: FrameLayout
    private lateinit var playerBar: LinearLayout
    private lateinit var playerThumb: ImageView
    private lateinit var playerTitle: TextView
    private lateinit var playerTimer: TextView
    private lateinit var playerProgress: ProgressBar

    private var searchQuery = ""
    private var pendingCoverClipId: String? = null
    private var currentPlayingId: String? = null
    private var welcomeShownThisSession = false
    private var noticeShownThisSession = false
    private var blockingDialogShowing = false
    private val cardViews = HashMap<String, LinearLayout>()

    private fun tr(en: String, bn: String) = Strings.t(this, en, bn)

    private val playbackListener = AudioPlayer.PlaybackListener { state ->
        updatePlayerBar(state)
    }

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == InjectorManager.SHIZUKU_REQ_CODE) {
            runOnUiThread {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    InjectorManager.bindShizukuService()
                    toast(tr("Shizuku permission granted", "Shizuku পারমিশন পাওয়া গেছে"))
                } else {
                    toast(tr("Shizuku permission denied", "Shizuku পারমিশন দেওয়া হয়নি"))
                }
                refreshStatus()
            }
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread {
            if (InjectorManager.hasShizukuPermission()) InjectorManager.bindShizukuService()
            refreshStatus()
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread { refreshStatus() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = VoiceStore(this)

        runCatching {
            Shizuku.addRequestPermissionResultListener(shizukuPermListener)
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
        }

        requestNotifPermissionIfNeeded()
        rebuildScreen()
        AudioPlayer.addListener(playbackListener)

        // Ensure user actually came through Login with a saved key
        if (FirebaseClient.getSavedKey(this).isBlank()) {
            redirectToLogin()
            return
        }
        val showWelcome = intent.getBooleanExtra("show_welcome", false)
        val showNotice = intent.getBooleanExtra("show_notice", false)
        val cached = FirebaseClient.lastConfig
        if (cached != null) {
            if (showWelcome && !welcomeShownThisSession && cached.welcomeEnabled) {
                welcomeShownThisSession = true
                showWelcomeDialog(cached) {
                    if (showNotice && !noticeShownThisSession && cached.noticeEnabled) {
                        noticeShownThisSession = true
                        showNoticeDialog(cached)
                    }
                }
            } else if (showNotice && !noticeShownThisSession && cached.noticeEnabled) {
                noticeShownThisSession = true
                showNoticeDialog(cached)
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyPlayerBarOrientation(newConfig.orientation)
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
        renderGrid()
        updatePlayerBar(AudioPlayer.currentState())
        enforceOnlineAndRemoteConfig()
    }

    override fun onDestroy() {
        AudioPlayer.removeListener(playbackListener)
        runCatching {
            Shizuku.removeRequestPermissionResultListener(shizukuPermListener)
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
        }
        super.onDestroy()
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF_PERM)
        }
    }

    private fun rebuildScreen() {
        setContentView(buildUi())
        refreshStatus()
        renderGrid()
        updatePlayerBar(AudioPlayer.currentState())
    }

    private fun buildUi(): View {
        rootFrame = FrameLayout(this).apply {
            setBackgroundResource(R.drawable.bg_main_gradient)
        }

        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        // Top App Bar with Tomioka logo + name + mode badge + 3D three-dot menu
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                UiHelpers.dp(this@MainActivity, 16),
                UiHelpers.dp(this@MainActivity, 16),
                UiHelpers.dp(this@MainActivity, 14),
                UiHelpers.dp(this@MainActivity, 12)
            )
        }

        val logoFrame = FrameLayout(this).apply {
            background = UiHelpers.roundedBg(
                Color.parseColor("#000000"),
                12f,
                this@MainActivity,
                Color.parseColor("#EF233C"),
                2
            )
            elevation = UiHelpers.dp(this@MainActivity, 5).toFloat()
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@MainActivity, 44),
                UiHelpers.dp(this@MainActivity, 44)
            ).apply { marginEnd = UiHelpers.dp(this@MainActivity, 11) }
        }
        logoFrame.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_tomioka_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        })
        topBar.addView(logoFrame)

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = "Tomioka VOiz"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = UiHelpers.dp(this@MainActivity, 8) }
        })
        modePill = UiHelpers.makePill(this, "SPK", "#26090E", "#FF4D6D", "#7A1626")
        titleRow.addView(modePill)
        titleCol.addView(titleRow)

        titleCol.addView(TextView(this).apply {
            text = tr("Offline 3D soundboard", "অফলাইন সাউন্ডবোর্ড")
            setTextColor(Color.parseColor("#8A8A96"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        })
        topBar.addView(titleCol)

        val menuBtn = UiHelpers.make3dIconButton(
            this,
            R.drawable.ic_more,
            primaryRed = false,
            sizeDp = 42,
            padDp = 9
        ) {
            showThreeDotMenu()
        }
        topBar.addView(menuBtn)
        mainCol.addView(topBar)

        // Primary 3D Dark + Red controls strip
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(
                UiHelpers.dp(this@MainActivity, 14),
                0,
                UiHelpers.dp(this@MainActivity, 14),
                UiHelpers.dp(this@MainActivity, 12)
            )
        }

        overlayBtn = UiHelpers.make3dButton(
            this,
            tr("Overlay", "ওভারলে"),
            primaryRed = true,
            textSizeSp = 12.5f
        ) {
            toggleOverlay()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1.05f)
                .apply { marginEnd = UiHelpers.dp(this@MainActivity, 8) }
        }

        injectBtn = UiHelpers.make3dButton(
            this,
            tr("Mic Off", "মাইক বন্ধ"),
            primaryRed = false,
            textSizeSp = 12.5f
        ) {
            toggleInjector()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = UiHelpers.dp(this@MainActivity, 8) }
        }

        val addBtn = UiHelpers.make3dButton(
            this,
            tr("+ Add", "+ যোগ"),
            primaryRed = true,
            textSizeSp = 12.5f
        ) {
            pickMediaFile()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.85f)
        }

        quickRow.addView(overlayBtn)
        quickRow.addView(injectBtn)
        quickRow.addView(addBtn)
        mainCol.addView(quickRow)

        // 3D Dark Search bar with crimson rim
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiHelpers.raised3dBg(
                this@MainActivity,
                topHex = "#141013",
                bottomHex = "#0D0A0C",
                lipHex = "#040203",
                strokeHex = "#4D151E",
                radiusDp = 14f,
                depthDp = 3
            )
            setPadding(
                UiHelpers.dp(this@MainActivity, 12),
                UiHelpers.dp(this@MainActivity, 2),
                UiHelpers.dp(this@MainActivity, 12),
                UiHelpers.dp(this@MainActivity, 5)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = UiHelpers.dp(this@MainActivity, 14)
                marginEnd = UiHelpers.dp(this@MainActivity, 14)
                bottomMargin = UiHelpers.dp(this@MainActivity, 10)
            }
        }
        searchRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            setColorFilter(Color.parseColor("#EF233C"))
            layoutParams = LinearLayout.LayoutParams(UiHelpers.dp(this@MainActivity, 18), UiHelpers.dp(this@MainActivity, 18))
                .apply { marginEnd = UiHelpers.dp(this@MainActivity, 8) }
        })
        searchBox = EditText(this).apply {
            hint = tr("Search voice clips...", "ভয়েস ক্লিপ খুঁজুন...")
            setHintTextColor(Color.parseColor("#6E6366"))
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            isSingleLine = true
            background = null
            setText(searchQuery)
            layoutParams = LinearLayout.LayoutParams(0, UiHelpers.dp(this@MainActivity, 38), 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    renderGrid()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchRow.addView(searchBox)
        mainCol.addView(searchRow)

        // Section label
        countLabel = TextView(this).apply {
            setTextColor(Color.parseColor("#E05A6D"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            letterSpacing = 0.05f
            setPadding(
                UiHelpers.dp(this@MainActivity, 18),
                UiHelpers.dp(this@MainActivity, 2),
                UiHelpers.dp(this@MainActivity, 18),
                UiHelpers.dp(this@MainActivity, 8)
            )
        }
        mainCol.addView(countLabel)

        // Scrollable 2-column grid
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            clipToPadding = false
            setPadding(
                UiHelpers.dp(this@MainActivity, 12),
                UiHelpers.dp(this@MainActivity, 2),
                UiHelpers.dp(this@MainActivity, 12),
                UiHelpers.dp(this@MainActivity, 100)
            )
        }
        clipsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }
        scroll.addView(clipsContainer)
        mainCol.addView(scroll)

        rootFrame.addView(mainCol, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        ))

        // Dynamic floating bottom audio player bar (hidden when stopped)
        playerBarWrap = FrameLayout(this).apply {
            visibility = View.GONE
            setPadding(
                UiHelpers.dp(this@MainActivity, 14),
                0,
                UiHelpers.dp(this@MainActivity, 14),
                UiHelpers.dp(this@MainActivity, 16)
            )
        }

        playerBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padH = UiHelpers.dp(this@MainActivity, 12)
            val padV = UiHelpers.dp(this@MainActivity, 10)
            setPadding(padH, padV, padH, padV + UiHelpers.dp(this@MainActivity, 4))
            background = UiHelpers.raised3dBg(
                this@MainActivity,
                topHex = "#1E0B10",
                bottomHex = "#110609",
                lipHex = "#5A0412",
                strokeHex = "#EF233C",
                radiusDp = 18f,
                depthDp = 4,
                strokeWidthDp = 1
            )
            elevation = UiHelpers.dp(this@MainActivity, 12).toFloat()
        }

        val playerTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        playerThumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.ic_tomioka_logo)
            background = UiHelpers.roundedBg(Color.parseColor("#000000"), 10f, this@MainActivity, Color.parseColor("#EF233C"), 1)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@MainActivity, 40),
                UiHelpers.dp(this@MainActivity, 40)
            ).apply { marginEnd = UiHelpers.dp(this@MainActivity, 10) }
        }
        playerTop.addView(playerThumb)

        val playerTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        playerTitle = TextView(this).apply {
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        playerTimer = TextView(this).apply {
            setTextColor(Color.parseColor("#FF4D6D"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.MONOSPACE
        }
        playerTextCol.addView(playerTitle)
        playerTextCol.addView(playerTimer)
        playerTop.addView(playerTextCol)

        val stopIconBtn = UiHelpers.make3dIconButton(
            this,
            R.drawable.ic_stop,
            primaryRed = true,
            sizeDp = 38,
            padDp = 9
        ) {
            AudioPlayer.stop(this)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@MainActivity, 38),
                UiHelpers.dp(this@MainActivity, 38)
            ).apply { marginStart = UiHelpers.dp(this@MainActivity, 8) }
        }
        playerTop.addView(stopIconBtn)
        playerBar.addView(playerTop)

        playerProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            progressDrawable = getDrawable(R.drawable.bg_seekbar)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiHelpers.dp(this@MainActivity, 5)
            ).apply { topMargin = UiHelpers.dp(this@MainActivity, 8) }
        }
        playerBar.addView(playerProgress)

        playerBarWrap.addView(playerBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER_HORIZONTAL
        ))
        applyPlayerBarOrientation(resources.configuration.orientation)

        rootFrame.addView(playerBarWrap, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ))

        return rootFrame
    }

    private fun applyPlayerBarOrientation(orientation: Int) {
        if (!::playerBar.isInitialized) return
        val lp = playerBar.layoutParams as FrameLayout.LayoutParams
        if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
            lp.width = UiHelpers.dp(this, 420)
            lp.gravity = Gravity.CENTER_HORIZONTAL
        } else {
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT
            lp.gravity = Gravity.CENTER_HORIZONTAL
        }
        playerBar.layoutParams = lp
    }

    private fun updatePlayerBar(state: AudioPlayer.PlaybackState) {
        if (!::playerBarWrap.isInitialized) return
        val prevId = currentPlayingId
        currentPlayingId = state.clip?.id

        if (!state.isPlaying || state.clip == null) {
            if (playerBarWrap.visibility == View.VISIBLE) {
                playerBarWrap.animate().alpha(0f).translationY(UiHelpers.dp(this, 24).toFloat()).setDuration(160).withEndAction {
                    playerBarWrap.visibility = View.GONE
                    playerBarWrap.alpha = 1f
                    playerBarWrap.translationY = 0f
                }.start()
            }
            if (prevId != null) refreshCardHighlight(prevId, false)
            return
        }

        val clip = state.clip
        val wasHidden = playerBarWrap.visibility != View.VISIBLE
        playerBarWrap.visibility = View.VISIBLE
        if (wasHidden) {
            playerBarWrap.alpha = 0f
            playerBarWrap.translationY = UiHelpers.dp(this, 28).toFloat()
            playerBarWrap.animate().alpha(1f).translationY(0f).setDuration(180).start()
        }

        playerTitle.text = clip.name
        val elapsedStr = formatClock(state.elapsedMs)
        val totalStr = formatClock(state.totalMs)
        val remainMs = (state.totalMs - state.elapsedMs).coerceAtLeast(0L)
        val remainStr = formatClock(remainMs)
        val modeTag = if (state.isInjected) "MIC" else "SPK"
        playerTimer.text = "$modeTag • $elapsedStr / $totalStr  (-$remainStr)"

        val pct = ((state.elapsedMs * 1000L) / state.totalMs.coerceAtLeast(1L)).toInt().coerceIn(0, 1000)
        playerProgress.progress = pct

        val bmp = store.loadCoverBitmap(clip)
        if (bmp != null) {
            playerThumb.setImageBitmap(bmp)
        } else {
            playerThumb.setImageResource(R.drawable.ic_tomioka_logo)
        }

        if (prevId != currentPlayingId) {
            if (prevId != null) refreshCardHighlight(prevId, false)
            refreshCardHighlight(clip.id, true)
        }
    }

    private fun refreshCardHighlight(clipId: String, active: Boolean) {
        val card = cardViews[clipId] ?: return
        card.background = UiHelpers.card3dBg(this, active = active, radiusDp = 16f)
    }

    private fun formatClock(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val m = totalSec / 60L
        val s = totalSec % 60L
        return "$m:${s.toString().padStart(2, '0')}"
    }

    private fun refreshStatus() {
        if (!::overlayBtn.isInitialized) return
        val ovOn = OverlayService.isRunning
        overlayBtn.text = if (ovOn) tr("⏹ Overlay", "⏹ ওভারলে") else tr("▶ Overlay", "▶ ওভারলে")
        overlayBtn.background = if (ovOn) {
            UiHelpers.raised3dBg(
                this,
                topHex = "#451018",
                bottomHex = "#24080C",
                lipHex = "#100305",
                strokeHex = "#FF334B",
                radiusDp = 13f,
                depthDp = 4,
                strokeWidthDp = 2
            )
        } else {
            UiHelpers.red3dBg(this, 13f)
        }

        val injOn = InjectorManager.isRunning(this)
        injectBtn.text = if (injOn) tr("Mic ON", "মাইক চালু") else tr("Mic Off", "মাইক বন্ধ")
        injectBtn.background = if (injOn) UiHelpers.red3dBg(this, 13f) else UiHelpers.dark3dBg(this, 13f)

        modePill.text = if (injOn) "MIC" else "SPK"
        modePill.setTextColor(Color.parseColor(if (injOn) "#FFFFFF" else "#FF4D6D"))
        modePill.background = UiHelpers.roundedBg(
            Color.parseColor(if (injOn) "#C9122B" else "#26090E"),
            20f,
            this,
            Color.parseColor(if (injOn) "#FF6B81" else "#7A1626")
        )
    }

    private fun renderGrid() {
        if (!::clipsContainer.isInitialized) return
        clipsContainer.removeAllViews()
        cardViews.clear()

        val clips = store.list().filter { clip ->
            searchQuery.isEmpty() ||
                clip.name.contains(searchQuery, ignoreCase = true) ||
                clip.category.contains(searchQuery, ignoreCase = true)
        }

        countLabel.text = tr(
            "VOICE CLIPS (${clips.size})",
            "ভয়েস ক্লিপ (${clips.size})"
        )

        if (clips.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                val pad = UiHelpers.dp(this@MainActivity, 28)
                setPadding(pad, pad, pad, pad + UiHelpers.dp(this@MainActivity, 4))
                background = UiHelpers.card3dBg(this@MainActivity, active = false, radiusDp = 18f)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = UiHelpers.dp(this@MainActivity, 10) }
            }
            emptyBox.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_tomioka_logo)
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = UiHelpers.roundedBg(Color.parseColor("#000000"), 14f, this@MainActivity, Color.parseColor("#7A1626"), 1)
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(UiHelpers.dp(this@MainActivity, 58), UiHelpers.dp(this@MainActivity, 58))
            })
            emptyBox.addView(UiHelpers.spacer(this, 12))
            emptyBox.addView(TextView(this).apply {
                text = tr(
                    "No voices yet.\nTap \"+ Add\" to import audio or video.",
                    "এখনো কোনো ভয়েস নেই।\nঅডিও বা ভিডিও যোগ করতে \"+ যোগ\" চাপুন।"
                )
                setTextColor(Color.parseColor("#9E9EA8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
            })
            clipsContainer.addView(emptyBox)
            return
        }

        // Fixed bug: use WRAP_CONTENT (never MATCH_PARENT) inside ScrollView row so cards always render!
        val gap = UiHelpers.dp(this, 10)
        var i = 0
        while (i < clips.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = gap }
            }

            val left = buildGridCard(clips[i]).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = gap / 2 }
            }
            row.addView(left)

            if (i + 1 < clips.size) {
                val right = buildGridCard(clips[i + 1]).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { marginStart = gap / 2 }
                }
                row.addView(right)
            } else {
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                        .apply { marginStart = gap / 2 }
                })
            }

            clipsContainer.addView(row)
            i += 2
        }
    }

    private fun buildGridCard(clip: VoiceClip): LinearLayout {
        val isActive = currentPlayingId == clip.id
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiHelpers.dp(this@MainActivity, 8)
            setPadding(p, p, p, UiHelpers.dp(this@MainActivity, 14))
            background = UiHelpers.card3dBg(this@MainActivity, active = isActive, radiusDp = 16f)
            elevation = UiHelpers.dp(this@MainActivity, 4).toFloat()
            isClickable = true
            isFocusable = true
            UiHelpers.addPressAnimation(this)
            setOnClickListener {
                AudioPlayer.play(this@MainActivity, store, clip)
            }
            setOnLongClickListener {
                showClipOptionsDialog(clip)
                true
            }
        }
        cardViews[clip.id] = card

        // Cover photo box
        val coverFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiHelpers.dp(this@MainActivity, 132)
            )
            background = UiHelpers.roundedBg(Color.parseColor("#0B0709"), 12f, this@MainActivity, Color.parseColor("#3B131A"), 1)
            clipToOutline = true
        }

        val bmp = store.loadCoverBitmap(clip)
        if (bmp != null) {
            coverFrame.addView(ImageView(this).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            })
        } else {
            coverFrame.background = UiHelpers.gradientBg(
                "#240A10",
                "#0A0608",
                12f,
                this,
                Color.parseColor("#3B131A"),
                1,
                GradientDrawable.Orientation.TL_BR
            )
            coverFrame.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_mic)
                setColorFilter(Color.parseColor("#EF233C"))
                alpha = 0.85f
                layoutParams = FrameLayout.LayoutParams(
                    UiHelpers.dp(this@MainActivity, 40),
                    UiHelpers.dp(this@MainActivity, 40),
                    Gravity.CENTER
                )
            })
        }

        // Top-right 3-dot edit / cover photo button on every card
        val moreBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_more)
            val pad = UiHelpers.dp(this@MainActivity, 5)
            setPadding(pad, pad, pad, pad)
            background = UiHelpers.roundedBg(Color.parseColor("#CC0A0406"), 14f, this@MainActivity, Color.parseColor("#7A1626"), 1)
            isClickable = true
            isFocusable = true
            setOnClickListener { showClipOptionsDialog(clip) }
        }
        coverFrame.addView(moreBtn, FrameLayout.LayoutParams(
            UiHelpers.dp(this@MainActivity, 28),
            UiHelpers.dp(this@MainActivity, 28),
            Gravity.TOP or Gravity.END
        ).apply {
            topMargin = UiHelpers.dp(this@MainActivity, 6)
            marginEnd = UiHelpers.dp(this@MainActivity, 6)
        })

        // Bottom-right duration badge
        val durBadge = TextView(this).apply {
            text = formatClock(clip.durationMs)
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            setPadding(UiHelpers.dp(this@MainActivity, 6), UiHelpers.dp(this@MainActivity, 2), UiHelpers.dp(this@MainActivity, 6), UiHelpers.dp(this@MainActivity, 2))
            background = UiHelpers.roundedBg(Color.parseColor("#CC0A0406"), 8f, this@MainActivity, Color.parseColor("#EF233C"), 1)
        }
        coverFrame.addView(durBadge, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.END
        ).apply {
            bottomMargin = UiHelpers.dp(this@MainActivity, 6)
            marginEnd = UiHelpers.dp(this@MainActivity, 6)
        })

        card.addView(coverFrame)

        // Title directly below cover photo
        card.addView(TextView(this).apply {
            text = clip.name
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(
                UiHelpers.dp(this@MainActivity, 4),
                UiHelpers.dp(this@MainActivity, 8),
                UiHelpers.dp(this@MainActivity, 4),
                0
            )
        })

        return card
    }

    private fun showThreeDotMenu() {
        val injOn = InjectorManager.isRunning(this)
        val ovOn = OverlayService.isRunning
        val isBn = Strings.isBn(this)

        val items = arrayOf(
            if (injOn) tr("Stop Mic Injection", "মাইক ইনজেকশন বন্ধ করুন")
            else tr("Start Mic Injection", "মাইক ইনজেকশন চালু করুন"),
            if (ovOn) tr("Stop Floating Overlay", "ওভারলে বন্ধ করুন")
            else tr("Start Floating Overlay", "ওভারলে চালু করুন"),
            tr("Shizuku Permission", "Shizuku পারমিশন"),
            tr("Root & Shizuku Diagnostics", "Root ও Shizuku ডায়াগনস্টিক"),
            tr("Sound Gain (${AudioPlayer.getGainPercent(this)}%)", "সাউন্ড গেইন (${AudioPlayer.getGainPercent(this)}%)"),
            tr("Import Backup (.zip)", "ব্যাকআপ ইমপোর্ট (.zip)"),
            tr("Export Backup (.zip)", "ব্যাকআপ এক্সপোর্ট (.zip)"),
            if (isBn) "Language: বাংলা → English" else "Language: English → বাংলা",
            tr("Logout Key", "লগআউট")
        )

        AlertDialog.Builder(this)
            .setTitle(tr("Tomioka VOiz Menu", "Tomioka VOiz মেনু"))
            .setItems(items) { _, which ->
                when (which) {
                    0 -> toggleInjector()
                    1 -> toggleOverlay()
                    2 -> handleShizukuCheck()
                    3 -> showDiagnostics()
                    4 -> showGainDialog()
                    5 -> pickBackupZip()
                    6 -> exportBackup()
                    7 -> {
                        Strings.toggleLang(this)
                        rebuildScreen()
                        OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
                    }
                    8 -> logoutToLogin()
                }
            }
            .show()
    }

    private fun showGainDialog() {
        val current = AudioPlayer.getGainPercent(this)
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiHelpers.dp(this@MainActivity, 20)
            setPadding(p, p, p, p)
        }
        val label = TextView(this).apply {
            text = "${tr("Gain", "গেইন")}: $current%"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, UiHelpers.dp(this@MainActivity, 10))
        }
        val seek = SeekBar(this).apply {
            max = 225
            progress = (current - 25).coerceIn(0, 225)
            progressDrawable = getDrawable(R.drawable.bg_seekbar)
            thumb = getDrawable(R.drawable.bg_seekbar_thumb)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val pct = 25 + progress
                    label.text = "${tr("Gain", "গেইন")}: $pct%"
                    AudioPlayer.setGainPercent(this@MainActivity, pct)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        wrap.addView(label)
        wrap.addView(seek)

        AlertDialog.Builder(this)
            .setTitle(tr("Sound Gain Boost", "সাউন্ড গেইন বুস্ট"))
            .setView(wrap)
            .setPositiveButton(tr("Done", "ঠিক আছে"), null)
            .show()
    }

    private fun showClipOptionsDialog(clip: VoiceClip) {
        val hasCover = !clip.coverFileName.isNullOrBlank()
        val opts = if (hasCover) {
            arrayOf(
                tr("Change Cover Photo", "কভার ফটো পরিবর্তন করুন"),
                tr("Remove Cover Photo", "কভার ফটো সরান"),
                tr("Rename / Category", "নাম / ক্যাটাগরি এডিট করুন"),
                tr("Delete Clip", "ক্লিপ মুছুন")
            )
        } else {
            arrayOf(
                tr("Add Cover Photo", "কভার ফটো যোগ করুন"),
                tr("Rename / Category", "নাম / ক্যাটাগরি এডিট করুন"),
                tr("Delete Clip", "ক্লিপ মুছুন")
            )
        }

        AlertDialog.Builder(this)
            .setTitle(clip.name)
            .setItems(opts) { _, which ->
                if (hasCover) {
                    when (which) {
                        0 -> pickCoverPhoto(clip.id)
                        1 -> {
                            store.removeCoverImage(clip.id)
                            renderGrid()
                            OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
                        }
                        2 -> showEditDialog(clip)
                        3 -> showDeleteDialog(clip)
                    }
                } else {
                    when (which) {
                        0 -> pickCoverPhoto(clip.id)
                        1 -> showEditDialog(clip)
                        2 -> showDeleteDialog(clip)
                    }
                }
            }
            .show()
    }

    private fun pickCoverPhoto(clipId: String) {
        pendingCoverClipId = clipId
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        }
        startActivityForResult(intent, REQ_PICK_COVER)
    }

    private fun toggleOverlay() {
        if (OverlayService.isRunning) {
            OverlayService.sendAction(this, OverlayService.ACTION_CLOSE)
            window.decorView.postDelayed({ refreshStatus() }, 250L)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            toast(tr("Grant 'Display over other apps' permission", "'অন্য অ্যাপের ওপর প্রদর্শন' পারমিশন দিন"))
            startActivityForResult(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
                REQ_OVERLAY_PERM
            )
            return
        }
        OverlayService.start(this)
        window.decorView.postDelayed({ refreshStatus() }, 250L)
    }

    private fun toggleInjector() {
        if (InjectorManager.isRunning(this)) {
            toast(tr("Stopping mic injection...", "মাইক ইনজেকশন বন্ধ হচ্ছে..."))
            thread {
                val msg = InjectorManager.stopInjector(this)
                runOnUiThread {
                    toast(msg)
                    refreshStatus()
                    OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
                }
            }
        } else {
            toast(tr("Starting mic injection...", "মাইক ইনজেকশন চালু হচ্ছে..."))
            thread {
                val msg = InjectorManager.startInjector(this)
                runOnUiThread {
                    toast(msg)
                    refreshStatus()
                    OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
                }
            }
        }
    }

    private fun handleShizukuCheck() {
        when {
            !InjectorManager.isShizukuInstalled(this) -> {
                AlertDialog.Builder(this)
                    .setTitle(tr("Shizuku Not Installed", "Shizuku ইনস্টল নেই"))
                    .setMessage(
                        tr(
                            "Install Shizuku from Play Store or GitHub (RikkaApps/Shizuku) to run mic injection without root.",
                            "রুট ছাড়া মাইক ইনজেকশন চালাতে Play Store বা GitHub (RikkaApps/Shizuku) থেকে Shizuku ইনস্টল করুন।"
                        )
                    )
                    .setPositiveButton(tr("OK", "ঠিক আছে"), null)
                    .show()
            }
            !InjectorManager.isShizukuRunning() -> {
                AlertDialog.Builder(this)
                    .setTitle(tr("Shizuku Not Running", "Shizuku চালু নেই"))
                    .setMessage(
                        tr(
                            "Open Shizuku and tap Start, then try again.",
                            "Shizuku অ্যাপ খুলে Start করুন, তারপর আবার চেষ্টা করুন।"
                        )
                    )
                    .setPositiveButton(tr("OK", "ঠিক আছে"), null)
                    .show()
            }
            InjectorManager.hasShizukuPermission() -> {
                InjectorManager.bindShizukuService()
                toast(tr("Shizuku is ready", "Shizuku তৈরি আছে"))
                refreshStatus()
            }
            else -> InjectorManager.requestShizukuPermission()
        }
    }

    private fun showDiagnostics() {
        toast(tr("Running diagnostics...", "ডায়াগনস্টিক চালানো হচ্ছে..."))
        thread {
            val report = InjectorManager.diagnostics(this)
            runOnUiThread {
                AlertDialog.Builder(this)
                    .setTitle(tr("Root / Shizuku Diagnostics", "Root / Shizuku রিপোর্ট"))
                    .setMessage(report)
                    .setPositiveButton(tr("Close", "বন্ধ করুন"), null)
                    .show()
            }
        }
    }

    private fun pickMediaFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("audio/*", "video/*"))
        }
        startActivityForResult(intent, REQ_PICK_MEDIA)
    }

    private fun pickBackupZip() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/octet-stream"))
        }
        startActivityForResult(intent, REQ_IMPORT_ZIP)
    }

    private fun exportBackup() {
        if (store.list().isEmpty()) {
            toast(tr("No clips to export", "এক্সপোর্ট করার মতো কোনো ভয়েস নেই"))
            return
        }
        toast(tr("Creating backup...", "ব্যাকআপ তৈরি হচ্ছে..."))
        thread {
            runCatching { store.exportBackupZip() }
                .onSuccess { zip ->
                    runOnUiThread {
                        val uri = FileProvider.getUriForFile(this, "$packageName.files", zip)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(share, tr("Share Backup ZIP", "ব্যাকআপ শেয়ার করুন")))
                    }
                }
                .onFailure { err ->
                    runOnUiThread { toast("${tr("Export failed", "ব্যাকআপ ব্যর্থ")}: ${err.message}") }
                }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_OVERLAY_PERM -> {
                if (Settings.canDrawOverlays(this)) {
                    OverlayService.start(this)
                    window.decorView.postDelayed({ refreshStatus() }, 250L)
                }
            }
            REQ_PICK_MEDIA -> {
                if (resultCode == RESULT_OK && data?.data != null) {
                    promptAndImportMedia(data.data!!)
                }
            }
            REQ_PICK_COVER -> {
                val clipId = pendingCoverClipId
                pendingCoverClipId = null
                if (resultCode == RESULT_OK && data?.data != null && clipId != null) {
                    val uri = data.data!!
                    thread {
                        runCatching { store.setCoverImage(clipId, uri) }
                            .onSuccess {
                                runOnUiThread {
                                    toast(tr("Cover photo updated", "কভার ফটো সেট হয়েছে"))
                                    renderGrid()
                                    OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
                                }
                            }
                            .onFailure { err ->
                                runOnUiThread { toast("${tr("Failed", "ব্যর্থ")}: ${err.message}") }
                            }
                    }
                }
            }
            REQ_IMPORT_ZIP -> {
                if (resultCode == RESULT_OK && data?.data != null) {
                    val uri = data.data!!
                    toast(tr("Importing backup...", "ব্যাকআপ ইমপোর্ট হচ্ছে..."))
                    thread {
                        runCatching { store.importBackupZip(uri) }
                            .onSuccess { count ->
                                runOnUiThread {
                                    toast(tr("Imported $count clip(s)", "$count টি ভয়েস ইমপোর্ট হয়েছে"))
                                    renderGrid()
                                    OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
                                }
                            }
                            .onFailure { err ->
                                runOnUiThread { toast("${tr("Import failed", "ইমপোর্ট ব্যর্থ")}: ${err.message}") }
                            }
                    }
                }
            }
        }
    }

    private fun promptAndImportMedia(uri: Uri) {
        val suggested = store.queryDisplayName(uri)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiHelpers.dp(this@MainActivity, 16)
            setPadding(p, p, p, 0)
        }
        val nameEt = EditText(this).apply {
            hint = tr("Clip title", "ক্লিপের নাম")
            setText(suggested)
        }
        val catEt = EditText(this).apply {
            hint = tr("Category", "ক্যাটাগরি")
            setText(tr("General", "সাধারণ"))
        }
        box.addView(nameEt)
        box.addView(catEt)

        AlertDialog.Builder(this)
            .setTitle(tr("Save Voice Clip", "ভয়েস ক্লিপ সংরক্ষণ"))
            .setView(box)
            .setPositiveButton(tr("Add", "যোগ করুন")) { _, _ ->
                val name = nameEt.text.toString().trim().ifEmpty { suggested }
                val cat = catEt.text.toString().trim().ifEmpty { tr("General", "সাধারণ") }
                toast(tr("Converting audio...", "অডিও কনভার্ট হচ্ছে..."))
                thread {
                    runCatching { store.importMedia(uri, name, cat) }
                        .onSuccess { clip ->
                            runOnUiThread {
                                toast(tr("Added: ${clip.name}", "যোগ হয়েছে: ${clip.name}"))
                                renderGrid()
                                OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
                            }
                        }
                        .onFailure { err ->
                            runOnUiThread { toast("${tr("Failed", "ব্যর্থ")}: ${err.message}") }
                        }
                }
            }
            .setNegativeButton(tr("Cancel", "বাতিল"), null)
            .show()
    }

    private fun showEditDialog(clip: VoiceClip) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiHelpers.dp(this@MainActivity, 16)
            setPadding(p, p, p, 0)
        }
        val nameEt = EditText(this).apply {
            hint = tr("New title", "নতুন নাম")
            setText(clip.name)
        }
        val catEt = EditText(this).apply {
            hint = tr("Category", "ক্যাটাগরি")
            setText(clip.category)
        }
        box.addView(nameEt)
        box.addView(catEt)

        AlertDialog.Builder(this)
            .setTitle(tr("Edit Clip", "ক্লিপ এডিট করুন"))
            .setView(box)
            .setPositiveButton(tr("Save", "সেভ করুন")) { _, _ ->
                store.rename(clip.id, nameEt.text.toString(), catEt.text.toString())
                renderGrid()
                OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
            }
            .setNegativeButton(tr("Cancel", "বাতিল"), null)
            .show()
    }

    private fun showDeleteDialog(clip: VoiceClip) {
        AlertDialog.Builder(this)
            .setTitle(tr("Delete \"${clip.name}\"?", "\"${clip.name}\" মুছবেন?"))
            .setMessage(tr("This clip will be permanently deleted.", "এই ক্লিপটি ফোন থেকে স্থায়ীভাবে মুছে যাবে।"))
            .setPositiveButton(tr("Delete", "মুছুন")) { _, _ ->
                store.delete(clip.id)
                renderGrid()
                OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
                toast(tr("Deleted", "মুছে ফেলা হয়েছে"))
            }
            .setNegativeButton(tr("Cancel", "না"), null)
            .show()
    }

    private fun enforceOnlineAndRemoteConfig() {
        if (blockingDialogShowing) return
        if (!FirebaseClient.isOnline(this)) {
            blockingDialogShowing = true
            AlertDialog.Builder(this)
                .setCancelable(false)
                .setTitle(tr("No Internet Connection", "ইন্টারনেট সংযোগ নেই"))
                .setMessage(
                    tr(
                        "Tomioka VOiz requires an active internet connection. Please turn on internet to continue.",
                        "Tomioka VOiz একটি অনলাইন অ্যাপ। ব্যবহার করতে ইন্টারনেট চালু করুন।"
                    )
                )
                .setPositiveButton(tr("Retry", "আবার চেষ্টা")) { _, _ ->
                    blockingDialogShowing = false
                    enforceOnlineAndRemoteConfig()
                }
                .setNegativeButton(tr("Exit", "বের হন")) { _, _ ->
                    AudioPlayer.stop(this)
                    finishAffinity()
                }
                .show()
            return
        }

        val savedKey = FirebaseClient.getSavedKey(this)
        if (savedKey.isBlank()) {
            redirectToLogin()
            return
        }

        thread {
            val cfg = FirebaseClient.fetchConfig().getOrNull()
            if (cfg != null && cfg.forceUpdateEnabled &&
                (cfg.latestVersionCode <= 0 || cfg.latestVersionCode > BuildConfig.VERSION_CODE)
            ) {
                runOnUiThread {
                    if (!isFinishing && !blockingDialogShowing) {
                        blockingDialogShowing = true
                        showForceUpdateDialog(cfg)
                    }
                }
                return@thread
            }

            when (val res = FirebaseClient.verifyKey(this, savedKey)) {
                is FirebaseClient.KeyResult.Invalid -> {
                    FirebaseClient.clearSavedKey(this)
                    runOnUiThread {
                        if (!isFinishing) {
                            toast(tr(res.reasonEn, res.reasonBn))
                            redirectToLogin()
                        }
                    }
                }
                else -> {}
            }
        }
    }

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
            .setNegativeButton(tr("Exit", "বের হন")) { _, _ ->
                AudioPlayer.stop(this)
                finishAffinity()
            }
            .create()
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                if (cfg.updateUrl.isNotBlank()) {
                    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cfg.updateUrl))) }
                } else {
                    toast(tr("Update link not set by Admin", "অ্যাডমিন এখনো আপডেট লিংক দেননি"))
                }
            }
        }
        dlg.setCanceledOnTouchOutside(false)
        dlg.show()
    }

    private fun showWelcomeDialog(cfg: FirebaseClient.AppConfig, onDismiss: () -> Unit) {
        val title = cfg.welcomeTitle.ifBlank { tr("Welcome to Tomioka VOiz!", "Tomioka VOiz-এ স্বাগতম!") }
        val msg = cfg.welcomeMessage.ifBlank {
            tr(
                "Join our Telegram channel for latest voices and updates.",
                "নতুন ভয়েস ও আপডেট পেতে আমাদের Telegram চ্যানেলে জয়েন করুন।"
            )
        }
        val tgText = cfg.welcomeButtonText.ifBlank { tr("Join Telegram", "Telegram-এ জয়েন") }
        val tgUrl = cfg.welcomeButtonUrl.ifBlank { cfg.telegramUrl }

        val b = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton(tr("Continue", "শুরু করুন")) { _, _ -> onDismiss() }
            .setOnCancelListener { onDismiss() }
        if (tgUrl.startsWith("http://") || tgUrl.startsWith("https://")) {
            b.setNeutralButton(tgText) { _, _ ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(tgUrl))) }
                onDismiss()
            }
        }
        b.show()
    }

    private fun showNoticeDialog(cfg: FirebaseClient.AppConfig) {
        val title = cfg.noticeTitle.ifBlank { tr("Notice", "নোটিশ") }
        val msg = cfg.noticeMessage.ifBlank { return }
        val b = AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton(tr("OK", "ঠিক আছে"), null)
        if (cfg.noticeButtonText.isNotBlank() &&
            (cfg.noticeButtonUrl.startsWith("http://") || cfg.noticeButtonUrl.startsWith("https://"))
        ) {
            b.setNeutralButton(cfg.noticeButtonText) { _, _ ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(cfg.noticeButtonUrl))) }
            }
        }
        b.show()
    }

    private fun logoutToLogin() {
        FirebaseClient.clearSavedKey(this)
        AudioPlayer.stop(this)
        OverlayService.sendAction(this, OverlayService.ACTION_CLOSE)
        redirectToLogin()
    }

    private fun redirectToLogin() {
        val intent = Intent(this, LoginActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        }
        startActivity(intent)
        finish()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}

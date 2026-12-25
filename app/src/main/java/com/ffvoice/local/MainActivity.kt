package com.ffvoice.local

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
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

    // Dynamic bottom player bar views
    private lateinit var playerBarWrap: FrameLayout
    private lateinit var playerBar: LinearLayout
    private lateinit var playerThumb: ImageView
    private lateinit var playerTitle: TextView
    private lateinit var playerTimer: TextView
    private lateinit var playerProgress: ProgressBar

    private var searchQuery = ""
    private var pendingCoverClipId: String? = null
    private var currentPlayingId: String? = null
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
                    toast(tr("Shizuku permission granted ✅", "Shizuku পারমিশন পাওয়া গেছে ✅"))
                } else {
                    toast(tr("Shizuku permission denied ❌", "Shizuku পারমিশন দেওয়া হয়নি ❌"))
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

        // Top App Bar
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                UiHelpers.dp(this@MainActivity, 16),
                UiHelpers.dp(this@MainActivity, 16),
                UiHelpers.dp(this@MainActivity, 12),
                UiHelpers.dp(this@MainActivity, 10)
            )
        }

        val logo = ImageView(this).apply {
            setImageResource(R.drawable.ic_app_logo)
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@MainActivity, 40),
                UiHelpers.dp(this@MainActivity, 40)
            ).apply { marginEnd = UiHelpers.dp(this@MainActivity, 10) }
        }
        topBar.addView(logo)

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(TextView(this).apply {
            text = "FF VOICE"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = UiHelpers.dp(this@MainActivity, 8) }
        })
        modePill = UiHelpers.makePill(this, "SPK", "#1B2235", "#94A3B8", "#252F4A")
        titleRow.addView(modePill)
        titleCol.addView(titleRow)

        titleCol.addView(TextView(this).apply {
            text = tr("Offline soundboard", "অফলাইন সাউন্ডবোর্ড")
            setTextColor(Color.parseColor("#64748B"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        })
        topBar.addView(titleCol)

        // Three-dot menu button (top right corner)
        val menuBtn = UiHelpers.makeIconButton(
            this,
            R.drawable.ic_more,
            "#131826",
            "#252F4A",
            sizeDp = 40,
            padDp = 9
        ) {
            showThreeDotMenu()
        }
        topBar.addView(menuBtn)
        mainCol.addView(topBar)

        // Compact primary controls strip (Overlay + Mic Inject + Add)
        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(
                UiHelpers.dp(this@MainActivity, 14),
                0,
                UiHelpers.dp(this@MainActivity, 14),
                UiHelpers.dp(this@MainActivity, 10)
            )
        }

        overlayBtn = UiHelpers.makeGradientButton(
            this,
            tr("Overlay", "ওভারলে"),
            "#FF5E3A",
            "#FF2E63",
            textSizeSp = 12.5f
        ) {
            toggleOverlay()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = UiHelpers.dp(this@MainActivity, 8) }
            setPadding(UiHelpers.dp(this@MainActivity, 8), UiHelpers.dp(this@MainActivity, 10), UiHelpers.dp(this@MainActivity, 8), UiHelpers.dp(this@MainActivity, 10))
        }

        injectBtn = UiHelpers.makeButton(
            this,
            tr("Mic Off", "মাইক বন্ধ"),
            "#1B2235",
            "#E2E8F0",
            "#374569",
            textSizeSp = 12.5f
        ) {
            toggleInjector()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = UiHelpers.dp(this@MainActivity, 8) }
            setPadding(UiHelpers.dp(this@MainActivity, 8), UiHelpers.dp(this@MainActivity, 10), UiHelpers.dp(this@MainActivity, 8), UiHelpers.dp(this@MainActivity, 10))
        }

        val addBtn = UiHelpers.makeGradientButton(
            this,
            tr("+ Add", "+ যোগ"),
            "#10B981",
            "#059669",
            textSizeSp = 12.5f
        ) {
            pickMediaFile()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 0.8f)
            setPadding(UiHelpers.dp(this@MainActivity, 8), UiHelpers.dp(this@MainActivity, 10), UiHelpers.dp(this@MainActivity, 8), UiHelpers.dp(this@MainActivity, 10))
        }

        quickRow.addView(overlayBtn)
        quickRow.addView(injectBtn)
        quickRow.addView(addBtn)
        mainCol.addView(quickRow)

        // Search bar row
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = UiHelpers.roundedBg(Color.parseColor("#131826"), 14f, this@MainActivity, Color.parseColor("#252F4A"))
            setPadding(
                UiHelpers.dp(this@MainActivity, 12),
                UiHelpers.dp(this@MainActivity, 4),
                UiHelpers.dp(this@MainActivity, 12),
                UiHelpers.dp(this@MainActivity, 4)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = UiHelpers.dp(this@MainActivity, 14)
                marginEnd = UiHelpers.dp(this@MainActivity, 14)
                bottomMargin = UiHelpers.dp(this@MainActivity, 8)
            }
        }
        searchRow.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_search)
            layoutParams = LinearLayout.LayoutParams(UiHelpers.dp(this@MainActivity, 18), UiHelpers.dp(this@MainActivity, 18))
                .apply { marginEnd = UiHelpers.dp(this@MainActivity, 8) }
        })
        searchBox = EditText(this).apply {
            hint = tr("Search voice clips...", "ভয়েস ক্লিপ খুঁজুন...")
            setHintTextColor(Color.parseColor("#64748B"))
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
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            setPadding(
                UiHelpers.dp(this@MainActivity, 18),
                UiHelpers.dp(this@MainActivity, 2),
                UiHelpers.dp(this@MainActivity, 18),
                UiHelpers.dp(this@MainActivity, 6)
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
                UiHelpers.dp(this@MainActivity, 92)
            )
        }
        clipsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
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
                UiHelpers.dp(this@MainActivity, 14)
            )
        }

        playerBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padH = UiHelpers.dp(this@MainActivity, 12)
            val padV = UiHelpers.dp(this@MainActivity, 10)
            setPadding(padH, padV, padH, padV)
            background = UiHelpers.roundedBg(
                Color.parseColor("#F0131826"),
                18f,
                this@MainActivity,
                Color.parseColor("#FF5E3A"),
                1
            )
            elevation = UiHelpers.dp(this@MainActivity, 10).toFloat()
        }

        val playerTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        playerThumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.ic_mic)
            background = UiHelpers.roundedBg(Color.parseColor("#1B2235"), 10f, this@MainActivity)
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
            setTextColor(Color.parseColor("#FF8A65"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.MONOSPACE
        }
        playerTextCol.addView(playerTitle)
        playerTextCol.addView(playerTimer)
        playerTop.addView(playerTextCol)

        val stopIconBtn = UiHelpers.makeIconButton(
            this,
            R.drawable.ic_stop,
            "#FF2E63",
            "#FF5E3A",
            sizeDp = 36,
            padDp = 9
        ) {
            AudioPlayer.stop(this)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@MainActivity, 36),
                UiHelpers.dp(this@MainActivity, 36)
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
            playerThumb.setPadding(0, 0, 0, 0)
        } else {
            playerThumb.setImageResource(R.drawable.ic_mic)
            val p = UiHelpers.dp(this, 9)
            playerThumb.setPadding(p, p, p, p)
        }

        if (prevId != currentPlayingId) {
            if (prevId != null) refreshCardHighlight(prevId, false)
            refreshCardHighlight(clip.id, true)
        }
    }

    private fun refreshCardHighlight(clipId: String, active: Boolean) {
        val card = cardViews[clipId] ?: return
        card.background = UiHelpers.roundedBg(
            Color.parseColor(if (active) "#1B2235" else "#131826"),
            16f,
            this,
            Color.parseColor(if (active) "#FF5E3A" else "#252F4A"),
            if (active) 2 else 1
        )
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
        overlayBtn.text = if (ovOn) tr("⏹ Overlay On", "⏹ ওভারলে চালু") else tr("▶ Overlay", "▶ ওভারলে")
        overlayBtn.background = if (ovOn) {
            UiHelpers.gradientBg("#EF4444", "#DC2626", 12f, this)
        } else {
            UiHelpers.gradientBg("#FF5E3A", "#FF2E63", 12f, this)
        }

        val injOn = InjectorManager.isRunning(this)
        injectBtn.text = if (injOn) tr("🎙 Mic ON", "🎙 মাইক চালু") else tr("Mic Off", "মাইক বন্ধ")
        injectBtn.setTextColor(Color.parseColor(if (injOn) "#FFFFFF" else "#E2E8F0"))
        injectBtn.background = if (injOn) {
            UiHelpers.gradientBg("#2563EB", "#1D4ED8", 12f, this)
        } else {
            UiHelpers.roundedBg(Color.parseColor("#1B2235"), 12f, this, Color.parseColor("#374569"))
        }

        modePill.text = if (injOn) "MIC" else "SPK"
        modePill.setTextColor(Color.parseColor(if (injOn) "#34D399" else "#94A3B8"))
        modePill.background = UiHelpers.roundedBg(
            Color.parseColor(if (injOn) "#2210B981" else "#1B2235"),
            20f,
            this,
            Color.parseColor(if (injOn) "#10B981" else "#252F4A")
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
                setPadding(pad, pad, pad, pad)
                background = UiHelpers.roundedBg(Color.parseColor("#131826"), 18f, this@MainActivity, Color.parseColor("#252F4A"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = UiHelpers.dp(this@MainActivity, 12) }
            }
            emptyBox.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_mic)
                alpha = 0.45f
                layoutParams = LinearLayout.LayoutParams(UiHelpers.dp(this@MainActivity, 44), UiHelpers.dp(this@MainActivity, 44))
            })
            emptyBox.addView(UiHelpers.spacer(this, 10))
            emptyBox.addView(TextView(this).apply {
                text = tr(
                    "No voices yet.\nTap \"+ Add\" to import audio or video.",
                    "এখনো কোনো ভয়েস নেই।\nঅডিও বা ভিডিও যোগ করতে \"+ যোগ\" চাপুন।"
                )
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                gravity = Gravity.CENTER
            })
            clipsContainer.addView(emptyBox)
            return
        }

        // Build 2-column grid rows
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
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    .apply { marginEnd = gap / 2 }
            }
            row.addView(left)

            if (i + 1 < clips.size) {
                val right = buildGridCard(clips[i + 1]).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                        .apply { marginStart = gap / 2 }
                }
                row.addView(right)
            } else {
                val spacer = View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                        .apply { marginStart = gap / 2 }
                }
                row.addView(spacer)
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
            setPadding(p, p, p, UiHelpers.dp(this@MainActivity, 10))
            background = UiHelpers.roundedBg(
                Color.parseColor(if (isActive) "#1B2235" else "#131826"),
                16f,
                this@MainActivity,
                Color.parseColor(if (isActive) "#FF5E3A" else "#252F4A"),
                if (isActive) 2 else 1
            )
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

        // Cover photo area
        val coverFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiHelpers.dp(this@MainActivity, 128)
            )
            background = UiHelpers.roundedBg(Color.parseColor("#0D1224"), 12f, this@MainActivity)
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
            val (bgHex, _) = UiHelpers.categoryColor(clip.category)
            coverFrame.background = UiHelpers.gradientBg(
                bgHex,
                "#0D1224",
                12f,
                this,
                orientation = android.graphics.drawable.GradientDrawable.Orientation.TL_BR
            )
            coverFrame.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_mic)
                alpha = 0.7f
                layoutParams = FrameLayout.LayoutParams(
                    UiHelpers.dp(this@MainActivity, 40),
                    UiHelpers.dp(this@MainActivity, 40),
                    Gravity.CENTER
                )
            })
        }

        // Edit / Cover button (top-right corner of cover)
        val moreBtn = ImageView(this).apply {
            setImageResource(R.drawable.ic_more)
            val pad = UiHelpers.dp(this@MainActivity, 5)
            setPadding(pad, pad, pad, pad)
            background = UiHelpers.roundedBg(Color.parseColor("#B3090B12"), 14f, this@MainActivity)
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

        // Duration pill (bottom-right of cover)
        val durBadge = TextView(this).apply {
            text = formatClock(clip.durationMs)
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.MONOSPACE
            setPadding(UiHelpers.dp(this@MainActivity, 6), UiHelpers.dp(this@MainActivity, 2), UiHelpers.dp(this@MainActivity, 6), UiHelpers.dp(this@MainActivity, 2))
            background = UiHelpers.roundedBg(Color.parseColor("#BF090B12"), 8f, this@MainActivity)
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

        // Title directly below cover image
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
            if (injOn) tr("🎙 Stop Mic Injection", "🎙 মাইক ইনজেকশন বন্ধ করুন")
            else tr("🎙 Start Mic Injection", "🎙 মাইক ইনজেকশন চালু করুন"),
            if (ovOn) tr("⏹ Stop Floating Overlay", "⏹ ওভারলে বন্ধ করুন")
            else tr("▶ Start Floating Overlay", "▶ ওভারলে চালু করুন"),
            tr("🛡 Shizuku Permission", "🛡 Shizuku পারমিশন"),
            tr("🩺 Root & Shizuku Diagnostics", "🩺 Root ও Shizuku ডায়াগনস্টিক"),
            tr("🔊 Sound Gain (${AudioPlayer.getGainPercent(this)}%)", "🔊 সাউন্ড গেইন (${AudioPlayer.getGainPercent(this)}%)"),
            tr("⬆ Import Backup (.zip)", "⬆ ব্যাকআপ ইমপোর্ট (.zip)"),
            tr("⬇ Export Backup (.zip)", "⬇ ব্যাকআপ এক্সপোর্ট (.zip)"),
            if (isBn) "🌐 Language: বাংলা → English" else "🌐 Language: English → বাংলা"
        )

        AlertDialog.Builder(this)
            .setTitle(tr("Settings & Tools", "সেটিংস ও টুলস"))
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
            max = 225 // 25..250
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
                tr("🖼 Change Cover Photo", "🖼 কভার ফটো পরিবর্তন করুন"),
                tr("✖ Remove Cover Photo", "✖ কভার ফটো সরান"),
                tr("✎ Rename / Category", "✎ নাম / ক্যাটাগরি এডিট করুন"),
                tr("🗑 Delete Clip", "🗑 ক্লিপ মুছুন")
            )
        } else {
            arrayOf(
                tr("🖼 Add Cover Photo", "🖼 কভার ফটো যোগ করুন"),
                tr("✎ Rename / Category", "✎ নাম / ক্যাটাগরি এডিট করুন"),
                tr("🗑 Delete Clip", "🗑 ক্লিপ মুছুন")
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
                toast(tr("Shizuku is ready ✅", "Shizuku তৈরি আছে ✅"))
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
                                    toast(tr("Cover photo updated ✅", "কভার ফটো সেট হয়েছে ✅"))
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
                                    toast(tr("Imported $count clip(s) ✅", "$count টি ভয়েস ইমপোর্ট হয়েছে ✅"))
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
            hint = tr("Category (e.g. Funny, Pro)", "ক্যাটাগরি (যেমন: ফানি)")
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
                                toast(tr("Added: ${clip.name} ✅", "যোগ হয়েছে: ${clip.name} ✅"))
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

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}

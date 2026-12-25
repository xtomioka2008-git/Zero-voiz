package com.ffvoice.local

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.ffvoice.local.audio.AudioPlayer
import com.ffvoice.local.data.VoiceStore
import com.ffvoice.local.i18n.Strings
import com.ffvoice.local.inject.InjectorManager
import com.ffvoice.local.model.VoiceClip
import com.ffvoice.local.ui.UiHelpers
import kotlin.concurrent.thread
import kotlin.math.abs

class OverlayService : Service() {

    companion object {
        const val ACTION_TOGGLE = "com.tomioka.voiz.TOGGLE"
        const val ACTION_STOP_AUDIO = "com.tomioka.voiz.STOP_AUDIO"
        const val ACTION_CLOSE = "com.tomioka.voiz.CLOSE"
        const val ACTION_REFRESH = "com.tomioka.voiz.REFRESH"
        private const val CHANNEL_ID = "tomioka_voiz_overlay"
        private const val NOTIF_ID = 1001

        @Volatile var isRunning: Boolean = false
            private set

        fun start(context: Context) {
            val intent = Intent(context, OverlayService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun sendAction(context: Context, action: String) {
            if (!isRunning) return
            context.startService(Intent(context, OverlayService::class.java).setAction(action))
        }
    }

    private lateinit var windowManager: WindowManager
    private lateinit var store: VoiceStore
    private val mainHandler = Handler(Looper.getMainLooper())

    private var bubbleView: FrameLayout? = null
    private var panelView: LinearLayout? = null
    private var miniPlayerView: LinearLayout? = null

    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var miniPlayerParams: WindowManager.LayoutParams? = null

    private var listContainer: LinearLayout? = null
    private var injectToggleBtn: TextView? = null
    private var searchInput: EditText? = null
    private var openAppBtnRef: TextView? = null
    private var stopAudioBtnRef: TextView? = null

    private var miniTitle: TextView? = null
    private var miniTimer: TextView? = null
    private var miniProgress: ProgressBar? = null
    private var miniThumb: ImageView? = null

    private var panelVisible = false
    private var searchQuery = ""
    private var injectingBusy = false

    private fun tr(en: String, bn: String) = Strings.t(this, en, bn)

    private val playbackListener = AudioPlayer.PlaybackListener { state ->
        updateMiniPlayer(state)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        store = VoiceStore(this)
        isRunning = true

        createChannel()
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        createBubble()
        createPanel()
        createMiniPlayer()
        AudioPlayer.addListener(playbackListener)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        repositionMiniPlayer(newConfig.orientation)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> togglePanel()
            ACTION_STOP_AUDIO -> AudioPlayer.stop(this)
            ACTION_REFRESH -> {
                refreshLabels()
                refreshInjectBadge()
                refreshList()
            }
            ACTION_CLOSE -> {
                AudioPlayer.stop(this)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // When user swipes the app away from recents, close the floating overlay cleanly
        // so the user must log in and turn the overlay on again next time.
        AudioPlayer.stop(this)
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        AudioPlayer.removeListener(playbackListener)
        AudioPlayer.stop(this)
        runCatching { bubbleView?.let { windowManager.removeView(it) } }
        runCatching { panelView?.let { windowManager.removeView(it) } }
        runCatching { miniPlayerView?.let { windowManager.removeView(it) } }
        bubbleView = null
        panelView = null
        miniPlayerView = null
        super.onDestroy()
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    /** Floating bubble using Tomioka avatar logo with glowing red 3D ring. */
    private fun createBubble() {
        val size = UiHelpers.dp(this, 58)
        val params = WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = UiHelpers.dp(this@OverlayService, 12)
            y = UiHelpers.dp(this@OverlayService, 210)
        }

        val frame = FrameLayout(this).apply {
            background = UiHelpers.roundedBg(
                Color.parseColor("#000000"),
                29f,
                this@OverlayService,
                Color.parseColor("#EF233C"),
                2
            )
            elevation = UiHelpers.dp(this@OverlayService, 10).toFloat()
            clipToOutline = true
            val icon = ImageView(this@OverlayService).apply {
                setImageResource(R.drawable.ic_tomioka_logo)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            addView(icon, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }

        attachDragAndClick(frame, params) { togglePanel() }

        bubbleParams = params
        bubbleView = frame
        windowManager.addView(frame, params)
    }

    private fun createPanel() {
        val width = UiHelpers.dp(this, 304)
        val params = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = UiHelpers.dp(this@OverlayService, 88)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiHelpers.dp(this@OverlayService, 10)
            setPadding(pad, pad, pad, pad + UiHelpers.dp(this@OverlayService, 4))
            background = UiHelpers.raised3dBg(
                this@OverlayService,
                topHex = "#F7120A0D",
                bottomHex = "#F7070608",
                lipHex = "#5A0412",
                strokeHex = "#DC2626",
                radiusDp = 18f,
                depthDp = 4,
                strokeWidthDp = 1
            )
            elevation = UiHelpers.dp(this@OverlayService, 12).toFloat()
            visibility = View.GONE
        }

        // Header bar: logo + Tomioka VOiz + Mic Injection button + minimize + close
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiHelpers.dp(this@OverlayService, 2), 0, 0, UiHelpers.dp(this@OverlayService, 8))
        }

        val miniLogo = FrameLayout(this).apply {
            background = UiHelpers.roundedBg(Color.parseColor("#000000"), 8f, this@OverlayService, Color.parseColor("#EF233C"), 1)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@OverlayService, 26),
                UiHelpers.dp(this@OverlayService, 26)
            ).apply { marginEnd = UiHelpers.dp(this@OverlayService, 6) }
        }
        miniLogo.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_tomioka_logo)
            scaleType = ImageView.ScaleType.CENTER_CROP
        })
        header.addView(miniLogo)

        header.addView(TextView(this).apply {
            text = "Tomioka VOiz"
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setPadding(0, 0, UiHelpers.dp(this@OverlayService, 6), 0)
        })

        // Mic Injection toggle button directly next to Tomioka VOiz
        val injBtn = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(
                UiHelpers.dp(this@OverlayService, 8),
                UiHelpers.dp(this@OverlayService, 5),
                UiHelpers.dp(this@OverlayService, 8),
                UiHelpers.dp(this@OverlayService, 7)
            )
            isClickable = true
            isFocusable = true
            UiHelpers.addPressAnimation(this)
            setOnClickListener { toggleInjectorFromOverlay() }
        }
        injectToggleBtn = injBtn
        header.addView(injBtn)

        header.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })

        val hideBtn = UiHelpers.make3dButton(this, "−", primaryRed = false, textSizeSp = 13f, radiusDp = 9f) {
            togglePanel()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@OverlayService, 30),
                UiHelpers.dp(this@OverlayService, 30)
            ).apply { marginEnd = UiHelpers.dp(this@OverlayService, 5) }
            setPadding(0, 0, 0, UiHelpers.dp(this@OverlayService, 2))
        }
        val closeBtn = UiHelpers.make3dButton(this, "✕", primaryRed = true, textSizeSp = 11f, radiusDp = 9f) {
            AudioPlayer.stop(this)
            stopSelf()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@OverlayService, 30),
                UiHelpers.dp(this@OverlayService, 30)
            )
            setPadding(0, 0, 0, UiHelpers.dp(this@OverlayService, 2))
        }
        header.addView(hideBtn)
        header.addView(closeBtn)
        attachDragAndClick(header, params) {}
        root.addView(header)

        // Search input
        val search = EditText(this).apply {
            hint = tr("Search voice...", "ভয়েস খুঁজুন...")
            setHintTextColor(Color.parseColor("#6E6366"))
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            isSingleLine = true
            setPadding(
                UiHelpers.dp(this@OverlayService, 10),
                UiHelpers.dp(this@OverlayService, 7),
                UiHelpers.dp(this@OverlayService, 10),
                UiHelpers.dp(this@OverlayService, 7)
            )
            background = UiHelpers.roundedBg(
                Color.parseColor("#140D10"),
                10f,
                this@OverlayService,
                Color.parseColor("#4D151E")
            )
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    refreshList()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        searchInput = search
        root.addView(search)
        root.addView(UiHelpers.spacer(this, 8))

        // Scrollable 2-column grid of 3D cover photo cards
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiHelpers.dp(this@OverlayService, 248)
            )
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        listContainer = list
        scroll.addView(list)
        root.addView(scroll)
        root.addView(UiHelpers.spacer(this, 8))

        // Footer 3D buttons
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val stopAudioBtn = UiHelpers.make3dButton(this, tr("⏹ Stop", "⏹ থামান"), primaryRed = false, textSizeSp = 12f) {
            AudioPlayer.stop(this)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = UiHelpers.dp(this@OverlayService, 6) }
        }
        val openAppBtn = UiHelpers.make3dButton(this, tr("Open App", "অ্যাপ খুলুন"), primaryRed = true, textSizeSp = 12f) {
            togglePanel()
            val launch = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(launch)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        stopAudioBtnRef = stopAudioBtn
        openAppBtnRef = openAppBtn
        footer.addView(stopAudioBtn)
        footer.addView(openAppBtn)
        root.addView(footer)

        panelParams = params
        panelView = root
        windowManager.addView(root, params)
        refreshInjectBadge()
        refreshList()
    }

    private fun createMiniPlayer() {
        val params = WindowManager.LayoutParams(
            UiHelpers.dp(this, 290),
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = UiHelpers.dp(this@OverlayService, 24)
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padH = UiHelpers.dp(this@OverlayService, 10)
            val padV = UiHelpers.dp(this@OverlayService, 8)
            setPadding(padH, padV, padH, padV + UiHelpers.dp(this@OverlayService, 4))
            background = UiHelpers.raised3dBg(
                this@OverlayService,
                topHex = "#F51E0B10",
                bottomHex = "#F5110609",
                lipHex = "#5A0412",
                strokeHex = "#EF233C",
                radiusDp = 16f,
                depthDp = 4,
                strokeWidthDp = 1
            )
            elevation = UiHelpers.dp(this@OverlayService, 12).toFloat()
            visibility = View.GONE
        }

        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val thumb = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setImageResource(R.drawable.ic_tomioka_logo)
            background = UiHelpers.roundedBg(Color.parseColor("#000000"), 8f, this@OverlayService, Color.parseColor("#EF233C"), 1)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@OverlayService, 34),
                UiHelpers.dp(this@OverlayService, 34)
            ).apply { marginEnd = UiHelpers.dp(this@OverlayService, 8) }
        }
        miniThumb = thumb
        top.addView(thumb)

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(this).apply {
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        val timerTv = TextView(this).apply {
            setTextColor(Color.parseColor("#FF4D6D"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.MONOSPACE
        }
        miniTitle = titleTv
        miniTimer = timerTv
        textCol.addView(titleTv)
        textCol.addView(timerTv)
        top.addView(textCol)

        val stopBtn = UiHelpers.make3dIconButton(
            this,
            R.drawable.ic_stop,
            primaryRed = true,
            sizeDp = 32,
            padDp = 7
        ) {
            AudioPlayer.stop(this)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                UiHelpers.dp(this@OverlayService, 32),
                UiHelpers.dp(this@OverlayService, 32)
            ).apply { marginStart = UiHelpers.dp(this@OverlayService, 6) }
        }
        top.addView(stopBtn)
        bar.addView(top)

        val prog = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            progressDrawable = getDrawable(R.drawable.bg_seekbar)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiHelpers.dp(this@OverlayService, 4)
            ).apply { topMargin = UiHelpers.dp(this@OverlayService, 6) }
        }
        miniProgress = prog
        bar.addView(prog)

        miniPlayerParams = params
        miniPlayerView = bar
        windowManager.addView(bar, params)
        repositionMiniPlayer(resources.configuration.orientation)
    }

    private fun repositionMiniPlayer(orientation: Int) {
        val params = miniPlayerParams ?: return
        val view = miniPlayerView ?: return
        if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
            params.width = UiHelpers.dp(this, 310)
            params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            params.y = UiHelpers.dp(this, 16)
        } else {
            params.width = UiHelpers.dp(this, 290)
            params.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            params.y = UiHelpers.dp(this, 28)
        }
        runCatching { windowManager.updateViewLayout(view, params) }
    }

    private fun updateMiniPlayer(state: AudioPlayer.PlaybackState) {
        val view = miniPlayerView ?: return
        if (!state.isPlaying || state.clip == null) {
            view.visibility = View.GONE
            return
        }
        val clip = state.clip
        view.visibility = View.VISIBLE
        miniTitle?.text = clip.name
        val elapsedStr = formatClock(state.elapsedMs)
        val totalStr = formatClock(state.totalMs)
        val remainStr = formatClock((state.totalMs - state.elapsedMs).coerceAtLeast(0L))
        val tag = if (state.isInjected) "MIC" else "SPK"
        miniTimer?.text = "$tag • $elapsedStr / $totalStr (-$remainStr)"
        miniProgress?.progress = ((state.elapsedMs * 1000L) / state.totalMs.coerceAtLeast(1L)).toInt().coerceIn(0, 1000)

        val bmp = store.loadCoverBitmap(clip)
        if (bmp != null) {
            miniThumb?.setImageBitmap(bmp)
        } else {
            miniThumb?.setImageResource(R.drawable.ic_tomioka_logo)
        }
    }

    private fun formatClock(ms: Long): String {
        val sec = (ms / 1000L).coerceAtLeast(0L)
        return "${sec / 60L}:${(sec % 60L).toString().padStart(2, '0')}"
    }

    private fun toggleInjectorFromOverlay() {
        if (injectingBusy) return
        injectingBusy = true
        val running = InjectorManager.isRunning(this)
        mainHandler.post { injectToggleBtn?.text = "..." }
        thread {
            val msg = if (running) {
                InjectorManager.stopInjector(this)
            } else {
                InjectorManager.startInjector(this)
            }
            injectingBusy = false
            mainHandler.post {
                refreshInjectBadge()
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun refreshLabels() {
        mainHandler.post {
            searchInput?.hint = tr("Search voice...", "ভয়েস খুঁজুন...")
            stopAudioBtnRef?.text = tr("⏹ Stop", "⏹ থামান")
            openAppBtnRef?.text = tr("Open App", "অ্যাপ খুলুন")
        }
    }

    private fun refreshInjectBadge() {
        val btn = injectToggleBtn ?: return
        val on = InjectorManager.isRunning(this)
        mainHandler.post {
            btn.text = if (on) tr("MIC ON", "মাইক চালু") else tr("Inject", "ইনজেক্ট")
            btn.setTextColor(Color.parseColor("#FFFFFF"))
            btn.background = if (on) UiHelpers.red3dBg(this, 9f, 3) else UiHelpers.dark3dBg(this, 9f, 3)
        }
    }

    private fun togglePanel() {
        panelVisible = !panelVisible
        panelView?.visibility = if (panelVisible) View.VISIBLE else View.GONE
        // Hide the floating bubble while the panel is open so it doesn't show behind the card
        bubbleView?.visibility = if (panelVisible) View.GONE else View.VISIBLE
        if (panelVisible) {
            refreshLabels()
            refreshInjectBadge()
            refreshList()
        }
    }

    private fun refreshList() {
        val container = listContainer ?: return
        container.removeAllViews()
        val clips = store.list().filter { clip ->
            searchQuery.isEmpty() ||
                clip.name.contains(searchQuery, ignoreCase = true) ||
                clip.category.contains(searchQuery, ignoreCase = true)
        }

        if (clips.isEmpty()) {
            val empty = TextView(this).apply {
                text = tr(
                    "No voices yet.\nAdd clips from Tomioka VOiz.",
                    "কোনো ভয়েস নেই।\nTomioka VOiz অ্যাপ থেকে যোগ করুন।"
                )
                setTextColor(Color.parseColor("#9E9EA8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.CENTER
                setPadding(0, UiHelpers.dp(this@OverlayService, 24), 0, UiHelpers.dp(this@OverlayService, 24))
            }
            container.addView(empty)
            return
        }

        val gap = UiHelpers.dp(this, 6)
        var i = 0
        while (i < clips.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = gap }
            }
            row.addView(buildOverlayCard(clips[i]).apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { marginEnd = gap / 2 }
            })
            if (i + 1 < clips.size) {
                row.addView(buildOverlayCard(clips[i + 1]).apply {
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                        .apply { marginStart = gap / 2 }
                })
            } else {
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                        .apply { marginStart = gap / 2 }
                })
            }
            container.addView(row)
            i += 2
        }
    }

    private fun buildOverlayCard(clip: VoiceClip): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiHelpers.dp(this@OverlayService, 5)
            setPadding(p, p, p, UiHelpers.dp(this@OverlayService, 9))
            background = UiHelpers.card3dBg(this@OverlayService, active = false, radiusDp = 12f)
            isClickable = true
            isFocusable = true
            UiHelpers.addPressAnimation(this)
            setOnClickListener {
                AudioPlayer.play(this@OverlayService, store, clip)
            }
        }

        val coverFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiHelpers.dp(this@OverlayService, 74)
            )
            clipToOutline = true
        }
        val bmp = store.loadCoverBitmap(clip)
        if (bmp != null) {
            coverFrame.background = UiHelpers.roundedBg(Color.parseColor("#0B0709"), 8f, this)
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
                8f,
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
                    UiHelpers.dp(this@OverlayService, 24),
                    UiHelpers.dp(this@OverlayService, 24),
                    Gravity.CENTER
                )
            })
        }
        card.addView(coverFrame)

        card.addView(TextView(this).apply {
            text = clip.name
            setTextColor(Color.parseColor("#F8FAFC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, UiHelpers.dp(this@OverlayService, 5), 0, 0)
        })
        return card
    }

    private fun attachDragAndClick(
        view: View,
        params: WindowManager.LayoutParams,
        onClick: () -> Unit
    ) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    params.x = initX + dx
                    params.y = initY + dy
                    runCatching { windowManager.updateViewLayout(view.rootView, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onClick()
                    true
                }
                else -> false
            }
        }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val ch = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(ch)
        }
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val toggleIntent = PendingIntent.getService(
            this, 2, Intent(this, OverlayService::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val closeIntent = PendingIntent.getService(
            this, 3, Intent(this, OverlayService::class.java).setAction(ACTION_CLOSE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setSmallIcon(R.drawable.ic_mic)
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(getString(R.string.notif_text))
            .setContentIntent(openIntent)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, getString(R.string.notif_toggle), toggleIntent).build())
            .addAction(Notification.Action.Builder(null, getString(R.string.notif_stop), closeIntent).build())
            .build()
    }
}

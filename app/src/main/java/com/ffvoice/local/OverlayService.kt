package com.ffvoice.local

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.text.Editable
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
import android.widget.ScrollView
import android.widget.TextView
import com.ffvoice.local.audio.AudioPlayer
import com.ffvoice.local.data.VoiceStore
import com.ffvoice.local.inject.InjectorManager
import com.ffvoice.local.model.VoiceClip
import com.ffvoice.local.ui.UiHelpers
import kotlin.math.abs

class OverlayService : Service() {

    companion object {
        const val ACTION_TOGGLE = "com.ffvoice.local.TOGGLE"
        const val ACTION_STOP_AUDIO = "com.ffvoice.local.STOP_AUDIO"
        const val ACTION_CLOSE = "com.ffvoice.local.CLOSE"
        const val ACTION_REFRESH = "com.ffvoice.local.REFRESH"
        private const val CHANNEL_ID = "ffvoice_overlay"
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
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var listContainer: LinearLayout? = null
    private var statusView: TextView? = null
    private var searchInput: EditText? = null
    private var panelVisible = false
    private var searchQuery = ""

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
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> togglePanel()
            ACTION_STOP_AUDIO -> {
                AudioPlayer.stop(this)
                updateStatus("থামানো হয়েছে")
            }
            ACTION_REFRESH -> refreshList()
            ACTION_CLOSE -> {
                AudioPlayer.stop(this)
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        isRunning = false
        AudioPlayer.stop(this)
        runCatching { bubbleView?.let { windowManager.removeView(it) } }
        runCatching { panelView?.let { windowManager.removeView(it) } }
        bubbleView = null
        panelView = null
        super.onDestroy()
    }

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun createBubble() {
        val size = UiHelpers.dp(this, 54)
        val params = WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = UiHelpers.dp(this@OverlayService, 12)
            y = UiHelpers.dp(this@OverlayService, 200)
        }

        val frame = FrameLayout(this).apply {
            background = UiHelpers.roundedBg(
                Color.parseColor("#E6FF6B35"),
                27f,
                this@OverlayService,
                Color.parseColor("#FFFFFF"),
                2
            )
            elevation = UiHelpers.dp(this@OverlayService, 6).toFloat()
            val icon = ImageView(this@OverlayService).apply {
                setImageResource(R.drawable.ic_mic)
                val pad = UiHelpers.dp(this@OverlayService, 13)
                setPadding(pad, pad, pad, pad)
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
        val width = UiHelpers.dp(this, 275)
        val params = WindowManager.LayoutParams(
            width,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = UiHelpers.dp(this@OverlayService, 120)
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiHelpers.dp(this@OverlayService, 10)
            setPadding(pad, pad, pad, pad)
            background = UiHelpers.roundedBg(
                Color.parseColor("#EB0D1117"),
                16f,
                this@OverlayService,
                Color.parseColor("#30363D")
            )
            visibility = View.GONE
        }

        // Header bar (draggable)
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(UiHelpers.dp(this@OverlayService, 4), 0, 0, UiHelpers.dp(this@OverlayService, 6))
        }
        val title = TextView(this).apply {
            text = "⠿ 🎙 FF VOICE"
            setTextColor(Color.parseColor("#F0F6FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val hideBtn = UiHelpers.makeButton(this, "−", "#1F2630", "#F0F6FC", "#30363D", 14f) {
            togglePanel()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(UiHelpers.dp(this@OverlayService, 34), UiHelpers.dp(this@OverlayService, 30))
                .apply { marginEnd = UiHelpers.dp(this@OverlayService, 6) }
            setPadding(0, 0, 0, 0)
        }
        val closeBtn = UiHelpers.makeButton(this, "✕", "#3B1818", "#FF7B72", "#5C2222", 12f) {
            AudioPlayer.stop(this)
            stopSelf()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(UiHelpers.dp(this@OverlayService, 34), UiHelpers.dp(this@OverlayService, 30))
            setPadding(0, 0, 0, 0)
        }
        header.addView(title)
        header.addView(hideBtn)
        header.addView(closeBtn)
        attachDragAndClick(header, params) {}
        root.addView(header)

        // Status line
        val modeTxt = if (InjectorManager.isRunning(this)) "মোড: মাইক ইনজেকশন ✅" else "মোড: স্পিকার"
        val status = TextView(this).apply {
            text = modeTxt
            setTextColor(Color.parseColor("#9AA5B4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(UiHelpers.dp(this@OverlayService, 4), 0, 0, UiHelpers.dp(this@OverlayService, 6))
        }
        statusView = status
        root.addView(status)

        // Search input
        val search = EditText(this).apply {
            hint = "ভয়েস খুঁজুন..."
            setHintTextColor(Color.parseColor("#6E7681"))
            setTextColor(Color.parseColor("#F0F6FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            isSingleLine = true
            setPadding(
                UiHelpers.dp(this@OverlayService, 10),
                UiHelpers.dp(this@OverlayService, 6),
                UiHelpers.dp(this@OverlayService, 10),
                UiHelpers.dp(this@OverlayService, 6)
            )
            background = UiHelpers.roundedBg(
                Color.parseColor("#161B22"),
                8f,
                this@OverlayService,
                Color.parseColor("#30363D")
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

        // Scrollable voice clips
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiHelpers.dp(this@OverlayService, 240)
            )
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        listContainer = list
        scroll.addView(list)
        root.addView(scroll)
        root.addView(UiHelpers.spacer(this, 8))

        // Footer buttons
        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val stopAudioBtn = UiHelpers.makeButton(this, "⏹ থামান", "#2D333B", "#F0F6FC", "#444C56", 12.5f) {
            AudioPlayer.stop(this)
            updateStatus("থামানো হয়েছে")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = UiHelpers.dp(this@OverlayService, 6) }
        }
        val openAppBtn = UiHelpers.makeButton(this, "অ্যাপ খুলুন", "#1F2630", "#FF8F66", "#30363D", 12.5f) {
            togglePanel()
            val launch = Intent(this, MainActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            }
            startActivity(launch)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        footer.addView(stopAudioBtn)
        footer.addView(openAppBtn)
        root.addView(footer)

        panelParams = params
        panelView = root
        windowManager.addView(root, params)
        refreshList()
    }

    private fun togglePanel() {
        panelVisible = !panelVisible
        panelView?.visibility = if (panelVisible) View.VISIBLE else View.GONE
        if (panelVisible) {
            val modeTxt = if (InjectorManager.isRunning(this)) "মোড: মাইক ইনজেকশন ✅" else "মোড: স্পিকার"
            updateStatus(modeTxt)
            refreshList()
        }
    }

    private fun updateStatus(msg: String) {
        mainHandler.post { statusView?.text = msg }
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
                text = "কোনো ভয়েস নেই।\nমূল অ্যাপ থেকে অডিও যোগ করুন।"
                setTextColor(Color.parseColor("#8B949E"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                gravity = Gravity.CENTER
                setPadding(0, UiHelpers.dp(this@OverlayService, 24), 0, UiHelpers.dp(this@OverlayService, 24))
            }
            container.addView(empty)
            return
        }

        clips.forEach { clip ->
            container.addView(buildClipRow(clip))
        }
    }

    private fun buildClipRow(clip: VoiceClip): View {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val padH = UiHelpers.dp(this@OverlayService, 10)
            val padV = UiHelpers.dp(this@OverlayService, 9)
            setPadding(padH, padV, padH, padV)
            background = UiHelpers.roundedBg(
                Color.parseColor("#161B22"),
                10f,
                this@OverlayService,
                Color.parseColor("#30363D")
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiHelpers.dp(this@OverlayService, 6) }

            val nameView = TextView(this@OverlayService).apply {
                text = clip.name
                setTextColor(Color.parseColor("#F0F6FC"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 1
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val durView = TextView(this@OverlayService).apply {
                text = UiHelpers.formatDuration(clip.durationMs)
                setTextColor(Color.parseColor("#8B949E"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                setPadding(UiHelpers.dp(this@OverlayService, 6), 0, 0, 0)
            }
            addView(nameView)
            addView(durView)

            isClickable = true
            isFocusable = true
            setOnClickListener {
                AudioPlayer.play(this@OverlayService, store, clip) { playing, msg ->
                    if (msg != null) updateStatus(msg)
                    else if (!playing) {
                        val modeTxt = if (InjectorManager.isRunning(this@OverlayService)) {
                            "মোড: মাইক ইনজেকশন ✅"
                        } else {
                            "মোড: স্পিকার"
                        }
                        updateStatus(modeTxt)
                    }
                }
            }
        }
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
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val toggleIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, OverlayService::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val closeIntent = PendingIntent.getService(
            this,
            3,
            Intent(this, OverlayService::class.java).setAction(ACTION_CLOSE),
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

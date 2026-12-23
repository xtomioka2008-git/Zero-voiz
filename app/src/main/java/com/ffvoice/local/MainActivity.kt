package com.ffvoice.local

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import com.ffvoice.local.audio.AudioPlayer
import com.ffvoice.local.data.VoiceStore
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
    }

    private lateinit var store: VoiceStore
    private lateinit var overlayBtn: TextView
    private lateinit var overlayStatusPill: TextView
    private lateinit var rootPill: TextView
    private lateinit var shizukuPill: TextView
    private lateinit var injectorPill: TextView
    private lateinit var injectorBtn: TextView
    private lateinit var gainLabel: TextView
    private lateinit var clipsContainer: LinearLayout
    private lateinit var statusBanner: TextView
    private var searchQuery = ""

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode == InjectorManager.SHIZUKU_REQ_CODE) {
            runOnUiThread {
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    InjectorManager.bindShizukuService()
                    toast("Shizuku পারমিশন পাওয়া গেছে ✅")
                } else {
                    toast("Shizuku পারমিশন প্রত্যাখ্যান করা হয়েছে ❌")
                }
                refreshStatusBadges()
            }
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        runOnUiThread {
            if (InjectorManager.hasShizukuPermission()) {
                InjectorManager.bindShizukuService()
            }
            refreshStatusBadges()
        }
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        runOnUiThread { refreshStatusBadges() }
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
        setContentView(buildUi())
        refreshAll()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
    }

    override fun onDestroy() {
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

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0D1117"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = UiHelpers.dp(this@MainActivity, 16)
            setPadding(pad, UiHelpers.dp(this@MainActivity, 20), pad, UiHelpers.dp(this@MainActivity, 32))
        }
        scroll.addView(root)

        // Header
        val title = TextView(this).apply {
            text = "🎙 FF VOICE LOCAL"
            setTextColor(Color.parseColor("#F0F6FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            paint.isFakeBoldText = true
        }
        val subtitle = TextView(this).apply {
            text = getString(R.string.app_subtitle)
            setTextColor(Color.parseColor("#9AA5B4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, UiHelpers.dp(this@MainActivity, 3), 0, UiHelpers.dp(this@MainActivity, 12))
        }
        root.addView(title)
        root.addView(subtitle)

        // Status banner
        statusBanner = TextView(this).apply {
            text = "প্রস্তুত • সব ডেটা শুধু আপনার ফোনে থাকে"
            setTextColor(Color.parseColor("#C9D1D9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(
                UiHelpers.dp(this@MainActivity, 12),
                UiHelpers.dp(this@MainActivity, 9),
                UiHelpers.dp(this@MainActivity, 12),
                UiHelpers.dp(this@MainActivity, 9)
            )
            background = UiHelpers.roundedBg(Color.parseColor("#161B22"), 10f, this@MainActivity, Color.parseColor("#30363D"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiHelpers.dp(this@MainActivity, 12) }
        }
        root.addView(statusBanner)

        // Card 1: Floating Overlay Control
        val overlayCard = UiHelpers.makeCard(this)
        val overlayHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        overlayHeader.addView(TextView(this).apply {
            text = "ফ্লোটিং ওভারলে"
            setTextColor(Color.parseColor("#F0F6FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            paint.isFakeBoldText = true
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        overlayStatusPill = UiHelpers.makePill(this, "বন্ধ", "#2D333B", "#C9D1D9")
        overlayHeader.addView(overlayStatusPill)
        overlayCard.addView(overlayHeader)
        overlayCard.addView(UiHelpers.spacer(this, 10))

        overlayBtn = UiHelpers.makeButton(this, "ওভারলে চালু করুন", "#FF6B35", "#FFFFFF") {
            toggleOverlay()
        }
        overlayCard.addView(overlayBtn)
        root.addView(overlayCard)

        // Card 2: Root / Shizuku Injection
        val injectCard = UiHelpers.makeCard(this)
        injectCard.addView(TextView(this).apply {
            text = "Root ও Shizuku মাইক ইনজেকশন"
            setTextColor(Color.parseColor("#F0F6FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            paint.isFakeBoldText = true
        })
        injectCard.addView(TextView(this).apply {
            text = "পরীক্ষামূলক ফিচার। চালু না হলে সাধারণ স্পিকার মোডে সব ভয়েস কাজ করবে।"
            setTextColor(Color.parseColor("#8B949E"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, UiHelpers.dp(this@MainActivity, 3), 0, UiHelpers.dp(this@MainActivity, 10))
        })

        val pillRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        rootPill = UiHelpers.makePill(this, "Root: চেক হচ্ছে", "#2D333B", "#C9D1D9").apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = UiHelpers.dp(this@MainActivity, 6) }
        }
        shizukuPill = UiHelpers.makePill(this, "Shizuku: চেক হচ্ছে", "#2D333B", "#C9D1D9").apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { marginEnd = UiHelpers.dp(this@MainActivity, 6) }
        }
        injectorPill = UiHelpers.makePill(this, "ইনজেক্টর: বন্ধ", "#2D333B", "#C9D1D9")
        pillRow.addView(rootPill)
        pillRow.addView(shizukuPill)
        pillRow.addView(injectorPill)
        injectCard.addView(pillRow)
        injectCard.addView(UiHelpers.spacer(this, 10))

        injectorBtn = UiHelpers.makeButton(this, "মাইক ইনজেকশন চালু করুন", "#1F6FEB", "#FFFFFF") {
            toggleInjector()
        }
        injectCard.addView(injectorBtn)
        injectCard.addView(UiHelpers.spacer(this, 8))

        val injectActionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val shizukuBtn = UiHelpers.makeButton(this, "Shizuku পারমিশন", "#1F2630", "#F0F6FC", "#30363D", 12.5f) {
            handleShizukuCheck()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = UiHelpers.dp(this@MainActivity, 6) }
        }
        val diagBtn = UiHelpers.makeButton(this, "ডায়াগনস্টিক", "#1F2630", "#F0F6FC", "#30363D", 12.5f) {
            showDiagnostics()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        injectActionRow.addView(shizukuBtn)
        injectActionRow.addView(diagBtn)
        injectCard.addView(injectActionRow)
        root.addView(injectCard)

        // Card 3: Volume / Gain
        val gainCard = UiHelpers.makeCard(this)
        val gainTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val initialGain = AudioPlayer.getGainPercent(this)
        gainLabel = TextView(this).apply {
            text = "সাউন্ড গেইন: $initialGain%"
            setTextColor(Color.parseColor("#F0F6FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val stopNowBtn = UiHelpers.makeButton(this, "⏹ থামান", "#2D333B", "#F0F6FC", "#444C56", 12f) {
            AudioPlayer.stop(this)
            setBanner("অডিও থামানো হয়েছে")
        }
        gainTop.addView(gainLabel)
        gainTop.addView(stopNowBtn)
        gainCard.addView(gainTop)

        val seek = SeekBar(this).apply {
            max = 225 // 25..250
            progress = (initialGain - 25).coerceIn(0, 225)
            setPadding(0, UiHelpers.dp(this@MainActivity, 10), 0, UiHelpers.dp(this@MainActivity, 4))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    val pct = 25 + progress
                    gainLabel.text = "সাউন্ড গেইন: $pct%"
                    AudioPlayer.setGainPercent(this@MainActivity, pct)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        gainCard.addView(seek)
        root.addView(gainCard)

        // Card 4: Voice Library
        val libCard = UiHelpers.makeCard(this)
        libCard.addView(TextView(this).apply {
            text = "আমার ভয়েস ক্লিপ"
            setTextColor(Color.parseColor("#F0F6FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            paint.isFakeBoldText = true
        })
        libCard.addView(UiHelpers.spacer(this, 8))

        val addBtn = UiHelpers.makeButton(this, "➕ অডিও বা ভিডিও থেকে ভয়েস যোগ করুন", "#238636", "#FFFFFF") {
            pickMediaFile()
        }
        libCard.addView(addBtn)
        libCard.addView(UiHelpers.spacer(this, 8))

        val backupRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val exportBtn = UiHelpers.makeButton(this, "⬇ ব্যাকআপ এক্সপোর্ট", "#1F2630", "#F0F6FC", "#30363D", 12.5f) {
            exportBackup()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                .apply { marginEnd = UiHelpers.dp(this@MainActivity, 6) }
        }
        val importBtn = UiHelpers.makeButton(this, "⬆ ব্যাকআপ ইমপোর্ট", "#1F2630", "#F0F6FC", "#30363D", 12.5f) {
            pickBackupZip()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        backupRow.addView(exportBtn)
        backupRow.addView(importBtn)
        libCard.addView(backupRow)
        libCard.addView(UiHelpers.spacer(this, 10))

        val searchBox = EditText(this).apply {
            hint = "নাম বা ক্যাটাগরি দিয়ে খুঁজুন..."
            setHintTextColor(Color.parseColor("#6E7681"))
            setTextColor(Color.parseColor("#F0F6FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isSingleLine = true
            setPadding(
                UiHelpers.dp(this@MainActivity, 12),
                UiHelpers.dp(this@MainActivity, 9),
                UiHelpers.dp(this@MainActivity, 12),
                UiHelpers.dp(this@MainActivity, 9)
            )
            background = UiHelpers.roundedBg(Color.parseColor("#0D1117"), 10f, this@MainActivity, Color.parseColor("#30363D"))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString()?.trim() ?: ""
                    renderClips()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        libCard.addView(searchBox)
        libCard.addView(UiHelpers.spacer(this, 10))

        clipsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        libCard.addView(clipsContainer)
        root.addView(libCard)

        return scroll
    }

    private fun refreshAll() {
        refreshStatusBadges()
        renderClips()
    }

    private fun refreshStatusBadges() {
        val ovOn = OverlayService.isRunning
        overlayStatusPill.text = if (ovOn) "চালু ✅" else "বন্ধ"
        overlayStatusPill.background = UiHelpers.roundedBg(
            Color.parseColor(if (ovOn) "#222ECC71" else "#2D333B"),
            20f,
            this
        )
        overlayStatusPill.setTextColor(Color.parseColor(if (ovOn) "#2ECC71" else "#C9D1D9"))
        overlayBtn.text = if (ovOn) "⏹ ওভারলে বন্ধ করুন" else "▶ ওভারলে চালু করুন"
        overlayBtn.background = UiHelpers.roundedBg(
            Color.parseColor(if (ovOn) "#B62324" else "#FF6B35"),
            10f,
            this
        )

        val injOn = InjectorManager.isRunning(this)
        injectorPill.text = if (injOn) "ইনজেক্টর: চালু" else "ইনজেক্টর: বন্ধ"
        injectorPill.setTextColor(Color.parseColor(if (injOn) "#2ECC71" else "#C9D1D9"))
        injectorPill.background = UiHelpers.roundedBg(
            Color.parseColor(if (injOn) "#222ECC71" else "#2D333B"),
            20f,
            this
        )
        injectorBtn.text = if (injOn) "⏹ মাইক ইনজেকশন বন্ধ করুন" else "🎙 মাইক ইনজেকশন চালু করুন"
        injectorBtn.background = UiHelpers.roundedBg(
            Color.parseColor(if (injOn) "#B62324" else "#1F6FEB"),
            10f,
            this
        )

        val shizukuRun = InjectorManager.isShizukuRunning()
        val shizukuPerm = InjectorManager.hasShizukuPermission()
        shizukuPill.text = when {
            shizukuPerm -> "Shizuku ✅"
            shizukuRun -> "Shizuku: পারমিশন দিন"
            InjectorManager.isShizukuInstalled(this) -> "Shizuku: বন্ধ"
            else -> "Shizuku: নেই"
        }
        shizukuPill.setTextColor(Color.parseColor(if (shizukuPerm) "#2ECC71" else "#C9D1D9"))

        thread {
            val rootOk = InjectorManager.hasRoot()
            runOnUiThread {
                rootPill.text = if (rootOk) "Root ✅" else "Root: নেই"
                rootPill.setTextColor(Color.parseColor(if (rootOk) "#2ECC71" else "#C9D1D9"))
                rootPill.background = UiHelpers.roundedBg(
                    Color.parseColor(if (rootOk) "#222ECC71" else "#2D333B"),
                    20f,
                    this
                )
            }
        }
    }

    private fun renderClips() {
        clipsContainer.removeAllViews()
        val clips = store.list().filter { clip ->
            searchQuery.isEmpty() ||
                clip.name.contains(searchQuery, ignoreCase = true) ||
                clip.category.contains(searchQuery, ignoreCase = true)
        }

        if (clips.isEmpty()) {
            clipsContainer.addView(TextView(this).apply {
                text = "এখনো কোনো ভয়েস ক্লিপ নেই।\nউপরের সবুজ বোতামে চেপে অডিও বা ভিডিও যোগ করুন।"
                setTextColor(Color.parseColor("#8B949E"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                gravity = Gravity.CENTER
                setPadding(0, UiHelpers.dp(this@MainActivity, 20), 0, UiHelpers.dp(this@MainActivity, 16))
            })
            return
        }

        clips.forEach { clip ->
            clipsContainer.addView(buildClipCard(clip))
        }
    }

    private fun buildClipCard(clip: VoiceClip): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val p = UiHelpers.dp(this@MainActivity, 10)
            setPadding(p, p, p, p)
            background = UiHelpers.roundedBg(
                Color.parseColor("#0D1117"),
                10f,
                this@MainActivity,
                Color.parseColor("#30363D")
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = UiHelpers.dp(this@MainActivity, 8) }
        }

        val info = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                AudioPlayer.play(this@MainActivity, store, clip) { _, msg ->
                    if (msg != null) setBanner(msg)
                }
            }
        }
        info.addView(TextView(this).apply {
            text = "▶ ${clip.name}"
            setTextColor(Color.parseColor("#F0F6FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 1
        })
        info.addView(TextView(this).apply {
            text = "${clip.category} • ${UiHelpers.formatDuration(clip.durationMs)} • ${clip.sampleRate / 1000}kHz"
            setTextColor(Color.parseColor("#8B949E"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        })

        val editBtn = UiHelpers.makeButton(this, "✎", "#1F2630", "#F0F6FC", "#30363D", 13f) {
            showEditDialog(clip)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(UiHelpers.dp(this@MainActivity, 36), UiHelpers.dp(this@MainActivity, 34))
                .apply { marginStart = UiHelpers.dp(this@MainActivity, 6) }
            setPadding(0, 0, 0, 0)
        }

        val delBtn = UiHelpers.makeButton(this, "🗑", "#3B1818", "#FF7B72", "#5C2222", 12f) {
            showDeleteDialog(clip)
        }.apply {
            layoutParams = LinearLayout.LayoutParams(UiHelpers.dp(this@MainActivity, 36), UiHelpers.dp(this@MainActivity, 34))
                .apply { marginStart = UiHelpers.dp(this@MainActivity, 6) }
            setPadding(0, 0, 0, 0)
        }

        card.addView(info)
        card.addView(editBtn)
        card.addView(delBtn)
        return card
    }

    private fun toggleOverlay() {
        if (OverlayService.isRunning) {
            OverlayService.sendAction(this, OverlayService.ACTION_CLOSE)
            setBanner("ওভারলে বন্ধ করা হয়েছে")
            mainWindowRefreshDelayed()
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("আগে 'অন্য অ্যাপের ওপর প্রদর্শন' পারমিশন দিন")
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivityForResult(intent, REQ_OVERLAY_PERM)
            return
        }
        OverlayService.start(this)
        setBanner("ওভারলে চালু হয়েছে — গেমে গিয়ে বাবলে ট্যাপ করুন")
        mainWindowRefreshDelayed()
    }

    private fun mainWindowRefreshDelayed() {
        window.decorView.postDelayed({ refreshStatusBadges() }, 250L)
    }

    private fun toggleInjector() {
        if (InjectorManager.isRunning(this)) {
            setBanner("ইনজেক্টর বন্ধ করা হচ্ছে...")
            thread {
                val msg = InjectorManager.stopInjector(this)
                runOnUiThread {
                    setBanner(msg)
                    toast(msg)
                    refreshStatusBadges()
                }
            }
        } else {
            setBanner("মাইক ইনজেক্টর চালু করা হচ্ছে...")
            thread {
                val msg = InjectorManager.startInjector(this)
                runOnUiThread {
                    setBanner(msg)
                    toast(msg)
                    refreshStatusBadges()
                }
            }
        }
    }

    private fun handleShizukuCheck() {
        when {
            !InjectorManager.isShizukuInstalled(this) -> {
                AlertDialog.Builder(this)
                    .setTitle("Shizuku ইনস্টল নেই")
                    .setMessage("রুট ছাড়া মাইক ইনজেকশন চালাতে Play Store বা GitHub (RikkaApps/Shizuku) থেকে Shizuku অ্যাপ ইনস্টল করে Start করুন।")
                    .setPositiveButton("ঠিক আছে", null)
                    .show()
            }
            !InjectorManager.isShizukuRunning() -> {
                AlertDialog.Builder(this)
                    .setTitle("Shizuku চালু নেই")
                    .setMessage("Shizuku অ্যাপ খুলে Wireless Debugging দিয়ে Start করুন, তারপর এখানে ফিরে এসে আবার চেষ্টা করুন।")
                    .setPositiveButton("ঠিক আছে", null)
                    .show()
            }
            InjectorManager.hasShizukuPermission() -> {
                InjectorManager.bindShizukuService()
                toast("Shizuku তৈরি আছে ✅")
                refreshStatusBadges()
            }
            else -> {
                InjectorManager.requestShizukuPermission()
            }
        }
    }

    private fun showDiagnostics() {
        setBanner("ডায়াগনস্টিক চালানো হচ্ছে...")
        thread {
            val report = InjectorManager.diagnostics(this)
            runOnUiThread {
                setBanner("ডায়াগনস্টিক সম্পন্ন")
                AlertDialog.Builder(this)
                    .setTitle("Root / Shizuku রিপোর্ট")
                    .setMessage(report)
                    .setPositiveButton("বন্ধ করুন", null)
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
            toast("এক্সপোর্ট করার মতো কোনো ভয়েস নেই")
            return
        }
        setBanner("ব্যাকআপ তৈরি হচ্ছে...")
        thread {
            runCatching { store.exportBackupZip() }
                .onSuccess { zip ->
                    runOnUiThread {
                        setBanner("ব্যাকআপ তৈরি হয়েছে: ${zip.name}")
                        val uri = FileProvider.getUriForFile(this, "$packageName.files", zip)
                        val share = Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(share, "ভয়েস ব্যাকআপ শেয়ার করুন"))
                    }
                }
                .onFailure { err ->
                    runOnUiThread {
                        setBanner("ব্যাকআপ ব্যর্থ: ${err.message}")
                        toast("ব্যাকআপ ব্যর্থ: ${err.message}")
                    }
                }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_OVERLAY_PERM -> {
                if (Settings.canDrawOverlays(this)) {
                    OverlayService.start(this)
                    mainWindowRefreshDelayed()
                }
            }
            REQ_PICK_MEDIA -> {
                if (resultCode == RESULT_OK && data?.data != null) {
                    promptAndImportMedia(data.data!!)
                }
            }
            REQ_IMPORT_ZIP -> {
                if (resultCode == RESULT_OK && data?.data != null) {
                    val uri = data.data!!
                    setBanner("ব্যাকআপ ইমপোর্ট হচ্ছে...")
                    thread {
                        runCatching { store.importBackupZip(uri) }
                            .onSuccess { count ->
                                runOnUiThread {
                                    setBanner("$count টি ভয়েস ইমপোর্ট হয়েছে ✅")
                                    toast("$count টি ভয়েস ইমপোর্ট হয়েছে ✅")
                                    renderClips()
                                    OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
                                }
                            }
                            .onFailure { err ->
                                runOnUiThread {
                                    setBanner("ইমপোর্ট ব্যর্থ: ${err.message}")
                                    toast("ইমপোর্ট ব্যর্থ: ${err.message}")
                                }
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
            hint = "ক্লিপের নাম"
            setText(suggested)
        }
        val catEt = EditText(this).apply {
            hint = "ক্যাটাগরি (যেমন: ফানি, অ্যাকশন)"
            setText("সাধারণ")
        }
        box.addView(nameEt)
        box.addView(catEt)

        AlertDialog.Builder(this)
            .setTitle("ভয়েস ক্লিপ সংরক্ষণ")
            .setView(box)
            .setPositiveButton("যোগ করুন") { _, _ ->
                val name = nameEt.text.toString().trim().ifEmpty { suggested }
                val cat = catEt.text.toString().trim().ifEmpty { "সাধারণ" }
                setBanner("অডিও কনভার্ট হচ্ছে...")
                thread {
                    runCatching { store.importMedia(uri, name, cat) }
                        .onSuccess { clip ->
                            runOnUiThread {
                                setBanner("যোগ হয়েছে: ${clip.name} ✅")
                                toast("ভয়েস যোগ হয়েছে ✅")
                                renderClips()
                                OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
                            }
                        }
                        .onFailure { err ->
                            runOnUiThread {
                                setBanner("যোগ করা যায়নি: ${err.message}")
                                toast("যোগ করা যায়নি: ${err.message}")
                            }
                        }
                }
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    private fun showEditDialog(clip: VoiceClip) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiHelpers.dp(this@MainActivity, 16)
            setPadding(p, p, p, 0)
        }
        val nameEt = EditText(this).apply {
            hint = "নতুন নাম"
            setText(clip.name)
        }
        val catEt = EditText(this).apply {
            hint = "ক্যাটাগরি"
            setText(clip.category)
        }
        box.addView(nameEt)
        box.addView(catEt)

        AlertDialog.Builder(this)
            .setTitle("ক্লিপ এডিট করুন")
            .setView(box)
            .setPositiveButton("সেভ করুন") { _, _ ->
                store.rename(clip.id, nameEt.text.toString(), catEt.text.toString())
                renderClips()
                OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    private fun showDeleteDialog(clip: VoiceClip) {
        AlertDialog.Builder(this)
            .setTitle("\"${clip.name}\" মুছবেন?")
            .setMessage("এই ভয়েস ক্লিপটি ফোন থেকে স্থায়ীভাবে মুছে যাবে।")
            .setPositiveButton("হ্যাঁ, মুছুন") { _, _ ->
                store.delete(clip.id)
                renderClips()
                OverlayService.sendAction(this, OverlayService.ACTION_REFRESH)
                toast("মুছে ফেলা হয়েছে")
            }
            .setNegativeButton("না", null)
            .show()
    }

    private fun setBanner(msg: String) {
        runOnUiThread { statusBanner.text = msg }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}

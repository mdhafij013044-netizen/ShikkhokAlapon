package com.madrasa.shikkhok

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File

class MainActivity : Activity() {

    private val REQ_PERMS = 101

    private lateinit var nameText: TextView
    private lateinit var statusText: TextView
    private lateinit var peerCountText: TextView
    private lateinit var peerButtonsRow: LinearLayout
    private lateinit var pttButton: Button
    private lateinit var channelButtons: List<Button>
    private var latestPeers: List<Pair<String, String>> = emptyList()

    private var recorder: MediaRecorder? = null
    private var currentRecordFile: File? = null

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences(WalkieService.PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("is_logged_in", false)) {
            startActivity(Intent(this, LoginActivity::class.java))
            finish()
            return
        }

        WalkieService.myTeacherName = prefs.getString(WalkieService.KEY_NAME, "শিক্ষক") ?: "শিক্ষক"
        WalkieService.myPeerId = prefs.getString(WalkieService.KEY_ID, "") ?: ""

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#F4F6F5"))
            setPadding(40, 56, 40, 44)
        }

        val title = TextView(this).apply {
            text = "শিক্ষক আলাপন"
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#14532D"))
            gravity = Gravity.CENTER
        }
        root.addView(title)

        nameText = TextView(this).apply {
            text = "${WalkieService.myTeacherName} • ${WalkieService.myPeerId}"
            textSize = 13f
            setTextColor(Color.parseColor("#4B5563"))
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 12)
        }
        root.addView(nameText)

        // কন্টাক্ট / আমন্ত্রণ ও লগআউট বাটন
        val topBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 16)
        }
        val contactsBtn = Button(this).apply {
            text = "কন্টাক্ট ও আমন্ত্রণ"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedDrawable("#0F766E")
            setPadding(30, 14, 30, 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 12, 0) }
            setOnClickListener {
                startActivity(Intent(this@MainActivity, ContactsActivity::class.java))
            }
        }
        val logoutBtn = Button(this).apply {
            text = "লগআউট"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.parseColor("#991B1B"))
            background = roundedDrawable("#FEE2E2")
            setPadding(24, 14, 24, 14)
            setOnClickListener {
                try { stopService(Intent(this@MainActivity, WalkieService::class.java)) } catch (_: Exception) {}
                prefs.edit().clear().apply()
                startActivity(Intent(this@MainActivity, LoginActivity::class.java))
                finish()
            }
        }
        topBtnRow.addView(contactsBtn)
        topBtnRow.addView(logoutBtn)
        root.addView(topBtnRow)

        val channelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 4, 0, 16) }
        }
        channelButtons = WalkieService.channels.mapIndexed { index, pair ->
            Button(this).apply {
                text = pair.first
                textSize = 12f
                isAllCaps = false
                setPadding(12, 16, 12, 16)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(6, 0, 6, 0)
                }
                setOnClickListener {
                    WalkieService.instance?.switchChannel(index)
                    updateChannelUI()
                    refreshPeerButtons()
                    updateReadyState()
                }
            }
        }
        channelButtons.forEach { channelRow.addView(it) }
        root.addView(channelRow)

        peerCountText = TextView(this).apply {
            text = "অনলাইনে শিক্ষক খুঁজছে..."
            textSize = 13f
            setTextColor(Color.parseColor("#0F766E"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 8)
        }
        root.addView(peerCountText)

        val hScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 16) }
        }
        peerButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hScroll.addView(peerButtonsRow)
        root.addView(hScroll)

        statusText = TextView(this).apply {
            text = WalkieService.lastStatus
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#166534"))
            gravity = Gravity.CENTER
            setPadding(12, 10, 12, 14)
        }
        root.addView(statusText)

        root.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        pttButton = Button(this).apply {
            text = "কথা বলতে\nচেপে ধরুন"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = circleDrawable("#15803D")
            layoutParams = LinearLayout.LayoutParams(460, 460)
            setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        if (hasAudioPermission()) {
                            startRecording()
                        } else {
                            requestNeededPermissions()
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        stopRecordingAndSend()
                        true
                    }
                    else -> false
                }
            }
        }
        root.addView(pttButton)

        root.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        })

        val stopAppBtn = Button(this).apply {
            text = "সম্পূর্ণ বন্ধ করুন"
            textSize = 13f
            isAllCaps = false
            setTextColor(Color.parseColor("#991B1B"))
            background = roundedDrawable("#FEE2E2")
            setPadding(40, 16, 40, 16)
            setOnClickListener {
                try { stopService(Intent(this@MainActivity, WalkieService::class.java)) } catch (_: Exception) {}
                finish()
            }
        }
        root.addView(stopAppBtn)

        setContentView(root)
        updateChannelUI()
        refreshPeerButtons()
        requestNeededPermissions()
        startWalkieService()
    }

    private fun startRecording() {
        if (WalkieService.isTalking) return
        try {
            val file = File(cacheDir, "outgoing_voice.m4a")
            if (file.exists()) file.delete()
            currentRecordFile = file

            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            rec.apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(16000)
                setAudioSamplingRate(16000)
                setMaxDuration(30000)
                setOutputFile(file.absolutePath)
                prepare()
                start()
            }
            recorder = rec
            WalkieService.isTalking = true
            pttButton.background = circleDrawable("#B91C1C")
            pttButton.text = "রেকর্ড হচ্ছে...\nছেড়ে দিলে যাবে"
            val isPriv = WalkieService.targetPeerId != null
            statusText.text = if (isPriv) "প্রাইভেট কথা বলছেন..." else "সবার জন্য কথা বলছেন..."
            statusText.setTextColor(Color.parseColor("#B91C1C"))
        } catch (_: Exception) {
            WalkieService.isTalking = false
            statusText.text = "মাইক চালু হয়নি — পারমিশন চেক করুন"
            statusText.setTextColor(Color.parseColor("#B91C1C"))
        }
    }

    private fun stopRecordingAndSend() {
        if (!WalkieService.isTalking) return
        WalkieService.isTalking = false
        try { recorder?.stop() } catch (_: Exception) {}
        try { recorder?.release() } catch (_: Exception) {}
        recorder = null

        updateReadyState()
        val file = currentRecordFile
        if (file != null) {
            WalkieService.instance?.sendVoiceFile(file, WalkieService.targetPeerId)
        }
    }

    private fun refreshPeerButtons() {
        peerButtonsRow.removeAllViews()
        val selectedId = WalkieService.targetPeerId

        val groupBtn = Button(this).apply {
            text = "সবার সাথে (গ্রুপ)"
            textSize = 12f
            isAllCaps = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(6, 0, 8, 0) }
            setPadding(28, 14, 28, 14)
            if (selectedId == null) {
                background = roundedDrawable("#15803D")
                setTextColor(Color.WHITE)
            } else {
                background = roundedDrawable("#E5E7EB")
                setTextColor(Color.parseColor("#1F2937"))
            }
            setOnClickListener {
                WalkieService.targetPeerId = null
                WalkieService.targetPeerName = null
                refreshPeerButtons()
                updateReadyState()
            }
        }
        peerButtonsRow.addView(groupBtn)

        for ((id, name) in latestPeers) {
            val isSelected = (id == selectedId)
            val btn = Button(this).apply {
                text = "১-টু-১: $name"
                textSize = 12f
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(6, 0, 6, 0) }
                setPadding(26, 14, 26, 14)
                if (isSelected) {
                    background = roundedDrawable("#0369A1")
                    setTextColor(Color.WHITE)
                } else {
                    background = roundedDrawable("#E0F2FE")
                    setTextColor(Color.parseColor("#0C4A6E"))
                }
                setOnClickListener {
                    WalkieService.targetPeerId = id
                    WalkieService.targetPeerName = name
                    refreshPeerButtons()
                    updateReadyState()
                }
            }
            peerButtonsRow.addView(btn)
        }
    }

    private fun updateReadyState() {
        if (WalkieService.isTalking) return
        val tid = WalkieService.targetPeerId
        if (tid != null) {
            val targetName = latestPeers.firstOrNull { it.first == tid }?.second
                ?: WalkieService.targetPeerName ?: tid
            pttButton.background = circleDrawable("#0369A1")
            pttButton.text = "১-টু-১ কথা\n($targetName)"
            statusText.text = "প্রাইভেট মোড: শুধু $targetName শুনবেন"
            statusText.setTextColor(Color.parseColor("#0369A1"))
        } else {
            pttButton.background = circleDrawable("#15803D")
            pttButton.text = "কথা বলতে\nচেপে ধরুন"
            statusText.text = "অনলাইনে শুনছে (চ্যানেল ${WalkieService.currentChannelIndex + 1})"
            statusText.setTextColor(Color.parseColor("#166534"))
        }
    }

    override fun onResume() {
        super.onResume()
        latestPeers = WalkieService.activePeers
        WalkieService.onStatusUpdate = { msg, colorHex ->
            runOnUiThread {
                if (!WalkieService.isTalking) {
                    statusText.text = msg
                    statusText.setTextColor(Color.parseColor(colorHex))
                }
            }
        }
        WalkieService.onPeersUpdate = { peers ->
            runOnUiThread {
                latestPeers = peers
                peerCountText.text = "অনলাইনে অন্য শিক্ষক: ${peers.size} জন"
                refreshPeerButtons()
            }
        }
        updateChannelUI()
        refreshPeerButtons()
        updateReadyState()
    }

    override fun onPause() {
        super.onPause()
        WalkieService.onStatusUpdate = null
        WalkieService.onPeersUpdate = null
    }

    private fun startWalkieService() {
        try {
            val intent = Intent(this, WalkieService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (_: Exception) {}
    }

    private fun requestNeededPermissions() {
        val needed = mutableListOf<String>()
        if (!hasAudioPermission()) needed.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), REQ_PERMS)
        }
    }

    private fun hasAudioPermission(): Boolean {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    private fun circleDrawable(hexColor: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(hexColor))
        }
    }

    private fun roundedDrawable(hexColor: String): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 24f
            setColor(Color.parseColor(hexColor))
        }
    }

    private fun updateChannelUI() {
        val current = WalkieService.currentChannelIndex
        channelButtons.forEachIndexed { index, button ->
            if (index == current) {
                button.background = roundedDrawable("#15803D")
                button.setTextColor(Color.WHITE)
            } else {
                button.background = roundedDrawable("#D1FAE5")
                button.setTextColor(Color.parseColor("#14532D"))
            }
        }
    }
}

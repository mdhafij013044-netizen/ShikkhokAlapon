package com.madrasa.shikkhok

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val REQ_PERMS = 101

    private lateinit var nameText: TextView
    private lateinit var statusText: TextView
    private lateinit var peerCountText: TextView
    private lateinit var peerButtonsRow: LinearLayout
    private lateinit var pttButton: Button
    private lateinit var channelButtons: List<Button>
    private var latestPeers: List<Pair<Int, String>> = emptyList()

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val prefs = getSharedPreferences(WalkieService.PREFS_NAME, Context.MODE_PRIVATE)
        WalkieService.myTeacherName = prefs.getString(WalkieService.KEY_NAME, "শিক্ষক") ?: "শিক্ষক"

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#F4F6F5"))
            setPadding(44, 60, 44, 48)
        }

        val title = TextView(this).apply {
            text = "শিক্ষক আলাপন"
            textSize = 28f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#14532D"))
            gravity = Gravity.CENTER
        }
        root.addView(title)

        // নাম দেখানো ও পরিবর্তন করার লাইন
        val nameRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 10, 0, 16)
        }
        nameText = TextView(this).apply {
            text = "আমার নাম: ${WalkieService.myTeacherName}"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#374151"))
            setPadding(0, 0, 20, 0)
        }
        val editNameBtn = Button(this).apply {
            text = "নাম বদলান"
            textSize = 11f
            isAllCaps = false
            setTextColor(Color.parseColor("#14532D"))
            background = roundedDrawable("#D1FAE5")
            setPadding(24, 10, 24, 10)
            setOnClickListener { showEditNameDialog() }
        }
        nameRow.addView(nameText)
        nameRow.addView(editNameBtn)
        root.addView(nameRow)

        // চ্যানেল বাটনসমূহ
        val channelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, 8, 0, 20)
            layoutParams = lp
        }
        channelButtons = WalkieService.channels.mapIndexed { index, pair ->
            Button(this).apply {
                text = pair.first
                textSize = 12f
                isAllCaps = false
                setPadding(12, 18, 12, 18)
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                lp.setMargins(6, 0, 6, 0)
                layoutParams = lp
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

        // ১-টু-১ শিক্ষক সিলেক্টর
        peerCountText = TextView(this).apply {
            text = "সবার সাথে কথা বলুন বা ১-টু-১-এর জন্য নাম বাছুন:"
            textSize = 13f
            setTextColor(Color.parseColor("#0F766E"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 4, 0, 10)
        }
        root.addView(peerCountText)

        val hScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(0, 0, 0, 24)
            layoutParams = lp
        }
        peerButtonsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        hScroll.addView(peerButtonsRow)
        root.addView(hScroll)

        statusText = TextView(this).apply {
            text = "শুনছে... (চ্যানেল ১)"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#166534"))
            gravity = Gravity.CENTER
            setPadding(12, 12, 12, 20)
        }
        root.addView(statusText)

        val spacer = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        }
        root.addView(spacer)

        // বড় Push-to-Talk বাটন
        pttButton = Button(this).apply {
            text = "কথা বলতে\nচেপে ধরুন"
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = circleDrawable("#15803D")
            layoutParams = LinearLayout.LayoutParams(480, 480)
            setOnTouchListener { _, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        if (hasAudioPermission()) {
                            startTalking()
                        } else {
                            requestNeededPermissions()
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        stopTalking()
                        true
                    }
                    else -> false
                }
            }
        }
        root.addView(pttButton)

        val spacer2 = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
        }
        root.addView(spacer2)

        val stopAppBtn = Button(this).apply {
            text = "সম্পূর্ণ বন্ধ করুন"
            textSize = 13f
            isAllCaps = false
            setTextColor(Color.parseColor("#991B1B"))
            background = roundedDrawable("#FEE2E2")
            setPadding(40, 18, 40, 18)
            setOnClickListener {
                try { stopService(Intent(this@MainActivity, WalkieService::class.java)) } catch (_: Exception) {}
                finish()
            }
        }
        root.addView(stopAppBtn)

        setContentView(root)
        updateChannelUI()
        refreshPeerButtons()
        updateReadyState()
        requestNeededPermissions()
        startWalkieService()

        // প্রথমবার অ্যাপ খুললে নাম সেট করতে বলা
        if (!prefs.contains(WalkieService.KEY_NAME)) {
            showEditNameDialog()
        }
    }

    private fun showEditNameDialog() {
        val input = EditText(this).apply {
            hint = "যেমন: মাওলানা আব্দুল্লাহ"
            setText(WalkieService.myTeacherName)
            setPadding(40, 30, 40, 30)
        }
        AlertDialog.Builder(this)
            .setTitle("আপনার নাম লিখুন")
            .setView(input)
            .setPositiveButton("সেভ করুন") { _, _ ->
                val newName = input.text.toString().trim().ifEmpty { "শিক্ষক" }
                WalkieService.myTeacherName = newName
                getSharedPreferences(WalkieService.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putString(WalkieService.KEY_NAME, newName).apply()
                nameText.text = "আমার নাম: $newName"
                WalkieService.instance?.updateNotification()
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }

    private fun refreshPeerButtons() {
        peerButtonsRow.removeAllViews()
        val selectedId = WalkieService.targetPeerId

        // গ্রুপ বাটন
        val groupBtn = Button(this).apply {
            text = "সবার সাথে (গ্রুপ)"
            textSize = 12f
            isAllCaps = false
            val lp = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            lp.setMargins(6, 0, 8, 0)
            layoutParams = lp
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
                refreshPeerButtons()
                updateReadyState()
            }
        }
        peerButtonsRow.addView(groupBtn)

        // যুক্ত শিক্ষকদের ১-টু-১ বাটন
        for ((id, name) in latestPeers) {
            val isSelected = (id == selectedId)
            val btn = Button(this).apply {
                text = "১-টু-১: $name"
                textSize = 12f
                isAllCaps = false
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(6, 0, 6, 0)
                layoutParams = lp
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
            val targetName = WalkieService.activePeers[tid]?.name ?: "শিক্ষক"
            pttButton.background = circleDrawable("#0369A1")
            pttButton.text = "১-টু-১ কথা\n($targetName)"
            statusText.text = "প্রাইভেট মোড: শুধু $targetName শুনবেন"
            statusText.setTextColor(Color.parseColor("#0369A1"))
        } else {
            pttButton.background = circleDrawable("#15803D")
            pttButton.text = "কথা বলতে\nচেপে ধরুন"
            statusText.text = "চ্যানেল ${WalkieService.currentChannelIndex + 1}-এ শুনছে..."
            statusText.setTextColor(Color.parseColor("#166534"))
        }
    }

    override fun onResume() {
        super.onResume()
        WalkieService.onSpeakerUpdate = { speakerName, isPrivate ->
            runOnUiThread {
                if (!WalkieService.isTalking) {
                    val label = if (isPrivate) " (প্রাইভেট)" else ""
                    statusText.text = "$speakerName কথা বলছেন...$label"
                    statusText.setTextColor(Color.parseColor(if (isPrivate) "#7C3AED" else "#0369A1"))
                }
            }
        }
        WalkieService.onPeersUpdate = { peers ->
            runOnUiThread {
                latestPeers = peers
                peerCountText.text = "যুক্ত শিক্ষক: ${peers.size} জন (নাম চেপে ১-টু-১ কথা বলুন)"
                refreshPeerButtons()
                if (!WalkieService.isTalking && WalkieService.targetPeerId == null) {
                    updateReadyState()
                }
            }
        }
        updateChannelUI()
        refreshPeerButtons()
    }

    override fun onPause() {
        super.onPause()
        WalkieService.onSpeakerUpdate = null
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

    @SuppressLint("MissingPermission")
    private fun startTalking() {
        if (WalkieService.isTalking) return
        WalkieService.isTalking = true
        val tid = WalkieService.targetPeerId
        val isPrivate = (tid != null)
        pttButton.background = circleDrawable("#B91C1C")
        pttButton.text = "কথা হচ্ছে...\nছেড়ে দিলে থামবে"
        statusText.text = if (isPrivate) "প্রাইভেট মাইক চালু..." else "সবার জন্য মাইক চালু..."
        statusText.setTextColor(Color.parseColor("#B91C1C"))

        val targetPort = WalkieService.currentPort
        thread(start = true) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var recorder: AudioRecord? = null
            var socket: DatagramSocket? = null
            try {
                val sr = WalkieService.SAMPLE_RATE
                val fs = WalkieService.FRAME_SIZE
                val hs = WalkieService.AUDIO_HEADER_SIZE
                val minBuf = AudioRecord.getMinBufferSize(
                    sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sr,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf, fs * 2)
                )
                socket = DatagramSocket().apply { broadcast = true }
                val fallback = WalkieService.getBroadcastAddress()
                val readBuf = ByteArray(fs)
                val packetBuf = ByteArray(hs + fs)
                packetBuf[0] = WalkieService.TYPE_AUDIO
                System.arraycopy(WalkieService.idBytes, 0, packetBuf, 1, 4)
                packetBuf[5] = if (isPrivate) 1 else 0

                recorder.startRecording()
                while (WalkieService.isTalking) {
                    val read = recorder.read(readBuf, 0, fs)
                    if (read > 0) {
                        System.arraycopy(readBuf, 0, packetBuf, hs, read)
                        val len = hs + read
                        if (isPrivate && tid != null) {
                            val peer = WalkieService.activePeers[tid]
                            if (peer != null) {
                                try {
                                    socket.send(DatagramPacket(packetBuf, len, peer.address, targetPort))
                                } catch (_: Exception) {}
                            }
                        } else if (WalkieService.activePeers.isNotEmpty()) {
                            for (peer in WalkieService.activePeers.values) {
                                try {
                                    socket.send(DatagramPacket(packetBuf, len, peer.address, targetPort))
                                } catch (_: Exception) {}
                            }
                        } else {
                            socket.send(DatagramPacket(packetBuf, len, fallback, targetPort))
                        }
                    }
                }
            } catch (_: Exception) {
                runOnUiThread {
                    statusText.text = "সমস্যা: Wi-Fi ও মাইক পারমিশন চেক করুন"
                }
            } finally {
                try {
                    recorder?.stop()
                    recorder?.release()
                    socket?.close()
                } catch (_: Exception) {}
            }
        }
    }

    private fun stopTalking() {
        if (!WalkieService.isTalking) return
        WalkieService.isTalking = false
        updateReadyState()
    }
}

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
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val REQ_PERMS = 101

    private var statusText: TextView? = null
    private var peerCountText: TextView? = null
    private var pttButton: Button? = null
    private var channelButtons: List<Button> = emptyList()

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // আগে কোনো ক্র্যাশ হয়ে থাকলে তার কারণ সেভ ও দেখানোর ব্যবস্থা
        val prefs = getSharedPreferences("crash_log", Context.MODE_PRIVATE)
        val lastError = prefs.getString("last_error", null)

        val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val msg = "${e.javaClass.simpleName}: ${e.message}\n${e.stackTrace.take(5).joinToString("\n")}"
                prefs.edit().putString("last_error", msg).commit()
            } catch (_: Exception) {}
            defaultHandler?.uncaughtException(t, e)
        }

        try {
            val root = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setBackgroundColor(Color.parseColor("#F4F6F5"))
                setPadding(48, 80, 48, 60)
            }

            val title = TextView(this).apply {
                text = "শিক্ষক আলাপন"
                textSize = 30f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#14532D"))
                gravity = Gravity.CENTER
            }
            root.addView(title)

            val subtitle = TextView(this).apply {
                text = "ব্যাকগ্রাউন্ড ওয়াকিটকি (v5)"
                textSize = 14f
                setTextColor(Color.parseColor("#4B5563"))
                gravity = Gravity.CENTER
                setPadding(0, 8, 0, 20)
            }
            root.addView(subtitle)

            if (!lastError.isNullOrEmpty()) {
                val errBox = TextView(this).apply {
                    text = "আগের সমস্যা:\n$lastError"
                    textSize = 11f
                    setTextColor(Color.parseColor("#991B1B"))
                    setBackgroundColor(Color.parseColor("#FEE2E2"))
                    setPadding(20, 16, 20, 16)
                }
                root.addView(errBox)
                prefs.edit().remove("last_error").apply()
            }

            peerCountText = TextView(this).apply {
                text = "এই চ্যানেলে যুক্ত অন্য ফোন: ${WalkieService.activePeers.size}টি"
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#0F766E"))
                gravity = Gravity.CENTER
                setPadding(0, 16, 0, 28)
            }
            root.addView(peerCountText)

            val channelRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                lp.setMargins(0, 0, 0, 40)
                layoutParams = lp
            }

            channelButtons = WalkieService.channels.mapIndexed { index, pair ->
                Button(this).apply {
                    text = pair.first
                    textSize = 12f
                    isAllCaps = false
                    setPadding(16, 20, 16, 20)
                    val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    lp.setMargins(8, 0, 8, 0)
                    layoutParams = lp
                    setOnClickListener {
                        WalkieService.instance?.switchChannel(index)
                        updateChannelUI()
                        statusText?.text = "চ্যানেল ${index + 1}-এ শুনছে..."
                        statusText?.setTextColor(Color.parseColor("#166534"))
                    }
                }
            }
            channelButtons.forEach { channelRow.addView(it) }
            root.addView(channelRow)

            statusText = TextView(this).apply {
                text = "শুনছে... (অ্যাপ থেকে বের হলেও কথা শোনা যাবে)"
                textSize = 15f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#166534"))
                gravity = Gravity.CENTER
                setPadding(16, 16, 16, 40)
            }
            root.addView(statusText)

            val spacer = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(1, 0, 1f)
            }
            root.addView(spacer)

            pttButton = Button(this).apply {
                text = "কথা বলতে\nচেপে ধরুন"
                textSize = 22f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                isAllCaps = false
                background = circleDrawable("#15803D")
                layoutParams = LinearLayout.LayoutParams(520, 520)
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
                setPadding(40, 20, 40, 20)
                setOnClickListener {
                    try {
                        stopService(Intent(this@MainActivity, WalkieService::class.java))
                    } catch (_: Exception) {}
                    finish()
                }
            }
            root.addView(stopAppBtn)

            setContentView(root)
            updateChannelUI()
            requestNeededPermissions()
            startWalkieService()

        } catch (e: Throwable) {
            showCrashScreen(e)
        }
    }

    private fun showCrashScreen(e: Throwable) {
        val scroll = ScrollView(this)
        val tv = TextView(this).apply {
            text = "এরর পাওয়া গেছে (স্ক্রিনশট পাঠাও):\n\n${e.javaClass.name}\n${e.message}\n\n${e.stackTrace.take(8).joinToString("\n")}"
            textSize = 13f
            setTextColor(Color.parseColor("#991B1B"))
            setPadding(40, 80, 40, 80)
        }
        scroll.addView(tv)
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        WalkieService.onStatusUpdate = { msg ->
            runOnUiThread {
                if (!WalkieService.isTalking) {
                    statusText?.text = msg
                    statusText?.setTextColor(Color.parseColor("#0369A1"))
                }
            }
        }
        WalkieService.onPeerCountUpdate = { count ->
            runOnUiThread {
                peerCountText?.text = "এই চ্যানেলে যুক্ত অন্য ফোন: ${count}টি"
            }
        }
        updateChannelUI()
    }

    override fun onPause() {
        super.onPause()
        WalkieService.onStatusUpdate = null
        WalkieService.onPeerCountUpdate = null
    }

    private fun startWalkieService() {
        try {
            val intent = Intent(this, WalkieService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(intent)
            } else {
                startService(intent)
            }
        } catch (e: Exception) {
            statusText?.text = "সার্ভিস চালু হয়নি: ${e.javaClass.simpleName}: ${e.message}"
            statusText?.setTextColor(Color.parseColor("#B91C1C"))
        }
    }

    private fun requestNeededPermissions() {
        try {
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
        } catch (_: Exception) {}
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
        pttButton?.background = circleDrawable("#B91C1C")
        pttButton?.text = "কথা হচ্ছে...\nছেড়ে দিলে থামবে"
        statusText?.text = "মাইক চালু — আপনি কথা বলছেন"
        statusText?.setTextColor(Color.parseColor("#B91C1C"))

        val targetPort = WalkieService.currentPort
        thread(start = true) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var recorder: AudioRecord? = null
            var socket: DatagramSocket? = null
            try {
                val sr = WalkieService.SAMPLE_RATE
                val fs = WalkieService.FRAME_SIZE
                val hs = WalkieService.HEADER_SIZE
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

                recorder.startRecording()
                while (WalkieService.isTalking) {
                    val read = recorder.read(readBuf, 0, fs)
                    if (read > 0) {
                        System.arraycopy(readBuf, 0, packetBuf, hs, read)
                        val len = hs + read
                        if (WalkieService.activePeers.isNotEmpty()) {
                            for (peer in WalkieService.activePeers.values) {
                                try {
                                    socket.send(DatagramPacket(packetBuf, len, peer.first, targetPort))
                                } catch (_: Exception) {}
                            }
                        } else {
                            socket.send(DatagramPacket(packetBuf, len, fallback, targetPort))
                        }
                    }
                }
            } catch (_: Exception) {
                runOnUiThread {
                    statusText?.text = "সমস্যা: Wi-Fi ও মাইক পারমিশন চেক করুন"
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
        pttButton?.background = circleDrawable("#15803D")
        pttButton?.text = "কথা বলতে\nচেপে ধরুন"
        statusText?.text = "চ্যানেল ${WalkieService.currentChannelIndex + 1}-এ শুনছে..."
        statusText?.setTextColor(Color.parseColor("#166534"))
    }
}

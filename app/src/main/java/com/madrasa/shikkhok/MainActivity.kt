package com.madrasa.shikkhok

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private val SAMPLE_RATE = 8000 // পরিষ্কার ভয়েস, কম ব্যান্ডউইথ ও ফাস্ট স্পিড
    private val FRAME_SIZE = 320   // ২০ms অডিও (১৬০ samples * ২ bytes)
    private val HEADER_SIZE = 5    // ১ byte type + ৪ bytes senderId
    private val TYPE_PING: Byte = 1
    private val TYPE_AUDIO: Byte = 2
    private val REQ_AUDIO = 101

    private val channels = listOf(
        "চ্যানেল ১\nসব শিক্ষক" to 50001,
        "চ্যানেল ২\nহিফজ/কিতাব" to 50002,
        "চ্যানেল ৩\nঅফিস" to 50003
    )
    private var currentPort = 50001
    private var currentChannelIndex = 0

    private val deviceId: Int = UUID.randomUUID().hashCode()
    private val idBytes: ByteArray = ByteBuffer.allocate(4).putInt(deviceId).array()

    // সক্রিয় শিক্ষকদের ফোনের IP তালিকা (Unicast দ্রুত পাঠানোর জন্য)
    private val activePeers = ConcurrentHashMap<Int, Pair<InetAddress, Long>>()

    @Volatile private var isRunning = true
    @Volatile private var isListening = false
    @Volatile private var isTalking = false

    private var listenSocket: DatagramSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    private lateinit var statusText: TextView
    private lateinit var peerCountText: TextView
    private lateinit var pttButton: Button
    private lateinit var channelButtons: List<Button>

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        multicastLock = wifiManager.createMulticastLock("ShikkhokAlaponLock").apply {
            setReferenceCounted(true)
            acquire()
        }
        val lockMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            WifiManager.WIFI_MODE_FULL_LOW_LATENCY
        } else {
            @Suppress("DEPRECATION")
            WifiManager.WIFI_MODE_FULL_HIGH_PERF
        }
        wifiLock = wifiManager.createWifiLock(lockMode, "ShikkhokWifiLock").apply {
            setReferenceCounted(true)
            acquire()
        }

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
            text = "মাদ্রাসা অফলাইন ওয়াকিটকি (ফাস্ট ভয়েস v2)"
            textSize = 14f
            setTextColor(Color.parseColor("#4B5563"))
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 20)
        }
        root.addView(subtitle)

        peerCountText = TextView(this).apply {
            text = "এই চ্যানেলে যুক্ত অন্য ফোন: ০টি"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#0F766E"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 28)
        }
        root.addView(peerCountText)

        // চ্যানেল বাটনসমূহ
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

        channelButtons = channels.mapIndexed { index, pair ->
            Button(this).apply {
                text = pair.first
                textSize = 12f
                isAllCaps = false
                setPadding(16, 20, 16, 20)
                val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                lp.setMargins(8, 0, 8, 0)
                layoutParams = lp
                setOnClickListener { switchChannel(index) }
            }
        }
        channelButtons.forEach { channelRow.addView(it) }
        root.addView(channelRow)

        statusText = TextView(this).apply {
            text = "শুনছে... (কথা বলতে নিচের বাটন চেপে ধরুন)"
            textSize = 16f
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

        // বড় Push-to-Talk বাটন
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
                            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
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

        val footer = TextView(this).apply {
            text = "একই Wi-Fi রাউটার বা হটস্পটে ইন্টারনেট ছাড়াই চলবে"
            textSize = 13f
            setTextColor(Color.parseColor("#6B7280"))
            gravity = Gravity.CENTER
        }
        root.addView(footer)

        setContentView(root)
        updateChannelUI()

        if (!hasAudioPermission()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_AUDIO)
        }
        startListening(currentPort)
        startDiscoveryLoop()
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
        channelButtons.forEachIndexed { index, button ->
            if (index == currentChannelIndex) {
                button.background = roundedDrawable("#15803D")
                button.setTextColor(Color.WHITE)
            } else {
                button.background = roundedDrawable("#D1FAE5")
                button.setTextColor(Color.parseColor("#14532D"))
            }
        }
    }

    private fun switchChannel(index: Int) {
        if (index == currentChannelIndex) return
        stopTalking()
        activePeers.clear()
        currentChannelIndex = index
        currentPort = channels[index].second
        updateChannelUI()
        peerCountText.text = "এই চ্যানেলে যুক্ত অন্য ফোন: ০টি"
        stopListening()
        startListening(currentPort)
        statusText.text = "চ্যানেল ${index + 1}-এ যুক্ত আছেন (শুনছে...)"
        statusText.setTextColor(Color.parseColor("#166534"))
    }

    private fun hasAudioPermission(): Boolean {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    private fun getBroadcastAddress(): InetAddress {
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val nif = interfaces.nextElement()
                if (nif.isLoopback || !nif.isUp) continue
                for (ia in nif.interfaceAddresses) {
                    val broadcast = ia.broadcast
                    if (broadcast != null) return broadcast
                }
            }
        } catch (_: Exception) {}
        return InetAddress.getByName("255.255.255.255")
    }

    // প্রতি ২ সেকেন্ডে একই চ্যানেলের অন্য ফোনগুলো খুঁজে বের করা
    private fun startDiscoveryLoop() {
        thread(start = true) {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply { broadcast = true }
                val pingBuf = ByteArray(HEADER_SIZE)
                pingBuf[0] = TYPE_PING
                System.arraycopy(idBytes, 0, pingBuf, 1, 4)

                while (isRunning) {
                    try {
                        val dest = getBroadcastAddress()
                        val pkt = DatagramPacket(pingBuf, pingBuf.size, dest, currentPort)
                        socket.send(pkt)
                    } catch (_: Exception) {}

                    val now = System.currentTimeMillis()
                    activePeers.entries.removeIf { now - it.value.second > 10000L }
                    val count = activePeers.size
                    runOnUiThread {
                        peerCountText.text = "এই চ্যানেলে যুক্ত অন্য ফোন: ${count}টি"
                    }
                    Thread.sleep(2000)
                }
            } catch (_: Exception) {
            } finally {
                try { socket?.close() } catch (_: Exception) {}
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startTalking() {
        if (isTalking) return
        isTalking = true
        pttButton.background = circleDrawable("#B91C1C")
        pttButton.text = "কথা হচ্ছে...\nছেড়ে দিলে থামবে"
        statusText.text = "মাইক চালু — আপনি কথা বলছেন"
        statusText.setTextColor(Color.parseColor("#B91C1C"))

        val targetPort = currentPort
        thread(start = true) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var recorder: AudioRecord? = null
            var socket: DatagramSocket? = null
            try {
                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    maxOf(minBuf, FRAME_SIZE * 2)
                )
                socket = DatagramSocket().apply { broadcast = true }
                val fallbackBroadcast = getBroadcastAddress()
                val readBuf = ByteArray(FRAME_SIZE)
                val packetBuf = ByteArray(HEADER_SIZE + FRAME_SIZE)
                packetBuf[0] = TYPE_AUDIO
                System.arraycopy(idBytes, 0, packetBuf, 1, 4)

                recorder.startRecording()
                while (isTalking) {
                    val read = recorder.read(readBuf, 0, FRAME_SIZE)
                    if (read > 0) {
                        System.arraycopy(readBuf, 0, packetBuf, HEADER_SIZE, read)
                        val len = HEADER_SIZE + read
                        if (activePeers.isNotEmpty()) {
                            // দ্রুত Unicast পাঠানো (কোনো আটকে যাওয়া ছাড়াই)
                            for (peer in activePeers.values) {
                                try {
                                    val pkt = DatagramPacket(packetBuf, len, peer.first, targetPort)
                                    socket.send(pkt)
                                } catch (_: Exception) {}
                            }
                        } else {
                            val pkt = DatagramPacket(packetBuf, len, fallbackBroadcast, targetPort)
                            socket.send(pkt)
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
        if (!isTalking) return
        isTalking = false
        pttButton.background = circleDrawable("#15803D")
        pttButton.text = "কথা বলতে\nচেপে ধরুন"
        statusText.text = "চ্যানেল ${currentChannelIndex + 1}-এ শুনছে..."
        statusText.setTextColor(Color.parseColor("#166534"))
    }

    private fun startListening(port: Int) {
        if (isListening) return
        isListening = true
        thread(start = true) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var track: AudioTrack? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                )
                val builder = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(minBuf, FRAME_SIZE * 2))
                    .setTransferMode(AudioTrack.MODE_STREAM)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                }
                track = builder.build()
                track.play()

                val socket = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    receiveBufferSize = 16384
                    bind(InetSocketAddress(port))
                }
                listenSocket = socket

                val recvBuf = ByteArray(1024)
                val packet = DatagramPacket(recvBuf, recvBuf.size)
                var lastShowTime = 0L

                while (isListening) {
                    socket.receive(packet)
                    if (packet.length >= HEADER_SIZE) {
                        val type = packet.data[0]
                        val senderId = ByteBuffer.wrap(packet.data, 1, 4).int
                        if (senderId == deviceId) continue

                        activePeers[senderId] = Pair(packet.address, System.currentTimeMillis())

                        if (type == TYPE_AUDIO && packet.length > HEADER_SIZE) {
                            track.write(packet.data, HEADER_SIZE, packet.length - HEADER_SIZE)
                            val now = System.currentTimeMillis()
                            if (now - lastShowTime > 400 && !isTalking) {
                                lastShowTime = now
                                runOnUiThread {
                                    statusText.text = "কেউ কথা বলছেন..."
                                    statusText.setTextColor(Color.parseColor("#0369A1"))
                                }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
            } finally {
                try {
                    track?.stop()
                    track?.release()
                } catch (_: Exception) {}
                isListening = false
            }
        }
    }

    private fun stopListening() {
        isListening = false
        try {
            listenSocket?.close()
        } catch (_: Exception) {}
        listenSocket = null
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        stopTalking()
        stopListening()
        if (multicastLock?.isHeld == true) multicastLock?.release()
        if (wifiLock?.isHeld == true) wifiLock?.release()
    }
}

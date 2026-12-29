package com.madrasa.shikkhok

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

data class PeerInfo(val address: InetAddress, val name: String, val lastSeen: Long)

class WalkieService : Service() {

    companion object {
        const val SAMPLE_RATE = 8000
        const val FRAME_SIZE = 320
        const val AUDIO_HEADER_SIZE = 6 // 1 byte type + 4 bytes senderId + 1 byte isPrivate
        const val PING_HEADER_SIZE = 5  // 1 byte type + 4 bytes senderId
        const val TYPE_PING: Byte = 1
        const val TYPE_AUDIO: Byte = 2
        const val ACTION_STOP = "com.madrasa.shikkhok.ACTION_STOP"
        const val NOTIF_CHANNEL_ID = "shikkhok_alapon_pro"
        const val NOTIF_ID = 1001
        const val PREFS_NAME = "shikkhok_prefs"
        const val KEY_NAME = "teacher_name"

        val channels = listOf(
            "চ্যানেল ১\nসব শিক্ষক" to 50001,
            "চ্যানেল ২\nহিফজ/কিতাব" to 50002,
            "চ্যানেল ৩\nঅফিস" to 50003
        )

        val myDeviceId: Int = UUID.randomUUID().hashCode()
        val idBytes: ByteArray = ByteBuffer.allocate(4).putInt(myDeviceId).array()
        val activePeers = ConcurrentHashMap<Int, PeerInfo>()

        @Volatile var myTeacherName = "শিক্ষক"
        @Volatile var currentChannelIndex = 0
        @Volatile var currentPort = 50001
        @Volatile var targetPeerId: Int? = null // null = গ্রুপ, নির্দিষ্ট ID = ১-টু-১ প্রাইভেট
        @Volatile var isTalking = false
        @Volatile var instance: WalkieService? = null

        var onSpeakerUpdate: ((String, Boolean) -> Unit)? = null
        var onPeersUpdate: ((List<Pair<Int, String>>) -> Unit)? = null

        fun getBroadcastAddress(): InetAddress {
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
    }

    @Volatile private var isRunning = false
    @Volatile private var isListening = false
    private var listenSocket: DatagramSocket? = null
    private var multicastLock: WifiManager.MulticastLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        myTeacherName = prefs.getString(KEY_NAME, "শিক্ষক") ?: "শিক্ষক"
        createNotificationChannel()
        acquireLocks()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val notification = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (_: Exception) {}

        if (!isRunning) {
            isRunning = true
            startListening(currentPort)
            startDiscoveryLoop()
        }
        return START_STICKY
    }

    fun switchChannel(index: Int) {
        if (index == currentChannelIndex) return
        activePeers.clear()
        targetPeerId = null
        currentChannelIndex = index
        currentPort = channels[index].second
        onPeersUpdate?.invoke(emptyList())
        stopListening()
        startListening(currentPort)
        updateNotification()
    }

    private fun acquireLocks() {
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            multicastLock = wm.createMulticastLock("ShikkhokAlaponLock").apply {
                setReferenceCounted(true)
                acquire()
            }
        } catch (_: Exception) {}

        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "ShikkhokWifiLock").apply {
                setReferenceCounted(true)
                acquire()
            }
        } catch (_: Exception) {}

        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ShikkhokAlapon::CpuLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {}
    }

    private fun createNotificationChannel() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(
                    NotificationChannel(
                        NOTIF_CHANNEL_ID,
                        "শিক্ষক আলাপন ব্যাকগ্রাউন্ড সেবা",
                        NotificationManager.IMPORTANCE_LOW
                    )
                )
            }
        } catch (_: Exception) {}
    }

    private fun buildNotification(): Notification {
        val openPending = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stopPending = PendingIntent.getService(
            this, 1,
            Intent(this, WalkieService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, NOTIF_CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setContentTitle("শিক্ষক আলাপন চালু আছে ($myTeacherName)")
            .setContentText("চ্যানেল ${currentChannelIndex + 1} — ব্যাকগ্রাউন্ডে শুনছে...")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openPending)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel,
                    "বন্ধ করুন",
                    stopPending
                ).build()
            )
            .build()
    }

    fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification())
        } catch (_: Exception) {}
    }

    private fun startDiscoveryLoop() {
        thread(start = true) {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket().apply { broadcast = true }
                while (isRunning) {
                    try {
                        val nameBytes = myTeacherName.toByteArray(Charsets.UTF_8).take(60).toByteArray()
                        val pingBuf = ByteArray(PING_HEADER_SIZE + nameBytes.size)
                        pingBuf[0] = TYPE_PING
                        System.arraycopy(idBytes, 0, pingBuf, 1, 4)
                        System.arraycopy(nameBytes, 0, pingBuf, PING_HEADER_SIZE, nameBytes.size)

                        val dest = getBroadcastAddress()
                        socket.send(DatagramPacket(pingBuf, pingBuf.size, dest, currentPort))
                    } catch (_: Exception) {}

                    val now = System.currentTimeMillis()
                    activePeers.entries.removeIf { now - it.value.lastSeen > 10000L }
                    if (targetPeerId != null && !activePeers.containsKey(targetPeerId)) {
                        targetPeerId = null
                    }
                    val list = activePeers.entries
                        .sortedBy { it.value.name }
                        .map { it.key to it.value.name }
                    onPeersUpdate?.invoke(list)

                    Thread.sleep(2000)
                }
            } catch (_: Exception) {
            } finally {
                try { socket?.close() } catch (_: Exception) {}
            }
        }
    }

    private fun startListening(port: Int) {
        if (isListening) return
        isListening = true
        thread(start = true) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            var track: AudioTrack? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                val builder = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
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
                    if (packet.length >= PING_HEADER_SIZE) {
                        val type = packet.data[0]
                        val senderId = ByteBuffer.wrap(packet.data, 1, 4).int
                        if (senderId == myDeviceId) continue

                        val now = System.currentTimeMillis()
                        if (type == TYPE_PING) {
                            val nameLen = packet.length - PING_HEADER_SIZE
                            val name = if (nameLen > 0) {
                                String(packet.data, PING_HEADER_SIZE, nameLen, Charsets.UTF_8).trim()
                            } else "শিক্ষক"
                            activePeers[senderId] = PeerInfo(packet.address, name.ifEmpty { "শিক্ষক" }, now)
                        } else if (type == TYPE_AUDIO && packet.length > AUDIO_HEADER_SIZE) {
                            val isPrivate = packet.data[5].toInt() == 1
                            val existing = activePeers[senderId]
                            val speakerName = existing?.name ?: "একজন শিক্ষক"
                            activePeers[senderId] = PeerInfo(packet.address, speakerName, now)

                            track.write(packet.data, AUDIO_HEADER_SIZE, packet.length - AUDIO_HEADER_SIZE)
                            if (now - lastShowTime > 350 && !isTalking) {
                                lastShowTime = now
                                onSpeakerUpdate?.invoke(speakerName, isPrivate)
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
        try { listenSocket?.close() } catch (_: Exception) {}
        listenSocket = null
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        stopListening()
        if (multicastLock?.isHeld == true) multicastLock?.release()
        if (wifiLock?.isHeld == true) wifiLock?.release()
        if (wakeLock?.isHeld == true) wakeLock?.release()
        if (instance === this) instance = null
    }
}

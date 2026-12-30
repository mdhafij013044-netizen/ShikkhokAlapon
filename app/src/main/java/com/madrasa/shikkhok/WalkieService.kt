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
import android.media.MediaPlayer
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import kotlin.concurrent.thread

class WalkieService : Service() {

    companion object {
        const val DB_URL = "https://shikkhok-alapon-default-rtdb.asia-southeast1.firebasedatabase.app"

        const val ACTION_STOP = "com.madrasa.shikkhok.ACTION_STOP"
        const val NOTIF_CHANNEL_ID = "shikkhok_alapon_online_fb"
        const val NOTIF_ID = 1001
        const val PREFS_NAME = "shikkhok_prefs"
        const val KEY_NAME = "teacher_name"
        const val KEY_ID = "teacher_peer_id"

        val channels = listOf(
            "চ্যানেল ১\nসব শিক্ষক" to "all_teachers",
            "চ্যানেল ২\nহিফজ/কিতাব" to "hifz_kitab",
            "চ্যানেল ৩\nঅফিস" to "office"
        )

        @Volatile var myPeerId: String = ""
        @Volatile var myTeacherName: String = "শিক্ষক"
        @Volatile var currentChannelIndex = 0
        @Volatile var targetPeerId: String? = null // null = সবার সাথে (গ্রুপ)
        @Volatile var isTalking = false
        @Volatile var activePeers: List<Pair<String, String>> = emptyList()
        @Volatile var lastStatus = "অনলাইনে যুক্ত হচ্ছে..."
        @Volatile var instance: WalkieService? = null

        var onStatusUpdate: ((String, String) -> Unit)? = null // (text, colorHex)
        var onPeersUpdate: ((List<Pair<String, String>>) -> Unit)? = null
    }

    @Volatile private var isRunning = false
    @Volatile private var lastPlayedMsgId: String? = null
    @Volatile private var initializedChannelKey: String? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var mediaPlayer: MediaPlayer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        val prefs = getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        myTeacherName = prefs.getString(KEY_NAME, "শিক্ষক") ?: "শিক্ষক"
        var savedId = prefs.getString(KEY_ID, null)
        if (savedId.isNullOrEmpty()) {
            savedId = "t_" + UUID.randomUUID().toString().replace("-", "").take(10)
            prefs.edit().putString(KEY_ID, savedId).apply()
        }
        myPeerId = savedId

        createNotificationChannel()
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ShikkhokAlapon::FbLock").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {}
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val notif = buildNotification()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (_: Exception) {}

        if (!isRunning) {
            isRunning = true
            startPollingLoop()
            startPresenceLoop()
        }
        return START_STICKY
    }

    fun switchChannel(index: Int) {
        if (index == currentChannelIndex) return
        currentChannelIndex = index
        targetPeerId = null
        initializedChannelKey = null
        lastPlayedMsgId = null
        activePeers = emptyList()
        onPeersUpdate?.invoke(emptyList())
        updateNotification()
        updateStatus("চ্যানেল ${index + 1}-এ যুক্ত হচ্ছে...", "#166534")
    }

    private fun updateStatus(msg: String, colorHex: String) {
        lastStatus = msg
        onStatusUpdate?.invoke(msg, colorHex)
    }

    private fun httpGet(path: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$DB_URL/$path").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7000
                readTimeout = 7000
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else {
                if (conn.responseCode == 401 || conn.responseCode == 403) {
                    updateStatus("Firebase অনুমতি নেই (${conn.responseCode}) — Rules চেক করুন", "#B91C1C")
                }
                null
            }
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpPut(path: String, jsonBody: String): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL("$DB_URL/$path").openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                doOutput = true
                connectTimeout = 10000
                readTimeout = 10000
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
            conn.outputStream.use { it.write(jsonBody.toByteArray(Charsets.UTF_8)) }
            val code = conn.responseCode
            if (code in 200..299) {
                true
            } else {
                if (code == 401 || code == 403) {
                    updateStatus("Firebase অনুমতি নেই ($code) — Rules চেক করুন", "#B91C1C")
                }
                false
            }
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    // অনলাইনে থাকা শিক্ষকদের তালিকা আপডেট করা
    private fun startPresenceLoop() {
        thread(start = true) {
            while (isRunning) {
                try {
                    val chKey = channels[currentChannelIndex].second
                    val now = System.currentTimeMillis()
                    val meJson = JSONObject().apply {
                        put("name", myTeacherName)
                        put("ts", now)
                    }.toString()
                    httpPut("channels/$chKey/peers/$myPeerId.json", meJson)

                    val raw = httpGet("channels/$chKey/peers.json")
                    if (raw != null && raw != "null") {
                        val obj = JSONObject(raw)
                        val list = mutableListOf<Pair<String, String>>()
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            if (k == myPeerId) continue
                            val item = obj.optJSONObject(k) ?: continue
                            val ts = item.optLong("ts", 0L)
                            if (now - ts < 25000L) {
                                list.add(k to item.optString("name", "শিক্ষক"))
                            }
                        }
                        list.sortBy { it.second }
                        activePeers = list
                        if (targetPeerId != null && list.none { it.first == targetPeerId }) {
                            targetPeerId = null
                        }
                        onPeersUpdate?.invoke(list)
                    }
                } catch (_: Exception) {}

                try { Thread.sleep(5000) } catch (_: Exception) {}
            }
        }
    }

    // প্রতি ১.২ সেকেন্ডে মাত্র ১০০ বাইটের meta.json চেক করা (অত্যন্ত কম এমবি খরচ!)
    private fun startPollingLoop() {
        thread(start = true) {
            while (isRunning) {
                try {
                    val chKey = channels[currentChannelIndex].second
                    val metaRaw = httpGet("channels/$chKey/meta.json")
                    if (metaRaw != null) {
                        if (initializedChannelKey != chKey) {
                            // প্রথমবার ঢুকলে পুরনো ভয়েস না বাজিয়ে শুধু আইডি সেভ করে রাখবে
                            initializedChannelKey = chKey
                            if (metaRaw != "null") {
                                lastPlayedMsgId = JSONObject(metaRaw).optString("id", "")
                            }
                            updateStatus("অনলাইনে যুক্ত আছেন (চ্যানেল ${currentChannelIndex + 1})", "#166534")
                        } else if (metaRaw != "null") {
                            val meta = JSONObject(metaRaw)
                            val msgId = meta.optString("id", "")
                            val senderId = meta.optString("senderId", "")
                            val senderName = meta.optString("senderName", "একজন শিক্ষক")
                            val targetId = meta.optString("targetId", "all")

                            if (msgId.isNotEmpty() && msgId != lastPlayedMsgId) {
                                lastPlayedMsgId = msgId
                                val forMe = (targetId == "all" || targetId == myPeerId)
                                if (senderId != myPeerId && forMe) {
                                    val isPrivate = (targetId == myPeerId)
                                    val audioRaw = httpGet("channels/$chKey/audio.json")
                                    if (audioRaw != null && audioRaw != "null") {
                                        val b64 = JSONObject(audioRaw).optString("data", "")
                                        if (b64.isNotEmpty()) {
                                            playVoiceBase64(b64, senderName, isPrivate)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}

                try { Thread.sleep(1200) } catch (_: Exception) {}
            }
        }
    }

    private fun playVoiceBase64(b64: String, senderName: String, isPrivate: Boolean) {
        try {
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            val tempFile = File(cacheDir, "incoming_voice.m4a")
            FileOutputStream(tempFile).use { it.write(bytes) }

            val label = if (isPrivate) " (প্রাইভেট)" else ""
            updateStatus("$senderName কথা বলছেন...$label", if (isPrivate) "#7C3AED" else "#0369A1")

            mediaPlayer?.release()
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA) // মেইন লাউডস্পিকারে জোরে শোনাবে
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(tempFile.absolutePath)
                setOnCompletionListener {
                    it.release()
                    if (mediaPlayer === it) mediaPlayer = null
                    if (!isTalking) {
                        updateStatus("অনলাইনে শুনছে (চ্যানেল ${currentChannelIndex + 1})", "#166534")
                    }
                }
                prepare()
                start()
            }
        } catch (_: Exception) {}
    }

    fun sendVoiceFile(file: File, targetId: String?) {
        thread(start = true) {
            try {
                if (!file.exists() || file.length() < 400) {
                    updateStatus("কথা খুব ছোট হয়েছে, একটু চেপে ধরে বলুন", "#B45309")
                    return@thread
                }
                updateStatus("ভয়েস পাঠানো হচ্ছে...", "#0369A1")
                val bytes = file.readBytes()
                val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                val chKey = channels[currentChannelIndex].second
                val msgId = "m_${System.currentTimeMillis()}_${myPeerId.take(4)}"

                val audioJson = JSONObject().apply {
                    put("id", msgId)
                    put("data", b64)
                }.toString()

                val okAudio = httpPut("channels/$chKey/audio.json", audioJson)
                if (!okAudio) {
                    updateStatus("পাঠানো যায়নি — ইন্টারনেট চেক করুন", "#B91C1C")
                    return@thread
                }

                lastPlayedMsgId = msgId
                val metaJson = JSONObject().apply {
                    put("id", msgId)
                    put("senderId", myPeerId)
                    put("senderName", myTeacherName)
                    put("targetId", targetId ?: "all")
                    put("ts", System.currentTimeMillis())
                }.toString()

                val okMeta = httpPut("channels/$chKey/meta.json", metaJson)
                if (okMeta) {
                    val label = if (targetId != null) "প্রাইভেটে পাঠানো হয়েছে ✓" else "সবার কাছে পাঠানো হয়েছে ✓"
                    updateStatus(label, "#166534")
                } else {
                    updateStatus("পাঠানো যায়নি — ইন্টারনেট চেক করুন", "#B91C1C")
                }
            } catch (_: Exception) {
                updateStatus("পাঠাতে সমস্যা হয়েছে", "#B91C1C")
            } finally {
                try { file.delete() } catch (_: Exception) {}
            }
        }
    }

    private fun createNotificationChannel() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val nm = getSystemService(NotificationManager::class.java)
                nm.createNotificationChannel(
                    NotificationChannel(
                        NOTIF_CHANNEL_ID,
                        "শিক্ষক আলাপন অনলাইন সেবা",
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
            .setContentTitle("শিক্ষক আলাপন (অনলাইন) চালু আছে")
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

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        try { mediaPlayer?.release() } catch (_: Exception) {}
        if (wakeLock?.isHeld == true) wakeLock?.release()
        if (instance === this) instance = null
    }
}

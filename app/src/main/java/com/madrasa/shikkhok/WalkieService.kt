package com.madrasa.shikkhok

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import io.agora.rtc2.ChannelMediaOptions
import io.agora.rtc2.Constants
import io.agora.rtc2.IRtcEngineEventHandler
import io.agora.rtc2.RtcEngine
import io.agora.rtc2.RtcEngineConfig
import java.util.Collections

class WalkieService : Service() {

    companion object {
        const val AGORA_APP_ID = "17f05026d8454e09b85c76c8ebaf6459"

        const val ACTION_STOP = "com.madrasa.shikkhok.ACTION_STOP"
        const val NOTIF_CHANNEL_ID = "shikkhok_alapon_online"
        const val NOTIF_ID = 1001

        val channels = listOf(
            "চ্যানেল ১\nসব শিক্ষক" to "madrasa_all_teachers",
            "চ্যানেল ২\nহিফজ/কিতাব" to "madrasa_hifz_kitab",
            "চ্যানেল ৩\nঅফিস" to "madrasa_office"
        )

        val onlineUsers: MutableSet<Int> = Collections.synchronizedSet(mutableSetOf())

        @Volatile var currentChannelIndex = 0
        @Volatile var isTalking = false
        @Volatile var lastStatus = "অনলাইনে যুক্ত হচ্ছে..."
        @Volatile var instance: WalkieService? = null

        var onStatusUpdate: ((String) -> Unit)? = null
        var onPeerCountUpdate: ((Int) -> Unit)? = null
    }

    private var rtcEngine: RtcEngine? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val rtcEventHandler = object : IRtcEngineEventHandler() {
        override fun onJoinChannelSuccess(channel: String?, uid: Int, elapsed: Int) {
            lastStatus = "অনলাইনে যুক্ত আছেন (চ্যানেল ${currentChannelIndex + 1})"
            onStatusUpdate?.invoke(lastStatus)
            onPeerCountUpdate?.invoke(onlineUsers.size)
        }

        override fun onUserJoined(uid: Int, elapsed: Int) {
            onlineUsers.add(uid)
            onPeerCountUpdate?.invoke(onlineUsers.size)
        }

        override fun onUserOffline(uid: Int, reason: Int) {
            onlineUsers.remove(uid)
            onPeerCountUpdate?.invoke(onlineUsers.size)
        }

        override fun onError(err: Int) {
            lastStatus = "সংযোগ এরর কোড: $err (ইন্টারনেট বা App ID দেখুন)"
            onStatusUpdate?.invoke(lastStatus)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        createNotificationChannel()
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ShikkhokAlapon::OnlineLock").apply {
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

        if (rtcEngine == null) {
            initAgoraAndJoin(channels[currentChannelIndex].second)
        }
        return START_STICKY
    }

    private fun initAgoraAndJoin(channelName: String) {
        try {
            val config = RtcEngineConfig().apply {
                mContext = applicationContext
                mAppId = AGORA_APP_ID.trim()
                mEventHandler = rtcEventHandler
            }
            rtcEngine = RtcEngine.create(config)
            rtcEngine?.setChannelProfile(Constants.CHANNEL_PROFILE_COMMUNICATION)
            rtcEngine?.enableAudio()
            rtcEngine?.setDefaultAudioRoutetoSpeakerphone(true)
            rtcEngine?.setEnableSpeakerphone(true)
            rtcEngine?.muteLocalAudioStream(true)

            joinChannel(channelName)
        } catch (e: Exception) {
            lastStatus = "সমস্যা: ${e.javaClass.simpleName}"
            onStatusUpdate?.invoke(lastStatus)
        }
    }

    private fun joinChannel(channelName: String) {
        onlineUsers.clear()
        onPeerCountUpdate?.invoke(0)
        val options = ChannelMediaOptions().apply {
            clientRoleType = Constants.CLIENT_ROLE_BROADCASTER
            channelProfile = Constants.CHANNEL_PROFILE_COMMUNICATION
            publishMicrophoneTrack = true
            autoSubscribeAudio = true
        }
        rtcEngine?.joinChannel(null, channelName, 0, options)
        rtcEngine?.muteLocalAudioStream(!isTalking)
        rtcEngine?.setEnableSpeakerphone(true)
    }

    fun setTalking(talking: Boolean) {
        isTalking = talking
        rtcEngine?.muteLocalAudioStream(!talking)
        rtcEngine?.setEnableSpeakerphone(true)
    }

    fun switchChannel(index: Int) {
        if (index == currentChannelIndex) return
        currentChannelIndex = index
        setTalking(false)
        rtcEngine?.leaveChannel()
        joinChannel(channels[index].second)
        updateNotification()
        lastStatus = "চ্যানেল ${index + 1}-এ যুক্ত হচ্ছে..."
        onStatusUpdate?.invoke(lastStatus)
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

    private fun updateNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, buildNotification())
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            rtcEngine?.leaveChannel()
            RtcEngine.destroy()
            rtcEngine = null
        } catch (_: Exception) {}
        if (wakeLock?.isHeld == true) wakeLock?.release()
        if (instance === this) instance = null
    }
}

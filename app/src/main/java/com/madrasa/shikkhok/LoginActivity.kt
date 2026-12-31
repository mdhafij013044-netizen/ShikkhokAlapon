package com.madrasa.shikkhok

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

class LoginActivity : Activity() {

    private var isSignupMode = true
    private lateinit var nameInput: EditText
    private lateinit var phoneInput: EditText
    private lateinit var pinInput: EditText
    private lateinit var submitBtn: Button
    private lateinit var toggleBtn: Button
    private lateinit var msgText: TextView

    companion object {
        fun normalizePhone(raw: String): String {
            val digits = raw.replace(Regex("[^0-9]"), "")
            return when {
                digits.startsWith("880") && digits.length >= 13 -> "0" + digits.substring(3)
                digits.length == 10 && digits.startsWith("1") -> "0$digits"
                else -> digits
            }
        }

        fun hashPin(phone: String, pin: String): String {
            val md = MessageDigest.getInstance("SHA-256")
            val digest = md.digest("$phone:$pin".toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#F4F6F5"))
            setPadding(56, 120, 56, 60)
        }

        val title = TextView(this).apply {
            text = "শিক্ষক আলাপন"
            textSize = 32f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#14532D"))
            gravity = Gravity.CENTER
        }
        root.addView(title)

        val sub = TextView(this).apply {
            text = "মোবাইল নম্বর ও ৪ সংখ্যার পিন দিয়ে প্রবেশ করুন"
            textSize = 14f
            setTextColor(Color.parseColor("#4B5563"))
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 56)
        }
        root.addView(sub)

        nameInput = EditText(this).apply {
            hint = "আপনার নাম (যেমন: মাওলানা আব্দুল্লাহ)"
            textSize = 15f
            background = inputBg()
            setPadding(36, 32, 36, 32)
            layoutParams = fieldLp()
        }
        root.addView(nameInput)

        phoneInput = EditText(this).apply {
            hint = "মোবাইল নম্বর (যেমন: 017XXXXXXXX)"
            textSize = 15f
            inputType = InputType.TYPE_CLASS_PHONE
            background = inputBg()
            setPadding(36, 32, 36, 32)
            layoutParams = fieldLp()
        }
        root.addView(phoneInput)

        pinInput = EditText(this).apply {
            hint = "৪ সংখ্যার পিন (যেমন: 1234)"
            textSize = 15f
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            background = inputBg()
            setPadding(36, 32, 36, 32)
            layoutParams = fieldLp()
        }
        root.addView(pinInput)

        msgText = TextView(this).apply {
            text = ""
            textSize = 13f
            setTextColor(Color.parseColor("#B91C1C"))
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 24)
        }
        root.addView(msgText)

        submitBtn = Button(this).apply {
            text = "নতুন অ্যাকাউন্ট খুলুন (সাইনআপ)"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg("#15803D")
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 132
            )
            setOnClickListener { handleSubmit() }
        }
        root.addView(submitBtn)

        toggleBtn = Button(this).apply {
            text = "আগে থেকে অ্যাকাউন্ট আছে? লগইন করুন"
            textSize = 13f
            isAllCaps = false
            setTextColor(Color.parseColor("#0F766E"))
            background = null
            setPadding(0, 32, 0, 16)
            setOnClickListener {
                isSignupMode = !isSignupMode
                updateModeUI()
            }
        }
        root.addView(toggleBtn)

        setContentView(root)
        updateModeUI()
    }

    private fun updateModeUI() {
        msgText.text = ""
        if (isSignupMode) {
            nameInput.visibility = View.VISIBLE
            submitBtn.text = "নতুন অ্যাকাউন্ট খুলুন (সাইনআপ)"
            toggleBtn.text = "আগে থেকে অ্যাকাউন্ট আছে? লগইন করুন"
        } else {
            nameInput.visibility = View.GONE
            submitBtn.text = "লগইন করুন"
            toggleBtn.text = "নতুন ব্যবহারকারী? সাইনআপ করুন"
        }
    }

    private fun fieldLp() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { setMargins(0, 0, 0, 28) }

    private fun inputBg() = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 20f
        setColor(Color.WHITE)
        setStroke(2, Color.parseColor("#D1D5DB"))
    }

    private fun roundedBg(color: String) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 24f
        setColor(Color.parseColor(color))
    }

    private fun handleSubmit() {
        val rawPhone = phoneInput.text.toString().trim()
        val phone = normalizePhone(rawPhone)
        val pin = pinInput.text.toString().trim()
        val name = nameInput.text.toString().trim()

        if (phone.length < 10) {
            msgText.text = "সঠিক মোবাইল নম্বর লিখুন"
            return
        }
        if (pin.length < 4) {
            msgText.text = "কমপক্ষে ৪ সংখ্যার পিন দিন"
            return
        }
        if (isSignupMode && name.isEmpty()) {
            msgText.text = "আপনার নাম লিখুন"
            return
        }

        msgText.setTextColor(Color.parseColor("#0369A1"))
        msgText.text = "অপেক্ষা করুন..."
        submitBtn.isEnabled = false

        thread(start = true) {
            try {
                val url = "${WalkieService.DB_URL}/users/$phone.json"
                val existingRaw = httpGet(url)
                val pinHash = hashPin(phone, pin)

                if (isSignupMode) {
                    if (existingRaw != null && existingRaw != "null") {
                        runOnUiThread {
                            submitBtn.isEnabled = true
                            msgText.setTextColor(Color.parseColor("#B91C1C"))
                            msgText.text = "এই নম্বরে আগেই অ্যাকাউন্ট আছে! লগইন করুন।"
                        }
                        return@thread
                    }
                    val body = JSONObject().apply {
                        put("phone", phone)
                        put("name", name)
                        put("pinHash", pinHash)
                        put("ts", System.currentTimeMillis())
                    }.toString()
                    val ok = httpPut(url, body)
                    if (ok) {
                        saveSessionAndOpen(phone, name)
                    } else {
                        showErr("সাইনআপ হয়নি — ইন্টারনেট চেক করুন")
                    }
                } else {
                    if (existingRaw == null || existingRaw == "null") {
                        showErr("এই নম্বরে কোনো অ্যাকাউন্ট পাওয়া যায়নি")
                        return@thread
                    }
                    val obj = JSONObject(existingRaw)
                    if (obj.optString("pinHash") != pinHash) {
                        showErr("ভুল পিন! আবার চেষ্টা করুন")
                        return@thread
                    }
                    val savedName = obj.optString("name", "শিক্ষক")
                    saveSessionAndOpen(phone, savedName)
                }
            } catch (_: Exception) {
                showErr("ইন্টারনেট সংযোগে সমস্যা হয়েছে")
            }
        }
    }

    private fun saveSessionAndOpen(phone: String, name: String) {
        getSharedPreferences(WalkieService.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean("is_logged_in", true)
            .putString(WalkieService.KEY_ID, phone)
            .putString(WalkieService.KEY_NAME, name)
            .apply()
        WalkieService.myPeerId = phone
        WalkieService.myTeacherName = name
        runOnUiThread {
            startActivity(Intent(this, MainActivity::class.java))
            finish()
        }
    }

    private fun showErr(msg: String) {
        runOnUiThread {
            submitBtn.isEnabled = true
            msgText.setTextColor(Color.parseColor("#B91C1C"))
            msgText.text = msg
        }
    }

    private fun httpGet(urlStr: String): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8000
                readTimeout = 8000
            }
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            } else null
        } finally {
            conn?.disconnect()
        }
    }

    private fun httpPut(urlStr: String, body: String): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                doOutput = true
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            }
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            conn.responseCode in 200..299
        } finally {
            conn?.disconnect()
        }
    }
}

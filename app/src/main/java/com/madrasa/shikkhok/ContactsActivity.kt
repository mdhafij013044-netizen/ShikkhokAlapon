package com.madrasa.shikkhok

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.ContactsContract
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class ContactsActivity : Activity() {

    private val REQ_CONTACTS = 201
    private lateinit var infoText: TextView
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F4F6F5"))
            setPadding(36, 56, 36, 36)
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, 16)
        }
        val backBtn = Button(this).apply {
            text = "← ফিরে যান"
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.parseColor("#14532D"))
            background = roundedBg("#D1FAE5")
            setPadding(24, 12, 24, 12)
            setOnClickListener { finish() }
        }
        val title = TextView(this).apply {
            text = "কন্টাক্ট ও আমন্ত্রণ"
            textSize = 20f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#14532D"))
            setPadding(24, 0, 0, 0)
        }
        header.addView(backBtn)
        header.addView(title)
        root.addView(header)

        infoText = TextView(this).apply {
            text = "কন্টাক্ট চেক করা হচ্ছে..."
            textSize = 13f
            setTextColor(Color.parseColor("#0F766E"))
            setPadding(0, 4, 0, 20)
        }
        root.addView(infoText)

        val scroll = ScrollView(this)
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listContainer)
        root.addView(scroll)

        setContentView(root)

        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) {
            loadAndMatchContacts()
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), REQ_CONTACTS)
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int, permissions: Array<out String>, grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_CONTACTS && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            loadAndMatchContacts()
        } else {
            infoText.text = "কন্টাক্ট দেখার অনুমতি দেওয়া হয়নি।"
        }
    }

    private fun loadAndMatchContacts() {
        thread(start = true) {
            val registered = mutableMapOf<String, String>()
            try {
                val conn = (URL("${WalkieService.DB_URL}/users.json").openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8000
                    readTimeout = 8000
                }
                if (conn.responseCode in 200..299) {
                    val raw = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    if (raw != "null") {
                        val obj = JSONObject(raw)
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            val user = obj.optJSONObject(k)
                            val nm = user?.optString("name", "শিক্ষক") ?: "শিক্ষক"
                            registered[k] = nm
                        }
                    }
                }
                conn.disconnect()
            } catch (_: Exception) {}

            val myPhone = WalkieService.myPeerId
            val phoneContacts = linkedMapOf<String, String>()
            try {
                val cursor = contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(
                        ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                        ContactsContract.CommonDataKinds.Phone.NUMBER
                    ),
                    null, null,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
                )
                cursor?.use {
                    val nameIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                    val numIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (it.moveToNext()) {
                        val name = if (nameIdx >= 0) it.getString(nameIdx) ?: "অজানা" else "অজানা"
                        val num = if (numIdx >= 0) it.getString(numIdx) ?: "" else ""
                        val norm = LoginActivity.normalizePhone(num)
                        if (norm.length >= 10 && norm != myPhone && !phoneContacts.containsKey(norm)) {
                            phoneContacts[norm] = name
                        }
                    }
                }
            } catch (_: Exception) {}

            val onApp = mutableListOf<Triple<String, String, String>>() // phone, contactName, appName
            val notOnApp = mutableListOf<Pair<String, String>>()      // phone, contactName

            for ((phone, cname) in phoneContacts) {
                val appName = registered[phone]
                if (appName != null) {
                    onApp.add(Triple(phone, cname, appName))
                } else {
                    notOnApp.add(phone to cname)
                }
            }

            runOnUiThread {
                infoText.text = "মোট অ্যাকাউন্ট পাওয়া গেছে: ${onApp.size} জন | আমন্ত্রণযোগ্য: ${notOnApp.size} জন"
                listContainer.removeAllViews()

                if (onApp.isNotEmpty()) {
                    addSectionHeader("✓ শিক্ষক আলাপন-এ যুক্ত আছেন (${onApp.size})", "#15803D")
                    for ((phone, cname, appName) in onApp) {
                        addRow(cname, "$appName • $phone", "কথা বলুন", "#15803D") {
                            WalkieService.targetPeerId = phone
                            finish()
                        }
                    }
                }

                addSectionHeader("আমন্ত্রণ জানান (${notOnApp.size})", "#4B5563")
                for ((phone, cname) in notOnApp.take(80)) {
                    addRow(cname, phone, "আমন্ত্রণ", "#0369A1") {
                        inviteContact(cname)
                    }
                }
            }
        }
    }

    private fun addSectionHeader(text: String, colorHex: String) {
        val tv = TextView(this).apply {
            this.text = text
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor(colorHex))
            setPadding(4, 24, 4, 12)
        }
        listContainer.addView(tv)
    }

    private fun addRow(title: String, subtitle: String, btnText: String, btnColor: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg("#FFFFFF")
            setPadding(28, 22, 24, 22)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, 14) }
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(TextView(this).apply {
            text = title
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#111827"))
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(Color.parseColor("#6B7280"))
        })
        val btn = Button(this).apply {
            text = btnText
            textSize = 12f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(btnColor)
            setPadding(28, 12, 28, 12)
            setOnClickListener { onClick() }
        }
        row.addView(textCol)
        row.addView(btn)
        listContainer.addView(row)
    }

    private fun inviteContact(name: String) {
        val msg = "আসসালামু আলাইকুম $name, আমাদের 'শিক্ষক আলাপন' ওয়াকিটকি অ্যাপে যুক্ত হয়ে সহজে কথা বলুন!"
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, msg)
        }
        startActivity(Intent.createChooser(sendIntent, "আমন্ত্রণ পাঠান"))
    }

    private fun roundedBg(color: String) = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = 20f
        setColor(Color.parseColor(color))
    }
}

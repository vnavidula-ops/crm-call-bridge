package com.callcrm.bridge

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.telephony.TelephonyManager
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

class CallEndedReceiver : BroadcastReceiver() {

    private val projectId = "call-and-visit-crm"

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
        val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE)
        if (state != TelephonyManager.EXTRA_STATE_IDLE) return

        Handler(Looper.getMainLooper()).postDelayed({
            try {
                readLatestCallAndSend(context)
            } catch (_: Exception) {
            }
        }, 1500)
    }

    private fun readLatestCallAndSend(context: Context) {
        val cursor = context.contentResolver.query(
            CallLog.Calls.CONTENT_URI,
            arrayOf(
                CallLog.Calls.NUMBER,
                CallLog.Calls.CACHED_NAME,
                CallLog.Calls.DURATION,
                CallLog.Calls.TYPE,
                CallLog.Calls.DATE
            ),
            null,
            null,
            "${CallLog.Calls.DATE} DESC"
        ) ?: return

        cursor.use {
            if (!it.moveToFirst()) return
            val phone = it.getString(0) ?: ""
            val name = it.getString(1) ?: ""
            val durationSec = it.getInt(2)
            val typeInt = it.getInt(3)
            val dateMs = it.getLong(4)

            val mins = durationSec / 60
            val secs = durationSec % 60
            val durationFormatted = String.format("%02d:%02d", mins, secs)

            val callTypeLabel = when (typeInt) {
                CallLog.Calls.INCOMING_TYPE -> "Incoming"
                CallLog.Calls.OUTGOING_TYPE -> "Outgoing"
                CallLog.Calls.MISSED_TYPE -> "Missed"
                else -> "Call"
            }

            val prefs = context.getSharedPreferences("crm_last_call_prefs", Context.MODE_PRIVATE)
            prefs.edit()
                .putString("phone", phone)
                .putString("name", name)
                .putString("duration", durationFormatted)
                .putString("callType", callTypeLabel)
                .putLong("ts", dateMs)
                .apply()

            postToFirestore(phone, name, durationFormatted, callTypeLabel, dateMs)
        }
    }

    private fun postToFirestore(
        phone: String,
        name: String,
        duration: String,
        callType: String,
        createdAtMs: Long
    ) {
        Thread {
            try {
                val url = URL("https://firestore.googleapis.com/v1/projects/$projectId/databases/(default)/documents/incoming_call_queue")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    setRequestProperty("Content-Type", "application/json")
                    doOutput = true
                }

                val fields = JSONObject().apply {
                    put("phone", JSONObject().put("stringValue", phone))
                    put("name", JSONObject().put("stringValue", name))
                    put("duration", JSONObject().put("stringValue", duration))
                    put("callType", JSONObject().put("stringValue", callType))
                    put("status", JSONObject().put("stringValue", "pending"))
                    put("createdAtMs", JSONObject().put("integerValue", createdAtMs.toString()))
                }

                val body = JSONObject().put("fields", fields).toString()
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                conn.inputStream.close()
                conn.disconnect()
            } catch (_: Exception) {
            }
        }.start()
    }
}

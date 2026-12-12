package com.cainarifactory.kinderbrowser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class ErrorDisplayActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_error_display)

        val logText = intent.getStringExtra("ERROR_LOG") ?: "Unknown error"
        val tvLog = findViewById<TextView>(R.id.tvErrorLog)
        tvLog.text = logText

        findViewById<Button>(R.id.btnCopyLog).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("ErrorLog", logText))
            Toast.makeText(this, R.string.toast_log_copied, Toast.LENGTH_SHORT).show()
        }

        findViewById<Button>(R.id.btnCloseApp).setOnClickListener {
            finishAffinity()
        }
    }
}

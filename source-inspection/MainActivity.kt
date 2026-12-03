package com.example.goodspuzzleautomatcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val requestCapture = 4102

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(36, 36, 36, 36)
        }

        val title = TextView(this).apply {
            text = "Goods Puzzle Auto Matcher"
            textSize = 24f
        }
        val status = TextView(this).apply {
            text = "Starter prototype · recognition not calibrated"
            textSize = 16f
            setPadding(0, 24, 0, 24)
        }
        val capture = Button(this).apply {
            text = "Start screen capture"
            setOnClickListener { requestScreenCapture() }
        }
        val accessibility = Button(this).apply {
            text = "Enable gesture access"
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        val note = TextView(this).apply {
            text = "Start capture, switch to Goods Puzzle and play normally for about 25 seconds. " +
                "Up to 10 screenshots will be saved every 2 seconds as the board changes. " +
                "This build never taps or drags."
            textSize = 14f
            setPadding(0, 24, 0, 0)
        }

        layout.addView(title)
        layout.addView(status)
        layout.addView(capture)
        layout.addView(accessibility)
        layout.addView(note)
        setContentView(layout)
    }

    private fun requestScreenCapture() {
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), requestCapture)
    }

    @Deprecated("Deprecated in Android API; retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == requestCapture && resultCode == RESULT_OK && data != null) {
            val serviceIntent = Intent(this, CaptureService::class.java).apply {
                putExtra(CaptureService.EXTRA_RESULT_CODE, resultCode)
                putExtra(CaptureService.EXTRA_RESULT_DATA, data)
            }
            startForegroundService(serviceIntent)
            Toast.makeText(this, "Screen capture started. Recognition needs calibration.", Toast.LENGTH_LONG).show()
        }
    }
}

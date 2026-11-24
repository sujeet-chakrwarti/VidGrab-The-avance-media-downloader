package com.videodownloader.app.ui.quickpopup

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import com.videodownloader.app.MainActivity

/**
 * Direct entry point for sharing to VidGrab internal browser from system share sheet.
 */
class ShareToBrowserActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val text = intent?.getStringExtra(Intent.EXTRA_TEXT)
            ?: intent?.dataString
            ?: intent?.getStringExtra("url")

        val targetUrl = text?.let { extractUrl(it) }

        if (!targetUrl.isNullOrBlank()) {
            val mainIntent = Intent(this, MainActivity::class.java).apply {
                putExtra("browser_url", targetUrl)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            startActivity(mainIntent)
        } else {
            Toast.makeText(this, "No valid link found to open in browser", Toast.LENGTH_SHORT).show()
        }

        finish()
    }
}

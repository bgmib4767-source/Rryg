package com.jarvis.assistant.tools

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

/** Translucent internal helper activity for launching phone calls or runtime permissions safely. */
class PermissionProxyActivity : ComponentActivity() {

    private var pendingPhoneUri: String? = null

    private val callPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val uri = pendingPhoneUri
        if (granted && uri != null) {
            startActivity(Intent(Intent.ACTION_CALL, Uri.parse(uri)))
        } else if (uri != null) {
            startActivity(Intent(Intent.ACTION_DIAL, Uri.parse(uri)))
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.getStringExtra(EXTRA_CALL_URI)
        if (uri.isNullOrBlank()) {
            finish()
            return
        }
        pendingPhoneUri = uri
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.CALL_PHONE,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startActivity(Intent(Intent.ACTION_CALL, Uri.parse(uri)))
            finish()
        } else {
            callPermissionLauncher.launch(Manifest.permission.CALL_PHONE)
        }
    }

    companion object {
        private const val EXTRA_CALL_URI = "call_uri"

        fun launchCall(context: Context, telUri: String) {
            val intent = Intent(context, PermissionProxyActivity::class.java).apply {
                putExtra(EXTRA_CALL_URI, telUri)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }
    }
}

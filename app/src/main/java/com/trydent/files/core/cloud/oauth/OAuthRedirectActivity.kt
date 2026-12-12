package com.trydent.files.core.cloud.oauth

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import com.trydent.files.MainActivity
import com.trydent.files.TrydentApp

/**
 * Receives trydentfiles://oauth/... from the browser: hands the answer to the waiting sign-in,
 * then brings the app's task forward.
 */
class OAuthRedirectActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val uri = intent?.data
        if (uri != null && uri.pathSegments.firstOrNull() != "done") (application as TrydentApp).container.oauth.deliver(uri)
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
        )
        finish()
    }
}

package org.hepu.service

import android.app.Service
import android.content.Intent
import android.os.IBinder

class HepuAuthenticatorService : Service() {
    private lateinit var authenticator: HepuAccountAuthenticator

    override fun onCreate() {
        super.onCreate()
        authenticator = HepuAccountAuthenticator(this)
    }

    override fun onBind(intent: Intent?): IBinder? {
        return if (intent?.action == android.accounts.AccountManager.ACTION_AUTHENTICATOR_INTENT) {
            authenticator.iBinder
        } else {
            null
        }
    }
}
package org.hepu.service

import android.accounts.AbstractAccountAuthenticator
import android.accounts.Account
import android.accounts.AccountAuthenticatorResponse
import android.accounts.AccountManager
import android.content.Context
import android.content.Intent
import android.os.Bundle

/** 赫普账号：注册到 Android 系统，设置 → 账号 里可见。v0.1 为本地账号，未联网。 */
class HepuAccountAuthenticator(private val context: Context) : AbstractAccountAuthenticator(context) {

    private fun accountType() = context.getString(R.string.account_type)

    override fun editProperties(response: AccountAuthenticatorResponse?, accountType: String?): Bundle {
        val i = Intent(context, SettingsCenterActivity::class.java)
        val b = Bundle()
        b.putParcelable(AccountManager.KEY_INTENT, i)
        return b
    }

    override fun addAccount(
        response: AccountAuthenticatorResponse?,
        accountType: String?,
        authTokenType: String?,
        requiredFeatures: Array<out String>?,
        options: Bundle?
    ): Bundle {
        val i = Intent(context, LoginActivity::class.java)
        i.putExtra(AccountManager.KEY_ACCOUNT_TYPE, accountType ?: accountType())
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val b = Bundle()
        b.putParcelable(AccountManager.KEY_INTENT, i)
        return b
    }

    override fun confirmCredentials(response: AccountAuthenticatorResponse?, account: Account?, options: Bundle?): Bundle? = null

    override fun getAuthToken(response: AccountAuthenticatorResponse?, account: Account?, authTokenType: String?, options: Bundle?): Bundle {
        val b = Bundle()
        b.putInt(AccountManager.KEY_ERROR_CODE, AccountManager.ERROR_CODE_UNSUPPORTED_OPERATION)
        b.putString(AccountManager.KEY_ERROR_MESSAGE, "赫普账号 v0.1 为本地账号，在线鉴权尚未开放")
        return b
    }

    override fun getAuthTokenLabel(authTokenType: String?): String = "赫普本地账号"

    override fun updateCredentials(response: AccountAuthenticatorResponse?, account: Account?, authTokenType: String?, options: Bundle?): Bundle? {
        val i = Intent(context, LoginActivity::class.java)
        i.putExtra(AccountManager.KEY_ACCOUNT_NAME, account?.name ?: "")
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val b = Bundle()
        b.putParcelable(AccountManager.KEY_INTENT, i)
        return b
    }

    override fun hasFeatures(response: AccountAuthenticatorResponse?, account: Account?, features: Array<out String>?): Bundle {
        val b = Bundle()
        b.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, false)
        return b
    }
}
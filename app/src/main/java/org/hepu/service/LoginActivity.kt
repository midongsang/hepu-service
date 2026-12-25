package org.hepu.service

import android.accounts.Account
import android.accounts.AccountManager
import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** 创建本地赫普账号（v0.1 不联网，不收集密码）。 */
class LoginActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        fun v(n: Int) = (n * dp + 0.5f).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(v(24), v(32), v(24), v(24))
            setBackgroundColor(0xFFF5F7FA.toInt())
        }

        root.addView(TextView(this).apply {
            text = "添加赫普账号"
            textSize = 24f
            setTextColor(0xFF1A365D.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        root.addView(TextView(this).apply {
            text = "v0.1 为本地账号：不上传数据，不需要密码。用于设置 → 账号 里显示「赫普」、以及管理已安装的软件与游戏。"
            textSize = 13f
            setTextColor(0xFF6B7280.toInt())
            setLineSpacing(0f, 1.6f)
            setPadding(0, v(8), 0, v(24))
        })

        val input = EditText(this).apply {
            hint = "显示名称（如：本机用户）"
            setText("本机用户")
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
        }
        root.addView(input)

        val btn = Button(this).apply {
            text = "创建并登录"
            textSize = 15f
            isAllCaps = false
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundResource(R.drawable.btn_primary_bg)
            backgroundTintList = null
            stateListAnimator = null
            setOnClickListener { addLocalAccount(input.text.toString().trim().ifEmpty { "本机用户" }) }
        }
        root.addView(btn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, v(48)).apply {
            topMargin = v(20)
        })

        root.addView(TextView(this).apply {
            text = "取消"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFF6B7280.toInt())
            setPadding(0, v(18), 0, 0)
            setOnClickListener { finish() }
        })

        setContentView(root)
    }

    private fun addLocalAccount(displayName: String) {
        val am = AccountManager.get(this)
        val type = getString(R.string.account_type)
        val account = Account(displayName, type)
        var err: String? = null
        val ok = try {
            am.addAccountExplicitly(account, null, Bundle().apply {
                putString("display_name", displayName)
                putString("mode", "local")
            })
        } catch (e: Exception) {
            err = e.message ?: e.javaClass.simpleName
            false
        }
        val existing = am.getAccountsByType(type).any { it.name == displayName }
        if (ok) {
            Toast.makeText(this, "已创建赫普账号：$displayName", Toast.LENGTH_SHORT).show()
        } else if (existing) {
            Toast.makeText(this, "账号「$displayName」已存在", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "创建失败：${err ?: "系统拒绝添加账号"}", Toast.LENGTH_LONG).show()
            return
        }
        setResult(RESULT_OK, android.content.Intent().apply {
            putExtra(AccountManager.KEY_ACCOUNT_NAME, displayName)
            putExtra(AccountManager.KEY_ACCOUNT_TYPE, type)
        })
        finish()
    }
}
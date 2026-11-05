package com.vdl.android

import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import com.vdl.android.databinding.ActivityAuthBinding
import com.vdl.android.ui.auth.AuthHost
import com.vdl.android.ui.auth.LoginFragment
import com.vdl.android.ui.auth.PasswordResetFragment
import com.vdl.android.ui.auth.RegisterFragment
import com.vdl.android.ui.auth.VerifyEmailFragment

/** 登录 / 注册 / 邮箱验证 / 找回密码的容器页。 */
class AuthActivity : AppCompatActivity(), AuthHost {

    private lateinit var binding: ActivityAuthBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityAuthBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            insets
        }
        binding.backButton.setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        if (savedInstanceState == null) {
            openInitialScreen()
        }
    }

    private fun openInitialScreen() {
        val email = intent.getStringExtra(EXTRA_EMAIL).orEmpty()
        when (intent.getStringExtra(EXTRA_SCREEN)) {
            SCREEN_REGISTER -> openRegister()
            SCREEN_VERIFY -> showRoot(VerifyEmailFragment.newInstance(email))
            SCREEN_RESET -> showRoot(PasswordResetFragment.newInstance(email))
            else -> openLogin(email)
        }
    }

    override fun openRegister() {
        navigate(RegisterFragment.newInstance())
    }

    override fun openLogin(email: String) {
        navigate(LoginFragment.newInstance(email))
    }

    override fun openPasswordReset(email: String) {
        navigate(PasswordResetFragment.newInstance(email))
    }

    override fun openVerification(email: String) {
        showRoot(VerifyEmailFragment.newInstance(email))
    }

    override fun backToLogin(email: String) {
        supportFragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        showRoot(LoginFragment.newInstance(email))
    }

    override fun onAuthCompleted(messageRes: Int) {
        Toast.makeText(this, messageRes, Toast.LENGTH_SHORT).show()
        setResult(RESULT_OK)
        finish()
    }

    private fun navigate(fragment: Fragment) {
        supportFragmentManager.beginTransaction()
            .setCustomAnimations(
                android.R.anim.fade_in,
                android.R.anim.fade_out,
                android.R.anim.fade_in,
                android.R.anim.fade_out,
            )
            .replace(R.id.auth_container, fragment)
            .addToBackStack(fragment.javaClass.simpleName)
            .commit()
    }

    private fun showRoot(fragment: Fragment) {
        supportFragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
        supportFragmentManager.beginTransaction()
            .replace(R.id.auth_container, fragment)
            .commit()
    }

    companion object {
        const val EXTRA_SCREEN = "auth_screen"
        const val EXTRA_EMAIL = "auth_email"

        const val SCREEN_LOGIN = "login"
        const val SCREEN_REGISTER = "register"
        const val SCREEN_VERIFY = "verify"
        const val SCREEN_RESET = "reset"
    }
}

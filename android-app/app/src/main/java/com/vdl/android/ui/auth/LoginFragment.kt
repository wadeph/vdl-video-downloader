package com.vdl.android.ui.auth

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.vdl.android.R
import com.vdl.android.auth.AuthError
import com.vdl.android.auth.AuthRepository
import com.vdl.android.auth.AuthResult
import com.vdl.android.auth.AuthValidator
import com.vdl.android.databinding.FragmentAuthLoginBinding
import kotlinx.coroutines.launch

class LoginFragment : Fragment() {

    private var _binding: FragmentAuthLoginBinding? = null
    private val binding get() = _binding!!

    private val repository by lazy { AuthRepository.get(requireContext()) }
    private val host: AuthHost? get() = activity as? AuthHost

    private var submitting = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentAuthLoginBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val configured = repository.isConfigured
        AuthConfigBanner.bind(binding.configBanner, requireContext(), configured)
        binding.loginButton.isEnabled = configured

        arguments?.getString(ARG_EMAIL)?.takeIf { it.isNotBlank() }?.let {
            binding.emailEdit.setText(it)
            binding.emailEdit.setSelection(it.length)
        }

        binding.emailEdit.doAfterTextChanged {
            binding.emailInput.error = null
            binding.formError.isVisible = false
        }
        binding.passwordEdit.doAfterTextChanged {
            binding.passwordInput.error = null
            binding.formError.isVisible = false
        }
        binding.passwordEdit.setOnEditorActionListener { _, _, _ -> submit(); true }
        binding.loginButton.setOnClickListener { submit() }
        binding.forgotButton.setOnClickListener {
            host?.openPasswordReset(binding.emailEdit.text?.toString().orEmpty())
        }
        binding.registerLink.setOnClickListener { host?.openRegister() }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun submit() {
        if (submitting) return
        val email = binding.emailEdit.text?.toString()?.trim().orEmpty()
        val password = binding.passwordEdit.text?.toString().orEmpty()

        val emailError = AuthValidator.validateEmail(email)
        binding.emailInput.error =
            emailError?.let { AuthTexts.fieldError(requireContext(), it) }
        val passwordError = AuthValidator.validateLoginPassword(password)
        binding.passwordInput.error =
            passwordError?.let { AuthTexts.fieldError(requireContext(), it) }
        if (emailError != null || passwordError != null) return

        setSubmitting(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = repository.signIn(email, password)
            setSubmitting(false)
            when (result) {
                is AuthResult.Success -> {
                    if (result.value.emailVerified) {
                        host?.onAuthCompleted(R.string.auth_signed_in_message)
                    } else {
                        host?.openVerification(result.value.email)
                    }
                }

                is AuthResult.Failure -> showError(result.error)
            }
        }
    }

    private fun setSubmitting(value: Boolean) {
        submitting = value
        binding.loginButton.isEnabled = !value && repository.isConfigured
        binding.loginButton.text =
            getString(if (value) R.string.auth_signing_in else R.string.auth_login_button)
        binding.emailEdit.isEnabled = !value
        binding.passwordEdit.isEnabled = !value
    }

    private fun showError(error: AuthError) {
        binding.formError.text = AuthTexts.error(requireContext(), error)
        binding.formError.isVisible = true
    }

    companion object {
        private const val ARG_EMAIL = "email"

        fun newInstance(email: String): LoginFragment = LoginFragment().apply {
            arguments = Bundle().apply { putString(ARG_EMAIL, email) }
        }
    }
}

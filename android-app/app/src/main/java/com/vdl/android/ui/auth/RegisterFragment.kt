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
import com.vdl.android.databinding.FragmentAuthRegisterBinding
import kotlinx.coroutines.launch

class RegisterFragment : Fragment() {

    private var _binding: FragmentAuthRegisterBinding? = null
    private val binding get() = _binding!!

    private val repository by lazy { AuthRepository.get(requireContext()) }
    private val host: AuthHost? get() = activity as? AuthHost

    private var submitting = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentAuthRegisterBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val configured = repository.isConfigured
        AuthConfigBanner.bind(binding.configBanner, requireContext(), configured)
        binding.registerButton.isEnabled = configured

        binding.emailEdit.doAfterTextChanged {
            binding.emailInput.error = null
            binding.formError.isVisible = false
        }
        binding.passwordEdit.doAfterTextChanged {
            binding.passwordInput.error = null
            binding.formError.isVisible = false
        }
        binding.confirmEdit.doAfterTextChanged {
            binding.confirmInput.error = null
            binding.formError.isVisible = false
        }
        binding.confirmEdit.setOnEditorActionListener { _, _, _ -> submit(); true }
        binding.registerButton.setOnClickListener { submit() }
        binding.loginLink.setOnClickListener {
            host?.openLogin(binding.emailEdit.text?.toString().orEmpty())
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun submit() {
        if (submitting) return
        val email = binding.emailEdit.text?.toString()?.trim().orEmpty()
        val password = binding.passwordEdit.text?.toString().orEmpty()
        val confirmation = binding.confirmEdit.text?.toString().orEmpty()

        val emailError = AuthValidator.validateEmail(email)
        val passwordError = AuthValidator.validatePassword(password)
        val confirmationError = AuthValidator.validateConfirmation(password, confirmation)

        binding.emailInput.error =
            emailError?.let { AuthTexts.fieldError(requireContext(), it) }
        binding.passwordInput.error =
            passwordError?.let { AuthTexts.fieldError(requireContext(), it) }
        binding.confirmInput.error =
            confirmationError?.let { AuthTexts.fieldError(requireContext(), it) }
        if (emailError != null || passwordError != null || confirmationError != null) return

        setSubmitting(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = repository.register(email, password)
            setSubmitting(false)
            when (result) {
                is AuthResult.Success -> host?.openVerification(result.value.email)
                is AuthResult.Failure -> showError(result.error)
            }
        }
    }

    private fun setSubmitting(value: Boolean) {
        submitting = value
        binding.registerButton.isEnabled = !value && repository.isConfigured
        binding.registerButton.text =
            getString(if (value) R.string.auth_registering else R.string.auth_register_button)
        binding.emailEdit.isEnabled = !value
        binding.passwordEdit.isEnabled = !value
        binding.confirmEdit.isEnabled = !value
    }

    private fun showError(error: AuthError) {
        binding.formError.text = AuthTexts.error(requireContext(), error)
        binding.formError.isVisible = true
    }

    companion object {
        fun newInstance(): RegisterFragment = RegisterFragment()
    }
}

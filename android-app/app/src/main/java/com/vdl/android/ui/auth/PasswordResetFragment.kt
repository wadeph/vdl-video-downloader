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
import com.vdl.android.auth.AuthRepository
import com.vdl.android.auth.AuthResult
import com.vdl.android.auth.AuthValidator
import com.vdl.android.databinding.FragmentAuthResetBinding
import kotlinx.coroutines.launch

class PasswordResetFragment : Fragment() {

    private var _binding: FragmentAuthResetBinding? = null
    private val binding get() = _binding!!

    private val repository by lazy { AuthRepository.get(requireContext()) }
    private val host: AuthHost? get() = activity as? AuthHost

    private var sending = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentAuthResetBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val configured = repository.isConfigured
        AuthConfigBanner.bind(binding.configBanner, requireContext(), configured)
        binding.sendButton.isEnabled = configured

        val email = arguments?.getString(ARG_EMAIL)
            ?.takeIf { it.isNotBlank() }
            ?: repository.currentUser()?.email.orEmpty()
        if (email.isNotBlank()) {
            binding.emailEdit.setText(email)
            binding.emailEdit.setSelection(email.length)
        }

        binding.emailEdit.doAfterTextChanged {
            binding.emailInput.error = null
            binding.formError.isVisible = false
        }
        binding.sendButton.setOnClickListener { submit() }
        binding.emailEdit.setOnEditorActionListener { _, _, _ -> submit(); true }
        binding.loginLink.setOnClickListener {
            host?.backToLogin(binding.emailEdit.text?.toString().orEmpty())
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun submit() {
        if (sending) return
        val email = binding.emailEdit.text?.toString()?.trim().orEmpty()
        val emailError = AuthValidator.validateEmail(email)
        binding.emailInput.error =
            emailError?.let { AuthTexts.fieldError(requireContext(), it) }
        if (emailError != null) return

        setSending(true)
        viewLifecycleOwner.lifecycleScope.launch {
            val result = repository.sendPasswordReset(email)
            setSending(false)
            when (result) {
                is AuthResult.Success -> {
                    binding.formError.isVisible = false
                    binding.resetSentCard.isVisible = true
                }

                is AuthResult.Failure -> {
                    binding.resetSentCard.isVisible = false
                    binding.formError.text =
                        AuthTexts.error(requireContext(), result.error)
                    binding.formError.isVisible = true
                }
            }
        }
    }

    private fun setSending(value: Boolean) {
        sending = value
        binding.sendButton.isEnabled = !value && repository.isConfigured
        binding.sendButton.text =
            getString(if (value) R.string.auth_reset_sending else R.string.auth_reset_send)
        binding.emailEdit.isEnabled = !value
    }

    companion object {
        private const val ARG_EMAIL = "email"

        fun newInstance(email: String): PasswordResetFragment = PasswordResetFragment().apply {
            arguments = Bundle().apply { putString(ARG_EMAIL, email) }
        }
    }
}

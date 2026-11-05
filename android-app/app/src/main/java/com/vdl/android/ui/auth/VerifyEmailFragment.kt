package com.vdl.android.ui.auth

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.R
import com.vdl.android.auth.AuthRepository
import com.vdl.android.auth.AuthResult
import com.vdl.android.databinding.FragmentAuthVerifyBinding
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class VerifyEmailFragment : Fragment() {

    private var _binding: FragmentAuthVerifyBinding? = null
    private val binding get() = _binding!!

    private val repository by lazy { AuthRepository.get(requireContext()) }
    private val host: AuthHost? get() = activity as? AuthHost

    private var working = false
    private var countdownJob: Job? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentAuthVerifyBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val configured = repository.isConfigured
        AuthConfigBanner.bind(binding.configBanner, requireContext(), configured)

        val email = arguments?.getString(ARG_EMAIL)?.takeIf { it.isNotBlank() }
            ?: repository.currentUser()?.email.orEmpty()
        binding.verifyMessage.text = getString(
            R.string.auth_verify_message,
            email.ifBlank { getString(R.string.auth_account_unknown_email) },
        )

        binding.verifiedButton.isEnabled = configured
        binding.resendButton.isEnabled = configured
        binding.verifiedButton.setOnClickListener { checkVerification() }
        binding.resendButton.setOnClickListener { resend() }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        countdownJob?.cancel()
        countdownJob = null
        _binding = null
    }

    private fun checkVerification() {
        if (working) return
        setWorking(true)
        viewLifecycleOwner.lifecycleScope.launch {
            when (val result = repository.refreshEmailVerification()) {
                is AuthResult.Success -> {
                    setWorking(false)
                    if (result.value.emailVerified) {
                        host?.onAuthCompleted(R.string.auth_verified_message)
                    } else {
                        showMessage(getString(R.string.auth_not_verified_yet))
                    }
                }

                is AuthResult.Failure -> {
                    setWorking(false)
                    showMessage(AuthTexts.error(requireContext(), result.error))
                }
            }
        }
    }

    private fun resend() {
        if (working) return
        viewLifecycleOwner.lifecycleScope.launch {
            when (val result = repository.sendVerificationEmail()) {
                is AuthResult.Success -> {
                    Snackbar.make(
                        binding.root,
                        R.string.auth_resend_sent,
                        Snackbar.LENGTH_LONG,
                    ).show()
                    startCooldown()
                }

                is AuthResult.Failure ->
                    showMessage(AuthTexts.error(requireContext(), result.error))
            }
        }
    }

    private fun startCooldown() {
        countdownJob?.cancel()
        countdownJob = viewLifecycleOwner.lifecycleScope.launch {
            binding.resendButton.isEnabled = false
            for (remaining in RESEND_COOLDOWN_SECONDS downTo 1) {
                binding.resendButton.text = getString(R.string.auth_resend_countdown, remaining)
                delay(1_000)
            }
            binding.resendButton.text = getString(R.string.auth_resend_verification)
            binding.resendButton.isEnabled = !working && repository.isConfigured
        }
    }

    private fun setWorking(value: Boolean) {
        working = value
        binding.verifiedButton.isEnabled = !value && repository.isConfigured
        binding.verifiedButton.text = getString(
            if (value) R.string.auth_checking_verification else R.string.auth_check_verified,
        )
        if (value) {
            binding.resendButton.isEnabled = false
        } else if (countdownJob?.isActive != true) {
            binding.resendButton.isEnabled = repository.isConfigured
        }
    }

    private fun showMessage(message: String) {
        binding.formError.text = message
        binding.formError.isVisible = true
    }

    companion object {
        private const val ARG_EMAIL = "email"
        private const val RESEND_COOLDOWN_SECONDS = 60

        fun newInstance(email: String): VerifyEmailFragment = VerifyEmailFragment().apply {
            arguments = Bundle().apply { putString(ARG_EMAIL, email) }
        }
    }
}

package com.vdl.android

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.auth.AuthRepository
import com.vdl.android.cloud.CloudException
import com.vdl.android.cloud.CloudTexts
import com.vdl.android.cloud.SocialRepository
import com.vdl.android.data.SocialProfile
import com.vdl.android.databinding.ActivityUserProfileBinding
import com.vdl.android.util.formatLikeCount
import kotlinx.coroutines.launch

/** 其他用户的公开主页：资料、计数与关注/取消关注按钮。 */
class UserProfileActivity : AppCompatActivity() {

    private lateinit var binding: ActivityUserProfileBinding
    private val social by lazy { SocialRepository.get(this) }
    private val auth by lazy { AuthRepository.get(this) }

    private lateinit var targetUid: String
    private var profile: SocialProfile? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityUserProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        targetUid = intent.getStringExtra(EXTRA_UID).orEmpty()
        if (targetUid.isBlank()) {
            finish()
            return
        }

        binding.backButton.setOnClickListener { finish() }
        binding.followButton.setOnClickListener { toggleFollow() }
        binding.followersBlock.setOnClickListener {
            startActivity(SocialListActivity.followersIntent(this, targetUid))
        }
        binding.followingBlock.setOnClickListener {
            startActivity(SocialListActivity.followingIntent(this, targetUid))
        }
        load()
    }

    override fun onResume() {
        super.onResume()
        if (profile != null) load()
    }

    private fun load() {
        if (!social.isConfigured) {
            toast(R.string.cloud_error_not_configured)
            finish()
            return
        }
        if (auth.currentUser() == null) {
            toast(R.string.profile_not_signed_in)
            finish()
            return
        }
        lifecycleScope.launch {
            try {
                render(social.getUserProfile(targetUid))
            } catch (error: CloudException) {
                showError(error)
            }
        }
    }

    private fun render(current: SocialProfile) {
        profile = current
        val name = current.displayName.ifBlank { current.handle }
        binding.avatarInitial.text =
            name.firstOrNull()?.uppercaseChar()?.toString().orEmpty()
        binding.displayName.text = name.ifBlank { getString(R.string.profile_no_name) }
        binding.handleText.text = if (current.handle.isBlank()) {
            getString(R.string.profile_handle_missing)
        } else {
            "@${current.handle}"
        }
        binding.bioText.isVisible = current.bio.isNotBlank()
        binding.bioText.text = current.bio
        binding.followersCount.text = formatLikeCount(this, current.followersCount.toLong())
        binding.followingCount.text = formatLikeCount(this, current.followingCount.toLong())
        binding.postsCount.text = formatLikeCount(this, current.postsCount.toLong())
        renderFollowButton(current.isFollowing)
        binding.followButton.isVisible = !current.isSelf
    }

    private fun renderFollowButton(following: Boolean) {
        binding.followButton.setText(
            if (following) R.string.following_action else R.string.follow_action,
        )
    }

    private fun toggleFollow() {
        val current = profile ?: return
        if (busy || current.isSelf) return
        if (current.isFollowing) {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.unfollow_confirm_title)
                .setMessage(getString(R.string.unfollow_confirm_message, current.handle))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.following_action) { _, _ -> submitFollow(false) }
                .show()
        } else {
            submitFollow(true)
        }
    }

    private fun submitFollow(follow: Boolean) {
        val current = profile ?: return
        if (busy) return
        busy = true
        binding.followButton.isEnabled = false
        lifecycleScope.launch {
            try {
                val state = if (follow) {
                    social.follow(current.uid)
                } else {
                    social.unfollow(current.uid)
                }
                render(
                    current.copy(
                        isFollowing = state.following,
                        followersCount = state.followersCount,
                        followingCount = current.followingCount,
                    ),
                )
            } catch (error: CloudException) {
                showError(error)
            } finally {
                busy = false
                binding.followButton.isEnabled = true
            }
        }
    }

    private fun showError(error: CloudException) {
        Snackbar.make(
            binding.root,
            CloudTexts.error(this, error.error),
            Snackbar.LENGTH_LONG,
        ).show()
    }

    private fun toast(resId: Int) {
        android.widget.Toast.makeText(this, resId, android.widget.Toast.LENGTH_LONG).show()
    }

    companion object {
        private const val EXTRA_UID = "uid"

        fun intent(context: Context, uid: String): Intent =
            Intent(context, UserProfileActivity::class.java).putExtra(EXTRA_UID, uid)
    }
}

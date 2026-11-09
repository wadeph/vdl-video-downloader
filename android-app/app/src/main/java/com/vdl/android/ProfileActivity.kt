package com.vdl.android

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.auth.AuthRepository
import com.vdl.android.cloud.CloudError
import com.vdl.android.cloud.CloudException
import com.vdl.android.cloud.CloudTexts
import com.vdl.android.cloud.SocialRepository
import com.vdl.android.data.FeedCursor
import com.vdl.android.data.FeedPost
import com.vdl.android.data.HandleError
import com.vdl.android.data.HandleValidator
import com.vdl.android.data.SocialProfile
import com.vdl.android.databinding.ActivityProfileBinding
import com.vdl.android.databinding.DialogEditProfileBinding
import com.vdl.android.ui.FeedAdapter
import com.vdl.android.util.formatLikeCount
import kotlinx.coroutines.launch

/**
 * 个人主页：账号名、显示名称、简介、关注计数与“分享下载到关注者”开关，
 * 并列出自己分享过的动态（可逐条删除）。
 *
 * 该页面依赖 Firebase 云端：未配置或未登录时直接提示并退出。
 */
class ProfileActivity : AppCompatActivity() {

    private lateinit var binding: ActivityProfileBinding
    private val social by lazy { SocialRepository.get(this) }
    private val auth by lazy { AuthRepository.get(this) }
    private lateinit var postsAdapter: FeedAdapter

    private var profile: SocialProfile? = null
    private var posts = mutableListOf<FeedPost>()
    private var cursor: FeedCursor? = null
    private var loadingPosts = false
    private var saving = false
    private var suppressSwitch = false
    private var autoPrompted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityProfileBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        postsAdapter = FeedAdapter(
            showDelete = true,
            onOpen = ::openOriginal,
            onDelete = ::confirmDeletePost,
        )
        binding.postsList.layoutManager = LinearLayoutManager(this)
        binding.postsList.adapter = postsAdapter
        binding.postsList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0) return
                val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                if (cursor != null && layoutManager.findLastVisibleItemPosition() >=
                    postsAdapter.itemCount - 3
                ) {
                    refreshPosts(reset = false)
                }
            }
        })

        binding.backButton.setOnClickListener { finish() }
        binding.editButton.setOnClickListener { showEditDialog() }
        binding.findButton.setOnClickListener {
            startActivity(SocialListActivity.searchIntent(this))
        }
        binding.followingBlock.setOnClickListener {
            startActivity(SocialListActivity.followingIntent(this, profile?.uid))
        }
        binding.followersBlock.setOnClickListener {
            startActivity(SocialListActivity.followersIntent(this, profile?.uid))
        }
        binding.shareSwitch.setOnCheckedChangeListener { _, checked ->
            if (!suppressSwitch) updateShareSetting(checked)
        }
    }

    override fun onResume() {
        super.onResume()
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
        refreshProfile()
        refreshPosts(reset = true)
    }

    private fun refreshProfile() {
        lifecycleScope.launch {
            try {
                render(social.refreshProfile())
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

        suppressSwitch = true
        binding.shareSwitch.isChecked = current.shareToFollowers
        suppressSwitch = false
        binding.shareSwitch.isEnabled = current.handle.isNotBlank() && !saving
        binding.shareHint.setText(
            if (current.handle.isBlank()) {
                R.string.profile_share_hint_no_handle
            } else {
                R.string.profile_share_hint
            },
        )
        if (current.handle.isBlank() && !autoPrompted) {
            autoPrompted = true
            showEditDialog()
        }
    }

    private fun updateShareSetting(checked: Boolean) {
        val current = profile ?: return
        if (current.handle.isBlank() || saving) {
            suppressSwitch = true
            binding.shareSwitch.isChecked = current.shareToFollowers
            suppressSwitch = false
            return
        }
        saving = true
        lifecycleScope.launch {
            try {
                render(
                    social.saveProfile(
                        handle = current.handle,
                        displayName = current.displayName.ifBlank { current.handle },
                        bio = current.bio,
                        shareToFollowers = checked,
                    ),
                )
            } catch (error: CloudException) {
                showError(error)
                suppressSwitch = true
                binding.shareSwitch.isChecked = current.shareToFollowers
                suppressSwitch = false
            } finally {
                saving = false
            }
        }
    }

    private fun showEditDialog() {
        val dialogBinding = DialogEditProfileBinding.inflate(layoutInflater)
        val current = profile
        dialogBinding.handleEdit.setText(current?.handle.orEmpty())
        dialogBinding.displayEdit.setText(current?.displayName.orEmpty())
        dialogBinding.bioEdit.setText(current?.bio.orEmpty())

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(
                if (current?.handle.isNullOrBlank()) {
                    R.string.profile_setup_title
                } else {
                    R.string.profile_edit
                },
            )
            .setView(dialogBinding.root)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.profile_save, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener {
                val handle = HandleValidator.normalize(
                    dialogBinding.handleEdit.text?.toString().orEmpty(),
                )
                val displayName = dialogBinding.displayEdit.text?.toString()?.trim().orEmpty()
                val bio = dialogBinding.bioEdit.text?.toString()?.trim().orEmpty()

                HandleValidator.validate(handle)?.let { error ->
                    dialogBinding.handleInput.error = getString(handleErrorText(error))
                    return@setOnClickListener
                }
                dialogBinding.handleInput.error = null
                if (displayName.isEmpty()) {
                    dialogBinding.displayInput.error =
                        getString(R.string.profile_display_name_required)
                    return@setOnClickListener
                }
                dialogBinding.displayInput.error = null
                saveProfile(dialog, dialogBinding, handle, displayName, bio)
            }
        }
        dialog.show()
    }

    private fun saveProfile(
        dialog: androidx.appcompat.app.AlertDialog,
        dialogBinding: DialogEditProfileBinding,
        handle: String,
        displayName: String,
        bio: String,
    ) {
        if (saving) return
        saving = true
        lifecycleScope.launch {
            try {
                render(
                    social.saveProfile(
                        handle = handle,
                        displayName = displayName,
                        bio = bio,
                        shareToFollowers = profile?.shareToFollowers ?: true,
                    ),
                )
                dialog.dismiss()
                Snackbar.make(binding.root, R.string.profile_saved, Snackbar.LENGTH_SHORT).show()
            } catch (error: CloudException) {
                if (error.error == CloudError.CONFLICT) {
                    dialogBinding.handleInput.error = getString(R.string.handle_taken)
                } else {
                    showError(error)
                }
            } finally {
                saving = false
            }
        }
    }

    private fun refreshPosts(reset: Boolean) {
        if (loadingPosts) return
        if (!reset && cursor == null) return
        loadingPosts = true
        binding.loadingBar.isVisible = reset && posts.isEmpty()
        lifecycleScope.launch {
            try {
                if (reset) {
                    cursor = null
                }
                val page = social.getMyPosts(if (reset) null else cursor)
                cursor = page.nextCursor
                if (reset) {
                    posts = page.posts.toMutableList()
                } else {
                    val existing = posts.map { it.id }.toSet()
                    posts.addAll(page.posts.filterNot { it.id in existing })
                }
                postsAdapter.submitList(posts.toList())
                binding.postsEmpty.isVisible = posts.isEmpty()
            } catch (error: CloudException) {
                showError(error)
            } finally {
                loadingPosts = false
                binding.loadingBar.isVisible = false
            }
        }
    }

    private fun confirmDeletePost(post: FeedPost) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.feed_delete_confirm_title)
            .setMessage(R.string.feed_delete_confirm_message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.delete) { _, _ -> deletePost(post) }
            .show()
    }

    private fun deletePost(post: FeedPost) {
        lifecycleScope.launch {
            try {
                social.deletePost(post.id)
                refreshPosts(reset = true)
                refreshProfile()
            } catch (error: CloudException) {
                showError(error)
            }
        }
    }

    private fun openOriginal(post: FeedPost) {
        val url = post.webpageUrl.takeIf { it.startsWith("http") } ?: return
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            Snackbar.make(binding.root, R.string.open_original_failed, Snackbar.LENGTH_SHORT).show()
        }
    }

    private fun handleErrorText(error: HandleError): Int = when (error) {
        HandleError.EMPTY -> R.string.handle_error_empty
        HandleError.LENGTH -> R.string.handle_error_length
        HandleError.CHARSET -> R.string.handle_error_charset
        HandleError.RESERVED -> R.string.handle_error_reserved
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
}

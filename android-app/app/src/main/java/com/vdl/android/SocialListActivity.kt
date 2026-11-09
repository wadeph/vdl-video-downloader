package com.vdl.android

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.inputmethod.EditorInfo
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import com.vdl.android.auth.AuthRepository
import com.vdl.android.cloud.CloudException
import com.vdl.android.cloud.CloudTexts
import com.vdl.android.cloud.SocialRepository
import com.vdl.android.data.FollowCursor
import com.vdl.android.data.SocialUser
import com.vdl.android.databinding.ActivitySocialListBinding
import com.vdl.android.ui.SocialUserAdapter
import kotlinx.coroutines.launch

/**
 * 关注者 / 关注中 / 找人关注 三种模式的列表页。
 * 搜索模式在顶部显示输入框，只按账号名前缀查询，不涉及邮箱。
 */
class SocialListActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySocialListBinding
    private val social by lazy { SocialRepository.get(this) }
    private val auth by lazy { AuthRepository.get(this) }
    private lateinit var adapter: SocialUserAdapter

    private var mode = MODE_FOLLOWERS
    private var targetUid: String? = null
    private var cursor: FollowCursor? = null
    private var loading = false
    private var items = mutableListOf<SocialUser>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivitySocialListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_FOLLOWERS
        targetUid = intent.getStringExtra(EXTRA_UID)?.takeIf { it.isNotBlank() }
        binding.titleText.setText(
            when (mode) {
                MODE_FOLLOWING -> R.string.social_following_title
                MODE_SEARCH -> R.string.social_search_title
                else -> R.string.social_followers_title
            },
        )
        binding.backButton.setOnClickListener { finish() }
        binding.searchRow.isVisible = mode == MODE_SEARCH

        adapter = SocialUserAdapter(
            onOpenProfile = { user ->
                if (!user.isSelf) {
                    startActivity(UserProfileActivity.intent(this, user.uid))
                }
            },
            onToggleFollow = ::toggleFollow,
        )
        binding.userList.layoutManager = LinearLayoutManager(this)
        binding.userList.adapter = adapter
        binding.userList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                if (dy <= 0 || mode == MODE_SEARCH) return
                val layoutManager = recyclerView.layoutManager as? LinearLayoutManager ?: return
                if (layoutManager.findLastVisibleItemPosition() >= adapter.itemCount - 3) {
                    load(reset = false)
                }
            }
        })

        binding.searchButton.setOnClickListener { startSearch() }
        binding.searchEdit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                startSearch()
                true
            } else {
                false
            }
        }

        if (mode == MODE_SEARCH) {
            binding.emptyText.setText(R.string.social_search_prompt)
            binding.emptyText.isVisible = true
        } else {
            load(reset = true)
        }
    }

    private fun startSearch() {
        val query = binding.searchEdit.text?.toString()?.trim().orEmpty()
        if (query.length < 2) {
            binding.emptyText.setText(R.string.social_search_prompt)
            binding.emptyText.isVisible = true
            return
        }
        items = mutableListOf()
        adapter.submitList(emptyList())
        cursor = null
        loadSearch(query)
    }

    private fun loadSearch(query: String) {
        if (loading) return
        if (!ensureReady()) return
        loading = true
        binding.loadingBar.isVisible = true
        lifecycleScope.launch {
            try {
                items = social.searchUsers(query).toMutableList()
                adapter.submitList(items.toList())
                binding.emptyText.setText(R.string.social_search_empty)
                binding.emptyText.isVisible = items.isEmpty()
            } catch (error: CloudException) {
                showError(error)
            } finally {
                loading = false
                binding.loadingBar.isVisible = false
            }
        }
    }

    private fun load(reset: Boolean) {
        if (loading) return
        if (!reset && cursor == null) return
        if (!ensureReady()) return
        loading = true
        binding.loadingBar.isVisible = true
        lifecycleScope.launch {
            try {
                if (reset) {
                    items = mutableListOf()
                    cursor = null
                }
                val page = social.getFollowList(
                    mode = if (mode == MODE_FOLLOWING) "following" else "followers",
                    targetUid = targetUid,
                    cursor = cursor,
                )
                cursor = page.nextCursor
                val existing = items.map { it.uid }.toSet()
                items.addAll(page.users.filterNot { it.uid in existing })
                adapter.submitList(items.toList())
                binding.emptyText.setText(R.string.social_list_empty)
                binding.emptyText.isVisible = items.isEmpty()
            } catch (error: CloudException) {
                showError(error)
            } finally {
                loading = false
                binding.loadingBar.isVisible = false
            }
        }
    }

    private fun toggleFollow(user: SocialUser, follow: Boolean) {
        if (!ensureReady()) return
        lifecycleScope.launch {
            try {
                if (follow) social.follow(user.uid) else social.unfollow(user.uid)
                val index = items.indexOfFirst { it.uid == user.uid }
                if (index >= 0) {
                    items[index] = items[index].copy(isFollowing = follow)
                    adapter.submitList(items.toList())
                }
            } catch (error: CloudException) {
                showError(error)
            }
        }
    }

    private fun ensureReady(): Boolean = when {
        !social.isConfigured -> {
            Snackbar.make(
                binding.root,
                R.string.cloud_error_not_configured,
                Snackbar.LENGTH_LONG,
            ).show()
            false
        }

        auth.currentUser() == null -> {
            Snackbar.make(binding.root, R.string.feed_empty_signed_out_title, Snackbar.LENGTH_LONG)
                .show()
            false
        }

        else -> true
    }

    private fun showError(error: CloudException) {
        Snackbar.make(
            binding.root,
            CloudTexts.error(this, error.error),
            Snackbar.LENGTH_LONG,
        ).show()
    }

    companion object {
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_UID = "uid"
        const val MODE_FOLLOWERS = "followers"
        const val MODE_FOLLOWING = "following"
        const val MODE_SEARCH = "search"

        fun followersIntent(context: Context, uid: String? = null): Intent =
            Intent(context, SocialListActivity::class.java)
                .putExtra(EXTRA_MODE, MODE_FOLLOWERS)
                .putExtra(EXTRA_UID, uid)

        fun followingIntent(context: Context, uid: String? = null): Intent =
            Intent(context, SocialListActivity::class.java)
                .putExtra(EXTRA_MODE, MODE_FOLLOWING)
                .putExtra(EXTRA_UID, uid)

        fun searchIntent(context: Context): Intent =
            Intent(context, SocialListActivity::class.java)
                .putExtra(EXTRA_MODE, MODE_SEARCH)
    }
}

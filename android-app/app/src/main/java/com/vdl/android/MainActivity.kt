package com.vdl.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import com.vdl.android.databinding.ActivityMainBinding
import com.vdl.android.ui.DownloadFragment
import com.vdl.android.ui.LibraryFragment
import com.vdl.android.ui.SettingsFragment
import com.vdl.android.ui.TimelineFragment

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var timelineFragment: TimelineFragment
    private lateinit var downloadFragment: DownloadFragment
    private lateinit var libraryFragment: LibraryFragment
    private lateinit var settingsFragment: SettingsFragment

    /** 当前 Tab 的唯一真实来源；界面高亮与 Fragment 可见性都由它驱动。 */
    private var currentTabId: Int = R.id.nav_download

    private val mediaPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, 0)
            insets
        }

        val fragmentManager = supportFragmentManager
        if (savedInstanceState == null) {
            timelineFragment = TimelineFragment()
            downloadFragment = DownloadFragment()
            libraryFragment = LibraryFragment()
            settingsFragment = SettingsFragment()
            fragmentManager.beginTransaction()
                .add(R.id.fragment_container, timelineFragment, TAG_TIMELINE)
                .add(R.id.fragment_container, downloadFragment, TAG_DOWNLOAD)
                .add(R.id.fragment_container, libraryFragment, TAG_LIBRARY)
                .add(R.id.fragment_container, settingsFragment, TAG_SETTINGS)
                .hide(libraryFragment)
                .hide(settingsFragment)
                .hide(timelineFragment)
                .commitNow()
        } else {
            timelineFragment = fragmentManager.findFragmentByTag(TAG_TIMELINE)
                as? TimelineFragment ?: TimelineFragment()
            downloadFragment = fragmentManager.findFragmentByTag(TAG_DOWNLOAD)
                as? DownloadFragment ?: DownloadFragment()
            libraryFragment = fragmentManager.findFragmentByTag(TAG_LIBRARY)
                as? LibraryFragment ?: LibraryFragment()
            settingsFragment = fragmentManager.findFragmentByTag(TAG_SETTINGS)
                as? SettingsFragment ?: SettingsFragment()
        }

        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_timeline, R.id.nav_download, R.id.nav_library, R.id.nav_my -> {
                    currentTabId = item.itemId
                    applyTab(item.itemId)
                    true
                }
                else -> false
            }
        }

        // 冷启动默认「下载」；重建/恢复时沿用上次的 Tab。
        // 显式同步一次，避免底部高亮与页面内容不一致（选中项未变化时不会触发回调）。
        selectTab(savedInstanceState?.getInt(KEY_CURRENT_TAB) ?: R.id.nav_download)

        if (savedInstanceState == null) {
            requestMediaPermissionIfNeeded()
        }
        if (savedInstanceState == null) {
            handleSharedLink(intent)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_CURRENT_TAB, currentTabId)
    }

    /** Android 10+ 的视频库需要读取权限，才能列出重装前已发布的视频。 */
    private fun requestMediaPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_VIDEO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
        val granted = ContextCompat.checkSelfPermission(this, permission) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) mediaPermissionLauncher.launch(permission)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleSharedLink(intent)
    }

    private fun handleSharedLink(activityIntent: Intent?) {
        val url = activityIntent?.getStringExtra(EXTRA_SHARED_LINK)
            ?.takeIf { it.isNotBlank() }
            ?: return
        activityIntent.removeExtra(EXTRA_SHARED_LINK)
        openDownloadTab()
        downloadFragment.queueSharedLink(url)
    }

    /**
     * 切换 Tab 的唯一入口：先更新高亮，再同步 Fragment 可见性。
     * 当高亮已经是目标项时不会触发选中回调，因此需要主动调用 [applyTab]。
     */
    private fun selectTab(itemId: Int) {
        if (itemId != R.id.nav_timeline &&
            itemId != R.id.nav_download &&
            itemId != R.id.nav_library &&
            itemId != R.id.nav_my
        ) {
            return
        }
        currentTabId = itemId
        if (binding.bottomNav.selectedItemId == itemId) {
            applyTab(itemId)
        } else {
            binding.bottomNav.selectedItemId = itemId
        }
    }

    /** 让 Fragment 可见性与 [itemId] 完全一致，重复调用结果相同。 */
    private fun applyTab(itemId: Int) {
        when (itemId) {
            R.id.nav_timeline ->
                showTab(timelineFragment, downloadFragment, libraryFragment, settingsFragment)
            R.id.nav_download ->
                showTab(downloadFragment, timelineFragment, libraryFragment, settingsFragment)
            R.id.nav_library ->
                showTab(libraryFragment, timelineFragment, downloadFragment, settingsFragment)
            R.id.nav_my ->
                showTab(settingsFragment, timelineFragment, downloadFragment, libraryFragment)
        }
    }

    private fun showTab(show: Fragment, vararg hide: Fragment) {
        val transaction = supportFragmentManager.beginTransaction().show(show)
        hide.forEach { transaction.hide(it) }
        // 同步提交，避免快速切换时事务排队导致高亮与页面短暂错位。
        transaction.commitNow()
    }

    fun openLibraryTab() {
        selectTab(R.id.nav_library)
    }

    fun openDownloadTab() {
        selectTab(R.id.nav_download)
    }

    fun openMyTab() {
        selectTab(R.id.nav_my)
    }

    companion object {
        const val EXTRA_SHARED_LINK = "shared_link"

        private const val KEY_CURRENT_TAB = "current_tab_id"
        private const val TAG_TIMELINE = "timeline_fragment"
        private const val TAG_DOWNLOAD = "download_fragment"
        private const val TAG_LIBRARY = "library_fragment"
        private const val TAG_SETTINGS = "settings_fragment"
    }
}

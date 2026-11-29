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
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.ViewModelProvider
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.vdl.android.databinding.ActivityMainBinding
import com.vdl.android.data.LinkParser
import com.vdl.android.data.LinkResult
import com.vdl.android.download.DownloadViewModel
import com.vdl.android.ui.DownloadFragment
import com.vdl.android.ui.LibraryFragment
import com.vdl.android.ui.SettingsFragment
import com.vdl.android.ui.TimelineFragment

private val TAB_IDS = intArrayOf(
    R.id.nav_timeline,
    R.id.nav_download,
    R.id.nav_library,
    R.id.nav_my,
)

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var downloadViewModel: DownloadViewModel

    /** 当前 Tab 的唯一真实来源；底部高亮与 ViewPager2 页码都由它同步。 */
    private var currentTabId: Int = R.id.nav_download

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageSelected(position: Int) {
            val tabId = TAB_IDS[position.coerceIn(TAB_IDS.indices)]
            currentTabId = tabId
            syncPagerInput()
            if (binding.bottomNav.selectedItemId != tabId) {
                binding.bottomNav.selectedItemId = tabId
            }
        }
    }

    private val mediaPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())

            // 键盘弹出时不移动底部 Tab 栏：窗口不随键盘缩放，Tab 栏留在原位
            // （该区域被键盘覆盖），用根布局的底部内边距把页面内容抬到键盘上方。
            val keyboardVisible = ime.bottom > 0
            binding.bottomNav.isVisible = !keyboardVisible
            binding.navDivider.isVisible = !keyboardVisible
            view.setPadding(bars.left, bars.top, bars.right, ime.bottom)
            insets
        }

        downloadViewModel = ViewModelProvider(this)[DownloadViewModel::class.java]

        binding.pager.adapter = MainPagerAdapter(this)
        // 保留全部四个页面，切页时列表滚动位置与筛选状态不会丢失。
        binding.pager.offscreenPageLimit = TAB_IDS.size - 1
        binding.pager.registerOnPageChangeCallback(pageChangeCallback)

        binding.bottomNav.setOnItemSelectedListener { item ->
            val index = TAB_IDS.indexOf(item.itemId)
            if (index < 0) return@setOnItemSelectedListener false
            currentTabId = item.itemId
            if (binding.pager.currentItem != index) {
                binding.pager.setCurrentItem(index, true)
            }
            true
        }

        // 冷启动默认「下载」；重建/恢复时沿用上次的 Tab。
        selectTab(savedInstanceState?.getInt(KEY_CURRENT_TAB) ?: R.id.nav_download, smooth = false)

        if (savedInstanceState == null) {
            requestMediaPermissionIfNeeded()
        }
        if (savedInstanceState == null) {
            handleSharedLink(intent)
        }
    }

    override fun onDestroy() {
        binding.pager.unregisterOnPageChangeCallback(pageChangeCallback)
        super.onDestroy()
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
        val sharedLinks = activityIntent?.getStringArrayListExtra(EXTRA_SHARED_LINKS)
        if (!sharedLinks.isNullOrEmpty()) {
            activityIntent.removeExtra(EXTRA_SHARED_LINKS)
            val links = sharedLinks.mapNotNull {
                (LinkParser.parse(it) as? LinkResult.Valid)?.link
            }
            if (links.isNotEmpty()) {
                downloadViewModel.enqueueSharedBatch(links)
                openDownloadTab()
            }
            return
        }

        val url = activityIntent?.getStringExtra(EXTRA_SHARED_LINK)
            ?.takeIf { it.isNotBlank() }
            ?: return
        activityIntent.removeExtra(EXTRA_SHARED_LINK)
        downloadViewModel.queueSharedLink(url)
        openDownloadTab()
    }

    /**
     * 切换 Tab 的唯一入口：同时更新 ViewPager2 与底部高亮。
     * 当目标已经是当前页时不会触发回调，因此这里也主动同步高亮。
     */
    private fun selectTab(itemId: Int, smooth: Boolean = true) {
        val index = TAB_IDS.indexOf(itemId)
        if (index < 0) return
        currentTabId = itemId
        if (binding.pager.currentItem != index) {
            binding.pager.setCurrentItem(index, smooth)
        }
        syncPagerInput()
        if (binding.bottomNav.selectedItemId != itemId) {
            binding.bottomNav.selectedItemId = itemId
        }
    }

    /**
     * 时间轴页内部自己处理左右滑动（在「关注动态」与「我的下载」之间切换），
     * 因此停在该页时关闭外层翻页手势，避免滑动被外层抢先拦截。
     */
    private fun syncPagerInput() {
        binding.pager.isUserInputEnabled = currentTabId != R.id.nav_timeline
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

    private class MainPagerAdapter(activity: FragmentActivity) :
        FragmentStateAdapter(activity) {

        override fun getItemCount(): Int = TAB_IDS.size

        override fun createFragment(position: Int): Fragment = when (TAB_IDS[position]) {
            R.id.nav_timeline -> TimelineFragment()
            R.id.nav_library -> LibraryFragment()
            R.id.nav_my -> SettingsFragment()
            else -> DownloadFragment()
        }
    }

    companion object {
        const val EXTRA_SHARED_LINK = "shared_link"
        const val EXTRA_SHARED_LINKS = "shared_links"

        private const val KEY_CURRENT_TAB = "current_tab_id"
    }
}

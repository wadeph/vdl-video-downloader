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
import com.vdl.android.ui.TimelineFragment

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var timelineFragment: TimelineFragment
    private lateinit var downloadFragment: DownloadFragment
    private lateinit var libraryFragment: LibraryFragment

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
            fragmentManager.beginTransaction()
                .add(R.id.fragment_container, timelineFragment, TAG_TIMELINE)
                .add(R.id.fragment_container, downloadFragment, TAG_DOWNLOAD)
                .add(R.id.fragment_container, libraryFragment, TAG_LIBRARY)
                .hide(libraryFragment)
                .hide(timelineFragment)
                .commit()
        } else {
            timelineFragment = fragmentManager.findFragmentByTag(TAG_TIMELINE)
                as? TimelineFragment ?: TimelineFragment()
            downloadFragment = fragmentManager.findFragmentByTag(TAG_DOWNLOAD)
                as? DownloadFragment ?: DownloadFragment()
            libraryFragment = fragmentManager.findFragmentByTag(TAG_LIBRARY)
                as? LibraryFragment ?: LibraryFragment()
        }
        if (savedInstanceState == null) {
            fragmentManager.executePendingTransactions()
        }

        binding.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_timeline -> {
                    showTab(timelineFragment, downloadFragment, libraryFragment)
                    true
                }
                R.id.nav_download -> {
                    showTab(downloadFragment, timelineFragment, libraryFragment)
                    true
                }
                R.id.nav_library -> {
                    showTab(libraryFragment, timelineFragment, downloadFragment)
                    true
                }
                else -> false
            }
        }

        if (savedInstanceState == null) {
            requestMediaPermissionIfNeeded()
        }
        if (savedInstanceState == null) {
            handleSharedLink(intent)
        }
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

    private fun showTab(show: Fragment, vararg hide: Fragment) {
        val transaction = supportFragmentManager.beginTransaction().show(show)
        hide.forEach { transaction.hide(it) }
        transaction.commit()
    }

    fun openLibraryTab() {
        binding.bottomNav.selectedItemId = R.id.nav_library
    }

    fun openDownloadTab() {
        binding.bottomNav.selectedItemId = R.id.nav_download
    }

    companion object {
        const val EXTRA_SHARED_LINK = "shared_link"

        private const val TAG_TIMELINE = "timeline_fragment"
        private const val TAG_DOWNLOAD = "download_fragment"
        private const val TAG_LIBRARY = "library_fragment"
    }
}

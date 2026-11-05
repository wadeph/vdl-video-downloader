package com.vdl.android

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import com.vdl.android.databinding.ActivityMainBinding
import com.vdl.android.ui.DownloadFragment
import com.vdl.android.ui.LibraryFragment

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var downloadFragment: DownloadFragment
    private lateinit var libraryFragment: LibraryFragment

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
            downloadFragment = DownloadFragment()
            libraryFragment = LibraryFragment()
            fragmentManager.beginTransaction()
                .add(R.id.fragment_container, downloadFragment, TAG_DOWNLOAD)
                .add(R.id.fragment_container, libraryFragment, TAG_LIBRARY)
                .hide(libraryFragment)
                .commit()
        } else {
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
                R.id.nav_download -> {
                    showTab(downloadFragment, libraryFragment)
                    true
                }
                R.id.nav_library -> {
                    showTab(libraryFragment, downloadFragment)
                    true
                }
                else -> false
            }
        }

        if (savedInstanceState == null) {
            handleSharedLink(intent)
        }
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

    private fun showTab(show: Fragment, hide: Fragment) {
        supportFragmentManager.beginTransaction()
            .show(show)
            .hide(hide)
            .commit()
    }

    fun openLibraryTab() {
        binding.bottomNav.selectedItemId = R.id.nav_library
    }

    fun openDownloadTab() {
        binding.bottomNav.selectedItemId = R.id.nav_download
    }

    companion object {
        const val EXTRA_SHARED_LINK = "shared_link"

        private const val TAG_DOWNLOAD = "download_fragment"
        private const val TAG_LIBRARY = "library_fragment"
    }
}

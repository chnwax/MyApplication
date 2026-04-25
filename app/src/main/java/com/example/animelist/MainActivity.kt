package com.example.animelist

import android.os.Bundle
import android.view.View
import android.view.animation.AnimationUtils
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.viewpager2.widget.ViewPager2
import com.example.animelist.databinding.ActivityMainBinding

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    val viewModel: AnimeViewModel by viewModels()

    lateinit var settingsFragment: SettingsFragment
    var isSettingsVisible = false   // public so fragments can check

    // Callback registered by the active fragment to scroll its list to top
    var onScrollTopRequested: (() -> Unit)? = null
    var onScrollResetRequested: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyToActivity(this)
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        onBackPressedDispatcher.addCallback(this) {
            when {
                supportFragmentManager.findFragmentByTag("ai_recommend")?.isAdded == true -> hideAiRecommend()
                isSettingsVisible -> hideSettings()
                else -> { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        }

        settingsFragment = supportFragmentManager.findFragmentByTag("settings") as? SettingsFragment
            ?: SettingsFragment().also {
                supportFragmentManager.beginTransaction()
                    .add(R.id.settingsContainer, it, "settings")
                    .hide(it)
                    .commit()
            }

        if (savedInstanceState?.getBoolean("settings_visible", false) == true) {
            binding.viewPager.visibility = View.GONE
            binding.tabIndicatorBar.visibility = View.GONE
            binding.settingsContainer.visibility = View.VISIBLE
            isSettingsVisible = true
        }

        val pagerAdapter = MainPagerAdapter(this)
        binding.viewPager.adapter = pagerAdapter
        binding.viewPager.offscreenPageLimit = 2

        val savedPage = savedInstanceState?.getInt("current_page", 0) ?: 0
        binding.viewPager.setCurrentItem(savedPage, false)
        updateTabIndicator(savedPage)

        binding.viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                updateTabIndicator(position)
                hideScrollTopBtn()   // hide on tab switch until scroll fires
            }
        })

        binding.tabGeneral.setOnClickListener   { binding.viewPager.currentItem = 0 }
        binding.tabRomance.setOnClickListener   { binding.viewPager.currentItem = 1 }
        binding.tabWatchlist.setOnClickListener { binding.viewPager.currentItem = 2 }

        // Scroll-to-top floating button
        binding.btnScrollTop.setOnClickListener {
            onScrollTopRequested?.invoke()
            onScrollResetRequested?.invoke()   // resets fragment's totalDy counter
            hideScrollTopBtn()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("settings_visible", isSettingsVisible)
        outState.putInt("current_page", binding.viewPager.currentItem)
    }

    // Called by fragments when user scrolls down enough to show the button
    fun showScrollTopBtn(tintColor: Int? = null) {
        val btn = binding.btnScrollTop
        if (btn.visibility == View.VISIBLE) return
        tintColor?.let {
            btn.imageTintList = android.content.res.ColorStateList.valueOf(it)
        }
        btn.visibility = View.VISIBLE
        btn.alpha = 0f
        btn.animate().alpha(1f).setDuration(200).start()
    }

    fun hideScrollTopBtn() {
        val btn = binding.btnScrollTop
        if (btn.visibility != View.VISIBLE) return
        btn.animate().alpha(0f).setDuration(150).withEndAction {
            btn.visibility = View.INVISIBLE
        }.start()
    }

    fun switchToSettings(action: () -> Unit) {
        if (!isSettingsVisible) {
            binding.viewPager.visibility = View.GONE
            binding.tabIndicatorBar.visibility = View.GONE
            binding.btnScrollTop.visibility = View.INVISIBLE
            binding.settingsContainer.visibility = View.VISIBLE
            supportFragmentManager.beginTransaction().show(settingsFragment).commit()
            isSettingsVisible = true
        }
        supportFragmentManager.executePendingTransactions()
        action()
    }

    private fun hideSettings() {
        binding.viewPager.visibility = View.VISIBLE
        binding.tabIndicatorBar.visibility = View.VISIBLE
        binding.settingsContainer.visibility = View.GONE
        supportFragmentManager.beginTransaction().hide(settingsFragment).commit()
        isSettingsVisible = false
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    fun showAiRecommend() {
        binding.viewPager.visibility = View.GONE
        binding.tabIndicatorBar.visibility = View.GONE
        binding.btnScrollTop.visibility = View.INVISIBLE
        binding.settingsContainer.visibility = View.VISIBLE
        val frag = supportFragmentManager.findFragmentByTag("ai_recommend") as? AiRecommendFragment
            ?: AiRecommendFragment()
        supportFragmentManager.beginTransaction()
            .replace(R.id.settingsContainer, frag, "ai_recommend")
            .commit()
    }

    fun hideAiRecommend() {
        binding.viewPager.visibility = View.VISIBLE
        binding.tabIndicatorBar.visibility = View.VISIBLE
        binding.settingsContainer.visibility = View.GONE
        supportFragmentManager.findFragmentByTag("ai_recommend")?.let {
            supportFragmentManager.beginTransaction().remove(it).commit()
        }
    }

    private fun updateTabIndicator(page: Int) {
        val colorGeneral   = COLOR_TAB_GENERAL
        val colorRomance   = COLOR_TAB_ROMANCE
        val colorWatchlist = COLOR_TAB_WATCHLIST

        binding.dotGeneral.alpha   = if (page == 0) 1.0f else 0.25f
        binding.dotRomance.alpha   = if (page == 1) 1.0f else 0.25f
        binding.dotWatchlist.alpha = if (page == 2) 1.0f else 0.25f

        binding.dotGeneral.imageTintList   = android.content.res.ColorStateList.valueOf(colorGeneral)
        binding.dotRomance.imageTintList   = android.content.res.ColorStateList.valueOf(colorRomance)
        binding.dotWatchlist.imageTintList = android.content.res.ColorStateList.valueOf(colorWatchlist)

        binding.barGeneral.setBackgroundColor(colorGeneral)
        binding.barRomance.setBackgroundColor(colorRomance)
        binding.barWatchlist.setBackgroundColor(colorWatchlist)

        binding.barGeneral.alpha   = if (page == 0) 0.9f else 0.0f
        binding.barRomance.alpha   = if (page == 1) 0.9f else 0.0f
        binding.barWatchlist.alpha = if (page == 2) 0.9f else 0.0f
    }
    companion object {
        private val COLOR_TAB_GENERAL   = android.graphics.Color.parseColor("#c9a86c")
        private val COLOR_TAB_ROMANCE   = android.graphics.Color.parseColor("#ffb7c5")
        private val COLOR_TAB_WATCHLIST = android.graphics.Color.parseColor("#7dd4de")
    }

}

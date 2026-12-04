package com.example.animelist

import                android.os.Bundle
import android.view.View
import androidx.activity.addCallback
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.viewpager2.widget.ViewPager2
import com.example.animelist.databinding.ActivityMainBinding
import com.example.animelist.update.UpdatePrompt
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    val viewModel: AnimeViewModel by viewModels()

    lateinit var settingsFragment: SettingsFragment
    lateinit var aiRecommendFragment: AiRecommendFragment
    var isSettingsVisible = false   // public so fragments can check
    var isAiVisible = false

    // Callback registered by the active fragment to scroll its list to top
    var onScrollTopRequested: (() -> Unit)? = null
    var onScrollResetRequested: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyToActivity(this)
        super.onCreate(savedInstanceState)
        // Draw behind the system bars so the ambient artwork reaches the top of the screen instead
        // of stopping at a flat status bar band. Must precede setContentView.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setupSystemBars()
        // Nowsza wersja na GitHub Releases → okno „Dostępna aktualizacja” (raz na uruchomienie).
        UpdatePrompt.checkOnStart(this)

        onBackPressedDispatcher.addCallback(this) {
            when {
                isAiVisible                              -> hideAiRecommend()
                isSettingsVisible && settingsFragment.handleBack() -> { /* nav drawer closed */ }
                isSettingsVisible                        -> hideSettings()
                else -> {
                    // Hand this one press to the system, then re-arm. Since Android 12 Back on the
                    // root activity only moves the task to the background — the activity survives,
                    // and a callback left disabled made the next Back inside Settings/AI close the
                    // app instead of the overlay.
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        }

        settingsFragment = supportFragmentManager.findFragmentByTag("settings") as? SettingsFragment
            ?: SettingsFragment().also {
                supportFragmentManager.beginTransaction()
                    .add(R.id.settingsContainer, it, "settings")
                    .hide(it)
                    .commit()
            }

        aiRecommendFragment = supportFragmentManager.findFragmentByTag("ai_recommend") as? AiRecommendFragment
            ?: AiRecommendFragment().also {
                supportFragmentManager.beginTransaction()
                    .add(R.id.settingsContainer, it, "ai_recommend")
                    .hide(it)
                    .commit()
            }

        if (savedInstanceState?.getBoolean("ai_visible", false) == true) {
            binding.viewPager.visibility = View.GONE
            binding.tabIndicatorBar.visibility = View.GONE
            binding.settingsContainer.visibility = View.VISIBLE
            isAiVisible = true
        } else if (savedInstanceState?.getBoolean("settings_visible", false) == true) {
            binding.viewPager.visibility = View.GONE
            binding.tabIndicatorBar.visibility = View.GONE
            binding.settingsContainer.visibility = View.VISIBLE
            isSettingsVisible = true
        }

        val pagerAdapter = MainPagerAdapter(this)
        binding.viewPager.adapter = pagerAdapter
        binding.viewPager.offscreenPageLimit = 2
        // ViewPager2's internal RecyclerView spans the whole screen and is focusable. As soon as
        // the window leaves touch mode (Back gesture, any key) it takes focus and Android paints
        // its default focus highlight over it — a 12 % white veil that fogged the entire list and
        // only went away when the page lost focus (switching tier list). It is never a meaningful
        // focus target, so the highlight is switched off.
        binding.viewPager.defaultFocusHighlightEnabled = false
        (binding.viewPager.getChildAt(0) as? androidx.recyclerview.widget.RecyclerView)
            ?.defaultFocusHighlightEnabled = false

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

    /**
     * Both system bars are made transparent and the chrome is pushed clear of them by hand. The
     * status bar keeps a soft fade (see [SystemBars.tintTopScrim]) so the clock stays readable over
     * whatever artwork happens to be scrolling underneath it.
     */
    private fun setupSystemBars() {
        window.statusBarColor     = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        WindowCompat.getInsetsController(window, binding.root).isAppearanceLightStatusBars = false

        SystemBars.sizeTopScrim(binding.topScrim, dp(18))
        SystemBars.marginBottom(binding.tabIndicatorBar, dp(22))
        SystemBars.marginBottom(binding.btnScrollTop, dp(22))
        SystemBars.heightPlusNav(binding.navScrim, dp(132))
        SystemBars.padTopAndBottom(binding.settingsContainer)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    /** The background colour of every screen that inflates under [R.style.Theme_AnimeApp_SettingsDark]. */
    private fun settingsDeepColor() =
        androidx.core.content.ContextCompat.getColor(this, R.color.settings_deep)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("settings_visible", isSettingsVisible)
        outState.putBoolean("ai_visible", isAiVisible)
        outState.putInt("current_page", binding.viewPager.currentItem)
    }

    /** The floating tab pill, when on screen — snackbars anchor above it instead of covering it. */
    fun bottomChromeAnchor(): View? = binding.tabIndicatorBar.takeIf { it.isShown }

    /** True while the hide animation runs: the button is still VISIBLE but on its way out. */
    private var scrollTopHiding = false

    // Called by fragments when user scrolls down enough to show the button
    fun showScrollTopBtn(tintColor: Int? = null) {
        val btn = binding.btnScrollTop
        tintColor?.let {
            btn.imageTintList = android.content.res.ColorStateList.valueOf(it)
        }
        // A show that arrives mid-hide used to be dropped (still VISIBLE), after which the hide
        // finished and the button stayed gone although the list was scrolled down.
        if (btn.visibility == View.VISIBLE && !scrollTopHiding) return
        btn.animate().cancel()
        scrollTopHiding = false
        btn.visibility = View.VISIBLE
        btn.alpha = 0f
        btn.scaleX = 0.8f
        btn.scaleY = 0.8f
        btn.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(200)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.4f)).start()
    }

    fun hideScrollTopBtn() {
        val btn = binding.btnScrollTop
        if (btn.visibility != View.VISIBLE || scrollTopHiding) return
        scrollTopHiding = true
        btn.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(150).withEndAction {
            if (scrollTopHiding) btn.visibility = View.INVISIBLE
            scrollTopHiding = false
        }.start()
    }

    fun switchToSettings(action: () -> Unit) {
        if (!isSettingsVisible) {
            // Settings inflates under Theme.AnimeApp.SettingsDark, whose colorBgDeep is a fixed
            // neutral rather than the active theme's — so reading the *activity* theme here paints
            // a strip a shade off the page it sits on. Take the colour the fragment actually uses.
            SystemBars.solidTopScrim(binding.topScrim, settingsDeepColor())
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

    fun hideSettings() {
        binding.viewPager.visibility = View.VISIBLE
        binding.tabIndicatorBar.visibility = View.VISIBLE
        binding.settingsContainer.visibility = View.GONE
        supportFragmentManager.beginTransaction().hide(settingsFragment).commit()
        isSettingsVisible = false
        restoreTabStatusBar()
    }

    fun showAiRecommend() {
        SystemBars.solidTopScrim(binding.topScrim, ThemeManager.bgDeepColor(this))
        binding.viewPager.visibility = View.GONE
        binding.tabIndicatorBar.visibility = View.GONE
        binding.btnScrollTop.visibility = View.INVISIBLE
        binding.settingsContainer.visibility = View.VISIBLE
        supportFragmentManager.beginTransaction()
            .hide(settingsFragment)
            .show(aiRecommendFragment)
            .commit()
        isAiVisible = true
    }

    fun hideAiRecommend() {
        binding.viewPager.visibility = View.VISIBLE
        binding.tabIndicatorBar.visibility = View.VISIBLE
        binding.settingsContainer.visibility = View.GONE
        supportFragmentManager.beginTransaction().hide(aiRecommendFragment).commit()
        isAiVisible = false
        restoreTabStatusBar()
    }

    private fun updateTabIndicator(page: Int) {
        val tab = tabForPage(page)
        SystemBars.tintTopScrim(binding.topScrim, ThemeManager.bgDeepForTab(this, tab))

        val colorGeneral   = COLOR_TAB_GENERAL
        val colorRomance   = COLOR_TAB_ROMANCE
        val colorWatchlist = COLOR_TAB_WATCHLIST

        applyTab(binding.barGeneral,   binding.dotGeneral,   colorGeneral,   page == 0)
        applyTab(binding.barRomance,   binding.dotRomance,   colorRomance,   page == 1)
        applyTab(binding.barWatchlist, binding.dotWatchlist, colorWatchlist, page == 2)
    }

    /** Active tab = full-strength icon over an accent underline bar. */
    private fun applyTab(bar: View, icon: android.widget.ImageView, color: Int, active: Boolean) {
        bar.setBackgroundColor(color)
        icon.imageTintList = android.content.res.ColorStateList.valueOf(color)
        icon.alpha = if (active) 1.0f else 0.25f
        bar.alpha  = if (active) 0.9f else 0.0f
    }
    /** Pages 0 and 2 are flips, so which list they show depends on the current side. */
    private fun tabForPage(page: Int): ListType = when (page) {
        0 -> supportFragmentManager.fragments
            .filterIsInstance<TierFlipFragment>().firstOrNull()?.currentTab() ?: ListType.GENERAL
        1 -> ListType.ROMANCE
        else -> supportFragmentManager.fragments
            .filterIsInstance<WatchFlipFragment>().firstOrNull()?.currentTab() ?: ListType.WATCHLIST
    }

    /** Called by [TierFlipFragment] / [WatchFlipFragment] once the new side is visible. */
    fun onFlipSideChanged(tab: ListType) {
        SystemBars.tintTopScrim(binding.topScrim, ThemeManager.bgDeepForTab(this, tab))
    }

    private fun restoreTabStatusBar() {
        val page = binding.viewPager.currentItem
        val tab = tabForPage(page)
        SystemBars.tintTopScrim(binding.topScrim, ThemeManager.bgDeepForTab(this, tab))
    }

    companion object {
        private val COLOR_TAB_GENERAL   = android.graphics.Color.parseColor("#c9a86c")
        private val COLOR_TAB_ROMANCE   = android.graphics.Color.parseColor("#ffb7c5")
        private val COLOR_TAB_WATCHLIST = android.graphics.Color.parseColor("#7dd4de")
    }

}

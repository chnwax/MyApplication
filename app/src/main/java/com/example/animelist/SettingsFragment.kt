package com.example.animelist
import dagger.hilt.android.AndroidEntryPoint

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.example.animelist.databinding.FragmentSettingsBinding

@AndroidEntryPoint
class SettingsFragment : BaseSettingsFragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private enum class Tab { BACKUP, HISTORIA, ZDJECIA, ANIME, DANE, MOTYW, AI_PROMPTS, AKTUALIZACJE }
    private var currentTab: Tab? = null
    private var contentVisible = false

    private val tabFragments = mutableMapOf<Tab, Fragment>()

    private data class NavEntry(val tab: Tab, val label: String, val iconRes: Int)

    private val navEntries = listOf(
        NavEntry(Tab.BACKUP,     "Backup",     R.drawable.ic_nav_backup),
        NavEntry(Tab.HISTORIA,   "Historia",   R.drawable.ic_nav_history),
        NavEntry(Tab.ZDJECIA,    "Zdjęcia",    R.drawable.ic_nav_images),
        NavEntry(Tab.ANIME,      "Anime",      R.drawable.ic_nav_anime),
        NavEntry(Tab.DANE,       "Dane",       R.drawable.ic_nav_data),
        NavEntry(Tab.MOTYW,      "Motyw",      R.drawable.ic_nav_theme),
        NavEntry(Tab.AI_PROMPTS, "AI Prompty", R.drawable.ic_tab_ai),
        NavEntry(Tab.AKTUALIZACJE, "Aktualizacje", R.drawable.ic_nav_update),
    )

    private fun getOrCreate(tab: Tab): Fragment = tabFragments.getOrPut(tab) {
        when (tab) {
            Tab.BACKUP     -> BackupSettingsFragment()
            Tab.HISTORIA   -> HistorySettingsFragment()
            Tab.ZDJECIA    -> ImagesSettingsFragment()
            Tab.ANIME      -> AnimeSettingsFragment()
            Tab.DANE       -> DataSettingsFragment()
            Tab.MOTYW      -> ThemeSettingsFragment()
            Tab.AI_PROMPTS -> AiPromptsSettingsFragment()
            Tab.AKTUALIZACJE -> UpdateSettingsFragment()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupNav()

        binding.btnCloseSettings.setOnClickListener {
            if (!handleBack()) (activity as? MainActivity)?.hideSettings()
        }
        binding.btnBackToNav.setOnClickListener { hideContent() }

        val restoredTab = savedInstanceState?.getString("tab")
            ?.let { runCatching { Tab.valueOf(it) }.getOrNull() }
        if (restoredTab != null) {
            showContent(restoredTab, animate = false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        currentTab?.let { outState.putString("tab", it.name) }
    }

    fun handleBack(): Boolean {
        return if (contentVisible) { hideContent(); true } else false
    }

    private fun showContent(tab: Tab, animate: Boolean = true) {
        currentTab = tab
        contentVisible = true

        childFragmentManager.beginTransaction()
            .replace(R.id.settingsContentFrame, getOrCreate(tab))
            .commit()

        binding.tvSettingsTabTitle.text = tabTitle(tab)

        if (animate) {
            val w = binding.root.width.toFloat()
            binding.contentLayer.translationX = w
            binding.contentLayer.visibility = View.VISIBLE
            binding.contentLayer.animate()
                .translationX(0f)
                .setDuration(280)
                .setInterpolator(DecelerateInterpolator(1.4f))
                .start()
            binding.navLayer.animate()
                .translationX(-w * 0.28f)
                .setDuration(280)
                .setInterpolator(DecelerateInterpolator(1.4f))
                .start()
        } else {
            binding.contentLayer.translationX = 0f
            binding.contentLayer.visibility = View.VISIBLE
            binding.navLayer.translationX = 0f
        }
    }

    private fun hideContent() {
        if (!contentVisible) return
        contentVisible = false
        val w = binding.root.width.toFloat()
        binding.contentLayer.animate()
            .translationX(w)
            .setDuration(240)
            .setInterpolator(AccelerateInterpolator(1.4f))
            .withEndAction {
                if (_binding != null) {
                    binding.contentLayer.visibility = View.GONE
                    binding.contentLayer.translationX = 0f
                }
            }
            .start()
        binding.navLayer.animate()
            .translationX(0f)
            .setDuration(240)
            .setInterpolator(AccelerateInterpolator(1.4f))
            .start()
    }

    private fun setupNav() {
        val inflater = layoutInflater
        val density  = resources.displayMetrics.density
        // Divider is inset past the icon chip so the rule starts at the label,
        // which is what makes a settings list read as grouped rather than striped.
        val dividerColor = androidx.core.content.ContextCompat.getColor(
            requireContext(), R.color.stroke_subtle
        )
        navEntries.forEachIndexed { idx, entry ->
            if (idx > 0) {
                val divider = View(requireContext()).apply {
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        (1 * density).toInt()
                    ).also { it.marginStart = (68 * density).toInt() }
                    setBackgroundColor(dividerColor)
                }
                binding.settingsNavList.addView(divider)
            }
            val v = inflater.inflate(R.layout.item_settings_nav, binding.settingsNavList, false)
            // Tint stays on the layout's ?attr/colorPrimary so every row matches
            // the active theme instead of a fixed per-row hue.
            v.findViewById<ImageView>(R.id.navIcon).setImageResource(entry.iconRes)
            v.findViewById<TextView>(R.id.navLabel).text = entry.label
            v.setOnClickListener { showContent(entry.tab) }
            binding.settingsNavList.addView(v)
        }
    }

    private fun tabTitle(tab: Tab) = when (tab) {
        Tab.BACKUP     -> "Backup"
        Tab.HISTORIA   -> "Historia"
        Tab.ZDJECIA    -> "Zdjęcia"
        Tab.ANIME      -> "Anime"
        Tab.DANE       -> "Dane"
        Tab.MOTYW      -> "Motyw"
        Tab.AI_PROMPTS -> "AI Prompty"
        Tab.AKTUALIZACJE -> "Aktualizacje"
    }

    fun preselectCropFor(item: AnimeItem, type: ListType) {
        showContent(Tab.ZDJECIA)
        (getOrCreate(Tab.ZDJECIA) as? ImagesSettingsFragment)?.preselectCrop(item, type)
    }

    override fun onDestroyView() {
        binding.contentLayer.animate().cancel()
        binding.navLayer.animate().cancel()
        super.onDestroyView()
        _binding = null
    }
}

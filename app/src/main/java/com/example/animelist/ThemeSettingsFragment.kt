package com.example.animelist
import dagger.hilt.android.AndroidEntryPoint

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.fragment.app.Fragment
import com.example.animelist.databinding.FragmentSettingsMotywBinding

@AndroidEntryPoint
class ThemeSettingsFragment : BaseSettingsFragment() {

    private var _binding: FragmentSettingsMotywBinding? = null
    private val binding get() = _binding!!

    private var currentTab = ListType.GENERAL

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsMotywBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        refreshThemeTab()
    }

    private fun refreshThemeTab() {
        if (_binding == null) return
        val container = binding.llThemeCards
        container.removeAllViews()

        val ctx     = requireContext()
        val density = resources.displayMetrics.density
        val dp6     = (6  * density).toInt()
        val dp8     = (8  * density).toInt()
        val dp10    = (10 * density).toInt()
        val dp12    = (12 * density).toInt()
        val dp14    = (14 * density).toInt()
        val dp16    = (16 * density).toInt()
        val dp44    = (44 * density).toInt()

        // ── Tab selector ──────────────────────────────────────────────────────
        val tabRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp16 }
        }

        // Five entries share one row, so the two flat lists use their short screen titles.
        val tabs = listOf(
            "Ogólna"    to ListType.GENERAL,
            "Manga"     to ListType.MANGA,
            "Romans"    to ListType.ROMANCE,
            "Watchlist" to ListType.WATCHLIST,
            "Readlist"  to ListType.READLIST
        )
        tabs.forEachIndexed { index, (label, tab) ->
            val isSelected = tab == currentTab
            val tabColor = ThemeManager.primaryColorForTab(ctx, tab)
            val btnTab = com.google.android.material.button.MaterialButton(
                ctx, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = label
                textSize = 10f
                letterSpacing = 0.02f
                isAllCaps = false
                setPadding(dp6, 0, dp6, 0)
                layoutParams = LinearLayout.LayoutParams(
                    0, (34 * density).toInt(), 1f
                ).apply { marginEnd = if (index < tabs.lastIndex) dp6 else 0 }
                val strokeAlpha = if (isSelected) 200 else 80
                strokeColor = android.content.res.ColorStateList.valueOf(
                    Color.argb(strokeAlpha, Color.red(tabColor), Color.green(tabColor), Color.blue(tabColor))
                )
                backgroundTintList = android.content.res.ColorStateList.valueOf(
                    if (isSelected) Color.argb(40, Color.red(tabColor), Color.green(tabColor), Color.blue(tabColor))
                    else Color.TRANSPARENT
                )
                setTextColor(if (isSelected) tabColor
                             else androidx.core.content.ContextCompat.getColor(ctx, R.color.text_secondary))
                setOnClickListener {
                    if (currentTab != tab) {
                        currentTab = tab
                        refreshThemeTab()
                    }
                }
            }
            tabRow.addView(btnTab)
        }
        container.addView(tabRow)

        // ── Theme cards for currentTab ─────────────────────────────────────────
        val currentTheme = ThemeManager.getTabTheme(ctx, currentTab)

        AppTheme.entries.forEach { theme ->
            val isSelected  = theme == currentTheme
            val accentColor = Color.parseColor(theme.primaryHex)

            val card = com.google.android.material.card.MaterialCardView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp8 }
                radius        = dp14.toFloat()
                cardElevation = 0f
                strokeWidth   = if (isSelected) (2 * density).toInt() else (1 * density).toInt()
                strokeColor   = if (isSelected) accentColor
                                else Color.parseColor("#33FFFFFF")
                setCardBackgroundColor(
                    if (isSelected)
                        Color.argb(40, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
                    else
                        androidx.core.content.ContextCompat.getColor(ctx, R.color.glass_card_bg)
                )
            }

            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity     = android.view.Gravity.CENTER_VERTICAL
                setPadding(dp16, dp12, dp16, dp12)
            }

            val colorDot = android.widget.TextView(ctx).apply {
                text     = theme.emoji
                textSize = 22f
                layoutParams = LinearLayout.LayoutParams(dp44, dp44).apply { marginEnd = dp12 }
                gravity  = android.view.Gravity.CENTER
                background = android.graphics.drawable.GradientDrawable().apply {
                    shape = android.graphics.drawable.GradientDrawable.OVAL
                    setColor(Color.argb(30, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                    setStroke((1 * density).toInt(),
                        Color.argb(80, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                }
            }

            val tvLabel = android.widget.TextView(ctx).apply {
                text      = theme.labelPl
                textSize  = 15f
                setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.text_primary))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val tvActive = android.widget.TextView(ctx).apply {
                text          = if (isSelected) "✓  AKTYWNY" else ""
                textSize      = 10f
                setTextColor(accentColor)
                letterSpacing = 0.06f
                typeface      = android.graphics.Typeface.DEFAULT_BOLD
            }

            row.addView(colorDot)
            row.addView(tvLabel)
            row.addView(tvActive)
            card.addView(row)

            card.setOnClickListener {
                if (theme == currentTheme) return@setOnClickListener
                ThemeManager.setTabTheme(ctx, currentTab, theme)
                requireActivity().recreate()
            }

            container.addView(card)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

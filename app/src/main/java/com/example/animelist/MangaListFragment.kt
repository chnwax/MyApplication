package com.example.animelist

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import com.example.animelist.databinding.FragmentMangaListBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MangaListFragment : BaseListFragment() {

    private var _binding: FragmentMangaListBinding? = null
    private val binding get() = _binding!!

    override val listType        = ListType.MANGA
    override val isRomance       = false
    override val mainHeaderId    = 3000L
    override val scrollColor: Int
        get() = ThemeManager.primaryColorForTab(requireContext(), ListType.MANGA)

    override fun rv()          = binding.rvMain
    override fun emptyView()   = binding.tvEmpty
    override fun rootView()    = binding.root
    override fun ambientView() = binding.ivAmbient

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val tabTheme = ThemeManager.getTabTheme(requireContext(), ListType.MANGA)
        val themed = if (tabTheme.styleRes != 0)
            inflater.cloneInContext(ContextThemeWrapper(requireContext(), tabTheme.styleRes))
        else inflater
        _binding = FragmentMangaListBinding.inflate(themed, container, false)
        return binding.root
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    override fun bindMainHeader(v: View) {
        val accent = ThemeManager.primaryColorForTab(v.context, ListType.MANGA)
        val accentList = ColorStateList.valueOf(accent)
        val stroke = ColorStateList.valueOf(
            Color.argb(60, Color.red(accent), Color.green(accent), Color.blue(accent))
        )

        v.findViewById<TextView>(R.id.tvTitle).setText(R.string.title_manga_list)
        v.findViewById<View>(R.id.viewAccentBar).setBackgroundColor(accent)

        v.findViewById<MaterialButton>(R.id.btnFlip).apply {
            visibility = View.VISIBLE
            iconTint = accentList
            strokeColor = stroke
            setOnClickListener { (parentFragment as? TierFlipFragment)?.flip() }
        }
        v.findViewById<MaterialButton>(R.id.btnAdd).apply {
            backgroundTintList = accentList
            setTextColor(Color.WHITE)
            setOnClickListener { showAddDialog("Szukaj mangi") }
        }
        v.findViewById<MaterialButton>(R.id.btnSearch).apply {
            iconTint = accentList
            strokeColor = stroke
            setOnClickListener { showSearchDialog() }
        }
        v.findViewById<MaterialButton>(R.id.btnScroll).apply {
            iconTint = accentList
            strokeColor = stroke
            setOnClickListener { scrollToListEnd() }
        }
        v.findViewById<MaterialButton>(R.id.btnImport).apply {
            iconTint = accentList
            strokeColor = stroke
            setOnClickListener {
                (activity as? MainActivity)?.run { if (!isSettingsVisible) switchToSettings {} }
            }
        }
        v.findViewById<MaterialButton>(R.id.btnCopy).apply {
            iconTint = accentList
            strokeColor = stroke
            setOnClickListener { anchor ->
                ListOptionsPopup.show(
                    anchor = anchor,
                    accent = accent,
                    showSeparator = true,
                    onAddSeparator = { showSeparatorDialog() },
                    onImport = { showImportDialog("Importuj do Mangi") },
                    onCopy = { copyToClipboard("=== Lista Manga ===", "Manga Tier List") },
                    onCopyAll = { ListOptionsPopup.copyAllLists(requireContext(), vm) },
                    onCopySelected = {
                        ListOptionsPopup.showCopyListsPicker(
                            ThemeManager.themedContextForTab(requireContext(), listType), vm
                        )
                    },
                )
            }
        }
        countText = v.findViewById(R.id.tvCount)
        countText?.setTextColor(accent)
        countText?.text = countLabel(vm.mangaList.value?.size ?: 0)
    }

    override fun countLabel(count: Int): String = PolishPlural.format(count, "manga", "mangi", "mang")

    override fun showSeparatorDialog() {
        if (!isAdded) return
        val tiers = AnimeAdapter.TIER_ORDER.toTypedArray()
        MaterialAlertDialogBuilder(
            ThemeManager.themedContextForTab(requireContext(), ListType.MANGA)
        )
            .setTitle("Dodaj separator")
            .setItems(tiers) { _, which ->
                val label = tiers[which]
                vm.addSeparator(listType, label)
                Toast.makeText(requireContext(), "Dodano separator: $label", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }
}

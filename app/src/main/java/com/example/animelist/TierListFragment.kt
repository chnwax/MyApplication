package com.example.animelist

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.animelist.databinding.FragmentTierListBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class TierListFragment : BaseListFragment() {

    private var _binding: FragmentTierListBinding? = null
    private val binding get() = _binding!!

    override val listType        = ListType.GENERAL
    override val isRomance       = false
    override val mainHeaderId    = 1000L
    override val sectionHeaderId = 1001L
    override val scrollColor: Int
        get() = ThemeManager.primaryColor(requireContext())

    override fun rv()        = binding.rvMain
    override fun emptyView() = binding.tvEmpty
    override fun rootView()  = binding.root

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentTierListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    override fun bindMainHeader(v: View) {
        v.findViewById<TextView>(R.id.tvTitle).setText(R.string.title_tier_list)
        v.findViewById<View>(R.id.btnAdd).setOnClickListener { showAddDialog("Szukaj anime") }
        v.findViewById<View>(R.id.btnImport).setOnClickListener {
            (activity as? MainActivity)?.run { if (!isSettingsVisible) switchToSettings {} }
        }
        v.findViewById<View>(R.id.btnCopy).setOnClickListener { anchor ->
            ListOptionsPopup.show(
                anchor = anchor,
                accent = ThemeManager.primaryColor(requireContext()),
                showSeparator = true,
                onAddSeparator = { showSeparatorDialog() },
                onImport = { showImportDialog("Importuj do Ogólnej") },
                onCopy = { copyToClipboard("=== Lista Ogólna ===", "Tier List") },
                onCopyAll = { ListOptionsPopup.copyAllLists(requireContext(), vm) },
            )
        }
        countText = v.findViewById(R.id.tvCount)
        val n = vm.generalList.value?.size ?: 0
        countText?.text = "$n anime"
    }

    override fun bindSectionHeader(v: View) {
        v.findViewById<TextView>(R.id.tvSectionTitle).apply {
            text = "OGÓLNA"
            setTextColor(ThemeManager.primaryColor(context))
        }
        v.findViewById<View>(R.id.viewAccent).setBackgroundResource(R.drawable.bg_section_accent_gold)
        v.findViewById<View>(R.id.btnSearch).setOnClickListener { showSearchDialog() }
        v.findViewById<ImageView>(R.id.btnScroll).apply {
            setImageResource(R.drawable.ic_nav_down)
            setOnClickListener {
                val count = vm.generalList.value?.size ?: 0
                (rv().layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(count + 1, 0)
            }
        }
    }

    override fun showSeparatorDialog() {
        if (!isAdded) return
        val tiers = AnimeAdapter.TIER_ORDER.toTypedArray()
        MaterialAlertDialogBuilder(requireContext())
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

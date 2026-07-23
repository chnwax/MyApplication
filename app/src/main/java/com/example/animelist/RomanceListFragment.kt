package com.example.animelist

import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import com.example.animelist.databinding.FragmentRomanceListBinding
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class RomanceListFragment : BaseListFragment() {

    private var _binding: FragmentRomanceListBinding? = null
    private val binding get() = _binding!!

    override val listType        = ListType.ROMANCE
    override val isRomance       = true
    override val mainHeaderId    = 2000L
    override val sectionHeaderId = 2001L
    override val scrollColor: Int
        get() = ThemeManager.primaryColorForTab(requireContext(), ListType.ROMANCE)

    override fun rv()        = binding.rvRomance
    override fun emptyView() = binding.tvEmpty
    override fun rootView()  = binding.root

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val tabTheme = ThemeManager.getTabTheme(requireContext(), ListType.ROMANCE)
        val themed = if (tabTheme.styleRes != 0)
            inflater.cloneInContext(android.view.ContextThemeWrapper(requireContext(), tabTheme.styleRes))
        else inflater
        _binding = FragmentRomanceListBinding.inflate(themed, container, false)
        return binding.root
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    override fun bindMainHeader(v: View) {
        val romanceColor = ThemeManager.primaryColorForTab(v.context, ListType.ROMANCE)
        val romanceColorList = ColorStateList.valueOf(romanceColor)
        v.findViewById<TextView>(R.id.tvTitle).setText(R.string.action_romans)
        v.findViewById<View>(R.id.viewAccentBar).setBackgroundColor(romanceColor)
        v.findViewById<MaterialButton>(R.id.btnAdd).apply {
            backgroundTintList = romanceColorList
            setTextColor(Color.WHITE)
            setOnClickListener { showAddDialog("Szukaj anime") }
        }
        val romanceStroke = ColorStateList.valueOf(Color.argb(60,
            Color.red(romanceColor), Color.green(romanceColor), Color.blue(romanceColor)))
        v.findViewById<MaterialButton>(R.id.btnImport).apply {
            iconTint = romanceColorList
            strokeColor = romanceStroke
            setOnClickListener {
                (activity as? MainActivity)?.run { if (!isSettingsVisible) switchToSettings {} }
            }
        }
        v.findViewById<MaterialButton>(R.id.btnCopy).apply {
            iconTint = romanceColorList
            strokeColor = romanceStroke
        }
        v.findViewById<MaterialButton>(R.id.btnCopy).setOnClickListener { anchor ->
            ListOptionsPopup.show(
                anchor = anchor,
                accent = ThemeManager.primaryColorForTab(requireContext(), ListType.ROMANCE),
                showSeparator = true,
                onAddSeparator = { showSeparatorDialog() },
                onImport = { showImportDialog("Importuj do Romansu") },
                onCopy = { copyToClipboard("=== Lista Romans ===", "Romans Tier List") },
                onCopyAll = { ListOptionsPopup.copyAllLists(requireContext(), vm) },
            )
        }
        countText = v.findViewById(R.id.tvCount)
        countText?.setTextColor(romanceColor)
        val n = vm.romanceList.value?.size ?: 0
        countText?.text = "$n anime"
    }

    override fun bindSectionHeader(v: View) {
        val romanceColor = ThemeManager.primaryColorForTab(requireContext(), ListType.ROMANCE)
        val romanceColorList = ColorStateList.valueOf(romanceColor)
        v.findViewById<TextView>(R.id.tvSectionTitle).apply {
            text = "ROMANS"
            setTextColor(romanceColor)
        }
        v.findViewById<View>(R.id.viewAccent).background = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(romanceColor, 0x00000000.toInt())
        ).apply { cornerRadius = v.resources.displayMetrics.density * 3f }
        v.findViewById<ImageView>(R.id.btnSearch).apply {
            imageTintList = romanceColorList
            setOnClickListener { showSearchDialog() }
        }
        v.findViewById<ImageView>(R.id.btnScroll).apply {
            setImageResource(R.drawable.ic_nav_down)
            imageTintList = romanceColorList
            setOnClickListener {
                val count = vm.romanceList.value?.size ?: 0
                (rv().layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(count + 1, 0)
            }
        }
    }

    override fun showSeparatorDialog() {
        if (!isAdded) return
        val et = EditText(requireContext()).apply {
            hint = "Nazwa separatora (np. TOP, Ulubione...)"
            setPadding(48, 32, 48, 32)
            setTextColor(resources.getColor(R.color.text_primary, null))
            setHintTextColor(resources.getColor(R.color.text_hint, null))
        }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Dodaj separator")
            .setView(et)
            .setPositiveButton("Dodaj") { _, _ ->
                val label = et.text.toString().trim()
                if (label.isEmpty()) return@setPositiveButton
                vm.addSeparator(listType, label)
                Toast.makeText(requireContext(), "Dodano separator: $label", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }
}

package com.example.animelist
import dagger.hilt.android.AndroidEntryPoint

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.example.animelist.databinding.FragmentSettingsHistoriaBinding
import com.google.android.material.snackbar.Snackbar

@AndroidEntryPoint
class HistorySettingsFragment : BaseSettingsFragment() {

    private var _binding: FragmentSettingsHistoriaBinding? = null
    private val binding get() = _binding!!
    private var lastEntries: List<ActionHistory.Entry>? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsHistoriaBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.btnClearHistory.setOnClickListener {
            ActionHistory.clear(requireContext())
            lastEntries = null
            refreshHistoryPanel()
            snack("Historia wyczyszczona")
        }
        refreshHistoryPanel()
    }

    override fun onResume() {
        super.onResume()
        refreshHistoryPanel()
    }

    private fun refreshHistoryPanel() {
        if (_binding == null) return
        val entries = ActionHistory.get(requireContext())
        if (entries == lastEntries) return
        lastEntries = entries

        binding.tvHistoryEmpty.visibility = if (entries.isEmpty()) View.VISIBLE else View.GONE
        binding.llHistoryEntries.removeAllViews()
        val ctx      = requireContext()
        val density  = resources.displayMetrics.density
        val colorHint    = resources.getColor(R.color.text_hint,    null)
        val colorPrimary = resources.getColor(R.color.text_primary, null)
        val colorStroke  = resources.getColor(R.color.stroke_subtle, null)

        entries.forEachIndexed { idx, entry ->
            // Horizontal divider between rows (not before first)
            if (idx > 0) {
                val divH = View(ctx).apply {
                    layoutParams = android.widget.LinearLayout.LayoutParams(
                        android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                        (1 * density).toInt()
                    ).also { it.marginStart = 0 }
                    setBackgroundColor(colorStroke)
                }
                binding.llHistoryEntries.addView(divH)
            }

            val row = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity     = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, (10 * density).toInt(), 0, (10 * density).toInt())
            }

            // Time column (monospace, fixed width)
            val tvTime = TextView(ctx).apply {
                text      = ActionHistory.formatTime(entry.timestamp)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                    resources.getDimension(R.dimen.text_label))
                typeface  = android.graphics.Typeface.MONOSPACE
                setTextColor(colorHint)
                gravity   = android.view.Gravity.CENTER
                minWidth  = (68 * density).toInt()
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }

            // Thin vertical separator
            val divV = View(ctx).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    (1 * density).toInt(), (16 * density).toInt()
                ).also {
                    it.marginStart = (10 * density).toInt()
                    it.marginEnd   = (12 * density).toInt()
                }
                setBackgroundColor(colorStroke)
            }

            // Label
            val tvLabel = TextView(ctx).apply {
                text      = entry.label
                // On the shared type scale rather than an ad-hoc 13.5sp.
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,
                    resources.getDimension(R.dimen.text_body_sm))
                setTextColor(colorPrimary)
                setLineSpacing(0f, 1.25f)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            row.addView(tvTime)
            row.addView(divV)
            row.addView(tvLabel)
            binding.llHistoryEntries.addView(row)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        lastEntries = null
        _binding = null
    }

    private fun snack(msg: String) =
        Snackbar.make(requireView(), msg, Snackbar.LENGTH_SHORT).show()
}

package com.example.animelist
import dagger.hilt.android.AndroidEntryPoint

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import com.example.animelist.databinding.FragmentSettingsAnimeBinding
import com.google.android.material.snackbar.Snackbar

@AndroidEntryPoint
class AnimeSettingsFragment : BaseSettingsFragment() {

    private companion object {
        val LIST_TYPES = listOf(
            "Ogólna" to ListType.GENERAL,
            "Romans" to ListType.ROMANCE,
            "Manga"  to ListType.MANGA,
        )
    }

    private val viewModel: AnimeViewModel by activityViewModels()
    private var _binding: FragmentSettingsAnimeBinding? = null
    private val binding get() = _binding!!

    private var generalItems: List<AnimeItem> = emptyList()
    private var romanceItems: List<AnimeItem> = emptyList()
    private var mangaItems: List<AnimeItem> = emptyList()
    private var malItems: List<AnimeItem> = emptyList()
    private lateinit var malSpinnerAdapter: ArrayAdapter<String>

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsAnimeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupMalSection()
        setupBackdropLimit()

        viewModel.generalList.observe(viewLifecycleOwner) { generalItems = it; refreshMalSpinner() }
        viewModel.romanceList.observe(viewLifecycleOwner) { romanceItems = it; refreshMalSpinner() }
        viewModel.mangaList.observe(viewLifecycleOwner)   { mangaItems   = it; refreshMalSpinner() }
    }

    private fun setupMalSection() {
        val listTypeAdapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, LIST_TYPES.map { it.first })
            .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        binding.spinnerListTypeMal.adapter = listTypeAdapter
        binding.spinnerListTypeMal.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = refreshMalSpinner()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        malSpinnerAdapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, mutableListOf<String>())
        malSpinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerAnimeItemMal.adapter = malSpinnerAdapter

        binding.spinnerAnimeItemMal.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                binding.etMalId.setText(malItems.getOrNull(pos)?.malId?.toString() ?: "")
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        binding.btnSaveMalId.setOnClickListener {
            val item = malItems.getOrNull(binding.spinnerAnimeItemMal.selectedItemPosition) ?: return@setOnClickListener
            val raw  = binding.etMalId.text?.toString()?.trim()
            val malId = if (raw.isNullOrEmpty()) null else raw.toIntOrNull()
            if (!raw.isNullOrEmpty() && malId == null) { snack("Nieprawidłowy MAL ID"); return@setOnClickListener }
            viewModel.updateMalId(item, malId)
            snack(if (malId != null) "MAL ID $malId zapisany — obraz zostanie odświeżony" else "MAL ID usunięty")
        }

        binding.btnAutoAssignMalIds.setOnClickListener {
            binding.btnAutoAssignMalIds.isEnabled = false
            binding.tvAutoAssignProgress.visibility = View.VISIBLE
            binding.tvAutoAssignProgress.text = "Szukanie..."
            // The sweep runs in the activity-scoped ViewModel for minutes; leaving this settings tab
            // destroys the view long before it ends, so every callback must tolerate that.
            viewModel.autoAssignMalIds(
                onProgress = { current, total ->
                    _binding?.tvAutoAssignProgress?.text = "Przypisuję $current / $total..."
                },
                onResult = { assigned ->
                    val b = _binding ?: return@autoAssignMalIds
                    b.btnAutoAssignMalIds.isEnabled = true
                    b.tvAutoAssignProgress.visibility = View.GONE
                    snack("Przypisano MAL ID dla $assigned pozycji ✓")
                    refreshMalSpinner()
                }
            )
        }
    }

    private fun setupBackdropLimit() {
        val prefs = requireContext()
            .getSharedPreferences(AnimeAdapter.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        val savedLimit = prefs.getInt(AnimeAdapter.KEY_BACKDROP_LIMIT, AnimeAdapter.TOP_LIMIT_DEFAULT)
        binding.etBackdropLimit.setText(savedLimit.toString())
        binding.seekBarBackdropLimit.progress = savedLimit.coerceAtMost(50)
        binding.tvBackdropLimitValue.text = savedLimit.toString()

        binding.seekBarBackdropLimit.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
                val v = progress.coerceAtLeast(1)
                binding.tvBackdropLimitValue.text = v.toString()
                if (fromUser) binding.etBackdropLimit.setText(v.toString())
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
        })

        binding.btnSaveBackdropLimit.setOnClickListener {
            val raw = binding.etBackdropLimit.text?.toString()?.trim()
            val newLimit = raw?.toIntOrNull()?.coerceAtLeast(1)
            if (newLimit == null) { snack("Podaj poprawną liczbę"); return@setOnClickListener }
            binding.seekBarBackdropLimit.progress = newLimit.coerceAtMost(50)
            binding.tvBackdropLimitValue.text = newLimit.toString()
            prefs.edit().putInt(AnimeAdapter.KEY_BACKDROP_LIMIT, newLimit).apply()
            LIST_TYPES.forEach { (_, type) -> viewModel.fetchBackdropsUpTo(newLimit, type) }
            snack("Limit tła ustawiony na $newLimit pozycji ✓")
        }
    }

    private fun refreshMalSpinner() {
        if (_binding == null) return
        val type = LIST_TYPES.getOrNull(binding.spinnerListTypeMal.selectedItemPosition)?.second
            ?: ListType.GENERAL
        malItems = when (type) {
            ListType.ROMANCE -> romanceItems
            ListType.MANGA   -> mangaItems
            else             -> generalItems
        }
        val ranks = viewModel.computeAnimeRanks(type)
        val labels = malItems.map {
            "#${ranks[it.id] ?: it.position} ${it.title}${if (it.malId != null) " [ID:${it.malId}]" else ""}"
        }
        val prevPos = binding.spinnerAnimeItemMal.selectedItemPosition.coerceAtLeast(0)
        malSpinnerAdapter.clear()
        malSpinnerAdapter.addAll(labels)
        binding.etMalId.setText(malItems.getOrNull(prevPos)?.malId?.toString() ?: "")
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding?.spinnerAnimeItemMal?.adapter = null
        _binding?.spinnerListTypeMal?.onItemSelectedListener = null
        _binding = null
    }

    private fun snack(msg: String) {
        val v = view ?: return
        Snackbar.make(v, msg, Snackbar.LENGTH_SHORT).show()
    }
}

package com.example.animelist

import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.animelist.databinding.FragmentAnimeDetailBottomSheetBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class AnimeDetailBottomSheet : BottomSheetDialogFragment() {

    private var _binding: FragmentAnimeDetailBottomSheetBinding? = null
    private val binding get() = _binding!!

    companion object {
        private const val ARG_ITEM = "anime_item"
        fun newInstance(item: AnimeItem): AnimeDetailBottomSheet =
            AnimeDetailBottomSheet().apply {
                arguments = Bundle().apply { putParcelable(ARG_ITEM, item) }
            }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAnimeDetailBottomSheetBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val item: AnimeItem? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arguments?.getParcelable(ARG_ITEM, AnimeItem::class.java)
        } else {
            @Suppress("DEPRECATION")
            arguments?.getParcelable(ARG_ITEM)
        }
        if (item == null) { dismiss(); return }

        binding.tvDetailTitle.text = item.title
        if (item.malScore != null && item.malScore > 0.0) {
            binding.tvDetailScore.text = "★ ${"%.2f".format(item.malScore)}"
            binding.tvDetailScore.visibility = View.VISIBLE
        }

        val malId = item.malId
        if (malId == null) {
            binding.tvDetailSynopsis.text = "Brak danych MAL"
            binding.tvDetailSynopsis.visibility = View.VISIBLE
            binding.dividerSynopsisStreaming.visibility = View.GONE
            binding.tvDetailNoStreaming.visibility = View.VISIBLE
            return
        }

        binding.pbDetail.visibility = View.VISIBLE

        lifecycleScope.launch {
            val synopsisDeferred = async(Dispatchers.IO) { JikanService.fetchSynopsis(malId) }
            val sitesDeferred    = async(Dispatchers.IO) { JikanService.fetchStreamingSites(malId) }

            val synopsis = synopsisDeferred.await()
            val sites    = sitesDeferred.await()

            if (_binding == null || !isAdded) return@launch

            binding.pbDetail.visibility = View.GONE

            binding.tvDetailSynopsis.text = when {
                synopsis == null   -> "Błąd połączenia"
                synopsis.isBlank() -> "Brak opisu"
                else               -> synopsis
            }
            binding.tvDetailSynopsis.visibility = View.VISIBLE

            if (sites.isEmpty()) {
                binding.tvDetailNoStreaming.visibility = View.VISIBLE
            } else {
                val textColor = ContextCompat.getColor(requireContext(), R.color.text_primary)
                sites.forEach { name ->
                    binding.streamingContainer.addView(
                        TextView(requireContext()).apply {
                            text = "• $name"
                            textSize = 14f
                            setTextColor(textColor)
                            setPadding(0, 6, 0, 6)
                        }
                    )
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

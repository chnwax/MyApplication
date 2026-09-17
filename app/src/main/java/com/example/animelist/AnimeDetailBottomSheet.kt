package com.example.animelist
import dagger.hilt.android.AndroidEntryPoint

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
import com.google.android.material.shape.CornerFamily
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.android.material.shape.ShapeAppearanceModel
import androidx.fragment.app.activityViewModels
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

@AndroidEntryPoint
class AnimeDetailBottomSheet : BottomSheetDialogFragment() {

    @javax.inject.Inject lateinit var jikan: JikanService
    private val vm: AnimeViewModel by activityViewModels()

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

    override fun onStart() {
        super.onStart()
        applyBottomSheetBackground()
    }

    private fun applyBottomSheetBackground() {
        val bottomSheet = dialog?.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet) ?: return
        // post{} ensures we run AFTER Material3 applies its own background
        bottomSheet.post {
            val bgColor = android.graphics.Color.parseColor("#161412")
            val shapeDrawable = MaterialShapeDrawable(
                ShapeAppearanceModel.builder()
                    .setTopLeftCorner(CornerFamily.ROUNDED, 28f)
                    .setTopRightCorner(CornerFamily.ROUNDED, 28f)
                    .build()
            )
            shapeDrawable.fillColor = android.content.res.ColorStateList.valueOf(bgColor)
            bottomSheet.background = shapeDrawable
        }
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

        // Set accent color based on list type
        val accentColor = when (item.listType) {
            ListType.WATCHLIST -> ContextCompat.getColor(requireContext(), R.color.watchlist_accent)
            ListType.ROMANCE   -> ContextCompat.getColor(requireContext(), R.color.col_romance)
            ListType.GENERAL   -> ContextCompat.getColor(requireContext(), R.color.col_prim)
            ListType.MANGA     -> ThemeManager.primaryColorForTab(requireContext(), ListType.MANGA)
            ListType.READLIST  -> ThemeManager.primaryColorForTab(requireContext(), ListType.READLIST)
        }

        binding.tvDetailScore.setTextColor(accentColor)
        binding.viewDragHandle.backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor)
        binding.viewHeaderAccent.backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor)
        binding.tvLabelSynopsis.setTextColor(accentColor)
        binding.tvLabelStreaming.setTextColor(accentColor)
        binding.tvLabelPolishEdition.setTextColor(accentColor)
        binding.tvLabelVolumes.setTextColor(accentColor)

        if (item.malScore != null && item.malScore > 0.0) {
            binding.tvDetailScore.text = "★ ${"%.2f".format(item.malScore)}"
            binding.tvDetailScore.visibility = View.VISIBLE
        }

        // "Gdzie oglądać" is meaningless for a manga, and an empty section reads as a failed fetch.
        val isManga = item.listType.isMangaMedium
        if (isManga) {
            binding.layoutMangaMetadata.visibility = View.VISIBLE
            binding.dividerMangaMetadata.visibility = View.VISIBLE
            binding.dividerSynopsisStreaming.visibility = View.GONE
            binding.tvLabelStreaming.visibility = View.GONE
            binding.streamingContainer.visibility = View.GONE
        }

        val malId = item.malId
        if (malId == null) {
            binding.tvDetailSynopsis.text = "Brak danych MAL"
            binding.tvDetailSynopsis.visibility = View.VISIBLE
            binding.dividerSynopsisStreaming.visibility = View.GONE
            if (isManga) {
                binding.tvDetailVolumes.setText(R.string.value_brak_danych)
                lifecycleScope.launch {
                    val status = jikan.fetchPolishEditionStatus(item.title)
                    if (_binding != null && isAdded) showPolishEdition(status)
                }
            } else {
                binding.tvDetailNoStreaming.visibility = View.VISIBLE
            }
            return
        }

        binding.pbDetail.visibility = View.VISIBLE

        lifecycleScope.launch {
            try {
                withTimeout(15_000L) {
                    // A manga's MAL id means nothing to the anime endpoints, so the medium picks
                    // the route. Manga has no streaming sites at all — that section stays hidden.
                    val detailsDeferred = async(Dispatchers.IO) {
                        if (isManga) {
                            jikan.fetchMangaDetails(malId)
                        } else {
                            val (synopsis, score) = jikan.fetchSynopsisAndScore(malId)
                            MangaDetails(synopsis, score, null)
                        }
                    }
                    val sitesDeferred = async(Dispatchers.IO) {
                        if (isManga) emptyList() else jikan.fetchStreamingSites(malId)
                    }
                    val polishEditionDeferred = async(Dispatchers.IO) {
                        if (isManga) jikan.fetchPolishEditionStatus(item.title)
                        else PolishEditionStatus.UNKNOWN
                    }

                    val details       = detailsDeferred.await()
                    val sites         = sitesDeferred.await()
                    val polishEdition = polishEditionDeferred.await()
                    val synopsis      = details.synopsis
                    val fetchedScore  = details.score

                    if (fetchedScore != null && item.malScore == null) {
                        vm.updateMalScore(item.id, fetchedScore)
                        if (_binding != null && isAdded) {
                            binding.tvDetailScore.text = "★ ${"%.2f".format(fetchedScore)}"
                            binding.tvDetailScore.visibility = View.VISIBLE
                        }
                    }

                    if (_binding == null || !isAdded) return@withTimeout

                    binding.pbDetail.visibility = View.GONE

                    if (isManga) {
                        binding.tvDetailVolumes.text = details.volumes?.toString()
                            ?: getString(R.string.value_brak_danych)
                        showPolishEdition(polishEdition)
                    }

                    binding.tvDetailSynopsis.text = when {
                        synopsis == null   -> "Błąd połączenia"
                        synopsis.isBlank() -> "Brak opisu"
                        else               -> synopsis
                    }
                    binding.tvDetailSynopsis.visibility = View.VISIBLE

                    // The "no streaming sites" line is a sibling of the section it belongs to, so
                    // hiding the section above does not take it with it. For a manga the list is
                    // empty by construction, and saying so would read as a failed lookup.
                    if (sites.isEmpty()) {
                        if (!isManga) binding.tvDetailNoStreaming.visibility = View.VISIBLE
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
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                if (_binding == null || !isAdded) return@launch
                binding.pbDetail.visibility = View.GONE
                binding.tvDetailSynopsis.text = "Przekroczono czas połączenia"
                binding.tvDetailSynopsis.visibility = View.VISIBLE
                if (isManga) {
                    binding.tvDetailVolumes.setText(R.string.value_brak_danych)
                    showPolishEdition(PolishEditionStatus.UNKNOWN)
                } else {
                    binding.tvDetailNoStreaming.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun showPolishEdition(status: PolishEditionStatus) {
        binding.tvDetailPolishEdition.text = when (status) {
            PolishEditionStatus.AVAILABLE   -> "Tak"
            PolishEditionStatus.UNAVAILABLE -> "Nie"
            PolishEditionStatus.UNKNOWN     -> getString(R.string.value_brak_danych)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

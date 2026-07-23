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
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKeys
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
        }

        binding.tvDetailScore.setTextColor(accentColor)
        binding.viewDragHandle.backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor)
        binding.viewHeaderAccent.backgroundTintList = android.content.res.ColorStateList.valueOf(accentColor)
        binding.tvLabelSynopsis.setTextColor(accentColor)
        binding.tvLabelStreaming.setTextColor(accentColor)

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
            try {
                withTimeout(15_000L) {
                    val synopsisAndScoreDeferred = async(Dispatchers.IO) { jikan.fetchSynopsisAndScore(malId) }
                    val sitesDeferred            = async(Dispatchers.IO) { jikan.fetchStreamingSites(malId) }

                    val (synopsis, fetchedScore) = synopsisAndScoreDeferred.await()
                    val sites                    = sitesDeferred.await()

                    if (fetchedScore != null && item.malScore == null) {
                        vm.updateMalScore(item.id, fetchedScore)
                        if (_binding != null && isAdded) {
                            binding.tvDetailScore.text = "★ ${"%.2f".format(fetchedScore)}"
                            binding.tvDetailScore.visibility = View.VISIBLE
                        }
                    }

                    if (_binding == null || !isAdded) return@withTimeout

                    // Read API keys on IO to avoid blocking main thread with key derivation
                    val (geminiKey, groqKey) = kotlinx.coroutines.withContext(Dispatchers.IO) {
                        try {
                            val sp = EncryptedSharedPreferences.create(
                                "anime_ai_secure",
                                MasterKeys.getOrCreate(MasterKeys.AES256_GCM_SPEC),
                                requireContext(),
                                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
                            )
                            (sp.getString("gemini_api_key", "") ?: "") to
                            (sp.getString("groq_api_key",   "") ?: "")
                        } catch (_: Exception) { "" to "" }
                    }

                    // Auto-translate synopsis if available
                    val finalSynopsis = if (synopsis != null && synopsis.isNotBlank()) {
                        val hasKey = geminiKey.isNotBlank() || groqKey.isNotBlank()
                        if (hasKey) {
                            jikan.translateToPolish(
                                synopsis, geminiKey,
                                groqKey.takeIf { it.isNotBlank() }
                            ) ?: synopsis
                        } else {
                            synopsis
                        }
                    } else {
                        synopsis
                    }

                    // Re-check after potentially long translation call
                    if (_binding == null || !isAdded) return@withTimeout

                    binding.pbDetail.visibility = View.GONE

                    binding.tvDetailSynopsis.text = when {
                        finalSynopsis == null   -> "Błąd połączenia"
                        finalSynopsis.isBlank() -> "Brak opisu"
                        else               -> finalSynopsis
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
            } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
                if (_binding == null || !isAdded) return@launch
                binding.pbDetail.visibility = View.GONE
                binding.tvDetailSynopsis.text = "Przekroczono czas połączenia"
                binding.tvDetailSynopsis.visibility = View.VISIBLE
                binding.tvDetailNoStreaming.visibility = View.VISIBLE
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}

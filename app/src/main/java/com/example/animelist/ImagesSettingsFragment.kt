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
import coil.imageLoader
import coil.load
import coil.request.ImageRequest
import com.example.animelist.databinding.FragmentSettingsZdjeciaBinding
import com.google.android.material.snackbar.Snackbar

@AndroidEntryPoint
class ImagesSettingsFragment : BaseSettingsFragment() {

    private val viewModel: AnimeViewModel by activityViewModels()
    private var _binding: FragmentSettingsZdjeciaBinding? = null
    private val binding get() = _binding!!

    private var generalItems:      List<AnimeItem>     = emptyList()
    private var romanceItems:      List<AnimeItem>     = emptyList()
    private var generalSeparators: List<TierSeparator> = emptyList()
    private var romanceSeparators: List<TierSeparator> = emptyList()

    private var coverItems:   List<AnimeItem> = emptyList()
    private var coverUrls:    List<String>    = emptyList()
    private var selectedCoverUrl: String?     = null
    private lateinit var coverSpinnerAdapter: ArrayAdapter<String>

    private var offsetItems:  List<AnimeItem> = emptyList()
    private lateinit var offsetSpinnerAdapter: ArrayAdapter<String>

    // Crop preselect requested from the list (double-tap). Held until the view is
    // created AND offsetItems is populated — otherwise the first open lands on
    // index 0 (top 1) because the fragment/data aren't ready yet.
    private var pendingPreselect: Pair<AnimeItem, ListType>? = null

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsZdjeciaBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        setupCropSection()
        setupCoverSection()

        viewModel.generalList.observe(viewLifecycleOwner)      { generalItems      = it; refreshOffsetSpinner(); refreshCoverSpinner() }
        viewModel.romanceList.observe(viewLifecycleOwner)      { romanceItems      = it; refreshOffsetSpinner(); refreshCoverSpinner() }
        viewModel.generalSeparators.observe(viewLifecycleOwner) { generalSeparators = it; refreshOffsetSpinner(); refreshCoverSpinner() }
        viewModel.romanceSeparators.observe(viewLifecycleOwner) { romanceSeparators = it; refreshOffsetSpinner(); refreshCoverSpinner() }

        tryApplyPreselect()  // view ready — apply a preselect requested before onViewCreated
    }

    fun preselectCrop(item: AnimeItem, type: ListType) {
        pendingPreselect = item to type
        tryApplyPreselect()
    }

    /**
     * Applies a pending crop preselect once everything it needs exists.
     * Re-invoked from onViewCreated and refreshOffsetSpinner, so whichever
     * becomes ready last triggers the actual selection. No-ops (keeps the
     * request pending) until both the view and the matching list are ready.
     */
    private fun tryApplyPreselect() {
        val (item, type) = pendingPreselect ?: return
        val b = _binding ?: return  // view not ready — retried from onViewCreated

        val typeIndex = if (type == ListType.ROMANCE) 1 else 0

        // Crop / kadr list type — switching fires the listener → refreshOffsetSpinner → retry.
        if (b.spinnerListTypeOffset.selectedItemPosition != typeIndex) {
            b.spinnerListTypeOffset.setSelection(typeIndex, false)
            return
        }
        // Cover / okładki MAL list type — switching fires the listener → refreshCoverSpinner → retry.
        if (b.spinnerListTypeCover.selectedItemPosition != typeIndex) {
            b.spinnerListTypeCover.setSelection(typeIndex, false)
            return
        }

        val offIdx = offsetItems.indexOfFirst { it.id == item.id }
        val covIdx = coverItems.indexOfFirst { it.id == item.id }
        if (offIdx < 0 || covIdx < 0) return  // lists not loaded yet — retried from refresh*Spinner

        pendingPreselect = null
        b.spinnerAnimeItemOffset.setSelection(offIdx)
        b.spinnerAnimeItemCover.setSelection(covIdx)
        b.root.post {
            if (_binding != null) binding.root.smoothScrollTo(0, binding.cropContainer.top - 32)
        }
    }

    private fun setupCropSection() {
        binding.cropContainer.post {
            if (_binding == null) return@post
            val cardHeightPx = 150f * resources.displayMetrics.density
            binding.cropOverlay.cardHeightPx = cardHeightPx
        }

        binding.cropOverlay.onPositionChanged = { cx, cy ->
            binding.ivPreview.setCropFocus(cx, cy)
        }

        val listTypeLabels = listOf("Ogólna", "Romans")
        val offsetListTypeAdapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, listTypeLabels)
            .also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        binding.spinnerListTypeOffset.adapter = offsetListTypeAdapter
        binding.spinnerListTypeOffset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = refreshOffsetSpinner()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        offsetSpinnerAdapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, mutableListOf<String>())
        offsetSpinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerAnimeItemOffset.adapter = offsetSpinnerAdapter
        binding.spinnerAnimeItemOffset.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                loadCropEditor(offsetItems.getOrNull(pos))
            }
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        binding.btnSaveOffset.setOnClickListener {
            val item = offsetItems.getOrNull(binding.spinnerAnimeItemOffset.selectedItemPosition)
                ?: return@setOnClickListener
            viewModel.updateImageOffset(item.id, binding.cropOverlay.cropCx, binding.cropOverlay.cropCy)
            snack("Kadr zapisany ✓")
        }

        binding.btnResetOffset.setOnClickListener {
            val item = offsetItems.getOrNull(binding.spinnerAnimeItemOffset.selectedItemPosition)
                ?: return@setOnClickListener
            binding.cropOverlay.setPosition(0.5f, 0.5f)
            binding.ivPreview.setCropFocus(0.5f, 0.5f)
            viewModel.updateImageOffset(item.id, 0.5f, 0.5f)
            snack("Kadr zresetowany do środka")
        }
    }

    private fun setupCoverSection() {
        coverSpinnerAdapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, mutableListOf<String>())
        coverSpinnerAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerAnimeItemCover.adapter = coverSpinnerAdapter

        val listTypeLabelsForCover = listOf("Ogólna", "Romans")
        val coverListTypeAdapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, listTypeLabelsForCover).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        binding.spinnerListTypeCover.adapter = coverListTypeAdapter
        binding.spinnerListTypeCover.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>?, v: View?, pos: Int, id: Long) = refreshCoverSpinner()
            override fun onNothingSelected(p: AdapterView<*>?) {}
        }

        binding.btnFetchCovers.setOnClickListener  { fetchCoversForSelected() }
        binding.btnApplyCover.setOnClickListener   { applySelectedCover() }
    }

    private fun refreshOffsetSpinner() {
        if (_binding == null) return
        val prefs = requireContext().getSharedPreferences(AnimeAdapter.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        val limit = prefs.getInt(AnimeAdapter.KEY_BACKDROP_LIMIT, AnimeAdapter.TOP_LIMIT_DEFAULT)
        val isRomance   = binding.spinnerListTypeOffset.selectedItemPosition == 1
        val currentList = if (isRomance) romanceItems else generalItems
        // take first N anime by position order — don't filter by raw position value
        offsetItems = currentList.take(limit)
        val ranks  = viewModel.computeAnimeRanks(if (isRomance) ListType.ROMANCE else ListType.GENERAL)
        val labels = offsetItems.map { "#${ranks[it.id] ?: it.position} ${it.title}" }
        val prevPos = binding.spinnerAnimeItemOffset.selectedItemPosition.coerceAtLeast(0)
        offsetSpinnerAdapter.clear()
        offsetSpinnerAdapter.addAll(labels)
        loadCropEditor(offsetItems.getOrNull(prevPos))
        tryApplyPreselect()  // list now ready — apply a pending double-tap preselect
    }

    private fun refreshCoverSpinner() {
        if (_binding == null) return
        val isRomance = binding.spinnerListTypeCover.selectedItemPosition == 1
        coverItems = if (isRomance) romanceItems else generalItems
        val ranks  = viewModel.computeAnimeRanks(if (isRomance) ListType.ROMANCE else ListType.GENERAL)
        val labels = coverItems.map { "#${ranks[it.id] ?: it.position} ${it.title}" }
        coverSpinnerAdapter.clear()
        coverSpinnerAdapter.addAll(labels)
        selectedCoverUrl = null
        binding.hsvCovers.visibility        = View.GONE
        binding.layoutApplyCover.visibility = View.GONE
        binding.llCoverThumbnails.removeAllViews()
        tryApplyPreselect()  // cover list now ready — apply a pending double-tap preselect
    }

    private fun loadCropEditor(item: AnimeItem?) {
        if (item == null || _binding == null) return
        val localFile = item.localImagePath?.let { java.io.File(it) }?.takeIf { it.exists() }
        val imageSource: Any? = when {
            localFile != null               -> localFile
            !item.backdropUrl.isNullOrEmpty() -> item.backdropUrl
            else                            -> null
        }
        if (imageSource == null) {
            binding.ivFullImage.setImageResource(R.drawable.bg_backdrop_placeholder)
            binding.ivPreview.setImageResource(R.drawable.bg_backdrop_placeholder)
            binding.cropOverlay.setImageSize(1, 1)
            return
        }
        val cx = item.imageOffsetX
        val cy = item.imageOffsetY
        // Single request — disk-cached drawable populates both views. Avoids two network reads.
        val request = ImageRequest.Builder(requireContext())
            .data(imageSource)
            .lifecycle(viewLifecycleOwner)
            .target(
                onSuccess = { drawable ->
                    val b = _binding ?: return@target
                    b.ivFullImage.setImageDrawable(drawable)
                    b.cropOverlay.setImageSize(drawable.intrinsicWidth, drawable.intrinsicHeight)
                    b.cropOverlay.setPosition(cx, cy)
                    b.ivPreview.setImageDrawable(drawable.constantState?.newDrawable() ?: drawable)
                    b.ivPreview.post {
                        _binding?.ivPreview?.setCropFocus(cx, cy)
                    }
                },
                onError = {
                    val b = _binding ?: return@target
                    b.ivFullImage.setImageResource(R.drawable.bg_backdrop_placeholder)
                    b.ivPreview.setImageResource(R.drawable.bg_backdrop_placeholder)
                }
            )
            .build()
        requireContext().imageLoader.enqueue(request)
    }

    private fun fetchCoversForSelected() {
        if (_binding == null) return
        val item = coverItems.getOrNull(binding.spinnerAnimeItemCover.selectedItemPosition) ?: run {
            snack("Wybierz anime"); return
        }
        val malId = item.malId ?: run {
            snack("To anime nie ma ustawionego MAL ID — ustaw go w zakładce Anime"); return
        }
        binding.progressCovers.visibility   = View.VISIBLE
        binding.hsvCovers.visibility        = View.GONE
        binding.layoutApplyCover.visibility = View.GONE
        binding.llCoverThumbnails.removeAllViews()
        selectedCoverUrl = null
        binding.tvCoverHint.text = "Pobieranie okładek z Jikan..."

        viewModel.fetchCoversForAnime(malId) { urls ->
            if (_binding == null) return@fetchCoversForAnime
            binding.progressCovers.visibility = View.GONE
            coverUrls = urls
            if (urls.isEmpty()) {
                snack("Brak okładek dla tego anime")
                binding.tvCoverHint.text = "Nie znaleziono okładek."
                return@fetchCoversForAnime
            }
            binding.tvCoverHint.text = "Znaleziono ${urls.size} okładek — dotknij aby wybrać:"
            binding.hsvCovers.visibility = View.VISIBLE

            val density = resources.displayMetrics.density
            val thumbW = (80 * density).toInt()
            val thumbH = (110 * density).toInt()
            val margin = (6 * density).toInt()

            urls.forEachIndexed { index, url ->
                val imageView = android.widget.ImageView(requireContext()).apply {
                    layoutParams = android.widget.LinearLayout.LayoutParams(thumbW, thumbH).apply {
                        setMargins(if (index == 0) 0 else margin, 0, 0, 0)
                    }
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    alpha = 0.6f
                    setOnClickListener { selectCover(index) }
                }
                imageView.load(url) {
                    placeholder(R.drawable.bg_backdrop_placeholder)
                    error(R.drawable.bg_backdrop_placeholder)
                }
                binding.llCoverThumbnails.addView(imageView)
            }
        }
    }

    private fun selectCover(index: Int) {
        if (_binding == null) return
        selectedCoverUrl = coverUrls.getOrNull(index) ?: return
        for (i in 0 until binding.llCoverThumbnails.childCount) {
            val child = binding.llCoverThumbnails.getChildAt(i) as? android.widget.ImageView
            child?.alpha = if (i == index) 1.0f else 0.35f
        }
        binding.layoutApplyCover.visibility = View.VISIBLE
        binding.ivSelectedCoverPreview.post {
            binding.ivSelectedCoverPreview.load(selectedCoverUrl) {
                placeholder(R.drawable.bg_backdrop_placeholder)
                crossfade(200)
            }
        }
    }

    private fun applySelectedCover() {
        if (_binding == null) return
        val url  = selectedCoverUrl ?: run { snack("Wybierz okładkę"); return }
        val item = coverItems.getOrNull(binding.spinnerAnimeItemCover.selectedItemPosition) ?: return
        binding.btnApplyCover.isEnabled = false
        binding.btnApplyCover.text = "Zapisywanie..."
        viewModel.applySelectedCover(item, url) callback@{ ok ->
            if (_binding == null) return@callback
            binding.btnApplyCover.isEnabled = true
            binding.btnApplyCover.text = "Ustaw jako tło"
            if (ok) snack("Okładka ustawiona ✓ — przewiń by zobaczyć efekt")
            else    snack("Błąd pobierania okładki")
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        coverUrls  = emptyList()
        coverItems = emptyList()
        _binding?.spinnerAnimeItemOffset?.adapter = null
        _binding?.spinnerAnimeItemCover?.adapter  = null
        _binding?.spinnerListTypeOffset?.onItemSelectedListener = null
        _binding?.spinnerListTypeCover?.onItemSelectedListener  = null
        _binding = null
    }

    private fun snack(msg: String) =
        Snackbar.make(requireView(), msg, Snackbar.LENGTH_SHORT).show()
}

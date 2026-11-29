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

    private companion object {
        val LIST_TYPES = listOf(
            "Ogólna" to ListType.GENERAL,
            "Romans" to ListType.ROMANCE,
            "Manga"  to ListType.MANGA,
        )
    }

    private val viewModel: AnimeViewModel by activityViewModels()
    private var _binding: FragmentSettingsZdjeciaBinding? = null
    private val binding get() = _binding!!

    private var generalItems:      List<AnimeItem>     = emptyList()
    private var romanceItems:      List<AnimeItem>     = emptyList()
    private var mangaItems:        List<AnimeItem>     = emptyList()

    private var coverItems:   List<AnimeItem> = emptyList()
    private var coverUrls:    List<String>    = emptyList()
    private var selectedCoverUrl: String?     = null

    // The entry the rendered cover row was fetched for. Six LiveData observers funnel into
    // refreshCoverSpinner, so every DB write anywhere in the app re-enters it — including the
    // background backdrop fetch, which writes repeatedly. Without this the row was torn down a
    // second after it appeared and the picker looked like it had found nothing.
    private var coverUrlsForItem: AnimeItem? = null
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

        viewModel.generalList.observe(viewLifecycleOwner) { generalItems = it; refreshSpinners() }
        viewModel.romanceList.observe(viewLifecycleOwner) { romanceItems = it; refreshSpinners() }
        viewModel.mangaList.observe(viewLifecycleOwner)   { mangaItems   = it; refreshSpinners() }
        // Separators shift the visible ranks the spinner labels show, so relabel when they move.
        viewModel.generalSeparators.observe(viewLifecycleOwner) { refreshSpinners() }
        viewModel.romanceSeparators.observe(viewLifecycleOwner) { refreshSpinners() }
        viewModel.mangaSeparators.observe(viewLifecycleOwner)   { refreshSpinners() }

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

        val typeIndex = LIST_TYPES.indexOfFirst { it.second == type }.coerceAtLeast(0)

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

        val offsetListTypeAdapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, LIST_TYPES.map { it.first })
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

        val coverListTypeAdapter = ArrayAdapter(requireContext(),
            android.R.layout.simple_spinner_item, LIST_TYPES.map { it.first }).also {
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

    private fun refreshSpinners() {
        refreshOffsetSpinner()
        refreshCoverSpinner()
    }

    private fun itemsFor(type: ListType): List<AnimeItem> = when (type) {
        ListType.ROMANCE -> romanceItems
        ListType.MANGA   -> mangaItems
        else             -> generalItems
    }

    private fun selectedType(spinner: android.widget.Spinner): ListType =
        LIST_TYPES.getOrNull(spinner.selectedItemPosition)?.second ?: ListType.GENERAL

    private fun refreshOffsetSpinner() {
        if (_binding == null) return
        val prefs = requireContext().getSharedPreferences(AnimeAdapter.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        val limit = prefs.getInt(AnimeAdapter.KEY_BACKDROP_LIMIT, AnimeAdapter.TOP_LIMIT_DEFAULT)
        val type = selectedType(binding.spinnerListTypeOffset)
        // take first N anime by position order — don't filter by raw position value
        offsetItems = itemsFor(type).take(limit)
        val ranks  = viewModel.computeAnimeRanks(type)
        val labels = offsetItems.map { "#${ranks[it.id] ?: it.position} ${it.title}" }
        val prevPos = binding.spinnerAnimeItemOffset.selectedItemPosition.coerceAtLeast(0)
        offsetSpinnerAdapter.clear()
        offsetSpinnerAdapter.addAll(labels)
        // Every DB write anywhere (a background artwork download, a status refresh) lands here.
        // Reloading unconditionally snapped the crop frame back to the saved focus while the user
        // was still dragging it, discarding the unsaved adjustment.
        val item = offsetItems.getOrNull(prevPos)
        if (cropKey(item) != loadedCropKey) loadCropEditor(item)
        tryApplyPreselect()  // list now ready — apply a pending double-tap preselect
    }

    private fun refreshCoverSpinner() {
        if (_binding == null) return
        val type   = selectedType(binding.spinnerListTypeCover)
        // Rebuilding the adapter drops the spinner back to position 0, so the entry the user
        // picked has to be put back by id — its position moves whenever the list reorders.
        val selectedId = coverItems.getOrNull(binding.spinnerAnimeItemCover.selectedItemPosition)?.id
        coverItems = itemsFor(type)
        val ranks  = viewModel.computeAnimeRanks(type)
        val labels = coverItems.map { "#${ranks[it.id] ?: it.position} ${it.title}" }
        coverSpinnerAdapter.clear()
        coverSpinnerAdapter.addAll(labels)

        val restored = coverItems.indexOfFirst { it.id == selectedId }
        if (restored >= 0) binding.spinnerAnimeItemCover.setSelection(restored, false)

        // Keep a fetched row alive as long as it still belongs to the selected entry. This runs on
        // every list emission, so clearing unconditionally threw away covers the user was in the
        // middle of choosing from.
        if (coverUrlsForItem == null || coverItems.getOrNull(restored)?.id != coverUrlsForItem?.id) {
            clearCoverRow()
        }
        tryApplyPreselect()  // cover list now ready — apply a pending double-tap preselect
    }

    private fun clearCoverRow() {
        val b = _binding ?: return
        selectedCoverUrl = null
        coverUrls        = emptyList()
        coverUrlsForItem = null
        b.hsvCovers.visibility        = View.GONE
        b.layoutApplyCover.visibility = View.GONE
        b.llCoverThumbnails.removeAllViews()
    }

    /** What the crop editor currently shows; only a change in one of these warrants a reload. */
    private var loadedCropKey: List<Any?>? = null

    private fun cropKey(item: AnimeItem?): List<Any?>? = item?.let {
        listOf(it.id, it.localImagePath, it.backdropUrl, it.imageOffsetX, it.imageOffsetY)
    }

    private fun loadCropEditor(item: AnimeItem?) {
        if (item == null || _binding == null) return
        loadedCropKey = cropKey(item)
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
            snack("Wybierz pozycję"); return
        }
        val malId = item.malId ?: run {
            snack("Ta pozycja nie ma ustawionego MAL ID — ustaw go w zakładce Anime"); return
        }
        clearCoverRow()
        binding.progressCovers.visibility = View.VISIBLE
        binding.tvCoverHint.text = "Pobieranie okładek..."

        viewModel.fetchCoversForAnime(malId, item.listType, item.title) { urls ->
            if (_binding == null) return@fetchCoversForAnime
            binding.progressCovers.visibility = View.GONE
            // The artwork the entry is already using belongs in its own picker. It is fetched by a
            // different route than the picker's, so it was missing from the row — leaving no way to
            // get back to it after trying something else.
            val current = item.backdropUrl?.takeIf { it.isNotBlank() }
            coverUrls = (listOfNotNull(current) + urls).distinct()
            coverUrlsForItem = item
            if (coverUrls.isEmpty()) {
                snack("Brak okładek dla tej pozycji")
                binding.tvCoverHint.text = "Nie znaleziono okładek."
                return@fetchCoversForAnime
            }
            binding.tvCoverHint.text = "Znaleziono ${coverUrls.size} okładek — dotknij aby wybrać:"
            binding.hsvCovers.visibility = View.VISIBLE

            val density = resources.displayMetrics.density
            val thumbW = (80 * density).toInt()
            val thumbH = (110 * density).toInt()
            val margin = (6 * density).toInt()

            coverUrls.forEachIndexed { index, url ->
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
        loadedCropKey = null
        _binding?.spinnerAnimeItemOffset?.adapter = null
        _binding?.spinnerAnimeItemCover?.adapter  = null
        _binding?.spinnerListTypeOffset?.onItemSelectedListener = null
        _binding?.spinnerListTypeCover?.onItemSelectedListener  = null
        _binding = null
    }

    private fun snack(msg: String) {
        val v = view ?: return
        Snackbar.make(v, msg, Snackbar.LENGTH_SHORT).show()
    }
}

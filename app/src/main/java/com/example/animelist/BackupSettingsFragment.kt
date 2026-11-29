package com.example.animelist
import dagger.hilt.android.AndroidEntryPoint

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import com.example.animelist.databinding.FragmentSettingsBackupBinding
import com.google.android.material.snackbar.Snackbar

@AndroidEntryPoint
class BackupSettingsFragment : BaseSettingsFragment() {

    companion object {
        private val BACKUP_FMT = ThreadLocal.withInitial {
            java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.getDefault())
        }
    }

    private val viewModel: AnimeViewModel by activityViewModels()
    private var _binding: FragmentSettingsBackupBinding? = null
    private val binding get() = _binding!!

    private val backupLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        viewModel.exportBackupToUri(uri) { success ->
            if (success) snack("Backup zapisany pomyślnie ✓")
            else         snack("Błąd zapisu backupu")
        }
    }

    private val restoreLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        viewModel.importBackupFromUri(uri) { result ->
            when (result) {
                is ImportResult.Success      -> snack("Przywrócono backup: ${result.count} anime ✓")
                is ImportResult.CannotOpenFile -> snack("Błąd — nie można otworzyć pliku")
                is ImportResult.InvalidFormat  -> snack("Błąd — nieprawidłowy format pliku backup")
                is ImportResult.UnknownError   -> snack("Błąd importu: ${result.message ?: "nieznany błąd"}")
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsBackupBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.btnBackupExport.setOnClickListener {
            val stamp = checkNotNull(BACKUP_FMT.get()).format(java.util.Date())
            backupLauncher.launch("animelist_backup_$stamp.json")
        }
        binding.btnBackupImport.setOnClickListener {
            restoreLauncher.launch("application/json")
        }

        setupClearButtons()

        viewModel.generalList.observe(viewLifecycleOwner)   { updateStats() }
        viewModel.romanceList.observe(viewLifecycleOwner)   { updateStats() }
        viewModel.watchlist.observe(viewLifecycleOwner)     { updateStats() }
        viewModel.mangaList.observe(viewLifecycleOwner)     { updateStats() }
    }

    private fun setupClearButtons() {
        fun confirm(listName: String, onConfirm: () -> Unit) {
            if (!isAdded) return
            com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle("Wyczyść listę")
                .setMessage("Na pewno usunąć wszystkie anime z listy $listName?")
                .setPositiveButton("Usuń wszystko") { _, _ -> onConfirm() }
                .setNegativeButton("Anuluj", null)
                .show()
        }
        binding.btnClearGeneral.setOnClickListener {
            confirm("Ogólna") {
                viewModel.clearList(ListType.GENERAL)
                snack("Lista Ogólna wyczyszczona")
            }
        }
        binding.btnClearRomance.setOnClickListener {
            confirm("Romans") {
                viewModel.clearList(ListType.ROMANCE)
                snack("Lista Romans wyczyszczona")
            }
        }
        binding.btnClearManga.setOnClickListener {
            confirm("Manga") {
                viewModel.clearList(ListType.MANGA)
                snack("Lista Manga wyczyszczona")
            }
        }
        binding.btnClearWatchlist.setOnClickListener {
            confirm("Watchlist") {
                viewModel.clearList(ListType.WATCHLIST)
                snack("Watchlista wyczyszczona")
            }
        }
        // The manga tab carries its own theme, so its accent isn't resolvable from XML.
        val mangaAccent = ThemeManager.primaryColorForTab(requireContext(), ListType.MANGA)
        binding.btnClearManga.backgroundTintList = android.content.res.ColorStateList.valueOf(mangaAccent)
        binding.tvStatManga.setTextColor(mangaAccent)
    }

    private fun updateStats() {
        if (_binding == null) return
        binding.tvStatGeneral.text   = (viewModel.generalList.value?.size ?: 0).toString()
        binding.tvStatRomance.text   = (viewModel.romanceList.value?.size ?: 0).toString()
        binding.tvStatManga.text     = (viewModel.mangaList.value?.size ?: 0).toString()
        binding.tvStatWatchlist.text = (viewModel.watchlist.value?.size ?: 0).toString()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    /** Results arrive after IO work; the view may be gone by then (another settings tab opened). */
    private fun snack(msg: String) {
        val v = view ?: return
        Snackbar.make(v, msg, Snackbar.LENGTH_SHORT).show()
    }
}

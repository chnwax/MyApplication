package com.example.animelist

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import com.example.animelist.databinding.FragmentSettingsAktualizacjeBinding
import com.example.animelist.update.AppUpdater
import com.example.animelist.update.UpdatePrompt
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class UpdateSettingsFragment : BaseSettingsFragment() {

    private var _binding: FragmentSettingsAktualizacjeBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsAktualizacjeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.tvInstalledVersion.text =
            "Zainstalowana wersja: ${AppUpdater.installedVersionName(requireContext())}"
        binding.btnCheckUpdates.setOnClickListener {
            val activity = activity as? AppCompatActivity ?: return@setOnClickListener
            binding.btnCheckUpdates.isEnabled = false
            UpdatePrompt.checkNow(activity) { msg -> snack(msg) }
            // Odpowiedź przychodzi asynchronicznie; przycisk wraca po chwili, żeby nie spamować API.
            binding.btnCheckUpdates.postDelayed({ _binding?.btnCheckUpdates?.isEnabled = true }, 1500)
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun snack(msg: String) {
        val v = view ?: return
        Snackbar.make(v, msg, Snackbar.LENGTH_SHORT).show()
    }
}

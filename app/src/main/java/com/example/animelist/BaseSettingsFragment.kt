package com.example.animelist

import android.os.Bundle
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import androidx.fragment.app.Fragment

abstract class BaseSettingsFragment : Fragment() {
    override fun onGetLayoutInflater(savedInstanceState: Bundle?): LayoutInflater =
        super.onGetLayoutInflater(savedInstanceState)
            .cloneInContext(ContextThemeWrapper(requireContext(), R.style.Theme_AnimeApp_SettingsDark))
}

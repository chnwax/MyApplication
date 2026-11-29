package com.example.animelist

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import androidx.fragment.app.Fragment
import com.example.animelist.databinding.FragmentTierFlipBinding
import dagger.hilt.android.AndroidEntryPoint

/**
 * Page 0 of the pager: the anime tier list on the front, the manga tier list on
 * the back. Both children stay attached so their scroll position and adapters
 * survive a flip; only visibility swaps at the animation's halfway point.
 */
@AndroidEntryPoint
class TierFlipFragment : Fragment() {

    private var _binding: FragmentTierFlipBinding? = null
    private val binding get() = _binding!!

    var showingManga = false
        private set
    private var animating = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentTierFlipBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        showingManga = savedInstanceState?.getBoolean(KEY_SHOWING_MANGA, false) ?: false

        if (childFragmentManager.findFragmentById(R.id.animeSide) == null) {
            childFragmentManager.beginTransaction()
                .replace(R.id.animeSide, TierListFragment())
                .replace(R.id.mangaSide, MangaListFragment())
                .commit()
        }
        applySideVisibility()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_SHOWING_MANGA, showingManga)
    }

    override fun onDestroyView() {
        binding.flipContainer.animate().cancel()
        _binding = null
        animating = false
        super.onDestroyView()
    }

    /** Currently visible list — MainActivity uses it to tint the status bar. */
    fun currentTab(): ListType = if (showingManga) ListType.MANGA else ListType.GENERAL

    fun flip() {
        if (animating || _binding == null) return
        val container = binding.flipContainer
        // Without a large camera distance the rotation reads as a fisheye warp.
        container.cameraDistance = 8000f * resources.displayMetrics.density
        animating = true

        val outAngle = if (showingManga) 90f else -90f
        container.animate()
            .rotationY(outAngle)
            .setDuration(FLIP_HALF_MS)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                if (_binding == null) return@withEndAction
                showingManga = !showingManga
                applySideVisibility()
                (activity as? MainActivity)?.onFlipSideChanged(currentTab())
                // The scroll-to-top button still described the side that just went away: it stayed
                // up over a list sitting at its top, and tapping it scrolled the hidden list.
                val visibleSide = if (showingManga) R.id.mangaSide else R.id.animeSide
                (childFragmentManager.findFragmentById(visibleSide) as? BaseListFragment)
                    ?.refreshScrollTopButton()
                container.rotationY = -outAngle
                container.animate()
                    .rotationY(0f)
                    .setDuration(FLIP_HALF_MS)
                    .setInterpolator(DecelerateInterpolator())
                    .withEndAction { animating = false }
                    .start()
            }
            .start()
    }

    private fun applySideVisibility() {
        binding.animeSide.visibility = if (showingManga) View.GONE else View.VISIBLE
        binding.mangaSide.visibility = if (showingManga) View.VISIBLE else View.GONE
    }

    private companion object {
        const val KEY_SHOWING_MANGA = "showing_manga"
        const val FLIP_HALF_MS = 190L
    }
}

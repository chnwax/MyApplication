package com.example.animelist

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import androidx.fragment.app.Fragment
import com.example.animelist.databinding.FragmentWatchFlipBinding
import dagger.hilt.android.AndroidEntryPoint

/**
 * Page 2 of the pager: the anime watchlist on the front, the manga readlist on the back. Mirrors
 * [TierFlipFragment] — both children stay attached so their scroll position and adapters survive a
 * flip; only visibility swaps at the animation's halfway point.
 */
@AndroidEntryPoint
class WatchFlipFragment : Fragment() {

    private var _binding: FragmentWatchFlipBinding? = null
    private val binding get() = _binding!!

    var showingRead = false
        private set
    private var animating = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentWatchFlipBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        showingRead = savedInstanceState?.getBoolean(KEY_SHOWING_READ, false) ?: false

        if (childFragmentManager.findFragmentById(R.id.watchSide) == null) {
            childFragmentManager.beginTransaction()
                .replace(R.id.watchSide, WatchlistFragment())
                .replace(R.id.readSide, ReadlistFragment())
                .commit()
        }
        applySideVisibility()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(KEY_SHOWING_READ, showingRead)
    }

    override fun onDestroyView() {
        binding.flipContainer.animate().cancel()
        _binding = null
        animating = false
        super.onDestroyView()
    }

    /** Currently visible list — MainActivity uses it to tint the status bar. */
    fun currentTab(): ListType = if (showingRead) ListType.READLIST else ListType.WATCHLIST

    fun flip() {
        if (animating || _binding == null) return
        val container = binding.flipContainer
        // Without a large camera distance the rotation reads as a fisheye warp.
        container.cameraDistance = 8000f * resources.displayMetrics.density
        animating = true

        val outAngle = if (showingRead) 90f else -90f
        container.animate()
            .rotationY(outAngle)
            .setDuration(FLIP_HALF_MS)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction {
                if (_binding == null) return@withEndAction
                showingRead = !showingRead
                applySideVisibility()
                (activity as? MainActivity)?.onFlipSideChanged(currentTab())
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
        binding.watchSide.visibility = if (showingRead) View.GONE else View.VISIBLE
        binding.readSide.visibility  = if (showingRead) View.VISIBLE else View.GONE
    }

    private companion object {
        const val KEY_SHOWING_READ = "showing_read"
        const val FLIP_HALF_MS = 190L
    }
}

package com.example.animelist

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * Runs refreshWatchlistOngoingStatus() in the background once per day
 * when the device has a network connection. Scheduled in AnimeApplication.
 */
@HiltWorker
class EpisodeRefreshWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted workerParams: WorkerParameters,
    private val repo: AnimeRepository
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result = try {
        repo.refreshWatchlistOngoingStatus()
        Result.success()
    } catch (e: java.io.IOException) {
        android.util.Log.w("EpisodeRefreshWorker", "Network error, will retry", e)
        Result.retry()
    } catch (e: Exception) {
        android.util.Log.e("EpisodeRefreshWorker", "Non-retryable failure", e)
        Result.failure()
    }
}

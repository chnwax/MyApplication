package com.example.animelist.update

import android.content.DialogInterface
import android.text.method.ScrollingMovementMethod
import android.view.View
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import com.example.animelist.ListOptionsPopup
import com.example.animelist.R
import com.example.animelist.databinding.DialogUpdateBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.io.File

/**
 * Okno „Dostępna aktualizacja” w gramatyce okien Rankr (odznaka + eyebrow + tytuł, karta, ramka
 * jak w wyszukiwaniu): sprawdzenie przy starcie, ręczne z ustawień, pobranie i instalacja.
 */
object UpdatePrompt {
    private var checkedThisRun = false

    /** Raz na uruchomienie procesu, po cichu (bez sieci = nic nie pokazujemy). */
    fun checkOnStart(activity: AppCompatActivity) {
        if (checkedThisRun) return
        checkedThisRun = true
        activity.lifecycleScope.launch {
            val u = AppUpdater.fetch(activity.applicationContext).getOrNull()
            if (u == null) AppUpdater.cleanup(activity.applicationContext) else show(activity, u)
        }
    }

    /** Ręczne sprawdzenie; say dostaje komunikat, gdy nie ma czego pokazać. */
    fun checkNow(activity: AppCompatActivity, say: (String) -> Unit) {
        activity.lifecycleScope.launch {
            AppUpdater.fetch(activity.applicationContext).fold(
                onSuccess = { u ->
                    if (u != null) show(activity, u)
                    else say("Masz najnowszą wersję (${AppUpdater.installedVersionName(activity)})")
                },
                onFailure = { say("Nie udało się sprawdzić aktualizacji") },
            )
        }
    }

    private fun show(activity: AppCompatActivity, u: AppUpdater.Update) {
        if (!activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) return
        val b = DialogUpdateBinding.inflate(activity.layoutInflater)
        b.tvUpdateTitle.text = u.title
        b.tvUpdateVersion.text = listOf("Masz ${AppUpdater.installedVersionName(activity)}", u.sizeLabel)
            .filter { it.isNotEmpty() }.joinToString("  ·  ")
        val notes = u.noteLines
        b.cardUpdateNotes.visibility = if (notes.isEmpty()) View.GONE else View.VISIBLE
        b.tvUpdateNotes.text = notes.joinToString("\n") { "•  $it" }
        b.tvUpdateNotes.movementMethod = ScrollingMovementMethod()

        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(b.root)
            .setPositiveButton(R.string.action_pobierz, null) // listener niżej: przycisk nie zamyka okna
            .setNegativeButton(R.string.action_pozniej, null)
            .create()
        ListOptionsPopup.applyBorderedBackground(dialog, activity)

        var apk: File? = null
        var job: Job? = null

        fun refresh() {
            val pos = dialog.getButton(DialogInterface.BUTTON_POSITIVE) ?: return
            val neg = dialog.getButton(DialogInterface.BUTTON_NEGATIVE)
            val downloading = job?.isActive == true
            val needsPermission = apk != null && !AppUpdater.canInstall(activity)
            pos.visibility = if (downloading) View.GONE else View.VISIBLE
            neg?.visibility = if (downloading) View.GONE else View.VISIBLE
            pos.text = when {
                apk == null -> if (b.tvUpdateError.visibility == View.VISIBLE) "Spróbuj ponownie" else "Pobierz"
                needsPermission -> "Otwórz ustawienia"
                else -> "Zainstaluj"
            }
            b.llUpdateProgress.visibility = if (downloading) View.VISIBLE else View.GONE
            b.tvUpdatePermission.visibility = if (needsPermission) View.VISIBLE else View.GONE
            dialog.setCancelable(!downloading)
        }

        fun startDownload() {
            b.tvUpdateError.visibility = View.GONE
            b.pbUpdate.isIndeterminate = true
            b.tvUpdateStatus.text = ""
            job = activity.lifecycleScope.launch {
                try {
                    val f = AppUpdater.download(activity.applicationContext, u) { p ->
                        if (p < 0f) {
                            b.pbUpdate.isIndeterminate = true
                            b.tvUpdateStatus.text = ""
                        } else {
                            b.pbUpdate.isIndeterminate = false
                            b.pbUpdate.setProgressCompat((p * 100).toInt(), true)
                            b.tvUpdateStatus.text = "${(p * 100).toInt()}%"
                        }
                    }
                    apk = f
                    if (AppUpdater.canInstall(activity)) AppUpdater.install(activity, f)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    b.tvUpdateError.text = "Nie udało się pobrać: ${e.message ?: e.javaClass.simpleName}"
                    b.tvUpdateError.visibility = View.VISIBLE
                } finally {
                    job = null
                    refresh()
                }
            }
            refresh()
        }

        // Po powrocie z ustawień „Instaluj nieznane aplikacje” odświeżamy przycisk.
        val observer = object : DefaultLifecycleObserver {
            override fun onResume(owner: LifecycleOwner) = refresh()
        }

        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val f = apk
                when {
                    f == null -> startDownload()
                    !AppUpdater.canInstall(activity) -> AppUpdater.openInstallPermission(activity)
                    else -> AppUpdater.install(activity, f)
                }
            }
            activity.lifecycle.addObserver(observer)
            refresh()
        }
        dialog.setOnDismissListener {
            activity.lifecycle.removeObserver(observer)
            job?.cancel()
        }
        dialog.show()
    }
}

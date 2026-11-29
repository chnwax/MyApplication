package com.example.animelist

import android.content.Context
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Personal enjoyment, deliberately separate from the public MAL score. */
object EnjoymentRating {
    const val MIN = 1
    const val MAX = 10

    const val EXPLANATION =
        "Ocena przyjemności 1–10: 1 = wcale mi się nie podobało, " +
            "10 = podobało mi się maksymalnie. To osobiste odczucie z oglądania lub " +
            "czytania, a nie obiektywna ocena ani ocena MAL."

    val CHOICE_LABELS = listOf(
        "Brak oceny",
        "1/10 — wcale mi się nie podobało",
        "2/10",
        "3/10",
        "4/10",
        "5/10 — przeciętnie",
        "6/10",
        "7/10",
        "8/10",
        "9/10",
        "10/10 — podobało mi się maksymalnie",
    )

    fun isValid(value: Int?): Boolean = value == null || value in MIN..MAX

    fun fromChoiceIndex(index: Int): Int? = index.takeIf { it in MIN..MAX }

    fun suffix(item: AnimeItem): String =
        item.enjoymentRating?.let { "  [Ocena przyjemności: $it/10]" }.orEmpty()

    fun appendExplanation(out: StringBuilder) {
        out.appendLine(EXPLANATION)
        out.appendLine()
    }
}

/** Shared picker used by anime and manga rows without exposing the value on the list card. */
object EnjoymentRatingDialog {
    fun show(
        context: Context,
        item: AnimeItem,
        onSave: (Int?) -> Unit,
    ): AlertDialog {
        var selected = item.enjoymentRating
        val checked = selected ?: 0

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.title_ocena_przyjemnosci, item.title))
            .setSingleChoiceItems(EnjoymentRating.CHOICE_LABELS.toTypedArray(), checked) { _, which ->
                selected = EnjoymentRating.fromChoiceIndex(which)
            }
            .setPositiveButton(R.string.action_zapisz) { _, _ -> onSave(selected) }
            .setNegativeButton(R.string.action_anuluj, null)
            .create()
        ListOptionsPopup.applyBorderedBackground(dialog, context)
        dialog.show()
        return dialog
    }
}

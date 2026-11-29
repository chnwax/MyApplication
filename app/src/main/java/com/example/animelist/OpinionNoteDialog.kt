package com.example.animelist

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.appcompat.app.AlertDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/** Editor for a private note that never appears directly on an anime or manga card. */
object OpinionNoteDialog {
    internal data class Content(
        val field: TextInputLayout,
        val input: TextInputEditText,
    )

    internal fun createContent(context: Context, item: AnimeItem): Content {
        val density = context.resources.displayMetrics.density
        val input = TextInputEditText(context).apply {
            setText(item.opinionNote.orEmpty())
            hint = context.getString(R.string.hint_wyjasnienie_opinii)
            minLines = 5
            maxLines = 12
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        val field = TextInputLayout(context).apply {
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            hint = context.getString(R.string.hint_wyjasnienie_opinii)
            setPadding(
                (24 * density).toInt(),
                (8 * density).toInt(),
                (24 * density).toInt(),
                0,
            )
            addView(
                input,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        return Content(field, input)
    }

    fun show(
        context: Context,
        item: AnimeItem,
        onSave: (String?) -> Unit,
    ): AlertDialog {
        val (field, input) = createContent(context, item)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.title_wyjasnienie_opinii, item.title))
            .setMessage(R.string.msg_wyjasnienie_opinii)
            .setView(field)
            .setPositiveButton(R.string.action_zapisz) { _, _ ->
                onSave(OpinionNotes.normalized(input.text?.toString()))
            }
            .setNeutralButton(R.string.action_usun_wyjasnienie) { _, _ -> onSave(null) }
            .setNegativeButton(R.string.action_anuluj, null)
            .create()
        ListOptionsPopup.applyBorderedBackground(dialog, context)
        dialog.show()
        input.setSelection(input.text?.length ?: 0)
        return dialog
    }
}

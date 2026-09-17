package com.example.animelist
import dagger.hilt.android.AndroidEntryPoint

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.fragment.app.Fragment
import com.example.animelist.databinding.FragmentSettingsAiPromptsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import org.json.JSONArray
import org.json.JSONObject

@AndroidEntryPoint
class AiPromptsSettingsFragment : BaseSettingsFragment() {

    private var _binding: FragmentSettingsAiPromptsBinding? = null
    private val binding get() = _binding!!

    data class CustomPrompt(val name: String, val text: String)

    private var prompts: MutableList<CustomPrompt> = mutableListOf()

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSettingsAiPromptsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        loadPrompts()
        rebuildList()
        binding.btnAddPrompt.setOnClickListener { showEditDialog(null, -1) }
    }

    private fun loadPrompts() {
        val json = prefs().getString(KEY_CUSTOM_PROMPTS, "[]") ?: "[]"
        prompts = try {
            val arr = JSONArray(json)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                CustomPrompt(obj.getString("name"), obj.getString("text"))
            }.toMutableList()
        } catch (_: Exception) { mutableListOf() }
    }

    private fun savePrompts() {
        val arr = JSONArray()
        prompts.forEach { p ->
            arr.put(JSONObject().apply {
                put("name", p.name)
                put("text", p.text)
            })
        }
        prefs().edit().putString(KEY_CUSTOM_PROMPTS, arr.toString()).apply()
    }

    private fun rebuildList() {
        if (_binding == null) return
        binding.llPromptsList.removeAllViews()
        val density = resources.displayMetrics.density

        if (prompts.isEmpty()) {
            val tv = android.widget.TextView(requireContext()).apply {
                text = "Brak własnych promptów — kliknij poniżej aby dodać."
                textSize = 13f
                setTextColor(resources.getColor(R.color.text_hint, null))
                setPadding(0, 0, 0, (14 * density).toInt())
            }
            binding.llPromptsList.addView(tv)
            return
        }

        prompts.forEachIndexed { idx, prompt ->
            val card = com.google.android.material.card.MaterialCardView(requireContext()).apply {
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * density).toInt() }
                radius = 16 * density
                cardElevation = 0f
                strokeWidth = (1 * density).toInt()
                strokeColor = resources.getColor(R.color.stroke_subtle, null)
                setCardBackgroundColor(
                    androidx.core.content.ContextCompat.getColor(requireContext(), R.color.glass_card_bg)
                )
            }

            val row = android.widget.LinearLayout(requireContext()).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(
                    (16 * density).toInt(), (12 * density).toInt(),
                    (12 * density).toInt(), (12 * density).toInt()
                )
            }

            val col = android.widget.LinearLayout(requireContext()).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                )
            }

            val tvName = android.widget.TextView(requireContext()).apply {
                text = prompt.name
                textSize = 14f
                typeface = android.graphics.Typeface.DEFAULT_BOLD
                setTextColor(resources.getColor(R.color.text_primary, null))
            }

            val preview = prompt.text.take(80).replace('\n', ' ') + if (prompt.text.length > 80) "…" else ""
            val tvPreview = android.widget.TextView(requireContext()).apply {
                text = preview
                textSize = 11f
                setTextColor(resources.getColor(R.color.text_hint, null))
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (2 * density).toInt() }
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
            }

            col.addView(tvName)
            col.addView(tvPreview)

            val btnEdit = com.google.android.material.button.MaterialButton(
                requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = "Edytuj"
                textSize = 11f
                insetTop = 0
                insetBottom = 0
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    (32 * density).toInt()
                ).apply { marginStart = (8 * density).toInt() }
                setOnClickListener { showEditDialog(prompt, idx) }
            }

            val btnDelete = com.google.android.material.button.MaterialButton(
                requireContext(), null, com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = "Usuń"
                textSize = 11f
                insetTop = 0
                insetBottom = 0
                setPadding((10 * density).toInt(), 0, (10 * density).toInt(), 0)
                layoutParams = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                    (32 * density).toInt()
                ).apply { marginStart = (4 * density).toInt() }
                setOnClickListener { deletePrompt(idx) }
            }

            row.addView(col)
            row.addView(btnEdit)
            row.addView(btnDelete)
            card.addView(row)
            binding.llPromptsList.addView(card)
        }
    }

    private fun showEditDialog(existing: CustomPrompt?, index: Int) {
        if (!isAdded) return
        val ctx = requireContext()
        val density = resources.displayMetrics.density

        val container = android.widget.LinearLayout(ctx).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding((24 * density).toInt(), (8 * density).toInt(), (24 * density).toInt(), 0)
        }

        val etName = EditText(ctx).apply {
            hint = "Nazwa promptu"
            setText(existing?.name ?: "")
            textSize = 14f
            setTextColor(resources.getColor(R.color.text_primary, null))
            setHintTextColor(resources.getColor(R.color.text_hint, null))
            layoutParams = android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = (12 * density).toInt() }
        }

        val etText = EditText(ctx).apply {
            hint = "Treść promptu\n\nOpcjonalne: {TIER_LISTS}, {WATCHLIST}, {READLIST}, {COUNT}\nFormat JSON dodawany automatycznie — pisz normalnie."
            setText(existing?.text ?: "")
            textSize = 12f
            minLines = 8
            maxLines = 20
            gravity = android.view.Gravity.TOP
            setTextColor(resources.getColor(R.color.text_primary, null))
            setHintTextColor(resources.getColor(R.color.text_hint, null))
            isSingleLine = false
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                        android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                        android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }

        container.addView(etName)
        container.addView(etText)

        val title = if (existing == null) "Nowy prompt" else "Edytuj prompt"
        MaterialAlertDialogBuilder(ctx)
            .setTitle(title)
            .setView(container)
            .setPositiveButton("Zapisz") { _, _ ->
                val name = etName.text.toString().trim()
                val text = etText.text.toString().trim()
                if (name.isEmpty()) { snack("Podaj nazwę promptu"); return@setPositiveButton }
                if (text.isEmpty()) { snack("Treść nie może być pusta"); return@setPositiveButton }
                val newPrompt = CustomPrompt(name, text)
                if (index < 0) prompts.add(newPrompt)
                else prompts[index] = newPrompt
                savePrompts()
                rebuildList()
                snack("Prompt zapisany ✓")
            }
            .setNegativeButton("Anuluj", null)
            .show()

        etName.postDelayed({
            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE)
                    as android.view.inputmethod.InputMethodManager
            imm.showSoftInput(etName, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT)
        }, 100)
    }

    private fun deletePrompt(index: Int) {
        if (!isAdded) return
        val name = prompts.getOrNull(index)?.name ?: return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle("Usuń prompt")
            .setMessage("Usunąć \"$name\"?")
            .setPositiveButton("Usuń") { _, _ ->
                prompts.removeAt(index)
                savePrompts()
                rebuildList()
                snack("Prompt usunięty")
            }
            .setNegativeButton("Anuluj", null)
            .show()
    }

    private fun prefs() =
        requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private fun snack(msg: String) =
        Snackbar.make(requireView(), msg, Snackbar.LENGTH_SHORT).show()

    companion object {
        const val PREFS_NAME       = "anime_ai_prefs"
        const val KEY_CUSTOM_PROMPTS = "custom_prompts"
    }
}

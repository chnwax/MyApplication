package com.example.animelist

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable

object ThemeManager {

    private const val PREFS_NAME = "theme_prefs"
    private const val KEY_THEME  = "selected_theme"

    // ── In-memory cache — invalidated on setTheme() ───────────────────────────
    // Avoids SharedPreferences read + Color.parseColor() on every drag frame or
    // scroll event where DragDropCallback / ThemeManager.primaryColor() is called.

    @Volatile private var cachedTheme:     AppTheme? = null
    @Volatile private var cachedPrimary:   Int?      = null
    @Volatile private var cachedPrimaryDim:Int?      = null
    @Volatile private var cachedSecondary: Int?      = null
    @Volatile private var cachedTertiary:  Int?      = null

    private fun invalidateColorCache() {
        cachedPrimary    = null
        cachedPrimaryDim = null
        cachedSecondary  = null
        cachedTertiary   = null
    }

    // ── Odczyt / zapis ────────────────────────────────────────────────────────

    fun getTheme(context: Context): AppTheme {
        cachedTheme?.let { return it }
        val id = context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_THEME, AppTheme.DEFAULT.id)
        return AppTheme.fromId(id).also { cachedTheme = it }
    }

    fun setTheme(context: Context, theme: AppTheme) {
        cachedTheme = theme
        invalidateColorCache()
        context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, theme.id)
            .apply()
    }

    // ── Aplikowanie w Activity ────────────────────────────────────────────────

    fun applyToActivity(activity: Activity) {
        val theme = getTheme(activity)
        activity.setTheme(
            if (theme.styleRes != 0) theme.styleRes else AppTheme.DEFAULT.styleRes
        )
    }

    // ── Kolory w runtime ──────────────────────────────────────────────────────

    fun primaryColor(context: Context): Int =
        cachedPrimary ?: Color.parseColor(getTheme(context).primaryHex).also { cachedPrimary = it }

    fun primaryDimColor(context: Context): Int =
        cachedPrimaryDim ?: Color.parseColor(getTheme(context).primaryDimHex).also { cachedPrimaryDim = it }

    fun secondaryColor(context: Context): Int =
        cachedSecondary ?: Color.parseColor(getTheme(context).secondaryHex).also { cachedSecondary = it }

    /** Kolor najciemniejszego tła (bg_deep) dla aktywnego motywu */
    fun bgDeepColor(context: Context): Int {
        val typedValue = android.util.TypedValue()
        context.theme.resolveAttribute(R.attr.colorBgDeep, typedValue, true)
        return if (typedValue.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT &&
                   typedValue.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) {
            typedValue.data
        } else {
            androidx.core.content.ContextCompat.getColor(context, typedValue.resourceId)
        }
    }

    /** Kolor karty (bg_card) dla aktywnego motywu */
    fun cardColor(context: Context): Int {
        val typedValue = android.util.TypedValue()
        context.theme.resolveAttribute(R.attr.colorBgCard, typedValue, true)
        return if (typedValue.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT &&
                   typedValue.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) {
            typedValue.data
        } else {
            androidx.core.content.ContextCompat.getColor(context, typedValue.resourceId)
        }
    }

    /** Kolor glass card dla aktywnego motywu */
    fun glassCardColor(context: Context): Int {
        val typedValue = android.util.TypedValue()
        context.theme.resolveAttribute(R.attr.colorGlassCard, typedValue, true)
        return if (typedValue.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT &&
                   typedValue.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) {
            typedValue.data
        } else {
            androidx.core.content.ContextCompat.getColor(context, typedValue.resourceId)
        }
    }

    fun tertiaryColor(context: Context): Int =
        cachedTertiary ?: Color.parseColor(getTheme(context).tertiaryHex).also { cachedTertiary = it }


    // ── Drawable helpers ──────────────────────────────────────────────────────

    /** Pasek sekcji: gradient primary→primaryDim (dół→góra) */
    fun sectionAccentDrawable(context: Context): GradientDrawable {
        val primary = primaryColor(context)
        val dim     = primaryDimColor(context)
        return GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(dim, primary)
        ).apply {
            cornerRadius = 3f * context.resources.displayMetrics.density
        }
    }

    /** Pasek sekcji odwrócony: gradient secondary→primaryDim */
    fun sectionAccentCyanDrawable(context: Context): GradientDrawable {
        val secondary = secondaryColor(context)
        val primDim   = primaryDimColor(context)
        return GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(primDim, secondary)
        ).apply {
            cornerRadius = 3f * context.resources.displayMetrics.density
        }
    }
}

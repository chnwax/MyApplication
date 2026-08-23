package com.example.animelist

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable

object ThemeManager {

    private const val PREFS_NAME          = "theme_prefs"
    private const val KEY_THEME           = "selected_theme"
    private const val KEY_ROMANCE_THEME   = "romance_theme"
    private const val KEY_WATCHLIST_THEME = "watchlist_theme"
    private const val KEY_MANGA_THEME     = "manga_theme"
    private const val KEY_READLIST_THEME  = "readlist_theme"

    // ── General theme cache ───────────────────────────────────────────────────
    @Volatile private var cachedTheme:          AppTheme? = null
    @Volatile private var cachedPrimary:        Int?      = null
    @Volatile private var cachedPrimaryDim:     Int?      = null
    @Volatile private var cachedSecondary:      Int?      = null
    @Volatile private var cachedTertiary:       Int?      = null

    // ── Per-tab theme caches ──────────────────────────────────────────────────
    @Volatile private var cachedRomanceTheme:    AppTheme? = null
    @Volatile private var cachedWatchlistTheme:  AppTheme? = null
    @Volatile private var cachedMangaTheme:      AppTheme? = null
    @Volatile private var cachedReadlistTheme:   AppTheme? = null
    @Volatile private var cachedRomancePrimary:  Int?      = null
    @Volatile private var cachedWatchlistPrimary:Int?      = null
    @Volatile private var cachedMangaPrimary:    Int?      = null
    @Volatile private var cachedReadlistPrimary: Int?      = null

    private fun invalidateColorCache() {
        cachedPrimary         = null
        cachedPrimaryDim      = null
        cachedSecondary       = null
        cachedTertiary        = null
    }

    // ── General theme get/set (also controls Activity XML styling) ────────────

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

    // ── Per-tab theme get/set ─────────────────────────────────────────────────

    fun getTabTheme(context: Context, tab: ListType): AppTheme = when (tab) {
        ListType.GENERAL   -> getTheme(context)
        ListType.ROMANCE   -> cachedRomanceTheme ?: run {
            val id = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_ROMANCE_THEME, AppTheme.VAPORWAVE.id)
            AppTheme.fromId(id).also { cachedRomanceTheme = it }
        }
        ListType.WATCHLIST -> cachedWatchlistTheme ?: run {
            val id = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_WATCHLIST_THEME, AppTheme.TEAL_STONE.id)
            AppTheme.fromId(id).also { cachedWatchlistTheme = it }
        }
        ListType.MANGA -> cachedMangaTheme ?: run {
            val id = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_MANGA_THEME, AppTheme.TOKYO_NIGHT.id)
            AppTheme.fromId(id).also { cachedMangaTheme = it }
        }
        ListType.READLIST -> cachedReadlistTheme ?: run {
            val id = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_READLIST_THEME, AppTheme.JADE.id)
            AppTheme.fromId(id).also { cachedReadlistTheme = it }
        }
    }

    fun setTabTheme(context: Context, tab: ListType, theme: AppTheme) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        when (tab) {
            ListType.GENERAL -> {
                cachedTheme = theme
                invalidateColorCache()
                prefs.edit().putString(KEY_THEME, theme.id).apply()
            }
            ListType.ROMANCE -> {
                cachedRomanceTheme   = theme
                cachedRomancePrimary = null
                prefs.edit().putString(KEY_ROMANCE_THEME, theme.id).apply()
            }
            ListType.WATCHLIST -> {
                cachedWatchlistTheme   = theme
                cachedWatchlistPrimary = null
                prefs.edit().putString(KEY_WATCHLIST_THEME, theme.id).apply()
            }
            ListType.MANGA -> {
                cachedMangaTheme   = theme
                cachedMangaPrimary = null
                prefs.edit().putString(KEY_MANGA_THEME, theme.id).apply()
            }
            ListType.READLIST -> {
                cachedReadlistTheme   = theme
                cachedReadlistPrimary = null
                prefs.edit().putString(KEY_READLIST_THEME, theme.id).apply()
            }
        }
    }

    // ── Per-tab primary color ─────────────────────────────────────────────────

    fun primaryColorForTab(context: Context, tab: ListType): Int = when (tab) {
        ListType.GENERAL   -> primaryColor(context)
        ListType.ROMANCE   -> cachedRomancePrimary
            ?: Color.parseColor(getTabTheme(context, tab).primaryHex).also { cachedRomancePrimary = it }
        ListType.WATCHLIST -> cachedWatchlistPrimary
            ?: Color.parseColor(getTabTheme(context, tab).primaryHex).also { cachedWatchlistPrimary = it }
        ListType.MANGA -> cachedMangaPrimary
            ?: Color.parseColor(getTabTheme(context, tab).primaryHex).also { cachedMangaPrimary = it }
        ListType.READLIST -> cachedReadlistPrimary
            ?: Color.parseColor(getTabTheme(context, tab).primaryHex).also { cachedReadlistPrimary = it }
    }

    // ── Per-tab bgDeep (for status bar) ──────────────────────────────────────

    fun bgDeepForTab(context: Context, tab: ListType): Int = when (tab) {
        ListType.GENERAL -> bgDeepColor(context)
        else -> {
            val theme = getTabTheme(context, tab)
            if (theme.styleRes == 0) bgDeepColor(context)
            else {
                val wrapped = android.view.ContextThemeWrapper(context, theme.styleRes)
                val tv = android.util.TypedValue()
                wrapped.theme.resolveAttribute(R.attr.colorBgDeep, tv, true)
                if (tv.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT &&
                    tv.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) tv.data
                else androidx.core.content.ContextCompat.getColor(context, tv.resourceId)
            }
        }
    }

    /**
     * Context wrapped in the given tab's full theme style, so `?attr` (colorPrimary,
     * colorSurface, colorBgCardElevated, …) in inflated dialogs/popups resolve to that
     * tab's motyw — not the Activity's general theme.
     */
    fun themedContextForTab(context: Context, tab: ListType): Context {
        val theme = getTabTheme(context, tab)
        val styleRes = if (theme.styleRes != 0) theme.styleRes else AppTheme.DEFAULT.styleRes
        return android.view.ContextThemeWrapper(context, styleRes)
    }

    // ── Aplikowanie w Activity ────────────────────────────────────────────────

    fun applyToActivity(activity: Activity) {
        val theme = getTheme(activity)
        activity.setTheme(
            if (theme.styleRes != 0) theme.styleRes else AppTheme.DEFAULT.styleRes
        )
    }

    // ── Kolory ogólne (general theme) ─────────────────────────────────────────

    fun primaryColor(context: Context): Int =
        cachedPrimary ?: Color.parseColor(getTheme(context).primaryHex).also { cachedPrimary = it }

    fun primaryDimColor(context: Context): Int =
        cachedPrimaryDim ?: Color.parseColor(getTheme(context).primaryDimHex).also { cachedPrimaryDim = it }

    fun secondaryColor(context: Context): Int =
        cachedSecondary ?: Color.parseColor(getTheme(context).secondaryHex).also { cachedSecondary = it }

    fun tertiaryColor(context: Context): Int =
        cachedTertiary ?: Color.parseColor(getTheme(context).tertiaryHex).also { cachedTertiary = it }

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

    fun glassStrokeColor(context: Context): Int {
        val typedValue = android.util.TypedValue()
        context.theme.resolveAttribute(R.attr.colorGlassStroke, typedValue, true)
        return if (typedValue.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT &&
                   typedValue.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) {
            typedValue.data
        } else {
            androidx.core.content.ContextCompat.getColor(context, typedValue.resourceId)
        }
    }

    // ── Drawable helpers ──────────────────────────────────────────────────────

    fun sectionAccentDrawable(context: Context): GradientDrawable {
        val primary = primaryColor(context)
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(primary, 0x00000000.toInt())
        ).apply {
            cornerRadius = 3f * context.resources.displayMetrics.density
        }
    }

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

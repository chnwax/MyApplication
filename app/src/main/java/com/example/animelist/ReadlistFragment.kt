package com.example.animelist

import androidx.lifecycle.LiveData
import dagger.hilt.android.AndroidEntryPoint

/**
 * The manga side of the watchlist tab's flip: same screen as [WatchlistFragment], pointed at
 * [ListType.READLIST]. Only the medium differs, so everything here is configuration.
 */
@AndroidEntryPoint
class ReadlistFragment : WatchlistFragment() {

    override val listType: ListType get() = ListType.READLIST
    override val items: LiveData<List<AnimeItem>> get() = vm.readlist

    /**
     * Polish counts inflect: 1 → "manga", 2–4 → "mangi", everything else → "mang". The teens are the
     * exception to the 2–4 rule ("12 mang", not "12 mangi"), hence the mod-100 guard.
     */
    override fun unitLabel(count: Int): String = when {
        count == 1 -> "manga"
        count % 10 in 2..4 && count % 100 !in 12..14 -> "mangi"
        else -> "mang"
    }

    // Must not collide with the watchlist header's id inside a shared ConcatAdapter id space.
    override val headerStableId: Long get() = 9001L
    override val titleRes: Int get() = R.string.readlist_title
    override val eyebrowRes: Int get() = R.string.label_do_przeczytania
    override val emptyMessageRes: Int get() = R.string.msg_readlist_empty
    // "Ongoing" polling walks the anime airing/sequel endpoints, which have no manga equivalent.
    override val supportsStatusRefresh: Boolean get() = false
    override val clipboardLabel: String get() = "Readlist"
    override val emptyListMessage: String get() = "Readlista jest pusta"
    override val importHint: String get() = "Jedna manga na linię:"
    override val addContentDescRes: Int get() = R.string.cd_dodaj_mange
    override val searchEyebrowRes: Int get() = R.string.label_dodaj_mange
    override val searchTitleRes: Int get() = R.string.title_szukaj_mangi
    override val searchHintRes: Int get() = R.string.hint_tytul_mangi_search
}

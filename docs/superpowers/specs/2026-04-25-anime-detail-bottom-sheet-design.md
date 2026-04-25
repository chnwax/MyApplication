# Anime Detail Bottom Sheet

**Date:** 2026-04-25  
**Feature:** Tap watchlist item → bottom sheet with synopsis + streaming sites

---

## Goal

Tapping any anime in the Watchlist opens a `BottomSheetDialogFragment` showing a short synopsis and a list of streaming platform names fetched from Jikan.

---

## Architecture & Data Flow

1. `WatchlistAdapter` gains an `onItemClick: (AnimeItem) -> Unit` callback wired to `itemView.setOnClickListener`.
2. `WatchlistFragment` passes a lambda that calls `AnimeDetailBottomSheet.newInstance(item).show(childFragmentManager, "detail")`.
3. `AnimeDetailBottomSheet` receives the `AnimeItem` via `arguments` (parceled).
4. On open, sheet checks `item.malId`:
   - `null` → show "Brak danych MAL", skip network fetch entirely.
   - non-null → launch coroutine, fetch in parallel:
     - `JikanService.fetchSynopsis(malId)` — `GET /anime/{id}`, extract `synopsis` field.
     - `JikanService.fetchStreamingSites(malId)` — `GET /anime/{id}/streaming`, extract `name` strings.
   - Show loading spinner while fetching, then populate views.

No ViewModel changes. No DB persistence. One-off UI fetch only.

---

## New Files

### `AnimeDetailBottomSheet.kt`
- Extends `BottomSheetDialogFragment`.
- `companion object { fun newInstance(item: AnimeItem): AnimeDetailBottomSheet }` — puts item in `Bundle` via parceling.
- `onViewCreated`: reads item from args, binds title + score immediately, then launches coroutine for synopsis + streaming.
- Coroutine scope: `lifecycleScope`.
- On result: hide spinner, populate TextViews.
- On error: show "Błąd połączenia".

### `fragment_anime_detail_bottom_sheet.xml`
Layout (vertical `LinearLayout` inside `NestedScrollView`):
- Drag handle bar (centered, decorative)
- Title `TextView` (bold, large)
- MAL score badge (visible only if `malScore != null`)
- Divider
- "Opis" label + synopsis `TextView` (max 6 lines, expandable on tap)
- Divider
- "Gdzie oglądać" label + streaming names (one `TextView` per entry, bulleted)
- "Brak informacji o streamingu" fallback `TextView`
- `ProgressBar` (centered, shown during fetch)

---

## Modified Files

### `WatchlistAdapter.kt`
- Add `onItemClick: (AnimeItem) -> Unit` constructor param.
- In `onBindViewHolder`: `holder.itemView.setOnClickListener { onItemClick(item) }`.

### `WatchlistFragment.kt`
- Pass `onItemClick = { item -> AnimeDetailBottomSheet.newInstance(item).show(childFragmentManager, "detail") }` to adapter constructor.

### `JikanService.kt`
Two new suspend functions:

```kotlin
suspend fun fetchSynopsis(malId: Int): String?
// GET /anime/{id} → data.synopsis
// Returns null on error or missing field.
// Retries once on 429/5xx with 2500ms delay.

suspend fun fetchStreamingSites(malId: Int): List<String>
// GET /anime/{id}/streaming → data[].name
// Returns emptyList() on error.
// Retries once on 429/5xx with 2500ms delay.
```

---

## Error States

| Condition | Displayed text |
|---|---|
| `malId == null` | "Brak danych MAL" (no fetch) |
| Network error | "Błąd połączenia" |
| Synopsis empty/null | "Brak opisu" |
| Streaming list empty | "Brak informacji o streamingu" |

---

## Out of Scope

- Tappable streaming links (names only, no URL navigation).
- Caching synopsis/streaming to DB.
- Detail view for General or Romance list items.

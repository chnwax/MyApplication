# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

**AnimeApp** (`com.example.animelist`) — Android app for managing anime lists (General, Romance, Watchlist) with backdrop images, episode tracking, tier lists, Jikan API search, and AI recommendations via Gemini/Groq.

## Build Commands

```bash
./gradlew assembleDebug          # Build debug APK
./gradlew assembleRelease        # Build release APK (minified + resource-shrunk)
./gradlew installDebug           # Build and install to connected device
./gradlew test                   # Run unit tests
./gradlew connectedAndroidTest   # Run instrumented tests on device/emulator
./gradlew lint                   # Run Android Lint static analysis
./gradlew clean                  # Clean build artifacts
```

- **Min SDK:** 31 (Android 12) | **Target/Compile SDK:** 34 | **JVM:** 17
- **KSP** (not KAPT) for Room annotation processing — use `ksp(...)` for new annotation processors
- ViewBinding enabled — use `binding.*` not `findViewById`
- Dependency versions in `gradle/libs.versions.toml`

## Architecture

**Single-Activity MVVM.** `MainActivity` hosts `ViewPager2` (3 tabs) + `settingsContainer` FrameLayout overlay.

### Core flow

```
Fragment → AnimeViewModel → AnimeRepository → AnimeDao (Room) → "anime_db"
                 ↕
           JikanService (OkHttp → Jikan API)
```

- `AnimeViewModel` — `AndroidViewModel`; all three lists as `LiveData` sourced from `Flow` via `asLiveData(Dispatchers.IO)`. All mutations go through the ViewModel; fragments never touch the DAO directly.
- `AnimeRepository` — business logic: backdrop fetching, bulk operations, import/export. Local backdrop images stored in `context.filesDir/backdrops/`.
- `AnimeDatabase` — Room singleton, version **15**. Always add a `Migration` when changing the schema; never use `fallbackToDestructiveMigration`. `exportSchema = false`, so the `MigrationTestHelper`-based tests for v1–10 fail (no schema JSONs); the v11→15 tests build their databases by hand and pass.
- `JikanService` — stateless OkHttp client; all calls must be dispatched on `Dispatchers.IO`.

### Settings

`SettingsFragment` is a thin container with a tab bar. It uses `childFragmentManager` to load one of seven sub-fragments into `settingsContentFrame`:

| Tab | Fragment |
|-----|----------|
| Backup | `BackupSettingsFragment` |
| Historia | `HistorySettingsFragment` |
| Zdjęcia | `ImagesSettingsFragment` |
| Anime | `AnimeSettingsFragment` |
| Dane | `DataSettingsFragment` |
| Motyw | `ThemeSettingsFragment` |
| AI | `AiPromptsSettingsFragment` |

`MainActivity.showAiRecommend()` uses `.add()` (not `.replace()`) on `settingsContainer` to avoid destroying `settingsFragment`.

### Theme system

`AppTheme` enum (16 entries) holds `primaryHex`, `primaryDimHex`, `secondaryHex`, `tertiaryHex`, and a `styleRes`. **Critical invariant**: `primaryHex` must equal the `th_*_primary` color in `colors.xml` for the matching style, because `ThemeManager.primaryColor()` reads from `AppTheme.primaryHex` while XML layouts resolve `?attr/colorPrimary` from the style resource. If they diverge, settings previews and runtime-tinted UI elements will show different colors.

`ThemeManager` caches parsed colors in `@Volatile` fields; call `ThemeManager.applyToActivity()` before `setContentView`.

## Key Data Model

`AnimeItem` (`@Entity` + `@Parcelize`) is the row of every list. Tier separators live in their own table, `tier_separators` (`TierSeparator`), since DB v11:

- `listType` — `GENERAL | ROMANCE | WATCHLIST | MANGA | READLIST` (stored via `ListTypeConverter`; `isMangaMedium` picks the manga endpoints — MAL manga ids are a separate namespace)
- `position` — 1-based ordering in a position space **shared with the list's `tier_separators`**
- `isVisibleToAi`, `enjoymentRating`, `opinionNote` — private signals, used only in copies and AI prompts
- `malId` — links to Jikan; enables backdrop fetching, score sync, episode info
- `imageOffsetX/Y` — pan crop focus (0.0–1.0, default 0.5)
- `backdropUrl` (remote) / `localImagePath` (cached to `filesDir/backdrops/`)
- `tierLabel` — `SSS | S | A | B | C | D | E | F` or null; on lists with separators it is derived from the separator above the row (`TierOrder`)

### Shared position space invariant

Anime rows and separators share one position sequence per list but live in two tables. Every insert/delete must shift **both** tables (`AnimeDao.addAnimeAtomic`, `deleteAndShiftDown`, `deleteSeparatorAndShiftDown`); appends use `getMaxCombinedPosition`. Shifting only `anime_items` (as older builds did) puts an anime on a separator's number and moves rows across tiers on later edits.

`TierOrder` is the single definition of display order (position ascending, anime before separator on a tie). `AnimeRepository.repairTierOrder()` renumbers a tiered list to 1..N in that order and re-derives `tierLabel`; it runs at startup, after inserts/separator removal and after every restore. Top-N artwork is chosen by rank among anime (`dao.getByType(..).take(limit)` / `countAnimeUpTo`), never by raw `position`.

## UI Patterns

### ConcatAdapter + HeaderAdapter

All three list fragments use `ConcatAdapter` combining a `HeaderAdapter` (single-item, stable-id) with the main `ListAdapter`. `HeaderAdapter` takes `(layoutRes, stableId, onBind: (View) -> Unit)`. The `stableId` must be unique across the combined adapter; use constants like `1000L`, `1001L`, `9000L`.

### TierRow sealed class

`AnimeAdapter` maps `List<AnimeItem>` → `List<TierRow>` via `buildRows()`:
- **With separators**: `TierOrder.displayOrder()` interleaves anime and `TierSeparator` rows; ranks count anime only
- **Without separators** (legacy): auto-groups by `tierLabel` into `Header` rows

Tier header colors (SSS→F) are computed at bind time from `ThemeManager.primaryColor/primaryDimColor` via linear interpolation (`blendColors()`). Romance list retains fixed hue-based tier colors.

### Backdrop images

Coil (shared OkHttp client, memory cache + 50 MB disk cache) loads artwork. Local copies live in `filesDir/backdrops/<id>.jpg`; covers picked by hand in `filesDir/backdrop_<id>_<ts>.jpg`. `JikanService.downloadImageToFile` writes to a `.part` file and renames it into place. `AnimeRepository` serialises artwork sweeps with a mutex (Tenrai allows ~5 req/s).

### Drag-drop

`DragDropCallback` fires `onDragComplete()` from `onSelectedChanged(ACTION_STATE_IDLE)`, **not** from `clearView()`. Changing this breaks multi-position drag (clearView fires on every animation frame, resetting drag state).

### Inline separators

Draggable separator rows are `TierSeparator` rows (table `tier_separators`). `AnimeAdapter.bindSeparator()` colors them with `ThemeManager.primaryColor()` (general) or fixed pink (romance) and draws the accent bar via `ThemeManager.sectionAccentDrawable()`.

### AnimeDetailBottomSheet

Tapping a watchlist item opens `AnimeDetailBottomSheet` (a `BottomSheetDialogFragment`). It receives an `AnimeItem` via `ARG_ITEM` parcelable argument. On `onViewCreated` it launches a coroutine to fetch synopsis + streaming sites (manga: volumes + Polish edition) from Tenrai/AniList (`Dispatchers.IO`). Guard `_binding == null || !isAdded` before every UI update inside the coroutine.

### WatchlistFragment sort modes

Watchlist cycles through sort modes on header button tap: `MANUAL → SCORE_DESC → SCORE_ASC → ALPHA`. Manual mode preserves DB `position` order; other modes sort in-memory without persisting.

## AI Recommendations

`AiRecommendFragment` is pushed onto `settingsContainer` via `MainActivity.showAiRecommend()`.

### Source modes (segmented toggle)

| Mode | Data included |
|------|--------------|
| `BOTH` | General tier list + Romance tier list |
| `GENERAL` | General tier list only |
| `ROMANCE` | Romance tier list only |

Watchlist include/exclude is a separate toggle (default: include).

### Provider selection

Two providers, user-switchable via `MaterialButtonToggleGroup`:

| Provider | Recommendation model | Translation model |
|----------|---------------------|-------------------|
| Groq | `openai/gpt-oss-120b` | `llama-3.1-8b-instant` |
| Gemini | `gemini-3.8-flash` (`AiRepository.GEMINI_MODEL`) | — |

Provider preference persisted in `"anime_ai_prefs"` → `"preferred_provider"`. If selected provider has no key, UI auto-switches to the other. Buttons for providers without keys are disabled.

### API call patterns

**Groq** (OpenAI-compatible):
```
POST https://api.groq.com/openai/v1/chat/completions
Authorization: Bearer <groq_key>
Body: {"model":"...","messages":[{"role":"user","content":"..."}]}
Response: choices[0].message.content
```

**Gemini** (unique envelope):
```
POST https://generativelanguage.googleapis.com/v1beta/models/<GEMINI_MODEL>:generateContent
x-goog-api-key: <key>
Body: {"contents":[{"parts":[{"text":"..."}]}]}
Response: candidates[0].content.parts[0].text
```

Both implemented in `AiRepository` (`callGroq`, `callGemini`); `AiRecommendViewModel` falls back to the other provider on transient failures (IO, 429, 5xx). The key is sent in a header, never in the URL.

### Custom prompts

`AiPromptsSettingsFragment` provides CRUD for named prompt templates stored as JSON array in `"anime_ai_prefs"` → `"custom_prompts"`. Format: `[{"name":"...","text":"..."}]`. Templates support placeholders `{TIER_LISTS}`, `{WATCHLIST}`, `{COUNT}`. The AI screen spinner lists custom prompts; selecting one replaces the default built prompt. "Domyślny" entry always present as first option.

## SharedPreferences Keys

| Object | PREFS_NAME | Key | Notes |
|--------|-----------|-----|-------|
| `AnimeAdapter` | `"animelist_settings"` | `"backdrop_limit"` | |
| `ThemeManager` | `"theme_prefs"` | `"selected_theme"` | |
| `ActionHistory` | `"action_history"` | `"history"` | JSON array, max 25 entries |
| `AiRecommendFragment` | `"anime_ai_prefs"` | `"preferred_provider"` | `"GROQ"` or `"GEMINI"` |
| `AiPromptsSettingsFragment` | `"anime_ai_prefs"` | `"custom_prompts"` | JSON array of `{name, text}` |
| API keys (encrypted) | `"anime_ai_secure"` | `"gemini_api_key"`, `"groq_api_key"` | `EncryptedSharedPreferences`; excluded from Android backups; in the total ZIP export only when the user opts in |

## Dependencies

| Purpose | Library |
|---------|---------|
| Image loading | Coil 2.6 |
| Networking | OkHttp 4.12 + Retrofit 2.11 (Tenrai, Jikan-v4 schema); AniList GraphQL via raw OkHttp |
| JSON | Moshi 1.15 (Retrofit) + `org.json` (backups, AI, AniList) |
| Database | Room 2.6 |
| Lifecycle | AndroidX ViewModel + LiveData (lifecycle-ktx 2.8) |
| UI | Material 1.12, ViewPager2, RecyclerView, ConstraintLayout |
| Crypto | `androidx.security:security-crypto` (EncryptedSharedPreferences) |
| DI / background | Hilt 2.51, WorkManager 2.9 (`EpisodeRefreshWorker`, daily) |

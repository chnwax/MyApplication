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
- `AnimeDatabase` — Room singleton, version **10**. Always add a `Migration` when changing the schema; never use `fallbackToDestructiveMigration`.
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

`AnimeItem` (`@Entity` + `@Parcelize`) is the single DB table entity and is reused for all three list types plus inline tier separators:

- `listType` — `GENERAL | ROMANCE | WATCHLIST` (stored via `ListTypeConverter`)
- `position` — 1-based ordering; covers both anime and separators
- `isSeparator` — `true` for user-placed draggable tier dividers (not real anime)
- `malId` — links to Jikan; enables backdrop fetching, score sync, episode info
- `imageOffsetX/Y` — pan crop focus (0.0–1.0, default 0.5)
- `backdropUrl` (remote) / `localImagePath` (cached to `filesDir/backdrops/`)
- `tierLabel` — `SSS | S | A | B | C | D | E | F` or null

### Separator filtering invariant

**Every counter, spinner, or list that presents anime to the user must filter `!it.isSeparator`.** Separators are `AnimeItem` rows stored in the same DB table alongside real anime. Forgetting this filter causes inflated counts and invalid entries in spinners. Locations where this applies: romance header counter, backup stats, Zdjęcia crop/cover spinners, Anime tab MAL spinner, watchtime calculations in `AnimeViewModel`, `DataSettingsFragment`, and `AnimeRepository`.

## UI Patterns

### ConcatAdapter + HeaderAdapter

All three list fragments use `ConcatAdapter` combining a `HeaderAdapter` (single-item, stable-id) with the main `ListAdapter`. `HeaderAdapter` takes `(layoutRes, stableId, onBind: (View) -> Unit)`. The `stableId` must be unique across the combined adapter; use constants like `1000L`, `1001L`, `9000L`.

### TierRow sealed class

`AnimeAdapter` maps `List<AnimeItem>` → `List<TierRow>` via `buildRows()`:
- **With separators**: position-based order; `Separator` rows for `isSeparator=true` items
- **Without separators** (legacy): auto-groups by `tierLabel` into `Header` rows

Tier header colors (SSS→F) are computed at bind time from `ThemeManager.primaryColor/primaryDimColor` via linear interpolation (`blendColors()`). Romance list retains fixed hue-based tier colors.

### Backdrop image caching

Coil handles network load → `BackdropCache.put()` (LRU, 35% JVM heap). On subsequent `onBindViewHolder` calls the adapter calls `BackdropCache.get()` first — synchronous, no async needed. Clear `BackdropCache.evictAll()` after theme changes that affect image tinting.

### Drag-drop

`DragDropCallback` fires `onDragComplete()` from `onSelectedChanged(ACTION_STATE_IDLE)`, **not** from `clearView()`. Changing this breaks multi-position drag (clearView fires on every animation frame, resetting drag state).

### Inline separators

Draggable separator rows are stored as `AnimeItem(isSeparator=true)` in the same DB table. `AnimeAdapter.bindSeparator()` colors them with `ThemeManager.primaryColor()` (general) or fixed pink (romance) and draws the accent bar via `ThemeManager.sectionAccentDrawable()`.

### AnimeDetailBottomSheet

Tapping a watchlist item opens `AnimeDetailBottomSheet` (a `BottomSheetDialogFragment`). It receives an `AnimeItem` via `ARG_ITEM` parcelable argument. On `onViewCreated` it launches a coroutine to fetch synopsis + streaming sites from Jikan (`Dispatchers.IO`), then auto-translates the synopsis via `JikanService.translateToPolish()` if any API key is available. Guard `_binding == null || !isAdded` before every UI update inside the coroutine.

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
| Gemini | `gemini-3.5-flash` | `gemini-3.5-flash` |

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
POST https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash:generateContent?key=<key>
Body: {"contents":[{"parts":[{"text":"..."}]}]}
Response: candidates[0].content.parts[0].text
```

Both implemented in `AiRecommendFragment` (`callGroqApi`, `callGeminiApi`). Translation implemented in `JikanService` (`translateWithGroq`, `translateWithGemini`). `JikanService.translateToPolish(text, geminiKey, groqKey)` tries Groq first if key present, else Gemini.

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
| API keys (encrypted) | `"anime_ai_secure"` | `"gemini_api_key"`, `"groq_api_key"` | `EncryptedSharedPreferences` |

## Dependencies

| Purpose | Library |
|---------|---------|
| Image loading | Coil 2.6 |
| Networking | OkHttp 4.12 |
| JSON | Gson 2.11 + `org.json` (ActionHistory) |
| Database | Room 2.6 |
| Lifecycle | AndroidX ViewModel + LiveData (lifecycle-ktx 2.8) |
| UI | Material 1.12, ViewPager2, RecyclerView, ConstraintLayout |
| Crypto | `androidx.security:security-crypto` (EncryptedSharedPreferences) |

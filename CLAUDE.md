# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Project Overview

**AnimeApp** (`com.example.animelist`) — an Android app for managing anime lists (General, Romance, Watchlist) with backdrop images, episode tracking, and Jikan API search integration.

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
- **KSP** is used (not KAPT) for Room annotation processing — use `ksp(...)` not `kapt(...)` for new annotation processors
- ViewBinding is enabled; use `binding.*` instead of `findViewById`

## Architecture

**Pattern:** Single-Activity MVVM

- `AnimeApplication` — configures global Coil `ImageLoader` with disk + memory caching
- `MainActivity` — hosts a `ViewPager2` with three tab fragments + a `SettingsFragment` overlay
- Three list fragments: `TierListFragment`, `RomanceListFragment`, `WatchlistFragment`
- `AnimeViewModel` — single shared ViewModel managing all three lists, API calls, and data persistence via coroutines + `LiveData`
- `AnimeRepository` — business logic (backdrop fetching, imports, bulk transforms); bridges ViewModel and data sources
- `AnimeDao` / `AnimeDatabase` (Room, v7 with migrations) — local persistence; `AnimeItem` is the sole `@Entity`
- `JikanService` — OkHttp REST client for the Jikan anime API (search, images, episode info)
- `ThemeManager` — runtime theme switching backed by SharedPreferences; call before `setContentView`

## Key Data Model

`AnimeItem` is `@Parcelize` + `@Entity`. It carries:
- List membership (`listType` enum, converted by `ListTypeConverter`)
- Position for drag-drop ordering
- Image state: `backdropUrl` (remote), `localImagePath` (cached), crop offsets
- MAL metadata: `malId`, localized titles, episode count, duration

Database migrations live in `AnimeDatabase`; always add a migration when changing the schema — the database is at version 7.

## UI Patterns

- Adapters (`AnimeAdapter`, `WatchlistAdapter`, `AnimeSearchAdapter`) use `DiffUtil` and support drag-drop via `DragDropCallback` (`ItemTouchHelper`)
- `PannableImageView` and `CropOverlayView` are custom views for image pan/zoom and cropping
- Dark/light theme is handled via `values/` and `values-night/` resource directories plus `ThemeManager`

## Dependencies (key libraries)

| Purpose | Library |
|---|---|
| Image loading | Coil 2.6 |
| Networking | OkHttp 4.12 |
| JSON | Gson 2.11 |
| Database | Room 2.6 |
| DI / lifecycle | AndroidX ViewModel + LiveData (lifecycle-ktx 2.8) |
| UI | Material 1.12, ViewPager2, RecyclerView, ConstraintLayout |

Dependency versions are centralized in `gradle/libs.versions.toml`.

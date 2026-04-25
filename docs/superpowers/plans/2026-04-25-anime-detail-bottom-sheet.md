# Anime Detail Bottom Sheet Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Tapping an anime in the Watchlist opens a `BottomSheetDialogFragment` showing a synopsis and streaming platform names fetched from Jikan.

**Architecture:** New `AnimeDetailBottomSheet` receives `AnimeItem` via Bundle arguments, fetches synopsis and streaming sites from Jikan in parallel using `lifecycleScope` + `async`, and displays results with a loading spinner. `WatchlistAdapter` gains an `onItemClick` callback; `WatchlistFragment` wires it to show the sheet.

**Tech Stack:** Kotlin, `BottomSheetDialogFragment` (Material 1.12), OkHttp 4.12, ViewBinding, Coroutines (`lifecycleScope` + `async`)

---

## File Map

| Action | File |
|---|---|
| Modify | `app/src/main/java/com/example/animelist/JikanService.kt` |
| Create | `app/src/main/res/layout/fragment_anime_detail_bottom_sheet.xml` |
| Create | `app/src/main/java/com/example/animelist/AnimeDetailBottomSheet.kt` |
| Modify | `app/src/main/java/com/example/animelist/WatchlistAdapter.kt` |
| Modify | `app/src/main/java/com/example/animelist/WatchlistFragment.kt` |

---

### Task 1: Add Jikan fetch functions for synopsis and streaming

**Files:**
- Modify: `app/src/main/java/com/example/animelist/JikanService.kt`

- [ ] **Step 1: Add `fetchSynopsis` after the closing `}` of `fetchScoreById` (around line 265)**

```kotlin
suspend fun fetchSynopsis(malId: Int): String? {
    return try {
        val url = "https://api.jikan.moe/v4/anime/$malId"
        val request = Request.Builder().url(url).header("User-Agent", UA).build()
        fun parse(body: String?): String? {
            val data = JSONObject(body ?: return null).optJSONObject("data") ?: return null
            return data.optString("synopsis", "").takeIf { it.isNotEmpty() && it != "null" }
        }
        val resp = client.newCall(request).execute()
        val code = resp.code; val body = resp.use { it.body?.string() }
        when {
            code == 200 -> parse(body)
            code == 429 || code >= 500 -> {
                delay(2500)
                client.newCall(request).execute().use { r ->
                    if (!r.isSuccessful) null else parse(r.body?.string())
                }
            }
            else -> null
        }
    } catch (e: Exception) { null }
}
```

- [ ] **Step 2: Add `fetchStreamingSites` immediately after `fetchSynopsis`**

```kotlin
suspend fun fetchStreamingSites(malId: Int): List<String> {
    return try {
        val url = "https://api.jikan.moe/v4/anime/$malId/streaming"
        val request = Request.Builder().url(url).header("User-Agent", UA).build()
        fun parse(body: String?): List<String> {
            val arr = JSONObject(body ?: return emptyList()).optJSONArray("data") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                arr.getJSONObject(i).optString("name", "").takeIf { it.isNotEmpty() && it != "null" }
            }
        }
        val resp = client.newCall(request).execute()
        val code = resp.code; val body = resp.use { it.body?.string() }
        when {
            code == 200 -> parse(body)
            code == 429 || code >= 500 -> {
                delay(2500)
                client.newCall(request).execute().use { r ->
                    if (!r.isSuccessful) emptyList() else parse(r.body?.string())
                }
            }
            else -> emptyList()
        }
    } catch (e: Exception) { emptyList() }
}
```

- [ ] **Step 3: Build to verify**

```bash
./gradlew assembleDebug
```
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/com/example/animelist/JikanService.kt
git commit -m "feat: add fetchSynopsis and fetchStreamingSites to JikanService"
```

---

### Task 2: Create bottom sheet layout

**Files:**
- Create: `app/src/main/res/layout/fragment_anime_detail_bottom_sheet.xml`

- [ ] **Step 1: Create the layout file**

```xml
<?xml version="1.0" encoding="utf-8"?>
<androidx.core.widget.NestedScrollView
    xmlns:android="http://schemas.android.com/apk/res/android"
    android:layout_width="match_parent"
    android:layout_height="wrap_content">

    <LinearLayout
        android:layout_width="match_parent"
        android:layout_height="wrap_content"
        android:orientation="vertical"
        android:paddingBottom="32dp">

        <!-- Drag handle -->
        <View
            android:layout_width="40dp"
            android:layout_height="4dp"
            android:layout_gravity="center_horizontal"
            android:layout_marginTop="12dp"
            android:layout_marginBottom="16dp"
            android:background="@color/stroke_subtle" />

        <!-- Title + score row -->
        <LinearLayout
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:orientation="horizontal"
            android:paddingStart="20dp"
            android:paddingEnd="20dp"
            android:gravity="center_vertical">

            <TextView
                android:id="@+id/tvDetailTitle"
                android:layout_width="0dp"
                android:layout_height="wrap_content"
                android:layout_weight="1"
                android:textSize="18sp"
                android:textStyle="bold"
                android:textColor="@color/text_primary" />

            <TextView
                android:id="@+id/tvDetailScore"
                android:layout_width="wrap_content"
                android:layout_height="wrap_content"
                android:layout_marginStart="8dp"
                android:textSize="14sp"
                android:textColor="@color/watchlist_accent"
                android:visibility="gone" />

        </LinearLayout>

        <!-- Divider -->
        <View
            android:layout_width="match_parent"
            android:layout_height="1dp"
            android:layout_marginTop="12dp"
            android:layout_marginBottom="12dp"
            android:background="@color/stroke_subtle" />

        <!-- Loading spinner -->
        <ProgressBar
            android:id="@+id/pbDetail"
            android:layout_width="wrap_content"
            android:layout_height="wrap_content"
            android:layout_gravity="center_horizontal"
            android:layout_marginTop="8dp"
            android:layout_marginBottom="8dp"
            android:visibility="gone" />

        <!-- Synopsis label -->
        <TextView
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:paddingStart="20dp"
            android:paddingEnd="20dp"
            android:paddingBottom="6dp"
            android:text="Opis"
            android:textSize="11sp"
            android:textAllCaps="true"
            android:letterSpacing="0.08"
            android:textColor="@color/text_secondary" />

        <!-- Synopsis text -->
        <TextView
            android:id="@+id/tvDetailSynopsis"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:paddingStart="20dp"
            android:paddingEnd="20dp"
            android:paddingBottom="12dp"
            android:textSize="14sp"
            android:textColor="@color/text_primary"
            android:lineSpacingMultiplier="1.4"
            android:visibility="gone" />

        <!-- Divider -->
        <View
            android:layout_width="match_parent"
            android:layout_height="1dp"
            android:layout_marginBottom="12dp"
            android:background="@color/stroke_subtle" />

        <!-- Streaming label -->
        <TextView
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:paddingStart="20dp"
            android:paddingEnd="20dp"
            android:paddingBottom="6dp"
            android:text="Gdzie oglądać"
            android:textSize="11sp"
            android:textAllCaps="true"
            android:letterSpacing="0.08"
            android:textColor="@color/text_secondary" />

        <!-- Streaming names (populated programmatically) -->
        <LinearLayout
            android:id="@+id/streamingContainer"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:orientation="vertical"
            android:paddingStart="20dp"
            android:paddingEnd="20dp" />

        <!-- Fallback: no streaming data -->
        <TextView
            android:id="@+id/tvDetailNoStreaming"
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:paddingStart="20dp"
            android:paddingEnd="20dp"
            android:textSize="14sp"
            android:textColor="@color/text_secondary"
            android:visibility="gone" />

    </LinearLayout>
</androidx.core.widget.NestedScrollView>
```

- [ ] **Step 2: Build to verify (ViewBinding generates `FragmentAnimeDetailBottomSheetBinding`)**

```bash
./gradlew assembleDebug
```
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 3: Commit**

```bash
git add app/src/main/res/layout/fragment_anime_detail_bottom_sheet.xml
git commit -m "feat: add bottom sheet layout for anime detail view"
```

---

### Task 3: Create AnimeDetailBottomSheet fragment

**Files:**
- Create: `app/src/main/java/com/example/animelist/AnimeDetailBottomSheet.kt`

- [ ] **Step 1: Create `AnimeDetailBottomSheet.kt`**

```kotlin
package com.example.animelist

import android.os.Build
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.animelist.databinding.FragmentAnimeDetailBottomSheetBinding
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

class AnimeDetailBottomSheet : BottomSheetDialogFragment() {

    private var _binding: FragmentAnimeDetailBottomSheetBinding? = null
    private val binding get() = _binding!!

    companion object {
        private const val ARG_ITEM = "anime_item"
        fun newInstance(item: AnimeItem): AnimeDetailBottomSheet =
            AnimeDetailBottomSheet().apply {
                arguments = Bundle().apply { putParcelable(ARG_ITEM, item) }
            }
    }

    override fun onCreateView(
        inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?
    ): View {
        _binding = FragmentAnimeDetailBottomSheetBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val item: AnimeItem? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            arguments?.getParcelable(ARG_ITEM, AnimeItem::class.java)
        } else {
            @Suppress("DEPRECATION")
            arguments?.getParcelable(ARG_ITEM)
        }
        if (item == null) { dismiss(); return }

        binding.tvDetailTitle.text = item.title
        if (item.malScore != null && item.malScore > 0.0) {
            binding.tvDetailScore.text = "★ ${"%.2f".format(item.malScore)}"
            binding.tvDetailScore.visibility = View.VISIBLE
        }

        val malId = item.malId
        if (malId == null) {
            binding.tvDetailSynopsis.text = "Brak danych MAL"
            binding.tvDetailSynopsis.visibility = View.VISIBLE
            binding.tvDetailNoStreaming.text = "Brak danych MAL"
            binding.tvDetailNoStreaming.visibility = View.VISIBLE
            return
        }

        binding.pbDetail.visibility = View.VISIBLE

        lifecycleScope.launch {
            val synopsisDeferred = async { JikanService.fetchSynopsis(malId) }
            val sitesDeferred    = async { JikanService.fetchStreamingSites(malId) }

            val synopsis = synopsisDeferred.await()
            val sites    = sitesDeferred.await()

            if (_binding == null) return@launch

            binding.pbDetail.visibility = View.GONE

            binding.tvDetailSynopsis.text = when {
                synopsis == null   -> "Błąd połączenia"
                synopsis.isBlank() -> "Brak opisu"
                else               -> synopsis
            }
            binding.tvDetailSynopsis.visibility = View.VISIBLE

            if (sites.isEmpty()) {
                binding.tvDetailNoStreaming.text = "Brak informacji o streamingu"
                binding.tvDetailNoStreaming.visibility = View.VISIBLE
            } else {
                val textColor = ContextCompat.getColor(requireContext(), R.color.text_primary)
                sites.forEach { name ->
                    binding.streamingContainer.addView(
                        TextView(requireContext()).apply {
                            text = "• $name"
                            textSize = 14f
                            setTextColor(textColor)
                            setPadding(0, 6, 0, 6)
                        }
                    )
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
```

- [ ] **Step 2: Build to verify**

```bash
./gradlew assembleDebug
```
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 3: Commit**

```bash
git add app/src/main/java/com/example/animelist/AnimeDetailBottomSheet.kt
git commit -m "feat: add AnimeDetailBottomSheet fragment"
```

---

### Task 4: Add onItemClick to WatchlistAdapter

**Files:**
- Modify: `app/src/main/java/com/example/animelist/WatchlistAdapter.kt`

- [ ] **Step 1: Add `onItemClick` parameter to the constructor (line 16)**

Change:
```kotlin
class WatchlistAdapter(
    private val onOrderChanged: (List<AnimeItem>) -> Unit,
    private val onItemDeleted: (AnimeItem) -> Unit,
    private val onSwipeDelete: ((AnimeItem, Int) -> Unit)? = null
) : ListAdapter<AnimeItem, WatchlistAdapter.VH>(AnimeDiffCallback()), DragDropAdapter {
```

To:
```kotlin
class WatchlistAdapter(
    private val onOrderChanged: (List<AnimeItem>) -> Unit,
    private val onItemDeleted: (AnimeItem) -> Unit,
    private val onSwipeDelete: ((AnimeItem, Int) -> Unit)? = null,
    private val onItemClick: (AnimeItem) -> Unit = {}
) : ListAdapter<AnimeItem, WatchlistAdapter.VH>(AnimeDiffCallback()), DragDropAdapter {
```

- [ ] **Step 2: Wire click in `onBindViewHolder` after `holder.btnDelete.setOnClickListener` (line ~102)**

Add this line after `holder.btnDelete.setOnClickListener { onItemDeleted(item) }`:
```kotlin
holder.itemView.setOnClickListener { onItemClick(item) }
```

- [ ] **Step 3: Build to verify (default `{}` keeps existing WatchlistFragment call site unchanged)**

```bash
./gradlew assembleDebug
```
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/com/example/animelist/WatchlistAdapter.kt
git commit -m "feat: add onItemClick callback to WatchlistAdapter"
```

---

### Task 5: Wire click handler in WatchlistFragment

**Files:**
- Modify: `app/src/main/java/com/example/animelist/WatchlistFragment.kt`

- [ ] **Step 1: Pass `onItemClick` lambda to adapter construction (lines 44–48)**

Change:
```kotlin
val watchlistAdapter = WatchlistAdapter(
    onOrderChanged = { vm.reorderList(ListType.WATCHLIST, it) },
    onItemDeleted  = { item -> showDeleteConfirmation(item) },
    onSwipeDelete  = { item, _ -> showDeleteConfirmation(item) }
)
```

To:
```kotlin
val watchlistAdapter = WatchlistAdapter(
    onOrderChanged = { vm.reorderList(ListType.WATCHLIST, it) },
    onItemDeleted  = { item -> showDeleteConfirmation(item) },
    onSwipeDelete  = { item, _ -> showDeleteConfirmation(item) },
    onItemClick    = { item -> AnimeDetailBottomSheet.newInstance(item).show(childFragmentManager, "detail") }
)
```

- [ ] **Step 2: Build to verify**

```bash
./gradlew assembleDebug
```
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 3: Manual test on device/emulator**

```bash
./gradlew installDebug
```

Golden path:
1. Open app → Watchlist tab
2. Tap any anime with a `malId` (added via search) → bottom sheet slides up
3. Title and score visible immediately
4. Spinner shows, then synopsis populates
5. Streaming platforms listed below (or "Brak informacji o streamingu" if none)

Edge cases:
6. Tap anime added via text import (no `malId`) → sheet opens, shows "Brak danych MAL" in both sections, no spinner
7. Dismiss sheet by tapping outside or swiping down → returns to watchlist normally

- [ ] **Step 4: Commit**

```bash
git add app/src/main/java/com/example/animelist/WatchlistFragment.kt
git commit -m "feat: open anime detail bottom sheet on watchlist item tap"
```

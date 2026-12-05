package com.example.animelist.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * Aktualizacje z GitHub Releases.
 *
 * Workflow `.github/workflows/release.yml` przy każdym pushu na main publikuje release z tagiem
 * `v<versionCode>` i jednym plikiem .apk (versionCode = liczba commitów, patrz app/build.gradle.kts).
 * Tu porównujemy ten numer z zainstalowaną wersją, pobieramy APK do cache i otwieramy instalator.
 */
object AppUpdater {
    private const val REPO = "chnwax/MyApplication"
    private const val LATEST = "https://api.github.com/repos/$REPO/releases/latest"
    private const val AGENT = "rankr-updater"
    /** Tylko ten pakiet jest budowany przez CI. */
    private const val RELEASE_PACKAGE = "com.example.animelist"

    data class Update(
        val versionCode: Long,
        val title: String,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val size: Long,
    ) {
        /** „2,6 MB” — rozmiar pobrania do pokazania w oknie (pusty, gdy GitHub go nie podał). */
        val sizeLabel: String
            get() = if (size <= 0) "" else String.format(Locale.forLanguageTag("pl-PL"), "%.1f MB", size / 1_048_576.0)

        /** Opis releasu („- commit” w wierszach) jako lista zmian bez znaczników listy. */
        val noteLines: List<String>
            get() = notes.lines().map { it.trim().removePrefix("- ").removePrefix("* ").trim() }.filter { it.isNotEmpty() }
    }

    fun installedVersionCode(ctx: Context): Long =
        PackageInfoCompat.getLongVersionCode(ctx.packageManager.getPackageInfo(ctx.packageName, 0))

    fun installedVersionName(ctx: Context): String =
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    /** success(null) = masz najnowszą wersję; failure = brak sieci / błąd API. */
    suspend fun fetch(ctx: Context): Result<Update?> = withContext(Dispatchers.IO) {
        runCatching {
            if (ctx.packageName != RELEASE_PACKAGE) return@runCatching null
            latest()?.takeIf { it.versionCode > installedVersionCode(ctx) }
        }
    }

    private fun latest(): Update? {
        val conn = (URL(LATEST).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", AGENT)
        }
        try {
            if (conn.responseCode == 404) return null // jeszcze żadnego releasu
            if (conn.responseCode != 200) error("GitHub HTTP ${conn.responseCode}")
            val j = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val code = Regex("""^v(\d+)$""").find(j.optString("tag_name"))
                ?.groupValues?.get(1)?.toLongOrNull() ?: return null
            val assets = j.optJSONArray("assets") ?: return null
            for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                val name = a.optString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                return Update(
                    versionCode = code,
                    title = j.optString("name").ifBlank { "v$code" },
                    notes = j.optString("body").trim(),
                    apkUrl = a.getString("browser_download_url"),
                    apkName = name,
                    size = a.optLong("size"),
                )
            }
            return null
        } finally {
            conn.disconnect()
        }
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "updates")

    /** Usuwa wcześniej pobrane APK (gdy nie ma oczekującej aktualizacji). */
    fun cleanup(ctx: Context) {
        dir(ctx).deleteRecursively()
    }

    /** Pobiera APK do cache. onProgress (wątek główny) dostaje 0..1, albo -1 gdy rozmiar nieznany. */
    suspend fun download(ctx: Context, u: Update, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val d = dir(ctx).apply { mkdirs() }
        val out = File(d, u.apkName)
        if (out.exists() && u.size > 0 && out.length() == u.size) return@withContext out
        val part = File(d, u.apkName + ".part")
        // browser_download_url przekierowuje (https -> https) na serwer plików GitHuba; HttpURLConnection idzie za tym sam.
        val conn = (URL(u.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", AGENT)
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: u.size
            var shown = -1
            conn.inputStream.use { input ->
                part.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        val pct = if (total > 0) (done * 100 / total).toInt() else -1
                        if (pct != shown) {
                            shown = pct
                            withContext(Dispatchers.Main) { onProgress(if (pct < 0) -1f else pct / 100f) }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        if (u.size > 0 && part.length() != u.size) {
            part.delete()
            error("niepełny plik")
        }
        out.delete()
        if (!part.renameTo(out)) error("nie można zapisać pliku")
        out
    }

    /** Android 8+ wymaga jednorazowej zgody „Instaluj nieznane aplikacje” dla tej aplikacji. */
    fun canInstall(ctx: Context): Boolean = ctx.packageManager.canRequestPackageInstalls()

    fun openInstallPermission(ctx: Context) {
        ctx.startActivity(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun install(ctx: Context, apk: File) {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", apk)
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}

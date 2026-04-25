package com.example.animelist

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.memory.MemoryCache
import kotlinx.coroutines.Dispatchers

class AnimeApplication : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader {
        return ImageLoader.Builder(this)
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(0.40)
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(this.cacheDir.resolve("image_cache"))
                    // 50 MB — buforuje pobrane okładki, żeby nie trzeba ich było
                    // ściągać ponownie przy zimnym starcie lub po wyczyszczeniu pamięci.
                    .maxSizeBytes(50L * 1024 * 1024)
                    .build()
            }
            .decoderDispatcher(Dispatchers.IO)
            .transformationDispatcher(Dispatchers.Default)
            .fetcherDispatcher(Dispatchers.IO)
            .interceptorDispatcher(Dispatchers.Default)
            // crossfade wyłączony globalnie — adapter używa własnego target {}
            // i crossfade powodował utratę crop-offsets po animacji.
            .build()
    }
}

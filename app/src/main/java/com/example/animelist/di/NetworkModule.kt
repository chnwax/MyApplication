package com.example.animelist.di

import android.content.Context
import com.example.animelist.JikanApi
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.Cache
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    private const val BASE_URL = "https://api.jikan.moe/v4/"
    private const val UA = "AnimeListApp/1.0 (Android)"
    private const val CACHE_SIZE = 10L * 1024 * 1024  // 10 MB

    @Provides
    @Singleton
    fun provideOkHttpClient(@ApplicationContext context: Context): OkHttpClient =
        OkHttpClient.Builder()
            .cache(Cache(context.cacheDir.resolve("jikan_http_cache"), CACHE_SIZE))
            .addInterceptor(UserAgentInterceptor(UA))
            .addInterceptor(RetryInterceptor(maxRetries = 2, backoffMs = 2500))
            .addNetworkInterceptor(CacheControlInterceptor())
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

    @Provides
    @Singleton
    fun provideMoshi(): Moshi = Moshi.Builder()
        .addLast(KotlinJsonAdapterFactory())
        .build()

    @Provides
    @Singleton
    fun provideRetrofit(client: OkHttpClient, moshi: Moshi): Retrofit =
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(client)
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()

    @Provides
    @Singleton
    fun provideJikanApi(retrofit: Retrofit): JikanApi =
        retrofit.create(JikanApi::class.java)
}

private class UserAgentInterceptor(private val userAgent: String) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response =
        chain.proceed(
            chain.request().newBuilder()
                .header("User-Agent", userAgent)
                // CRITICAL: force identity. OkHttp auto-adds Accept-Encoding: gzip
                // unless we set it ourselves, and Jikan/MAL's upstream returns
                // 504 "BadResponseException" for any gzip-requested response.
                // Setting it here also disables OkHttp transparent decompression
                // (fine — identity means no compression to decode).
                .header("Accept-Encoding", "identity")
                .build()
        )
}

class RetryInterceptor(
    private val maxRetries: Int = 2,
    private val backoffMs: Long = 2500
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        var lastException: IOException? = null
        var response: Response? = null
        var attempt = 0
        while (attempt <= maxRetries) {
            if (attempt > 0) Thread.sleep(backoffMs * attempt)
            try {
                response?.close()
                response = chain.proceed(request)
                lastException = null
                if (response.code != 429 && response.code < 500) return response
            } catch (e: IOException) {
                lastException = e
                response = null
            }
            attempt++
        }
        return response ?: throw (lastException ?: IOException("Retry failed without exception"))
    }
}

private class CacheControlInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response =
        chain.proceed(chain.request()).newBuilder()
            .header("Cache-Control", "public, max-age=3600")
            .build()
}
